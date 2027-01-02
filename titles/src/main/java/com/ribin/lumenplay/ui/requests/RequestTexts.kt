package com.ribin.lumenplay.ui.requests

import com.ribin.lumenplay.ui.settings.SheetOption
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestTitle

/** "Request", "Request seasons", "Request in 4K". */
fun requestLabel(t: RequestTitle, is4k: Boolean, busy: Boolean): String = when {
    busy -> "One moment…"
    is4k -> "Request in 4K"
    t.ref.isTv && t.seasons.any { !RequestRules.open(it.stateOf(false)) } -> "Request more seasons"
    t.ref.isTv -> "Request seasons"
    else -> "Request"
}

const val CANCEL = "cancel"

fun requestOptions() = listOf(SheetOption("open", "Open"), SheetOption(CANCEL, "Cancel request", "The server forgets this request."))

fun emptyText(ui: RequestsUi): Pair<String, String?> = when {
    ui.error != null -> "Couldn't load your requests" to ui.error
    ui.loading -> "Loading your requests…" to null
    else -> "No requests yet" to "Search for a title you don't have and choose Request."
}
