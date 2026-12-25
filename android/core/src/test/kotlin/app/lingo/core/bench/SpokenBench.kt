package app.lingo.core.bench

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phrasing
import app.lingo.core.speech.SentencePlanner
import app.lingo.core.speech.Stress
import app.lingo.core.talk.Names
import app.lingo.core.voice.Phonon
import app.lingo.core.voice.PhononText
import app.lingo.core.voice.Pieces
import app.lingo.core.voice.Timbre
import app.lingo.core.voice.WordList
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/**
 * Sentences as the voices of the app get them, and the new voices saying them, all by the very code of the app: what the laboratory
 * compares is then what people would hear (P0-03, P0-04).
 *
 * usage: SpokenBench texts <assets folder> <lines.tsv> <out folder>
 *          names.tsv   the words that the app adds to the lists of the voices that read lists
 *          spoken.tsv  id, how, letters, british, american. How is "plain", or "paused" with a breath between two ideas, where there is one
 *          plan.tsv    id, the words after which something is written, those after which one may breathe all the same, the word that
 *                      stands out, and those that run into the next one; all of them counted from 0
 *        SpokenBench say <folder of Phonon> <spoken.tsv> <who,who> <pace,pace> <readings> <out folder>
 *          <who>-<id>-<how>-<pace>-<reading>.wav, and clips.tsv with what is left for the player of each
 */
object SpokenBench {
    private fun rows(f: File): List<Map<String, String>> = f.readLines().filter { it.isNotEmpty() }.let { l -> l.drop(1).map { r -> l[0].split('\t').zip(r.split('\t')).toMap() } }

    private fun texts(assets: File, lines: File, out: File) {
        out.mkdirs()
        val homographs = Homographs.parse(File(assets, "homographs.txt").readText())
        val lists = listOf(true, false).map { WordList(homographs, british = it) }
        File(out, "names.tsv").printWriter().use { o ->
            o.println("word\tbritish\tamerican")
            lists[0].names.keys.forEach { n -> o.println("$n\t${Names.symbols(lists[0].names.getValue(n), true)}\t${Names.symbols(lists[1].names.getValue(n), false)}") }
        }
        val lexicon = File(assets, "lexicon.bin").inputStream().use(Lexicon::load)
        val planner = SentencePlanner(Stress(lexicon, homographs), ConnectedSpeech(lexicon))
        File(out, "plan.tsv").printWriter().use { o ->
            o.println("id\ttext\twritten\tbreaths\tfocus\tlinks")
            for (r in rows(lines)) {
                val text = r.getValue("text")
                val at = ConnectedSpeech.word.findAll(text).toList()
                val written = (0 until at.lastIndex).filter { i -> text.substring(at[i].range.last + 1, at[i + 1].range.first).any { it in ".!?;:," } }
                val plan = planner.of(text)
                o.println(listOf(r.getValue("id"), text, written.joinToString(" "), Phrasing.places(text).joinToString(" "), plan.focus ?: -1, plan.links.joinToString(" ") { it.after.toString() }).joinToString("\t"))
            }
        }
        File(out, "spoken.tsv").printWriter().use { o ->
            o.println("id\thow\tletters\tbritish\tamerican")
            for (r in rows(lines)) {
                val text = Names.plain(r.getValue("text"))
                for ((how, t) in listOf("plain" to text, "paused" to Phrasing.paused(text)).distinctBy { it.second }) o.println(listOf(r.getValue("id"), how, t, lists[0].write(t), lists[1].write(t)).joinToString("\t"))
            }
        }
    }

    private fun wav(f: File, pcm: FloatArray, rate: Int) {
        val b = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
        for (v in pcm) b.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        f.writeBytes(b.array())
    }

    private fun say(folder: File, spoken: File, people: List<String>, paces: List<Float>, readings: Int, out: File) {
        out.mkdirs()
        val env = OrtEnvironment.getEnvironment()
        fun open(name: String) = OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(2)
            env.createSession(File(folder, "onnx/$name").path, o)
        }
        fun voice(id: String) = ByteBuffer.wrap(File(folder, "voices/$id.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }
        Phonon(env, open("flow_lm.onnx"), open("mimi_decoder.onnx"), PhononText(Pieces.parse(File(folder, "tokenizer.json").readText())), ::voice).use { net ->
            File(out, "clips.tsv").printWriter().use { o ->
                o.println("who\tid\thow\tpace\treading\tfile\tstretch")
                for (who in people) {
                    val t = Timbre.CAST.getValue(who)
                    // Whoever is not asked to slow down is not given a breath either.
                    for (r in rows(spoken)) for (pace in paces) if (r["how"] == "plain" || pace < 1f) for (reading in 0 until readings) {
                        // As Phonons.speak does it, down to the chance of each reading.
                        val text = r.getValue("letters")
                        val made = ArrayList<FloatArray>()
                        net.speak(text, t.voice, t.delta(pace), chance = Random(text.hashCode() * 31L + reading)) { pcm -> made += pcm; true }
                        val pcm = FloatArray(made.sumOf { it.size })
                        made.fold(0) { at, p -> for (i in p.indices) pcm[at + i] = (p[i] * t.gain).coerceIn(-1f, 1f); at + p.size }
                        val name = "$who-${r["id"]}-${r["how"]}-$pace-$reading.wav"
                        wav(File(out, name), pcm, (Phonon.RATE * t.pitch).toInt())
                        o.println(listOf(who, r["id"], r["how"], pace, reading, name, pace / pace.coerceIn(t.paces)).joinToString("\t"))
                    }
                    println("$who done")
                }
            }
        }
    }

    @JvmStatic
    fun main(a: Array<String>) = when (a[0]) {
        "texts" -> texts(File(a[1]), File(a[2]), File(a[3]))
        else -> say(File(a[1]), File(a[2]), a[3].split(','), a[4].split(',').map { it.toFloat() }, a[5].toInt(), File(a[6]))
    }
}
