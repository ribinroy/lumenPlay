package com.ribin.lumenplay.ui.settings

import android.content.Context
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.components.Txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings → About → Open-source licences: every third-party component the APK ships (the
 * release runtime classpath of :app, :player and :core), its licence and copyright holder, then
 * the full licence texts from `assets/licenses/` (Manrope's OFL.txt ships there too: res/font
 * can only hold fonts). The `META-INF/AL2.0` files the libraries carry are dropped when the APK
 * is packaged (app/build.gradle.kts, duplicate-file conflict); this page is where the notice lives.
 *
 * [Component.groups] are the Maven groups each entry covers: LicencesTest fails when a library
 * in gradle/libs.versions.toml is in none of them, so a new dependency can't ship unlisted.
 */
object Licences {
    enum class Text(val title: String, val asset: String) {
        APACHE_2("Apache License 2.0", "licenses/Apache-2.0.txt"),
        OFL("SIL Open Font License 1.1", "licenses/OFL-Manrope.txt"),
        GOOGLE_SDK("Google APIs Terms of Service (Google Play services)", "licenses/Google-Play-services.txt"),
    }

    data class Component(val name: String, val what: String, val licence: Text, val holder: String, val groups: List<String>)

    private const val AOSP = "The Android Open Source Project"

    val COMPONENTS = listOf(
        Component("Manrope", "The typeface", Text.OFL, "The Manrope Project Authors", emptyList()),
        Component("Jetpack Compose", "UI toolkit: runtime, UI, foundation, animation", Text.APACHE_2, AOSP, listOf("androidx.compose")),
        Component(
            "AndroidX", "Core, Activity, Lifecycle, Navigation, DataStore, Palette, Media, MediaRouter, Startup, Profile Installer, Tracing",
            Text.APACHE_2, AOSP, listOf("androidx"),
        ),
        Component("Media3 / ExoPlayer", "The player: ExoPlayer, HLS, OkHttp data source, session, UI", Text.APACHE_2, AOSP, listOf("androidx.media3")),
        Component("OkHttp", "HTTP client", Text.APACHE_2, "Square, Inc.", listOf("com.squareup.okhttp3")),
        Component("Okio", "I/O for OkHttp", Text.APACHE_2, "Square, Inc.", listOf("com.squareup.okio")),
        Component("Coil", "Image loading", Text.APACHE_2, "Coil Contributors", listOf("io.coil-kt")),
        Component("Accompanist Drawable Painter", "Used by Coil", Text.APACHE_2, "Google LLC", listOf("com.google.accompanist")),
        Component("Kotlin standard library", "Language runtime", Text.APACHE_2, "JetBrains s.r.o. and Kotlin Programming Language contributors", listOf("org.jetbrains.kotlin")),
        Component("kotlinx.coroutines", "Concurrency", Text.APACHE_2, "JetBrains s.r.o. and contributors", listOf("org.jetbrains.kotlinx")),
        Component("kotlinx.serialization", "JSON", Text.APACHE_2, "JetBrains s.r.o. and contributors", listOf("org.jetbrains.kotlinx")),
        Component("JetBrains Java Annotations", "Nullability annotations", Text.APACHE_2, "JetBrains s.r.o.", listOf("org.jetbrains")),
        Component("ZXing", "QR codes (Settings → About)", Text.APACHE_2, "ZXing authors", listOf("com.google.zxing")),
        Component("Guava", "Used by Media3", Text.APACHE_2, "The Guava Authors", listOf("com.google.guava")),
        Component("JSpecify", "Nullness annotations (Guava)", Text.APACHE_2, "The JSpecify Authors", listOf("org.jspecify")),
        Component(
            "Google Play services: Cast", "Cast to a TV (phones and tablets): the Cast sender SDK with Play services base, basement and tasks",
            Text.GOOGLE_SDK, "Google LLC", listOf("com.google.android.gms"),
        ),
        Component("Firebase Data Transport", "Used by the Cast SDK", Text.APACHE_2, "Google LLC", listOf("com.google.android.datatransport", "com.google.firebase")),
    )

    /** [COMPONENTS] in an app built without the libraries of [leftOut] (groups; [com.ribin.lumenplay.Edition.leftOut]). */
    fun shipped(leftOut: Set<String>): List<Component> = COMPONENTS.filterNot { c -> c.groups.any { it in leftOut } }

    /** The licence texts in display order: the ones [of] use. */
    fun texts(of: List<Component>): List<Text> = Text.entries.filter { t -> of.any { it.licence == t } }
    val TEXTS: List<Text> = texts(COMPONENTS)

    /** One line per component for the list: "<licence> · <holder> — <what>". */
    fun summary(c: Component): String = "${c.licence.title} · ${c.holder} — ${c.what}"

    /**
     * A licence file as paragraphs, hard line breaks folded (the files are wrapped at ~70
     * columns, which the sheet re-wraps to its own width). Blank lines separate paragraphs.
     */
    fun paragraphs(text: String): List<String> =
        text.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
            .map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }
            .filter { it.isNotEmpty() }

    suspend fun load(context: Context, of: List<Component> = COMPONENTS): List<Pair<Text, List<String>>> = withContext(Dispatchers.IO) {
        texts(of).map { t ->
            t to runCatching { paragraphs(context.assets.open(t.asset).bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
        }
    }
}

/** Short list for the About row's summary. */
const val LICENCES_SUMMARY = "Manrope, Jetpack Compose, Media3, OkHttp, Coil, Kotlin and more"

/**
 * The TV sheet: the components as rows, then each licence's full text. The text paragraphs are
 * focusable (D-pad Down reads on, the list scrolls with focus) but quiet: no glass until focused.
 */
@Composable
fun BoxScope.LicencesSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState(emptyList<Pair<Licences.Text, List<String>>>()) { value = Licences.load(context) }
    SideSheet("Open-source licences", "LumenPlay is built on these projects. Their licences follow the list.", onClose, width = 560.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(4.dp)) {
            itemsIndexed(Licences.COMPONENTS, key = { i, _ -> "c$i" }) { i, c ->
                GlassRow(modifier = if (i == 0) Modifier.focusRequester(first) else Modifier, minHeight = 36.dp, onClick = {}) {
                    RowText(c.name, Licences.summary(c))
                }
            }
            for ((t, paras) in texts) {
                item(key = "h-${t.name}") { Txt(t.title.uppercase(), SK.Slab, Modifier.padding(start = 6.dp, top = 18.dp, bottom = 4.dp)) }
                items(paras.size, key = { "${t.name}-$it" }) { LicenceParagraph(paras[it]) }
            }
        }
    }
}

@Composable
private fun LicenceParagraph(text: String) {
    var focused by remember { mutableStateOf(false) }
    val fx = rememberFocusFx(focused, focusScale = 1f)
    Txt(
        text, SK.Body, maxLines = Int.MAX_VALUE,
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .fillMaxWidth()
            .glassSurface(fx, radius = 10.dp, fill = Color.Transparent, border = Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
