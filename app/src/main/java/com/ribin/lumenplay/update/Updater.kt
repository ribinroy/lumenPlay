package com.ribin.lumenplay.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * In-app updater for the sideloaded build (adapted from LumenTV's). Checks the PUBLIC releases repo
 * ([BuildConfig.UPDATE_REPO], unauthenticated — no token ever lives on the device) for
 * the latest GitHub Release, downloads its APK into the cache and installs it through a
 * PackageInstaller session.
 *
 * Fails silently on no network / 404 / no releases. Note: an APK signed with a different
 * key than the installed build (e.g. the CI release key vs. the debug-signed build on the
 * stick) can never install over it — that's detected up front and reported clearly.
 */
object Updater {
    private const val TAG = "Updater"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val ACTION_INSTALL_RESULT = "com.ribin.lumenplay.UPDATE_INSTALL_RESULT"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    data class Release(val versionName: String, val apkUrl: String, val sizeBytes: Long)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data object Installing : State
        /** "Install unknown apps" isn't allowed for LumenPlay yet. */
        data class NeedsPermission(val release: Release) : State
        data class Failed(val message: String, val release: Release? = null) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Download client: same pool/interceptors as the shared one, longer read timeout. */
    private val downloadHttp by lazy {
        Http.client.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()
    }

    /** Background check: at most once a day, silent on any failure. */
    suspend fun autoCheck(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastCheck(context) < DAY_MS) return
        check(context, userInitiated = false)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("lumenplay_updater", Context.MODE_PRIVATE)
    private suspend fun lastCheck(context: Context) = withContext(Dispatchers.IO) { prefs(context).getLong("last_check", 0L) }
    private suspend fun setLastCheck(context: Context, at: Long) = withContext(Dispatchers.IO) { prefs(context).edit().putLong("last_check", at).apply() }

    /** Query the latest release. Updates [state]; user-initiated checks surface errors. */
    suspend fun check(context: Context, userInitiated: Boolean) {
        val busy = _state.value
        if (busy is State.Downloading || busy is State.Installing) return
        if (userInitiated) _state.value = State.Checking
        val release = withContext(Dispatchers.IO) { runCatching { fetchLatest() }.onFailure { Log.i(TAG, "check failed: $it") } }
        setLastCheck(context, System.currentTimeMillis())
        _state.value = release.fold(
            onSuccess = { r ->
                when {
                    r != null && isNewerVersion(r.versionName, currentVersion) && installable(context, r) -> State.Available(r)
                    else -> State.UpToDate
                }
            },
            onFailure = { if (userInitiated) State.Failed("Couldn't check for updates") else State.Idle },
        )
    }

    /**
     * Android installs only a higher versionCode: a release whose tag-derived code isn't above the
     * installed one (a test build with a higher code) is never offered — it would download and then
     * be refused. A tag of another shape can't be judged here; [verifyApk] still checks the APK.
     */
    private fun installable(context: Context, r: Release): Boolean {
        val code = releaseVersionCode(r.versionName) ?: return true
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrNull() ?: return true
        return code > installed
    }

    /** GET /repos/{repo}/releases/latest → newest release with an .apk asset, or null. */
    private fun fetchLatest(): Release? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LumenPlay-Updater")
            .build()
        Http.client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null // repo missing or no releases yet
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val json = JSONObject(resp.limitedBody())
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val version = json.optString("tag_name").removePrefix("v").trim()
            val assets = json.optJSONArray("assets") ?: return null
            val list = (0 until assets.length()).mapNotNull { i ->
                assets.optJSONObject(i)?.let {
                    ReleaseAsset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size", -1L))
                }
            }
            val apk = pickApkAsset(list) ?: return null
            return Release(version, apk.url, apk.size)
        }
    }

    /** Download + install [release]. Progress / outcome are reported through [state]. */
    suspend fun downloadAndInstall(context: Context, release: Release) {
        val app = context.applicationContext
        val now = _state.value
        if (now is State.Downloading || now is State.Installing) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(release)
            return
        }
        _state.value = State.Downloading(release, 0f)
        val file = withContext(Dispatchers.IO) {
            runCatching { download(app, release) }.onFailure { Log.w(TAG, "download failed", it) }.getOrNull()
        }
        if (file == null) {
            _state.value = State.Failed("Download failed — check the connection", release)
            return
        }
        verifyApk(app, file)?.let { problem ->
            _state.value = State.Failed(problem, release)
            return
        }
        _state.value = State.Installing
        withContext(Dispatchers.IO) {
            runCatching { installSession(app, file) }.onFailure {
                Log.w(TAG, "install session failed", it)
                _state.value = State.Failed("Couldn't start the installer", release)
            }
        }
    }

    private fun download(context: Context, release: Release): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only ever keep one APK around
        val out = File(dir, "lumenplay-update.apk")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "LumenPlay-Updater").build()
        downloadHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("empty body")
            val total = body.contentLength().takeIf { it > 0 } ?: release.sizeBytes
            if (total > MAX_APK_BYTES) error("APK too large")
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        // Content-Length / the release's size can be missing or wrong (chunked
                        // response): cap what actually arrives, so it can't fill the cache.
                        if (done > MAX_APK_BYTES) error("APK too large")
                        output.write(buf, 0, n)
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; _state.value = State.Downloading(release, pct / 100f) }
                        }
                    }
                }
            }
        }
        return out
    }

    /**
     * Sanity-check the APK before handing it to the installer: right package, newer
     * versionCode, and signed with the SAME key as the installed app — otherwise Android
     * refuses the update (it would require uninstalling, wiping settings).
     *
     * Fails closed: if either signer set can't be read, the APK is rejected rather than
     * handed to the installer unchecked.
     */
    private fun verifyApk(context: Context, file: File): String? {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "Downloaded file isn't a valid APK"
        if (archive.packageName != context.packageName) return "Downloaded APK is for a different app"
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (archive.longVersionCode <= installed.longVersionCode) return "Already up to date"
        // The current signer(s), as in ServerLinkProvider.signerDigests (GET_SIGNATURES is
        // deprecated and only reports the first signer of a rotated / multi-signer APK).
        val a = archive.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val b = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        if (a.isEmpty() || b.isEmpty()) return "Couldn't verify the update's signature"
        if (a != b) {
            return "This build is signed with a different key (debug vs release) — " +
                "it can't update in place. Reinstall the release build once to enable updates."
        }
        return null
    }

    private fun installSession(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("lumenplay.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_RESULT)
            // FLAG_MUTABLE: the installer fills in the status extras.
            val pi = PendingIntent.getBroadcast(
                context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pi.intentSender)
        }
    }

    /** Called by [UpdateInstallReceiver] with the session's result. */
    internal fun onInstallResult(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "install status=$status msg=$msg")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) runCatching {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { _state.value = State.Failed("Couldn't open the installer") }
            }
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.UpToDate // we're usually restarted
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = State.Failed("Update cancelled")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                _state.value = State.Failed(
                    "Can't update in place — the new build is signed with a different key. " +
                        "Reinstall it once to switch builds.",
                )
            PackageInstaller.STATUS_FAILURE_STORAGE -> _state.value = State.Failed("Not enough storage to update")
            else -> _state.value = State.Failed("Update failed${msg?.let { " ($it)" } ?: ""}")
        }
    }

    /** Deep-link to "Install unknown apps" for LumenPlay. */
    fun openUnknownSourcesSettings(context: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure {
            // some TV builds lack the per-app screen: fall back to the general security settings
            runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            _state.value = State.Failed("Allow “Install unknown apps” for LumenPlay in Settings")
        }
    }

    /** User-facing one-liner for the current state. */
    fun describe(s: State): String = when (s) {
        State.Idle -> "Tap to check for updates"
        State.Checking -> "Checking…"
        State.UpToDate -> "You're up to date"
        is State.Available -> "Version ${s.release.versionName} available — install"
        is State.Downloading -> "Downloading ${s.release.versionName}… ${(s.progress * 100).toInt()}%"
        State.Installing -> "Installing…"
        is State.NeedsPermission -> "Allow “Install unknown apps” for LumenPlay, then try again"
        is State.Failed -> s.message
    }

    /** Primary action for the Settings row / dashboard prompt. */
    suspend fun primaryAction(context: Context) {
        when (val s = _state.value) {
            is State.Available -> downloadAndInstall(context, s.release)
            is State.NeedsPermission ->
                if (context.packageManager.canRequestPackageInstalls()) downloadAndInstall(context, s.release)
                else openUnknownSourcesSettings(context)
            is State.Failed -> if (s.release != null) downloadAndInstall(context, s.release) else check(context, true)
            State.Checking, is State.Downloading, State.Installing -> Unit
            else -> check(context, userInitiated = true)
        }
    }
}

/** Receives PackageInstaller session status for the updater. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onInstallResult(context, intent)
}
