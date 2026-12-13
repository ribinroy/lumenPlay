package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.model.Page

/**
 * Every item of a paged server listing: [fetch] (start, size) page after page of [pageSize]
 * until the server's total is reached, a page comes back empty, or [max] items are in. Pages
 * keep each response well under [Http.MAX_JSON_BYTES] (a 700-episode season listed at once is
 * over it). A server that ignores the paging parameters answers everything at once and its
 * total ends the loop after one call.
 */
suspend fun <T> allPages(pageSize: Int, max: Int, fetch: suspend (start: Int, size: Int) -> Page<T>): List<T> {
    val out = ArrayList<T>()
    var start = 0
    while (out.size < max) {
        val page = fetch(start, minOf(pageSize, max - out.size))
        out += page.items
        val covered = page.scanned
        if (covered <= 0 || start + covered >= page.total) break
        start += covered
    }
    return if (out.size > max) out.subList(0, max).toList() else out
}
