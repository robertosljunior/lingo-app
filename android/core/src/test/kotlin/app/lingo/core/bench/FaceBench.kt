package app.lingo.core.bench

import app.lingo.core.talk.Actor
import app.lingo.core.talk.LipSync
import app.lingo.core.talk.LipTrack
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Mouth
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.random.Random

/**
 * A scene of a face, always the same, acted by the very code of the app (V05-26): what the person does, what is heard of
 * them, and how fast the pictures come. Out comes one line for each picture, for tools/lab/avatars/film.py to draw.
 *
 * usage: FaceBench <scene.tsv> <person id> <fps> <uneven 0..1> <out.tsv> [<assets of the app>]
 *   scene.tsv: seconds TAB event TAB what. Events: mood SPEAKING, say file.wav (TAB its text, for which the assets are needed), laugh, nod,
 *   cut (the sound stops at once), end
 */
object FaceBench {
    /** Read by the lips of the app, as if its clock were never wrong. */
    private class Sound(val from: Double, val rate: Int, val lips: LipTrack) {
        var cut = Double.MAX_VALUE
        fun at(t: Double): Mouth = if (t < from || t >= cut) Mouth.CLOSED else lips.at((t - from) * rate, (t * 1e9).toLong())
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
        val scene = File(a[0])
        val fps = a[2].toDouble()
        val uneven = a[3].toDouble()
        val events = scene.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.map { Triple(it[0].toDouble(), it[1], it.drop(2)) }.sortedBy { it.first }
        val read = a.getOrNull(5)?.let { LipsBench.reader(File(it)) }
        val actor = Actor(a[1].hashCode())
        val sounds = ArrayList<Sound>()
        val r = Random(7)
        val end = events.first { it.second == "end" }.first
        var next = 0
        var t = 0.0
        File(a[4]).also { it.absoluteFile.parentFile.mkdirs() }.printWriter().use { out ->
            out.println("t\tyaw\tpitch\troll\tsmile\tbrow\tblink\tgazeX\tgazeY\topen\tshape\tpress\tbreath\tmood")
            var mood = "IDLE"
            while (t < end) {
                while (next < events.size && events[next].first <= t) {
                    val (at, what, all) = events[next++]
                    val more = all.firstOrNull().orEmpty()
                    when (what) {
                        "mood" -> { actor.turn(Mood.valueOf(more)); mood = more }
                        "nod" -> actor.nod()
                        "say" -> wav(File(scene.absoluteFile.parentFile, more)).let { (pcm, rate) -> LipSync(rate).let { l ->
                            val says = all.getOrNull(1)?.let { read?.invoke(it) }
                            sounds += Sound(at, rate, LipTrack(l.hopSamples).also { track -> track.add(l.feed(pcm, says)); l.finish().let { track.add(it, l.again) } })
                        } }
                        "cut" -> sounds.forEach { if (it.cut == Double.MAX_VALUE) it.cut = at }
                    }
                }
                // As the app does it: among several sounds of one person the widest mouth wins.
                val mouth = sounds.map { it.at(t) }.maxByOrNull { it.open } ?: Mouth.CLOSED
                // Now and then a picture comes late, as on a busy phone.
                val step = 1 / fps * if (uneven > 0 && r.nextDouble() < uneven) 1 + r.nextInt(1, 4) else 1
                val p = actor.step(step.coerceAtMost(0.1).toFloat(), mouth)
                out.println(listOf(t, p.yaw, p.pitch, p.roll, p.smile, p.brow, p.blink, p.gazeX, p.gazeY, p.mouth.open, p.mouth.shape, p.mouth.press, p.breath).joinToString("\t") { "%.4f".format(Locale.ROOT, it.toDouble()) } + "\t$mood")
                t += step
            }
        }
    }
}
