package com.ribin.lumenplay.ui.settings

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.SoundPool
import android.os.Build
import android.view.Display
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.VideoDecoder
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.BoolPref
import com.ribin.lumenplay.core.prefs.CardSize
import com.ribin.lumenplay.core.prefs.Choice
import com.ribin.lumenplay.core.prefs.ChoicePref
import com.ribin.lumenplay.core.prefs.IntPref
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.prefs.LanguagesPref
import com.ribin.lumenplay.core.prefs.Pref
import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.prefs.SoundVolume
import com.ribin.lumenplay.core.prefs.labelOf
import com.ribin.lumenplay.core.weather.WeatherLocationCopy
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a section asks the screen to show on top. */
sealed interface SheetRequest {
    data class Options(
        val title: String,
        val subtitle: String?,
        val options: List<SheetOption>,
        val selected: List<String>,
        val multi: Boolean = false,
        /** Multi-select: the live selection (re-read as you pick). */
        val live: ((AppSettings) -> List<String>)? = null,
        /** Previewing picker (Card size): narrow, no scrim, reports the focused option. */
        val onHighlight: ((String?) -> Unit)? = null,
        val onPick: (String) -> Unit,
    ) : SheetRequest

    data class Address(val title: String, val hint: String, val onSubmit: suspend (String) -> String?) : SheetRequest
    data class Info(val title: String, val subtitle: String?, val lines: List<Pair<String, String>>) : SheetRequest
    data class Fields(
        val title: String,
        val hint: String,
        val fields: List<SheetField>,
        val submitLabel: String,
        val onSubmit: suspend (List<String>) -> String?,
    ) : SheetRequest

    /** Settings → Display → Weather location (WeatherLocationSheet). */
    data object WeatherLocation : SheetRequest
}

@Composable
fun BoxScope.SheetHost(req: SheetRequest, vm: SettingsViewModel, onClose: () -> Unit) {
    when (req) {
        is SheetRequest.Options -> {
            val settings by vm.settings.collectAsState()
            val selected = req.live?.invoke(settings) ?: req.selected
            OptionSheet(
                req.title, req.subtitle, req.options, selected, req.multi, req.onPick, onClose,
                onHighlight = req.onHighlight, width = if (req.onHighlight != null) 200.dp else 330.dp,
            )
        }
        is SheetRequest.Address -> AddressSheet(req.title, req.hint, req.onSubmit, onClose)
        is SheetRequest.Info -> InfoSheet(req.title, req.subtitle, req.lines, onClose)
        is SheetRequest.Fields -> FieldsSheet(req.title, req.hint, req.fields, req.submitLabel, req.onSubmit, onClose)
        SheetRequest.WeatherLocation -> WeatherLocationSheet(vm, onClose)
    }
}

/** Language pickers: "" = follow the TV language (an empty preference list). */
private const val TV_LANGUAGE = ""

/** Build the picker for a non-boolean pref. */
fun pickerFor(item: SettingItem.Setting, settings: AppSettings, vm: SettingsViewModel, after: (Pref<*>) -> Unit = {}): SheetRequest? =
    when (val pref = item.pref) {
        is ChoicePref<*> -> SheetRequest.Options(
            item.title, item.summary,
            pref.values.map { SheetOption((it as Choice).id, it.label) },
            listOf((pref.get(settings) as Choice).id),
        ) { id -> setChoice(vm, pref, id); after(pref) }
        is IntPref -> SheetRequest.Options(
            item.title, item.summary,
            pref.choices.map { SheetOption(it.toString(), pref.format(it)) },
            listOf(pref.get(settings).toString()),
        ) { id -> vm.set(pref, id.toInt()); after(pref) }
        is LanguagesPref -> SheetRequest.Options(
            item.title, "OK adds or removes a language — the order you pick is the priority.",
            listOf(SheetOption(TV_LANGUAGE, "TV language", "Follow this TV's system language")) +
                Languages.ALL.map { SheetOption(it.code, it.name) },
            pref.get(settings).ifEmpty { listOf(TV_LANGUAGE) },
            multi = true,
            live = { s -> pref.get(s).ifEmpty { listOf(TV_LANGUAGE) } },
        ) { id ->
            val cur = pref.get(vm.settings.value)
            vm.set(pref, if (id == TV_LANGUAGE) emptyList() else if (id in cur) cur - id else cur + id)
        }
        is BoolPref -> null
    }

private fun <E> setChoice(vm: SettingsViewModel, pref: ChoicePref<E>, id: String) where E : Enum<E>, E : Choice {
    pref.values.firstOrNull { it.id == id }?.let { vm.set(pref, it) }
}

// ------------------------------------------------------------------------------ generic section

/** A preferences pane rendered straight from [SettingsCatalog] (Playback, Audio, Subtitles…). */
@Composable
fun PrefsSection(section: SettingsSection, vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val items = remember(section) { SettingsCatalog.items(section) }
    val listState = remember(section) { vm.listState(section) }
    val chime = if (section == SettingsSection.SOUND) rememberPreviewChime() else null
    val settings = vm.settings.collectAsState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 56.dp),
    ) {
        catalogItems(section, items, settings, vm, openSheet, chime)
    }
}

/**
 * Catalogue rows (shared by every pane). Each row gets primitives only, so a settings change
 * recomposes just the rows whose label / value actually changed.
 */
fun LazyListScope.catalogItems(
    section: SettingsSection,
    items: List<SettingItem>,
    settingsState: State<AppSettings>,
    vm: SettingsViewModel,
    openSheet: (SheetRequest) -> Unit,
    chime: PreviewChime? = null,
) {
    items(items, key = { it.id }, contentType = { it::class.simpleName }) { item ->
        val mod = if (item is SettingItem.Header) Modifier else Modifier.focusKey(vm, section, item.id)
        val onFocus: (Boolean) -> Unit = { if (it) vm.lastFocusedKey[section] = item.id }
        when (item) {
            is SettingItem.Header -> Slab(item.title)
            is SettingItem.Setting -> {
                val settings = settingsState.value
                val enabled = item.enabledWhen?.invoke(settings) ?: true
                val pref = item.pref
                if (pref is BoolPref) {
                    val on = pref.get(settings)
                    ToggleRow(item.title, item.summary, on, enabled, mod, onFocus) {
                        vm.set(pref, !on)
                        if (pref == Prefs.NAV_SOUND && !on) chime?.play(vm.settings.value.sound.volume)
                    }
                } else if (pref == Prefs.CARD_SIZE) {
                    // Card size: a live mini-Home preview opens under the row while it (or its
                    // picker) has focus, following the highlighted size
                    Column {
                        ValueRow(item.title, item.summary, pref.labelOf(settings), enabled, mod, { f -> onFocus(f); vm.cardSizeRowFocused.value = f }) {
                            (pickerFor(item, vm.settings.value, vm) as? SheetRequest.Options)
                                ?.copy(onHighlight = { id -> vm.cardSizeHighlight.value = id?.let { i -> CardSize.entries.firstOrNull { it.id == i } } })
                                ?.let(openSheet)
                        }
                        CardSizePreview(vm)
                    }
                } else {
                    ValueRow(item.title, item.summary, pref.labelOf(settings), enabled, mod, onFocus) {
                        pickerFor(item, vm.settings.value, vm) { p ->
                            if (p == Prefs.NAV_VOLUME) chime?.play(vm.settings.value.sound.volume)
                        }?.let(openSheet)
                    }
                }
            }
            is SettingItem.Action -> ActionRow(item, vm, mod, onFocus, openSheet)
            is SettingItem.Locked -> GlassRow(mod, onFocus = onFocus, onClick = {}) {
                RowText(item.title, item.summary)
                HSpace(12.dp)
                Badge(item.value, LumenColors.Muted, lock = true)
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, summary: String?, on: Boolean, enabled: Boolean, modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    GlassRow(modifier, enabled = enabled, onFocus = onFocus, onClick = onClick) {
        RowText(title, summary, enabled)
        HSpace(14.dp)
        Toggle(on, enabled)
    }
}

@Composable
private fun ValueRow(title: String, summary: String?, value: String, enabled: Boolean, modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    GlassRow(modifier, enabled = enabled, onFocus = onFocus, onClick = onClick) {
        RowText(title, summary, enabled)
        HSpace(14.dp)
        ValuePill(value, enabled)
    }
}

@Composable
private fun ActionRow(item: SettingItem.Action, vm: SettingsViewModel, modifier: Modifier, onFocus: (Boolean) -> Unit, openSheet: (SheetRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(note, armed) { if (note != null || armed) { delay(3000); note = null; armed = false } }
    val account by vm.subtitleAccount.collectAsState()
    val weatherPlace by vm.weatherPlace.collectAsState()
    val confirm = item.id == SettingsCatalog.ACTION_RESET_SETTINGS || item.id == SettingsCatalog.ACTION_RESET_HOME_ROWS ||
        item.id == SettingsCatalog.ACTION_OPENSUBTITLES_REMOVE
    GlassRow(modifier, onFocus = { onFocus(it); if (!it) armed = false }, onClick = {
        if (confirm && !armed) { armed = true; return@GlassRow }
        armed = false
        when (item.id) {
            SettingsCatalog.ACTION_CLEAR_IMAGE_CACHE -> { vm.clearImageCache(); note = "Cleared" }
            SettingsCatalog.ACTION_CLEAR_HOME_CACHE -> { vm.clearHomeCache(); note = "Cleared" }
            SettingsCatalog.ACTION_RESET_HOME_ROWS -> { vm.resetRows(); note = "Home rows reset" }
            SettingsCatalog.ACTION_RESET_SETTINGS -> { vm.resetSettings(); note = "All settings reset" }
            SettingsCatalog.ACTION_OPENSUBTITLES_KEY -> openSheet(SheetRequest.Fields(
                "OpenSubtitles API key",
                if (vm.hasBuiltInSubtitleKey) "LumenPlay has its own key — only enter yours to use it instead. Leave empty for the built-in one."
                else "Create a free API consumer at opensubtitles.com (Profile → API consumers) and enter its key. It's stored encrypted on this TV.",
                listOf(SheetField("API key", if (vm.hasBuiltInSubtitleKey) "Built-in key" else "32 characters", account.apiKey)),
                "Save",
            ) { v -> vm.saveSubtitleAccount(account.copy(apiKey = v[0].trim())) })
            SettingsCatalog.ACTION_OPENSUBTITLES_LOGIN -> openSheet(SheetRequest.Fields(
                "OpenSubtitles sign-in",
                if (account.configured || vm.hasBuiltInSubtitleKey) "Your opensubtitles.com account. Leave both empty to search without signing in."
                else "Add the API key first — the sign-in is checked with it.",
                listOf(SheetField("Username", "username", account.username.orEmpty()), SheetField("Password", "password", account.password.orEmpty(), secret = true)),
                "Sign in",
            ) { v ->
                if (!account.configured && !vm.hasBuiltInSubtitleKey) "Add the API key first."
                else vm.saveSubtitleAccount(account.copy(username = v[0].trim().ifEmpty { null }, password = v[1].ifEmpty { null }))
            })
            SettingsCatalog.ACTION_OPENSUBTITLES_REMOVE -> { vm.removeSubtitleAccount(); note = "Removed" }
            SettingsCatalog.ACTION_WEATHER_LOCATION -> openSheet(SheetRequest.WeatherLocation)
            SettingsCatalog.ACTION_DIAGNOSTICS -> scope.launch {
                openSheet(SheetRequest.Info("Diagnostics", "This device and your servers, as LumenPlay sees them.", diagnostics(ctx, vm)))
            }
        }
    }) {
        val danger = item.destructive
        RowText(
            item.title,
            when { armed -> "Press OK again to confirm"; else -> item.summary },
            titleStyle = if (danger) SK.Title.copy(color = SK.Danger) else SK.Title,
        )
        HSpace(14.dp)
        when {
            note != null -> Badge(note!!, LumenColors.On)
            armed -> Badge("Confirm", SK.Danger)
            item.id == SettingsCatalog.ACTION_OPENSUBTITLES_KEY -> ValuePill(
                when { account.configured -> "Your key"; vm.hasBuiltInSubtitleKey -> "Built in"; else -> "Not set" },
                dim = !account.configured && !vm.hasBuiltInSubtitleKey,
            )
            item.id == SettingsCatalog.ACTION_OPENSUBTITLES_LOGIN -> ValuePill(account.username?.takeIf { account.signsIn } ?: "Not signed in", dim = !account.signsIn)
            item.id == SettingsCatalog.ACTION_WEATHER_LOCATION -> ValuePill(WeatherLocationCopy.value(weatherPlace))
            else -> ValuePill(if (item.id == SettingsCatalog.ACTION_DIAGNOSTICS) "Open" else "Run", chevron = item.id == SettingsCatalog.ACTION_DIAGNOSTICS)
        }
    }
}

// ------------------------------------------------------------------------------ about

@Composable
fun AboutSection(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val listState = remember { vm.listState(SettingsSection.ABOUT) }
    val rows = remember { aboutRows() }
    // Diagnostics: the local crash log (see CrashReportsSheet)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var crashes by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { crashes = crashReportsSummary(ctx) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 56.dp),
    ) {
        item(key = "update") { UpdateRow(vm) }
        items(rows, key = { it.first }) { (id, title, sub) ->
            GlassRow(
                Modifier.focusKey(vm, SettingsSection.ABOUT, id),
                onFocus = { if (it) vm.lastFocusedKey[SettingsSection.ABOUT] = id },
                onClick = {
                    if (id == "licences") openSheet(SheetRequest.Info("Open-source licences", "LumenPlay is built on these projects.", LICENCES))
                    if (id == "diagnostics") scope.launch {
                        openSheet(crashReportsSheet(ctx, scope) { next -> openSheet(next); scope.launch { crashes = crashReportsSummary(ctx) } })
                    }
                },
            ) {
                RowText(title, if (id == "diagnostics") crashes ?: sub else sub)
                if (id == "licences") { HSpace(14.dp); ValuePill("View") }
                if (id == "diagnostics") { HSpace(14.dp); ValuePill("Open", chevron = true) }
            }
        }
        // the maker credit closes the page, after Diagnostics
        item(key = "credit") { CreditRow(vm) }
    }
}

/**
 * Settings → About's info rows (id, title, summary) after "Check for updates" — shared by the TV
 * pane and the phone page. "licences" opens [LICENCES]; "diagnostics" the crash log.
 */
fun aboutRows(): List<Triple<String, String, String>> = listOf(
    Triple("version", "LumenPlay ${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE} · one home for Plex, Jellyfin and Emby"),
    Triple("device", "This device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"),
    Triple("licences", "Open-source licences", "Manrope, AndroidX, Jetpack Compose, OkHttp, Coil, Media3"),
    Triple("trademarks", "Trademarks", "Plex, Jellyfin and Emby are trademarks of their owners. LumenPlay is not affiliated with any of them."),
    Triple("privacy", "Privacy", "Sign-in tokens are encrypted on this device and only ever sent to your own servers and plex.tv."),
    Triple("diagnostics", "Diagnostics", "Recent crashes and app exits"),
)

val LICENCES = listOf(
    "Manrope" to "SIL Open Font License 1.1 — Mikhail Sharanda",
    "Jetpack Compose" to "Apache License 2.0 — The Android Open Source Project",
    "AndroidX" to "Apache License 2.0 — The Android Open Source Project",
    "Media3 / ExoPlayer" to "Apache License 2.0 — The Android Open Source Project",
    "OkHttp" to "Apache License 2.0 — Square, Inc.",
    "Coil" to "Apache License 2.0 — Coil Contributors",
    "kotlinx" to "Apache License 2.0 — JetBrains s.r.o.",
)

// ------------------------------------------------------------------------------ sound preview

/** Plays the nav chime at a given volume (Settings → Sound preview), independent of the gating. */
class PreviewChime(private val pool: SoundPool, private val id: Int) {
    fun play(v: SoundVolume) { runCatching { pool.play(id, v.gain, v.gain, 1, 0, 1f) } }
}

@Composable
fun rememberPreviewChime(): PreviewChime {
    val ctx = LocalContext.current
    val pool = remember {
        SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
    }
    val chime = remember { PreviewChime(pool, pool.load(ctx, R.raw.nav_move, 1)) }
    DisposableEffect(Unit) { onDispose { pool.release() } }
    return chime
}

// ------------------------------------------------------------------------------ diagnostics

/** Device + server facts for the Diagnostics sheet (computed off the main thread). */
suspend fun diagnostics(ctx: Context, vm: SettingsViewModel): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    val out = ArrayList<Pair<String, String>>()
    out += "App" to "LumenPlay ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    out += "Device" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})"
    out += "Android" to "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"
    runCatching {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        out += "Memory" to "${mi.totalMem / (1024 * 1024)} MB total · ${mi.availMem / (1024 * 1024)} MB free · app limit ${am.memoryClass} MB${if (am.isLowRamDevice) " · low-RAM device" else ""}"
    }
    runCatching {
        val caps = DeviceCapsProbe.get(ctx)
        val best = caps.video.values.filter { it.codec in setOf("h264", "hevc", "av1", "vp9") }
            .sortedWith(compareByDescending<VideoDecoder> { it.maxWidth.toLong() * it.maxHeight }.thenBy { it.codec })
        if (best.isNotEmpty()) out += "Video decoding" to best.joinToString(" · ") { d ->
            "${com.ribin.lumenplay.core.playback.PlaybackDecider.label(d.codec)} ${if (d.maxHeight >= 2160) "4K" else "${d.maxHeight}p"}${if (d.tenBit) " 10-bit" else ""}"
        }
    }
    runCatching {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val mode = d.mode
        // Android reports the menu layer's mode; TV sticks often draw menus at 1080p and send
        // video on its own plane at the HDMI output resolution (e.g. 4K) — say so
        out += "Menus drawn at" to "${mode.physicalWidth}×${mode.physicalHeight} @ ${"%.2f".format(mode.refreshRate)} Hz (video uses the HDMI output resolution)"
        val rates = d.supportedModes.map { "%.0f".format(it.refreshRate) }.distinct().joinToString(" / ")
        out += "Refresh rates" to rates.ifEmpty { "—" }
        @Suppress("DEPRECATION")
        val hdr = d.hdrCapabilities?.supportedHdrTypes?.map {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                else -> "type $it"
            }
        }.orEmpty()
        out += "HDR" to hdr.joinToString(", ").ifEmpty { "Not reported (SDR)" }
    }
    runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val hdmi = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == 29 /* HDMI eARC */ }
        val enc = hdmi.flatMap { it.encodings.toList() }.distinct().mapNotNull {
            when (it) {
                AudioFormat.ENCODING_AC3 -> "AC3"
                AudioFormat.ENCODING_E_AC3 -> "E-AC3"
                AudioFormat.ENCODING_E_AC3_JOC -> "E-AC3 JOC (Atmos)"
                AudioFormat.ENCODING_DTS -> "DTS"
                AudioFormat.ENCODING_DTS_HD -> "DTS-HD"
                AudioFormat.ENCODING_DOLBY_TRUEHD -> "TrueHD"
                else -> null
            }
        }
        out += "Audio output" to (if (hdmi.isEmpty()) "No HDMI audio device" else "HDMI") + if (enc.isNotEmpty()) " · passthrough ${enc.joinToString(", ")}" else " · PCM only"
        val ch = hdmi.flatMap { it.channelCounts.toList() }.maxOrNull()
        if (ch != null && ch > 0) out += "Channels" to "up to $ch"
    }
    runCatching {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        fun has(mime: String) = codecs.any { c -> c.supportedTypes.any { it.equals(mime, true) } }
        val v = listOf("H.264" to "video/avc", "HEVC" to "video/hevc", "VP9" to "video/x-vnd.on2.vp9", "AV1" to "video/av01", "Dolby Vision" to "video/dolby-vision")
            .filter { has(it.second) }.joinToString(", ") { it.first }
        out += "Video decoders" to v.ifEmpty { "—" }
    }
    val s = vm.graph.serverStore.readSignedIn()
    val h = vm.health.value
    fun shown(k: ServerKind) = if (s.isVisible(k)) "" else " · hidden"
    s.plex?.let { out += "Plex" to "${it.serverName} · ${it.baseUrl} · ${healthText(h[ServerKind.PLEX])}${shown(ServerKind.PLEX)}" }
    s.jellyfin?.let { out += "Jellyfin" to "${it.serverName} · ${it.baseUrl} · ${healthText(h[ServerKind.JELLYFIN])}${shown(ServerKind.JELLYFIN)}" }
    s.emby?.let { out += "Emby" to "${it.serverName} · ${it.baseUrl} · ${healthText(h[ServerKind.EMBY])}${shown(ServerKind.EMBY)}" }
    if (s.isEmpty) out += "Servers" to "None connected"
    out += "Lightweight mode" to if (vm.settings.value.display.lightweightMode) "On" else "Off"
    out
}

private fun healthText(h: ServerHealth?) = when {
    h == null || h.checking -> "checking…"
    h.reachable -> "reachable" + (h.libraries?.let { " · $it libraries" } ?: "")
    else -> "not reachable"
}
