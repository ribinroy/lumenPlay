package com.ribin.lumenplay.update

import com.ribin.lumenplay.edition
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.update.ReleaseFeed
import com.ribin.lumenplay.core.update.UpdateNotice
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * In-app updater for the sideloaded build (adapted from LumenTV's). Checks the PUBLIC releases repo
 * ([BuildConfig.UPDATE_FEED], unauthenticated — no token ever lives on the device) for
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
    /** [verifyApk]: the downloaded APK isn't newer than the installed app. */
    private const val NOT_NEWER = "Already up to date"
    /** Android's question was answered with no. */
    const val CANCELLED = "Update cancelled"
    private const val ACTION_INSTALL_RESULT = BuildConfig.APPLICATION_ID + ".UPDATE_INSTALL_RESULT"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    data class Release(val versionName: String, val apkUrl: String, val sizeBytes: Long)

    sealed interface State {
        /** At work: nothing to press, and no check gets in between. */
        val busy: Boolean get() = this is Downloading || this is Waiting || this is Installing

        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        /** Downloaded; a video is on, and installing would close it. */
        data class Waiting(val release: Release) : State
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
        if (DemoMode.active) return
        if (now - lastCheck(context) in 0 until DAY_MS) return restoreFound(context)
        check(context, userInitiated = false)
    }

    /** What "Later" was last said to on the update card, and when. */
    data class Later(val version: String?, val atMs: Long)
    /** Null = not read yet: no card until it is known. */
    private val _later = MutableStateFlow<Later?>(null)
    val later: StateFlow<Later?> = _later.asStateFlow()

    suspend fun sayLater(context: Context, version: String) {
        val l = Later(version, System.currentTimeMillis())
        _later.value = l
        if (!DemoMode.active) withContext(Dispatchers.IO) { prefs(context).edit().putString("later_version", l.version).putLong("later_at", l.atMs).apply() }
    }

    /** For the update card, once a tab's page is up: asks at most once an hour, else says what was found last. Silent on any failure. */
    suspend fun startCheck(context: Context) {
        if (DemoMode.active) {
            _later.value = _later.value ?: Later(null, 0)
            DemoMode.update?.let { if (_state.value == State.Idle) _state.value = State.Available(it) }
            return
        }
        if (_later.value == null) _later.value = withContext(Dispatchers.IO) { prefs(context).run { Later(getString("later_version", null), getLong("later_at", 0L)) } }
        if (UpdateNotice.checkDue(on = true, kids = false, lastCheck(context), System.currentTimeMillis())) check(context, userInitiated = false)
        else restoreFound(context)
    }

    /** The release the last check found, kept over a restart: it is there without asking again. */
    private suspend fun restoreFound(context: Context) {
        val r = withContext(Dispatchers.IO) {
            prefs(context).run { Release(getString("found_version", null) ?: return@run null, getString("found_url", null) ?: return@run null, getLong("found_size", -1L)) }
        } ?: return
        if (_state.value == State.Idle && offered(context, r)) _state.value = State.Available(r)
    }
    private suspend fun keepFound(context: Context, r: Release?) = withContext(Dispatchers.IO) {
        prefs(context).edit().putString("found_version", r?.versionName).putString("found_url", r?.apkUrl).putLong("found_size", r?.sizeBytes ?: -1L).apply()
    }
    private fun offered(context: Context, r: Release) = isNewerVersion(r.versionName, currentVersion) && installable(context, r)

    /**
     * A video is on, or the app isn't in front (the roots tell): an update that is ready waits. Android's
     * question would close the video, and from the background it couldn't be asked at all.
     */
    val hold = MutableStateFlow(false)

    /** Android's question was put up. */
    @Volatile private var asked = false
    /** The app is in front again and nothing came of the question (left with the Home key: Android says nothing then). */
    fun unanswered() { if (asked && _state.value == State.Installing) { asked = false; _state.value = State.Failed(CANCELLED) } }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("lumenplay_updater", Context.MODE_PRIVATE)
    private suspend fun lastCheck(context: Context) = withContext(Dispatchers.IO) { prefs(context).getLong("last_check", 0L) }
    private suspend fun setLastCheck(context: Context, at: Long) = withContext(Dispatchers.IO) { prefs(context).edit().putLong("last_check", at).apply() }

    /** Query the latest release. Updates [state]; user-initiated checks surface errors. */
    suspend fun check(context: Context, userInitiated: Boolean) {
        val before = _state.value
        if (before.busy) return
        if (userInitiated) _state.value = State.Checking
        val release = withContext(Dispatchers.IO) { runCatching { fetchLatest() }.onFailure { Log.i(TAG, "check failed: $it") } }
        setLastCheck(context, System.currentTimeMillis())
        val found = release.getOrNull()?.takeIf { offered(context, it) }
        if (release.isSuccess) keepFound(context, found)
        if (_state.value.busy) return // an install was started meanwhile
        _state.value = when {
            found != null -> State.Available(found)
            release.isSuccess -> State.UpToDate
            userInitiated -> State.Failed("Couldn't check for updates")
            // a quiet check that got no answer changes nothing
            else -> if (_state.value == State.Checking) State.Idle else _state.value
        }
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

    /** This app's newest release with its .apk, or null. */
    private fun fetchLatest(): Release? {
        val line = edition.releases
        val (r, apk) = line.newest(ReleaseFeed.read(Http.client, BuildConfig.UPDATE_FEED, line.tag), BuildConfig.UPDATE_FEED.substringBefore("://")) ?: return null
        return Release(r.version, apk.url, apk.size)
    }

    /**
     * Process-wide scope for the download + install: it must outlive the Settings row that
     * started it (leaving Settings, or the LazyColumn recycling the row, would otherwise cancel
     * it mid-download and leave [state] stuck at Downloading).
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null

    /** Runs [primaryAction] in the updater's own scope (Settings rows call this). */
    fun launchPrimaryAction(context: Context) = launchOnce { primaryAction(context.applicationContext) }

    /** Runs [downloadAndInstall] in the updater's own scope. */
    fun launchDownloadAndInstall(context: Context, release: Release) =
        launchOnce { downloadAndInstall(context.applicationContext, release) }

    @Synchronized
    private fun launchOnce(block: suspend () -> Unit) {
        if (work?.isActive == true) return
        work = scope.launch { block() }
    }

    /** Download + install [release]. Progress / outcome are reported through [state]. */
    suspend fun downloadAndInstall(context: Context, release: Release) {
        val app = context.applicationContext
        if (_state.value.busy) return
        if (DemoMode.active) return DemoMode.playUpdate(release) { _state.value = it }
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(release)
            return
        }
        _state.value = State.Downloading(release, 0f)
        var file: File? = null
        try {
            file = try {
                download(app, release)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "download failed", e)
                null
            }
            if (file == null) {
                _state.value = State.Failed("Download failed — check the connection", release)
                return
            }
            verifyApk(app, file)?.let { problem ->
                file.delete()
                // not newer than what's installed: nothing to retry (a retry would fetch the same file)
                _state.value = if (problem == NOT_NEWER) State.UpToDate else State.Failed(problem, release)
                return
            }
            if (hold.value) {
                _state.value = State.Waiting(release)
                do { hold.first { !it }; delay(1500) } while (hold.value) // (not between two episodes)
            }
            asked = false
            _state.value = State.Installing
            withContext(Dispatchers.IO) {
                runCatching { installSession(app, file) }.onSuccess {
                    file.delete() // the session holds its own copy now
                }.onFailure {
                    Log.w(TAG, "install session failed", it)
                    file.delete()
                    _state.value = State.Failed("Couldn't start the installer", release)
                }
            }
        } finally {
            // cancelled (or an unexpected throw) mid-way: never leave the row busy forever
            if (_state.value is State.Downloading || _state.value is State.Waiting) {
                file?.delete()
                _state.value = State.Available(release)
            }
        }
    }

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    private suspend fun download(context: Context, release: Release): File {
        val dir = updatesDir(context).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only ever keep one APK around
        val out = File(dir, "lumenplay-update.apk")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "LumenPlay-Updater").build()
        downloadTo(downloadHttp, req, out, MAX_APK_BYTES, release.sizeBytes) { p ->
            _state.value = State.Downloading(release, p)
        }
        return out
    }

    /**
     * Deletes a downloaded update APK the cache still holds once it is installed (its
     * versionCode is no longer above the running app's) or unreadable. Called on launch,
     * off the main thread: the installer restarts the app, so its success path can't.
     */
    fun cleanUpDownloads(context: Context) {
        val files = updatesDir(context).listFiles() ?: return
        val pm = context.packageManager
        val installed = runCatching { pm.getPackageInfo(context.packageName, 0).longVersionCode }.getOrNull() ?: return
        for (f in files) {
            val code = runCatching { pm.getPackageArchiveInfo(f.path, 0)?.longVersionCode }.getOrNull()
            if (isStaleUpdateApk(code, installed)) f.delete()
        }
    }

    private fun deleteDownloads(context: Context) {
        updatesDir(context).listFiles()?.forEach { it.delete() }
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
        if (archive.longVersionCode <= installed.longVersionCode) return NOT_NEWER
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
        try {
            installer.openSession(id).use { session -> commitSession(context, session, id, file) }
        } catch (t: Throwable) {
            // a half-written session would otherwise hold its staged bytes until the system reaps it
            runCatching { installer.abandonSession(id) }
            throw t
        }
    }

    private fun commitSession(context: Context, session: PackageInstaller.Session, id: Int, file: File) {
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

    /** Called by [UpdateInstallReceiver] with the session's result. */
    internal fun onInstallResult(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "install status=$status msg=$msg")
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION && status != PackageInstaller.STATUS_SUCCESS) {
            deleteDownloads(context) // a retry downloads it again
        }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                asked = true
                if (confirm != null) runCatching {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { _state.value = State.Failed("Couldn't open the installer") }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                deleteDownloads(context) // usually we're restarted first: cleanUpDownloads then
                _state.value = State.UpToDate
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = State.Failed(CANCELLED)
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
            _state.value = State.Failed("Allow “Install unknown apps” for ${edition.name} in Settings")
        }
    }

    /** User-facing one-liner for the current state. */
    fun describe(s: State): String = when (s) {
        State.Idle -> "Tap to check for updates"
        State.Checking -> "Checking…"
        State.UpToDate -> "You're up to date"
        is State.Available -> "Version ${s.release.versionName} available — install"
        is State.Downloading -> "Downloading ${s.release.versionName}… ${(s.progress * 100).toInt()}%"
        is State.Waiting -> "Version ${s.release.versionName} is ready — it installs when the video ends"
        State.Installing -> "Installing…"
        is State.NeedsPermission -> "Allow “Install unknown apps” for ${edition.name}, then try again"
        is State.Failed -> s.message
    }

    /** Primary action for the Settings row / dashboard prompt. */
    suspend fun primaryAction(context: Context) {
        when (val s = _state.value) {
            is State.Available -> downloadAndInstall(context, s.release)
            is State.NeedsPermission ->
                if (context.packageManager.canRequestPackageInstalls()) downloadAndInstall(context, s.release)
                else openUnknownSourcesSettings(context)
            // a retry asks GitHub again first: the release that failed may have been replaced by a
            // newer one since (the app can stay alive for days on a TV), so never re-fetch it blindly
            is State.Failed -> {
                check(context, userInitiated = true)
                val fresh = _state.value
                if (s.release != null && fresh is State.Available) downloadAndInstall(context, fresh.release)
            }
            State.Checking, is State.Downloading, is State.Waiting, State.Installing -> Unit
            else -> check(context, userInitiated = true)
        }
    }
}

/** Receives PackageInstaller session status for the updater. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onInstallResult(context, intent)
}
