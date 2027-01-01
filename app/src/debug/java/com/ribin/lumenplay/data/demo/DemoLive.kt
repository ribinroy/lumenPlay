package com.ribin.lumenplay.data.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind

/**
 * Demo mode's Live TV: made-up channels and an endless made-up guide on the fake Jellyfin server
 * (the same on the web: tv/web/src/live/demo.ts). Nothing streams; the player shows its controls.
 */
internal object DemoLive {
    private class Ch(val number: String, val name: String, val favorite: Boolean, val color: Long, val shows: List<Pair<String, String>>, /** Programme lengths in minutes, in turn. */ val minutes: List<Int>)

    private val NEWS = listOf(
        "Morning Brief" to "The night's stories, the weather and the roads, in half an hour.",
        "World in View" to "Reports from five continents, and the pictures behind them.",
        "Midday Report" to "Headlines at noon with guests in the studio.",
        "The Long Question" to "One topic, one guest, no interruptions.",
        "Evening Edition" to "The day in full, with regional news at the half hour.",
    )
    private val FILMS = listOf(
        "The Glass Orchard" to "When a storm shatters the greenhouse her grandmother built, a botanist finds letters buried under the roots.",
        "Northbound" to "Two estranged brothers drive a failing truck across the tundra, racing the last ferry before the ice closes in.",
        "Paper Lanterns" to "Every summer a lantern maker and a night-ferry pilot meet on the same pier for one evening.",
        "Cobalt Summer" to "Four friends spend the last summer before college restoring a lakeside cinema.",
    )
    private val NATURE = listOf(
        "Tidewater" to "Life between high and low water on a coast that moves every year.",
        "The High Meadow" to "A year with the shepherds and bees of an alpine valley.",
        "Night Garden" to "What opens, hunts and sings after dark.",
        "Rivers of Ice" to "How glaciers carve, carry and vanish.",
    )
    private val SPORT = listOf(
        "Matchday Live" to "Harbour City against Northfield, from the lakeside ground.",
        "Track & Field Hour" to "Heats and finals from the indoor season.",
        "The Peloton" to "Stage 11: 180 kilometres and three climbs.",
        "Post Match" to "Goals, chances and the table.",
    )
    private val KIDS = listOf(
        "Pip and the Clouds" to "Pip builds a kite that is far too big.",
        "Robot Bakery" to "The dough has escaped again.",
        "Tiny Explorers" to "Today: what lives under a stone?",
        "Bedtime Atlas" to "A quiet story from the other side of the map.",
    )
    private val MUSIC = listOf(
        "Late Set" to "Live from a very small room.",
        "Vinyl Hour" to "One record, both sides.",
        "The Session" to "Three bands, one stage, no second takes.",
    )

    private val CHANNELS = listOf(
        Ch("1", "Harbour One", true, 0xFF3FA7D6, NEWS, listOf(30, 60, 45, 45, 30)),
        Ch("2", "Lumen Cinema", true, 0xFFD9527A, FILMS, listOf(125, 110, 100, 115)),
        Ch("3", "Meridian News", false, 0xFFE07A3F, NEWS.reversed(), listOf(30, 30, 60)),
        Ch("4", "Terra", true, 0xFF8FB996, NATURE, listOf(50, 55, 45)),
        Ch("5", "Arena Sport", false, 0xFFD98E32, SPORT, listOf(120, 60, 90, 30)),
        Ch("6", "Kite Kids", false, 0xFFF7B267, KIDS, listOf(15, 25, 20, 30)),
        Ch("7", "Northlight", false, 0xFF9CC3E6, NATURE.reversed(), listOf(60, 60, 30)),
        Ch("8", "Studio Eight", false, 0xFF2EC4B6, MUSIC, listOf(60, 90, 45)),
        Ch("9", "Cinema Classic", false, 0xFFB8673C, FILMS.reversed(), listOf(95, 130, 105)),
        Ch("10", "Arena Sport 2", false, 0xFFC0392B, SPORT.reversed(), listOf(90, 45, 150)),
        Ch("11", "City Channel", false, 0xFF6C8AE4, NEWS, listOf(45, 15, 60)),
        Ch("12", "Night Radio TV", false, 0xFF7A5CD0, MUSIC.reversed(), listOf(120, 60)),
    )

    fun on(server: Server): Boolean = server.kind == ServerKind.JELLYFIN

    fun channels(server: Server): List<LiveChannel> = CHANNELS.map { c ->
        LiveChannel(server, "live-${c.number}", c.name, c.number, Artwork("/demo/channel/${c.number}", "1"), c.favorite)
    }

    /** The channels with what is on, for Home's "On now". */
    fun onNow(server: Server, nowMs: Long): List<LiveChannel> =
        LiveGuide.sortChannels(channels(server)).map { it.copy(now = LiveGuide.nowNext(programs(it.id, nowMs, nowMs + 1), nowMs).now) }

    /** The channel's programmes run in the same cycle every day (UTC), so every device shows the same. */
    fun programs(channelId: String, fromMs: Long, toMs: Long): List<LiveProgram> {
        val c = CHANNELS.firstOrNull { "live-${it.number}" == channelId } ?: return emptyList()
        val out = ArrayList<LiveProgram>()
        for (day in Math.floorDiv(fromMs, DAY)..Math.floorDiv(toMs - 1, DAY)) {
            var at = day * DAY
            var i = 0
            while (at < (day + 1) * DAY) {
                val end = minOf(at + c.minutes[i % c.minutes.size] * 60_000L, (day + 1) * DAY)
                val (title, text) = c.shows[i % c.shows.size]
                if (end > fromMs && at < toMs) out += LiveProgram("$channelId-$at", channelId, title, at, end, overview = text)
                at = end
                i++
            }
        }
        return out
    }

    /** A made-up channel's logo: its initials over a coloured rule. */
    fun logo(number: String, reqW: Int, reqH: Int): Bitmap {
        val c = CHANNELS.firstOrNull { it.number == number }
        val h = reqH.coerceIn(48, 256)
        val w = (h * 1.6f).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val g = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; textSize = h * 0.56f; typeface = Typeface.DEFAULT_BOLD
        }
        g.drawText(c?.name.orEmpty().split(' ').take(2).joinToString("") { it.take(1) }, w / 2f, h * 0.62f, p)
        p.color = (c?.color ?: 0xFF8FB9FF).toInt()
        g.drawRoundRect(w * 0.22f, h * 0.76f, w * 0.78f, h * 0.86f, h * 0.05f, h * 0.05f, p)
        return bmp
    }

    private const val DAY = 24 * 60 * 60_000L
}
