package com.ribin.lumenplay.ui.kids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.SelectResult
import com.ribin.lumenplay.ui.settings.SheetOption
import com.ribin.lumenplay.ui.settings.SheetRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Settings → Kids on both layouts: what each row does. Once Kids is set up, every change asks for the PIN first. */
@Stable
class KidsSettings(
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    /** null = Kids isn't set up. */
    val config: KidsConfig?,
    private val draft: KidsFilter,
    private val setDraft: (KidsFilter) -> Unit,
    private val openSheet: (SheetRequest) -> Unit,
    private val notice: (String?) -> Unit,
) {
    private val kids get() = graph.kids
    val on: Boolean get() = config != null
    val active: Boolean get() = kids.active
    val filter: KidsFilter get() = config?.filter ?: draft

    fun toggle() {
        notice(null)
        if (config != null) return guarded { graph.profiles.turnOffKids() }
        val base = graph.profiles.kidsBase ?: return notice(KidsCopy.PIN_PROFILE)
        openSheet(SheetRequest.KidsPin(choose = true) { pin -> kids.setUp(draft, pin, base); graph.profiles.kidsChanged() })
    }

    fun pickAge() = guarded {
        openSheet(
            SheetRequest.Options(
                KidsCopy.AGE, KidsCopy.AGE_SUMMARY,
                KidsFilter.AGES.map { SheetOption(it.toString(), KidsFilter.ageLabel(it)) }, listOf(filter.maxAge.toString()),
            ) { id -> set(filter.copy(maxAge = id.toInt())) },
        )
    }

    fun toggleUnrated() = guarded { set(filter.copy(showUnrated = !filter.showUnrated)) }

    fun changePin() = guarded { openSheet(SheetRequest.KidsPin(choose = true) { pin -> kids.changePin(pin) }) }

    fun switchTo() { scope.launch { (graph.profiles.switchToKids() as? SelectResult.Failed)?.let { notice(it.message) } } }

    private fun set(f: KidsFilter) { if (config == null) setDraft(f) else scope.launch { kids.setFilter(f) } }

    private fun guarded(action: suspend () -> Unit) {
        if (config == null || kids.settingsOpen.value) { scope.launch { action() }; return }
        openSheet(SheetRequest.KidsPin(choose = false) { kids.openSettings(); action() })
    }
}

@Composable
fun rememberKidsSettings(graph: AppGraph, openSheet: (SheetRequest) -> Unit, notice: (String?) -> Unit): KidsSettings {
    val state by graph.kids.state.collectAsState()
    var draft by remember { mutableStateOf(KidsFilter(KidsFilter.DEFAULT_AGE)) }
    val scope = rememberCoroutineScope()
    return KidsSettings(graph, scope, state?.config, draft, { draft = it }, openSheet, notice)
}
