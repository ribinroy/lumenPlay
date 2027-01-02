package com.ribin.lumenplay.ui.kids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsManager
import com.ribin.lumenplay.core.kids.KidsPin
import com.ribin.lumenplay.core.kids.PinResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Kids PIN pad's logic, the same on TV and phone: enter the PIN (with the waits after wrong
 * tries) or choose one ([choose]: typed twice). The digits never leave this object but to [onPin].
 */
@Stable
class KidsPinState(private val kids: KidsManager, private val scope: CoroutineScope, val choose: Boolean, private val onPin: suspend (String) -> Unit) {
    private var pin by mutableStateOf("")
    private var chosen by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
        private set

    /** Goes up with every refused PIN (the dots shake). */
    var refused by mutableIntStateOf(0)
        private set
    private var waitMs by mutableLongStateOf(0L)
    private var busy by mutableStateOf(false)

    val filled: Int get() = pin.length
    val open: Boolean get() = !busy && waitMs <= 0L
    val title: String get() = if (!choose) KidsCopy.ENTER else if (chosen == null) KidsCopy.CHOOSE else KidsCopy.AGAIN
    val sub: String get() = when {
        waitMs > 0L -> KidsCopy.wait(waitMs)
        error != null -> error!!
        !choose -> if (kids.config?.broken == true) KidsCopy.BROKEN else ""
        chosen == null -> KidsCopy.CHOOSE_SUB
        else -> KidsCopy.AGAIN_SUB
    }
    val isError: Boolean get() = waitMs > 0L || error != null || (!choose && kids.config?.broken == true)

    fun back() { if (open) pin = pin.dropLast(1) }

    fun press(d: Char) {
        if (!open || pin.length >= KidsPin.LENGTH) return
        error = null
        pin += d
        if (pin.length == KidsPin.LENGTH) submit(pin)
    }

    private fun submit(p: String) {
        if (choose) {
            when (chosen) {
                null -> { chosen = p; pin = "" }
                p -> run { onPin(p) }
                else -> { chosen = null; refuse(KidsCopy.MISMATCH) }
            }
            return
        }
        run {
            when (val r = kids.check(p)) {
                PinResult.Ok -> onPin(p)
                is PinResult.Wrong -> { waitMs = r.waitMs; refuse(KidsCopy.WRONG) }
                is PinResult.Wait -> { waitMs = r.waitMs; refuse(null) }
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        busy = true
        scope.launch { try { block() } finally { busy = false; pin = "" } }
    }

    private fun refuse(message: String?) { error = message; pin = ""; refused++ }

    /** Keeps the wait running down while the pad is on screen (also one left from before a restart). */
    internal suspend fun countDown() {
        if (choose) return
        while (true) {
            waitMs = kids.waitMs()
            if (waitMs > 0L) error = null
            delay(if (waitMs > 0L) 500L else 1_000L)
        }
    }
}

@Composable
fun rememberKidsPin(kids: KidsManager, choose: Boolean, onPin: suspend (String) -> Unit): KidsPinState {
    val scope = rememberCoroutineScope()
    val state = remember(kids, choose) { KidsPinState(kids, scope, choose, onPin) }
    LaunchedEffect(state) { state.countDown() }
    return state
}
