package app.lingo.core.bench

import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Lexicon
import app.lingo.core.talk.Actor
import app.lingo.core.talk.Follower
import app.lingo.core.talk.LipSync
import app.lingo.core.talk.LipTrack
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.Names
import app.lingo.core.talk.SoundShapes
import app.lingo.core.talk.Spoken
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * What the lips of a face do while a sound is heard, picture by picture, by the very code of the app (P0-07): the sound is read in
 * pieces of 80 ms as the voices give it, the lips are asked thirty times a second where they are, and the face takes its time to follow.
 * tools/lab/voice_lips.py then compares them with the sounds that were said.
 *
 * usage: LipsBench <folder with *.wav> <out.tsv> [<assets of the app> <plan.tsv>]
 *   the last two for lips that know the text: the files are called <person>-<id of the text>-<how>-<pace>-<reading>.wav
 *   out come file, milliseconds, open, shape and press as the face shows them, open and press as the sound says
 */
object LipsBench {
    /** The sounds of a text, as the app finds them with its own [assets]. */
    fun reader(assets: File): (String) -> Spoken {
        val lexicon = File(assets, "lexicon.bin").inputStream().use(Lexicon::load)
        val shapes = SoundShapes.parse(File(assets, "lips.tsv").readText())
        val melted = ConnectedSpeech(lexicon).melted
        return { text -> Spoken(shapes, Follower.sounds(text, lexicon) { w -> melted[w] ?: Names.read(w) }) }
    }

    private fun wav(f: File): Pair<FloatArray, Int> {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val rate = b.getInt(24)
        var o = 12
        while (String(b.array(), o, 4) != "data") o += 8 + b.getInt(o + 4)
        val n = minOf(b.getInt(o + 4), b.capacity() - o - 8) / 2
        return FloatArray(n) { b.getShort(o + 8 + it * 2) / 32768f } to rate
    }

    @JvmStatic
    fun main(a: Array<String>) {
        val read = if (a.size > 3) reader(File(a[2])) else null
        val texts = if (a.size > 3) File(a[3]).readLines().drop(1).map { it.split('\t') }.associate { it[0] to it[1] } else emptyMap()
        File(a[1]).printWriter().use { out ->
            out.println("file\tms\topen\tshape\tpress\tsaid open\tsaid press")
            for (f in File(a[0]).listFiles()!!.filter { it.name.endsWith(".wav") }.sortedBy { it.name }) {
                val (pcm, rate) = wav(f)
                val sync = LipSync(rate)
                val lips = LipTrack(sync.hopSamples)
                val piece = rate * 80 / 1000
                val says = texts[f.name.split('-').let { it[1] + "-" + it[2] }]?.let { read!!(it) }
                for (o in pcm.indices step piece) sync.feed(pcm.copyOfRange(o, minOf(o + piece, pcm.size)), says.takeIf { o == 0 }).let { lips.add(it, sync.again) }
                sync.finish().let { lips.add(it, sync.again) }
                val face = Actor(f.name.substringBefore('-').hashCode()).apply { turn(Mood.SPEAKING) }
                // Two pictures before the sound and ten after it.
                for (k in -2..(pcm.size * 30L / rate + 10).toInt()) {
                    val t = k / 30.0
                    val m = if (t < 0) Mouth.CLOSED else lips.at(t * rate, (t * 1e9).toLong())
                    val p = face.step(1 / 30f, m).mouth
                    out.println(f.name + "\t" + listOf(t * 1000, p.open, p.shape, p.press, m.open, m.press).joinToString("\t") { "%.3f".format(Locale.ROOT, it.toDouble()) })
                }
            }
        }
    }
}
