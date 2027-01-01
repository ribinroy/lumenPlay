package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.LyricsParser
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.random.Random

/**
 * Demo mode's songs: each a little piece made on the device out of sine waves, as the web's are
 * (tv/web/src/music/demoSound.ts), so playing, seeking and the next song work without a server.
 */
internal object DemoMusicSound {
    private const val RATE = 16_000
    private val CHORDS = listOf(listOf(0, 5, 3, 4), listOf(0, 3, 4, 3), listOf(5, 3, 0, 4), listOf(0, 2, 3, 4), listOf(5, 4, 3, 4))
    private val SCALES = listOf(listOf(0, 2, 4, 5, 7, 9, 11), listOf(0, 2, 3, 5, 7, 8, 10), listOf(0, 2, 3, 5, 7, 9, 10))

    private class Song(slug: String) {
        val rnd = Random(DemoArt.hash(slug))
        val beat = (RATE * 60.0 / (76 + rnd.nextInt(48))).roundToInt()
        val rounds = max(5, ((75 + rnd.nextInt(75)) / (beat * 16.0 / RATE)).roundToInt())
        val root = 45 + rnd.nextInt(8)
        val scale = SCALES[rnd.nextInt(3)]
        val chords = CHORDS[rnd.nextInt(CHORDS.size)]
    }

    fun length(slug: String): Long = Song(slug).let { (it.beat * 16.0 * it.rounds * 1000 / RATE).roundToLong() }

    /** A WAV file, 16 kHz mono. */
    fun wav(slug: String): ByteArray {
        val s = Song(slug)
        val n = s.beat * 16
        fun hz(degree: Int, octave: Int) = 440 * 2.0.pow((s.root + 12 * octave + 12 * degree.floorDiv(7) + s.scale[degree.mod(7)] - 69) / 12.0)
        fun note(out: FloatArray, at: Int, len: Int, f: Double, vol: Double, attack: Int, decay: Double, over: Double) {
            val w = 2 * PI * f / RATE
            for (i in 0 until len) {
                val env = min(1.0, i.toDouble() / attack) * exp(-i / decay) * min(1.0, (len - i) / 400.0)
                out[(at + i) % n] += (vol * env * (sin(w * i) + over * sin(2 * w * i) + over * 0.4 * sin(3 * w * i))).toFloat()
            }
        }
        val bed = FloatArray(n)
        val line = FloatArray(n)
        s.chords.forEachIndexed { bar, ch ->
            val at = bar * 4 * s.beat
            for (d in listOf(0, 2, 4)) note(bed, at, 4 * s.beat + 800, hz(ch + d, 1), 0.085, 3000, RATE * 3.0, 0.25)
            note(bed, at, 2 * s.beat, hz(ch, 0), 0.24, 200, RATE * 0.7, 0.3)
            note(bed, at + (2.5 * s.beat).roundToInt(), (1.5 * s.beat).roundToInt(), hz(ch, 0), 0.18, 200, RATE * 0.5, 0.3)
            for (e in 0 until 8) if (s.rnd.nextFloat() < 0.72f) note(line, at + e * s.beat / 2, s.beat * 2, hz(ch + listOf(0, 2, 4, 7, 9)[s.rnd.nextInt(5)], 2), 0.15, 60, RATE * 0.28, 0.35)
        }
        val total = n * s.rounds
        val b = ByteBuffer.allocate(44 + total * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + total * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(total * 2)
        for (i in 0 until total) {
            val round = i / n
            val lead = if (round == 0 || round == s.rounds - 1) 0f else 1f
            val x = (bed[i % n] + lead * line[i % n]) * min(1f, i / 1200f) * min(1f, (total - i) / (RATE * 3f))
            b.putShort((x.coerceIn(-1f, 1f) * 32_000).toInt().toShort())
        }
        return b.array()
    }

    /** Answers `http://media.local/demo/song/<slug>/<n>` itself: nothing goes to the network. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val path = chain.request().url.encodedPath.substringAfter("/demo/song/", "")
            val ok = path.isNotEmpty()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (ok) 200 else 404).message(if (ok) "OK" else "Not found")
                .body((if (ok) wav(path) else ByteArray(0)).toResponseBody("audio/wav".toMediaType())).build()
        }).build()
    }

    /** Words for some of the songs, written for the demo; [ms] = the song's length, over which the timed ones are set out. */
    fun words(id: String, ms: Long): Lyrics? {
        PLAIN[id]?.let { return LyricsParser.fromText(it) }
        val lines = TIMED[id]?.lines() ?: return null
        val step = (ms - 9000.0) / lines.size
        return LyricsParser.fromText(lines.withIndex().joinToString("\n") { (i, l) ->
            val s = (4000 + i * step) / 1000
            String.format(Locale.ROOT, "[%02d:%05.2f]%s", (s / 60).toInt(), s % 60, l)
        })
    }

    private val TIMED = mapOf(
        "paper-weather/2" to """
The kettle hums in a borrowed key
And the dial glows like a harbour light
There's a voice from a town I will never see
Reading the shipping news to the night

Kitchen radio, turn it low
Let the window fog and the porridge burn
Kitchen radio, don't you go
I am learning the steps, I am taking my turn

There's flour on the map that we meant to use
And a list on the fridge in your leaning hand
Two odd socks and your gardening shoes
Waiting for spring like a marching band

Kitchen radio, turn it low
There is nobody here but the spoons and me
Kitchen radio, don't you go
Play me the one in the borrowed key""",
        "paper-weather/0" to """
Somebody folded the dark away
And left the corner creased
A milk-white line on the edge of day
Is opening up the east

First light, first light
Over the roofs and the washing lines
First light, first light
I was all wrong, but the morning's fine

The bins are out and the cats are in
The baker has chalked his board
I have one glove and a safety pin
And a feeling I can't afford

First light, first light
Come and sit down on the cold back stair
First light, first light
Everything's late and I don't much care""",
        "northbound/1" to """
Nine minutes slow since the winter of snow
And nobody climbs up to wind it
We set our hearts by the station clock
And run for the train behind it

Meet me under the hands
Where the pigeons hold their meeting
Meet me under the hands
I'll be the one still eating

You had a case with a broken clasp
And a ticket folded double
I had a speech and I let it pass
It was only going to be trouble

Meet me under the hands
If the board says it's delayed
Nine minutes more, nine minutes more
Is the best deal ever made""",
        "coastlines/2" to """
One on the headland, one on the quay
One where the road runs under the sea
Somebody's waving, somebody's warm
Somebody's counting the boats in the storm

Light them up, light them up
Signal fires down the shore
Light them up, light them up
Till we don't need them any more

Salt in the matches and rain in the wood
I'd have come sooner if only I could
Smoke writes a letter the wind cannot read
I got the one word, the word that I need

Light them up, light them up
Signal fires, line by line
Light them up, light them up
I see yours, can you see mine?""",
    ).mapValues { it.value.trim() }

    private val PLAIN = mapOf(
        "wildflower-radio/1" to """
Left the lid off, came back to find
A parade of ants in a single line
All of them carrying more than they weigh
Singing the song of a Saturday

Honey on the table, honey on the door
Honey on the letter I was answering for
Sticky little fingers, sun going down
Sweetest old trouble in the whole of this town

My neighbour keeps bees in a painted drawer
Says they like jazz and they hate the law
I keep a jar on the windowsill
It has been summer in there, and it's summer still""",
        "live-at-the-boathouse/1" to """
August came in with its shirt undone
Owing us money and blaming the sun
We let it stay on the pull-out bed
It drank all the lemonade, slept like the dead

Oh, August, you never could hold a tune
Oh, August, you always leave too soon

(This one's for everybody who rowed here)

It took the good towel, it left us the sand
A phone number fading on the back of a hand
September came by with a broom and a bill
I told her that somebody lives here still""",
    ).mapValues { it.value.trim() }
}
