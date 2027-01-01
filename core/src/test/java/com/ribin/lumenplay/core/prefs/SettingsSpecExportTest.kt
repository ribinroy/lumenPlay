package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.time.TimeZones
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The settings contract shared with the web app: `spec/settings.json` is generated from
 * [Prefs] / [SettingsCatalog] / [HomeRowKeys] (Android is the reference) and checked in; the
 * web app's vitest (`tv/web/test/settingsParity.test.ts`) checks `tv/web/src/prefs.ts` against it.
 *
 * Fails when the checked-in file differs from what the code produces. Regenerate with
 * `UPDATE_SETTINGS_SPEC=1 ./gradlew :core:testDebugUnitTest --tests '*SettingsSpecExportTest*'`
 * (or `-Dupdate.settings.spec=true` on the test JVM), commit the file, then fix the web app.
 */
class SettingsSpecExportTest {

    @Test fun checkedInSpecMatchesTheCode() {
        val file = File(repoRoot(), "spec/settings.json")
        val expected = render()
        val update = System.getenv("UPDATE_SETTINGS_SPEC") == "1" || System.getProperty("update.settings.spec") == "true"
        if (update) {
            file.parentFile.mkdirs()
            file.writeText(expected)
            return
        }
        if (!file.exists()) fail("spec/settings.json is missing — run with UPDATE_SETTINGS_SPEC=1 and commit it")
        assertEquals(
            "spec/settings.json is out of date — run with UPDATE_SETTINGS_SPEC=1, commit it and update the web app (tv/web/src/prefs.ts)",
            expected, file.readText(),
        )
    }

    @Test fun everyPrefIsInTheCatalogOnce() {
        val inCatalog = SettingsSection.entries.flatMap { SettingsCatalog.prefs(it) }.map { it.key }
        assertEquals(inCatalog.distinct(), inCatalog)
        assertEquals(Prefs.ALL.map { it.key }.sorted(), inCatalog.sorted())
    }

    private fun repoRoot(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        return d ?: error("repo root not found")
    }

    companion object {
        private val json = Json { prettyPrint = true }

        fun render(): String = json.encodeToString(JsonElement.serializer(), spec()) + "\n"

        private fun str(s: String?): JsonElement = if (s == null) JsonNull else JsonPrimitive(s)

        private fun spec(): JsonElement {
            val settings = mutableListOf<JsonElement>()
            for (section in SettingsSection.entries) {
                var group: String? = null
                var order = 0
                for (item in SettingsCatalog.items(section)) {
                    when (item) {
                        is SettingItem.Header -> group = item.title
                        is SettingItem.Setting -> settings += setting(item, section, group, order++)
                        else -> Unit
                    }
                }
            }
            return JsonObject(
                linkedMapOf(
                    "generatedBy" to str("core/src/test/java/com/ribin/lumenplay/core/prefs/SettingsSpecExportTest.kt"),
                    "sections" to JsonArray(SettingsSection.entries.map {
                        JsonObject(linkedMapOf("id" to str(it.id), "title" to str(it.title), "subtitle" to str(it.subtitle)))
                    }),
                    "settings" to JsonArray(settings),
                    "homeRows" to homeRows(),
                ),
            )
        }

        private fun setting(item: SettingItem.Setting, section: SettingsSection, group: String?, order: Int): JsonElement {
            val p = item.pref
            val type: String
            val default: JsonElement
            var values: JsonElement? = null
            when (p) {
                is BoolPref -> { type = "bool"; default = JsonPrimitive(p.default) }
                is IntPref -> {
                    type = "int"; default = JsonPrimitive(p.default)
                    values = JsonArray(p.choices.map { JsonObject(linkedMapOf("id" to JsonPrimitive(it), "label" to str(p.format(it)))) })
                }
                is ChoicePref<*> -> {
                    type = "choice"; default = JsonPrimitive((p.default as Choice).id)
                    values = JsonArray(p.values.map { JsonObject(linkedMapOf("id" to str((it as Choice).id), "label" to str(it.label))) })
                }
                is ZonePref -> {
                    type = "zone"; default = JsonPrimitive(p.default)
                    values = JsonArray(TimeZones.CITIES.map { JsonObject(linkedMapOf("id" to str(it.id), "label" to str(it.name))) })
                }
                is LanguagesPref -> { type = "languages"; default = JsonArray(p.default.map(::JsonPrimitive)) }
            }
            val m = linkedMapOf(
                "id" to str(p.key),
                "type" to JsonPrimitive(type),
                "default" to default,
                "label" to str(item.title),
                "summary" to str(item.summary),
                "section" to str(section.id),
                "group" to str(group),
                "order" to JsonPrimitive(order),
            )
            values?.let { m["values"] = it }
            return JsonObject(m)
        }

        private fun homeRows(): JsonElement = JsonObject(
            linkedMapOf(
                "builtIn" to JsonArray(HomeRowKeys.BUILT_IN.map(::JsonPrimitive)),
                "optional" to JsonArray(HomeRowKeys.OPTIONAL.map(::JsonPrimitive)),
                "requests" to JsonArray(HomeRowKeys.REQUESTS.map(::JsonPrimitive)),
                "default" to JsonArray(HomeRowsConfig.DEFAULT.map {
                    JsonObject(linkedMapOf("key" to str(it.key), "enabled" to JsonPrimitive(it.enabled)))
                }),
                "libraryPrefix" to str("lib:"),
                "genrePrefix" to str("genre:"),
            ),
        )
    }
}
