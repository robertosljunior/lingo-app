package app.lingo.speak.speech

import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Names
import app.lingo.core.voice.Ability
import app.lingo.core.voice.Breath
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.WordList
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Speech ready to be played. */
class Sound(val pcm: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = pcm.size / sampleRate.toFloat()
}

/**
 * Ready-made voices: each pack holds one or many speakers and says any word of its list.
 *
 * @param calm how much slower than by themselves they speak to somebody. Left alone they say 200 to 270 words a minute; people
 * who talk to each other say 150 to 180. Measured by tools/lab/voice_audit.py
 */
enum class Pack(val file: String, val british: Boolean, val calm: Float) {
    ENGLAND("british/england", true, 0.65f), NORTH("british/tom", true, 0.64f), ELDER("british/elder", true, 0.81f), IRELAND("british/ireland", true, 0.68f), SCOTLAND("british/scotland", true, 0.68f),
    AMERICA("american/america", false, 0.64f), WORLD("american/world", false, 0.78f);

    val words: String get() = if (british) "british/lexicon.txt" else "american/lexicon.txt"
}

/** Where the voice of a person comes from. Nothing is trained and nobody in particular is imitated. */
sealed interface Throat {
    val gain: Float

    /** An expressive American voice that started from a short public recording; [number] is its place in tools/lab/slim_pocket.py. */
    data class Recording(val number: Int, override val gain: Float) : Throat

    /**
     * One speaker of a pack. [pitch] moves tone and resonance together, as a shorter throat does: that
     * is how the children speak. [pace] is how fast the person talks, [shake] is the tremble of an old
     * voice and [gain] evens out the volume. All of it was chosen by measurements, see
     * tools/lab/audition.py and tools/lab/cast_people.py.
     */
    data class Speaker(val pack: Pack, val id: Int, val pitch: Float = 1f, val pace: Float = 1f, override val gain: Float = 1f, val shake: Float = 0f) : Throat
}

/** An old voice sways a little, about five times a second and never quite regularly, in pitch and in loudness. */
class Tremble(private val rate: Int, private val depth: Float) {
    private val reach = depth * rate / (2 * PI.toFloat() * 5f)
    private var past = FloatArray(KEEP)
    private var angle = 0.0
    private var slow = 0.0

    fun apply(x: FloatArray): FloatArray {
        val all = past + x
        val out = FloatArray(x.size) { i ->
            slow += 2 * PI * 0.7 / rate
            angle += 2 * PI * (5.0 + 0.6 * sin(slow)) / rate
            val s = sin(angle).toFloat()
            // Reading a moving point of the recent past bends the pitch up and down.
            val at = KEEP + i - 1 - reach * (1 + s)
            val k = at.toInt()
            val f = at - k
            (all[k] * (1 - f) + all[k + 1] * f) * (1 + 6 * depth * sin(angle + 1).toFloat())
        }
        past = all.copyOfRange(all.size - KEEP, all.size)
        return out
    }

    private companion object {
        const val KEEP = 128
    }
}

/** Speaks as one of the people: the voices that every phone has. */
class Voices(private val net: Networks, private val dir: File, private val cache: File, private val threads: Int, private val homographs: () -> Homographs, private val lexicon: () -> Lexicon) : Closeable {
    private var pocket: OfflineTts? = null
    /** The three used last: a call never needs more, and each one takes its share of memory. */
    private val packs = LinkedHashMap<Pack, OfflineTts>(8, 0.75f, true)

    /** Words that sound as their sentence needs it, for British and for American lists. */
    private val lists: Map<Boolean, WordList> by lazy { listOf(true, false).associateWith { WordList(homographs(), it) } }

    /** Words the packs do not have: names, and whatever turns up in a free conversation. */
    private val extra: LinkedHashMap<String, Pronunciation> by lazy {
        LinkedHashMap<String, Pronunciation>().apply {
            Names.known.keys.forEach { put(it, Names.read(it)!!) }
            // "Didja" and its friends: a pack reads its list only once, so they are all there from the beginning.
            ConnectedSpeech(lexicon()).melted.forEach { (w, p) -> if (w !in lexicon()) put(w, p) }
            // Everybody's name, and what belongs to them.
            for (n in People.all.map { it.name.lowercase() }) {
                val p = get(n) ?: lexicon().find(n)?.pronunciations?.first() ?: Names.read(n) ?: continue
                if (n !in lexicon()) put(n, p)
                if ("$n's" !in lexicon()) put("$n's", Names.possessive(p))
            }
        }
    }

    private fun throat(p: Person): Throat = throatOf(p.id)

    /** Loads what these people need, so the first words of a call do not wait, and lets go of the rest. */
    @Synchronized
    fun prepare(people: List<Person>) {
        val throats = people.map(::throat)
        val needed = throats.filterIsInstance<Throat.Speaker>().map { it.pack }.toSet()
        packs.keys.filter { it !in needed }.forEach { packs.remove(it)?.release() }
        if (throats.none { it is Throat.Recording }) {
            pocket?.release()
            pocket = null
        }
        for (t in throats) when (t) {
            is Throat.Speaker -> pack(t.pack)
            is Throat.Recording -> pocket()
        }
    }

    /** People like to hear their own name, and as it is said at home: the packs learn how to say it. */
    @Synchronized
    fun learn(name: String) {
        if (name == learned) return
        learned = name
        own = Names.ownWords(name)
        for ((w, p) in own) for ((n, q) in listOf(WordList.ownName(w) to p, WordList.ownName("$w's") to Names.possessive(p))) if (n !in extra) add(n, q)
        lists.values.forEach { it.own = own.keys }
        for (w in SpokenText.words(Names.plain(name))) if (!knows(w)) Names.read(name.split(' ').firstOrNull { Names.plain(it).equals(w, true) } ?: w)?.let { add(w, it) }
    }

    private var learned = ""

    /** Who is spoken to, by the words of their name that English would say in another way. */
    private var own: Map<String, Pronunciation> = emptyMap()

    private fun knows(word: String) = word.lowercase() in extra || word in lexicon()

    private fun add(word: String, p: Pronunciation) {
        extra[word.lowercase()] = p
        // A pack reads its word list only once, when it is opened.
        packs.values.forEach { it.release() }
        packs.clear()
    }

    /**
     * Hands over sound as it is made, until [wanted] or [onChunk] say no.
     *
     * @param said what to read; @param pace 1 is how people talk to each other
     */
    @Synchronized
    fun speak(p: Person, said: String, pace: Float, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) = when (val t = throat(p)) {
        is Throat.Speaker -> read(t, said, pace, wanted, onChunk)
        is Throat.Recording -> act(t, said, pace, wanted, onChunk)
    }

    /** One sentence after the other, each at the pace that was asked for, with a breath in between: nothing is stretched afterwards. */
    private fun read(t: Throat.Speaker, said: String, pace: Float, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
        val text = sayable(Names.plain(said))
        val tts = pack(t.pack)
        // Spoken slower and played faster by the same amount: the speed stays, the throat gets smaller.
        val rate = (tts.sampleRate() * t.pitch).toInt()
        val shake = t.shake.takeIf { it > 0 }?.let { Tremble(rate, it) }
        val own = pace.coerceIn(PACES)
        for ((i, sentence) in Breath.sentences(text).withIndex()) {
            if (!wanted()) return
            val made = tts.generateWithConfig(lists.getValue(t.pack.british).write(sentence), GenerationConfig(silenceScale = 1f, speed = t.pace * t.pack.calm * own / t.pitch, sid = t.id)).samples
            val spoken = Breath.trim(made, tts.sampleRate()).let { shake?.apply(it) ?: it }.louder(t.gain)
            // The breath belongs to the sentence that follows: after the last one there is none.
            val quiet = if (i == 0) 0 else (Breath.BETWEEN * rate / own).toInt()
            if (!wanted() || !onChunk(Chunk(if (quiet == 0) spoken else FloatArray(quiet) + spoken, rate, pace / own))) return
        }
    }

    /** The two that read letters. Their pace is their own: the player has to do what is left. */
    private fun act(t: Throat.Recording, said: String, pace: Float, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
        val tts = pocket()
        var problem: Throwable? = null
        // An exception must never travel through the native code that calls this: it would end the app.
        val take: (FloatArray) -> Int = { part ->
            val go = problem == null && wanted() && try {
                onChunk(Chunk(part.louder(t.gain), tts.sampleRate(), pace))
            } catch (e: Throwable) {
                problem = e
                false
            }
            if (go) 1 else 0
        }
        // The table that took the place of the encoder only wants to know who speaks.
        tts.generateWithConfigAndCallback(Names.plain(said), GenerationConfig(referenceAudio = floatArrayOf(t.number.toFloat()), referenceSampleRate = tts.sampleRate(), extra = mapOf("max_frames" to "280")), take)
        problem?.let { throw it }
    }

    private fun FloatArray.louder(g: Float): FloatArray = if (g == 1f) this else FloatArray(size) { (this[it] * g).coerceIn(-1f, 1f) }

    /** A voice with a word list skips what is not on it, so nothing unknown may reach it. */
    private fun sayable(text: String): String {
        val said = Names.respell(text, ::knows)
        for (w in SpokenText.words(said)) if (!knows(w)) {
            val base = w.lowercase().removeSuffix("'s")
            val p = if (base != w.lowercase()) (extra[base] ?: lexicon().find(base)?.pronunciations?.first() ?: Names.guess(base))?.let(Names::possessive) else Names.guess(w)
            p?.let { add(w, it) }
        }
        return said
    }

    /** Two of its files are smaller stand-ins, see tools/lab/slim_pocket.py: it takes 240 MB instead of 560. */
    private fun pocket(): OfflineTts = pocket ?: File(dir, "pocket").let { d ->
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    pocket = OfflineTtsPocketModelConfig(
                        lmFlow = File(d, "lm_flow.int8.onnx").path, lmMain = net.small("voices/pocket/lm_main.int8.onnx").path, encoder = net.small("voices/pocket/people.onnx").path, decoder = File(d, "decoder.int8.onnx").path,
                        textConditioner = File(d, "text_conditioner.onnx").path, vocabJson = File(d, "vocab.json").path, tokenScoresJson = File(d, "token_scores.json").path, voiceEmbeddingCacheCapacity = 16,
                    ),
                    numThreads = threads, provider = settings("pocket", "EnableMemPattern=0", "SessionConfig.session.disable_prepacking=1"),
                ),
            ),
        )
    }.also { pocket = it }

    private fun pack(p: Pack): OfflineTts = packs[p] ?: open(p).also { new ->
        packs[p] = new
        if (packs.size > 3) packs.remove(packs.keys.first())?.release()
    }

    private fun open(p: Pack): OfflineTts =
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(model = File(dir, "${p.file}.onnx").path, lexicon = words(p).path, tokens = File(dir, "${p.file}.tokens.txt").path, noiseScale = CHANCE, noiseScaleW = CHANCE),
                    // Otherwise each pack grows with its longest sentence, from 40 to 200 MB, and stays that way.
                    numThreads = minOf(threads, 2), provider = settings("packs", "EnableCpuMemArena=0"),
                ),
            ),
        )

    /** The word list of a pack with the [extra] ones at its end. */
    private fun words(p: Pack): File {
        val out = File(cache, if (p.british) "words-british.txt" else "words-american.txt")
        out.outputStream().buffered(1 shl 16).use { o ->
            File(dir, p.words).inputStream().use { it.copyTo(o) }
            for ((w, s) in lists.getValue(p.british).names + extra) o.write("$w || ${Names.symbols(s, p.british)}\n".toByteArray())
        }
        return out
    }

    override fun close() {
        pocket?.release()
        packs.values.forEach { it.release() }
        pocket = null
        packs.clear()
    }

    /** How the library behind the voices uses memory. It only takes this from a file, and ends the app if there is none: it is written every time. */
    private fun settings(name: String, vararg lines: String): String = File(cache, "voices-$name.conf").run {
        writeText(lines.joinToString("", postfix = System.lineSeparator()) { it + System.lineSeparator() })
        "cpu:$path"
    }

    companion object {
        /** What the voices of a list do by themselves without sounding drunk or breathless; the player does the rest. */
        private val PACES = 0.55f..1.5f

        /** How much of a reading is left to chance. With twice as much, as their makers do, they sound less natural: tools/lab/voice_audit.py. */
        private const val CHANCE = 0.333f

        fun throatOf(id: String): Throat = CAST[id] ?: Throat.Speaker(Pack.ENGLAND, 58)

        /** What the voice of somebody can do. The two that read letters make something else of "didja", and have one pace. */
        fun ability(id: String): Ability = when (val t = throatOf(id)) {
            is Throat.Recording -> Ability(Engine.POCKET, "pocket-2-${t.number}", streams = true)
            is Throat.Speaker -> Ability(Engine.PIPER, "piper-2-${t.pack}-${t.id}", melts = true, paces = PACES)
        }

        /**
         * Who speaks with which voice. Chosen by tools/lab/cast_people.py among the best of a thousand:
         * natural, clear, of the right age, and different from the people they talk to. The gains bring
         * everybody to the same loudness; the packs differ by up to ten decibels.
         */
        val CAST: Map<String, Throat> = mapOf(
            "grace" to Throat.Recording(0, 0.84f), "marcus" to Throat.Recording(1, 0.75f),
            "olivia" to Throat.Speaker(Pack.ENGLAND, 85, gain = 1.26f),
            "priya" to Throat.Speaker(Pack.ENGLAND, 68),
            "lindiwe" to Throat.Speaker(Pack.ENGLAND, 73, gain = 1.5f),
            "amina" to Throat.Speaker(Pack.ENGLAND, 89, pace = 1.05f, gain = 1.04f),
            "lily" to Throat.Speaker(Pack.ENGLAND, 43, pitch = 1.27f, gain = 1.16f),
            "rohan" to Throat.Speaker(Pack.ENGLAND, 100, pitch = 1.12f, pace = 1.05f, gain = 1.15f),
            "tom" to Throat.Speaker(Pack.NORTH, 0, pitch = 0.96f, gain = 0.69f),
            "dorothy" to Throat.Speaker(Pack.ELDER, 0, pitch = 0.9f, pace = 0.88f, gain = 1.8f, shake = 0.008f),
            "aoife" to Throat.Speaker(Pack.IRELAND, 0, gain = 1.41f),
            "isla" to Throat.Speaker(Pack.SCOTLAND, 0, gain = 1.6f),
            "arjun" to Throat.Speaker(Pack.WORLD, 3, gain = 0.63f),
            "mei" to Throat.Speaker(Pack.AMERICA, 281, pace = 1.05f, gain = 0.54f),
            "sofia" to Throat.Speaker(Pack.AMERICA, 310, pace = 1.05f, gain = 0.64f),
            "leila" to Throat.Speaker(Pack.AMERICA, 711, pace = 0.97f, gain = 0.62f),
            "elena" to Throat.Speaker(Pack.AMERICA, 379, pace = 0.97f, gain = 0.68f),
            "zoe" to Throat.Speaker(Pack.AMERICA, 179, pitch = 1.2f, pace = 1.05f, gain = 0.56f),
            "noah" to Throat.Speaker(Pack.AMERICA, 639, pitch = 1.2f, gain = 0.62f),
            "camila" to Throat.Speaker(Pack.AMERICA, 757, pitch = 1.2f, pace = 1.05f, gain = 0.52f),
        )
    }
}
