package app.lingo.speak.speech

import app.lingo.core.people.Person
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Names
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Speech ready to be played. */
class Sound(val pcm: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = pcm.size / sampleRate.toFloat()
}

/** Ready-made voices: each pack holds one or many speakers and says any word of its list. */
enum class Pack(val file: String, val british: Boolean) {
    SOUTH("british/olivia", true), NORTH("british/tom", true), ENGLAND("british/england", true), AMERICA("american/america", false);

    val words: String get() = if (british) "british/lexicon.txt" else "american/lexicon.txt"
}

/** Where the voice of a person comes from. Nothing is trained and nobody in particular is imitated. */
sealed interface Throat {
    /** An expressive American voice that starts from a short public recording, voices/people/<id>.wav. */
    data object Recording : Throat

    /**
     * One speaker of a pack. [pitch] moves tone and resonance together, as a shorter throat does: that
     * is how the children speak. [pace] is how fast the person talks and [gain] evens out the volume.
     * All of it was chosen by measurements, see tools/lab/audition.py.
     */
    data class Speaker(val pack: Pack, val id: Int, val pitch: Float = 1f, val pace: Float = 1f, val gain: Float = 1f) : Throat
}

/** Speaks as one of the people. */
class Voices(private val dir: File, private val cache: File, private val threads: Int, private val lexicon: () -> Lexicon) : Closeable {
    private var pocket: OfflineTts? = null
    private val packs = HashMap<Pack, OfflineTts>()
    private val references = HashMap<String, Sound>()

    /** Words the packs do not have: names, and whatever turns up in a free conversation. */
    private val extra = LinkedHashMap<String, Pronunciation>().apply { Names.known.keys.forEach { put(it, Names.read(it)!!) } }

    /** Sentences already spoken in this session; lessons play the same one several times. */
    private val memory = object : LinkedHashMap<String, Sound>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Sound>) = size > 60
    }

    private fun throat(p: Person): Throat = CAST[p.id] ?: Throat.Recording

    /** Loads what a person needs, so the first words of a call do not wait. */
    fun prepare(p: Person) {
        when (val t = throat(p)) {
            is Throat.Speaker -> pack(t.pack)
            Throat.Recording -> {
                reference(p)
                pocket()
            }
        }
    }

    /** People like to hear their own name: the packs learn how to say it. */
    @Synchronized
    fun learn(name: String) {
        for (w in SpokenText.words(Names.plain(name))) if (!knows(w)) Names.read(name.split(' ').firstOrNull { Names.plain(it).equals(w, true) } ?: w)?.let { add(w, it) }
    }

    private fun knows(word: String) = word.lowercase() in extra || word in lexicon()

    private fun add(word: String, p: Pronunciation) {
        extra[word.lowercase()] = p
        // A pack reads its word list only once, when it is opened.
        packs.values.forEach { it.release() }
        packs.clear()
    }

    /** Hands over audio and its sample rate as it is produced; [onPart] returns false to stop, e.g. when the call ends. */
    @Synchronized
    fun speak(p: Person, text: String, onPart: (FloatArray, Int) -> Boolean): Sound {
        val key = "${p.id}|$text"
        memory[key]?.let {
            onPart(it.pcm, it.sampleRate)
            return it
        }
        val throat = throat(p)
        val clear = Names.plain(text)
        val said = if (throat is Throat.Speaker) sayable(clear) else clear
        val tts = if (throat is Throat.Speaker) pack(throat.pack) else pocket()
        val rate = if (throat is Throat.Speaker) (tts.sampleRate() * throat.pitch).toInt() else tts.sampleRate()
        val gain = (throat as? Throat.Speaker)?.gain ?: 1f
        var stopped = false
        var problem: Throwable? = null
        // An exception must never travel through the native code that calls this: it would end the app.
        val take: (FloatArray) -> Int = { part ->
            val go = !stopped && try {
                onPart(part.louder(gain), rate)
            } catch (e: Throwable) {
                problem = e
                false
            }
            if (!go) stopped = true
            if (go) 1 else 0
        }
        val a = when (throat) {
            // Spoken slower and played faster by the same amount: the speed stays, the throat gets smaller.
            is Throat.Speaker -> tts.generateWithCallback(said, throat.id, throat.pace / throat.pitch, take)
            Throat.Recording -> reference(p).let { tts.generateWithConfigAndCallback(said, GenerationConfig(referenceAudio = it.pcm, referenceSampleRate = it.sampleRate), take) }
        }
        problem?.let { throw it }
        return Sound(a.samples.louder(gain), rate).also { if (!stopped) memory[key] = it }
    }

    private fun FloatArray.louder(g: Float): FloatArray = if (g == 1f) this else FloatArray(size) { (this[it] * g).coerceIn(-1f, 1f) }

    /** A voice with a word list skips what is not on it, so nothing unknown may reach it. */
    private fun sayable(text: String): String {
        val said = Names.respell(text, ::knows)
        for (w in SpokenText.words(said)) if (!knows(w) && !(w.endsWith("'s") && knows(w.dropLast(2)))) Names.guess(w)?.let { add(w, it) }
        return said
    }

    /** Something short that was already voiced, ready this instant; null when there is nothing. */
    @Synchronized
    fun ready(p: Person, text: String): Sound? = memory["${p.id}|$text"]

    private fun reference(p: Person): Sound = references.getOrPut(p.id) {
        val w = WaveReader.readWave(File(dir, "people/${p.id}.wav").path)
        if (w.samples.isEmpty()) throw IOException("no voice for ${p.id}")
        Sound(w.samples, w.sampleRate)
    }

    private fun pocket(): OfflineTts = pocket ?: File(dir, "pocket").let { d ->
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    pocket = OfflineTtsPocketModelConfig(
                        lmFlow = File(d, "lm_flow.int8.onnx").path, lmMain = File(d, "lm_main.int8.onnx").path, encoder = File(d, "encoder.onnx").path, decoder = File(d, "decoder.int8.onnx").path,
                        textConditioner = File(d, "text_conditioner.onnx").path, vocabJson = File(d, "vocab.json").path, tokenScoresJson = File(d, "token_scores.json").path, voiceEmbeddingCacheCapacity = 16,
                    ),
                    numThreads = threads,
                ),
            ),
        )
    }.also { pocket = it }

    private fun pack(p: Pack): OfflineTts = packs.getOrPut(p) {
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(model = File(dir, "${p.file}.onnx").path, lexicon = words(p).path, tokens = File(dir, "${p.file}.tokens.txt").path, noiseScale = 0.6f, noiseScaleW = 0.75f),
                    numThreads = minOf(threads, 2),
                ),
            ),
        )
    }

    /** The word list of a pack with the [extra] ones at its end. */
    private fun words(p: Pack): File {
        val out = File(cache, if (p.british) "words-british.txt" else "words-american.txt")
        out.outputStream().buffered(1 shl 16).use { o ->
            File(dir, p.words).inputStream().use { it.copyTo(o) }
            for ((w, s) in extra) {
                val marks = Names.symbols(s, p.british)
                o.write("$w || $marks\n$w's || $marks z\n".toByteArray())
            }
        }
        return out
    }

    override fun close() {
        pocket?.release()
        packs.values.forEach { it.release() }
        pocket = null
        packs.clear()
        memory.clear()
    }

    companion object {
        val CAST: Map<String, Throat> = mapOf(
            "grace" to Throat.Recording, "marcus" to Throat.Recording,
            "olivia" to Throat.Speaker(Pack.SOUTH, 0), "tom" to Throat.Speaker(Pack.NORTH, 0),
            "aoife" to Throat.Speaker(Pack.ENGLAND, 58), "priya" to Throat.Speaker(Pack.ENGLAND, 85), "lindiwe" to Throat.Speaker(Pack.ENGLAND, 89), "amina" to Throat.Speaker(Pack.ENGLAND, 37), "dorothy" to Throat.Speaker(Pack.ENGLAND, 33, 0.95f, 0.9f),
            "lily" to Throat.Speaker(Pack.ENGLAND, 43, 1.27f), "rohan" to Throat.Speaker(Pack.ENGLAND, 100, 1.14f),
            "mei" to Throat.Speaker(Pack.AMERICA, 10), "sofia" to Throat.Speaker(Pack.AMERICA, 20), "leila" to Throat.Speaker(Pack.AMERICA, 30), "elena" to Throat.Speaker(Pack.AMERICA, 40),
            "zoe" to Throat.Speaker(Pack.AMERICA, 50, 1.25f), "noah" to Throat.Speaker(Pack.AMERICA, 60, 1.2f), "camila" to Throat.Speaker(Pack.AMERICA, 70, 1.3f),
        )
    }
}
