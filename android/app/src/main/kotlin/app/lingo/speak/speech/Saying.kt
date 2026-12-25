package app.lingo.speak.speech

import android.content.Context
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.Reading
import app.lingo.core.speech.SentencePlanner
import app.lingo.core.speech.Sentences
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.VoiceBlocks
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Timbre

/**
 * How words and sentences are said, for the screens that explain it: the strong syllable, the rhythm, and whose voice may be the
 * example. All of it comes from the text and from files of the app; nothing here has listened to the learner.
 *
 * @param heardWith the kinds of voices with which somebody may be heard on this phone at the moment: the one that was asked for, and
 *   the usual one, which helps out. An example has to be right in all of them: which one speaks is decided later
 * @param given what each voice says wrongly, for tests; otherwise the list of the app
 */
class Saying(private val context: Context, private val knowledge: Knowledge, private val heardWith: (person: String) -> Set<Engine>, given: VoiceBlocks? = null) {
    val stress: Stress get() = knowledge.stress
    val planner: SentencePlanner by lazy { SentencePlanner(stress, knowledge.connected) }

    /** What each voice was caught saying wrongly, see tools/lab/voice_check.py. */
    val blocks: VoiceBlocks by lazy { given ?: VoiceBlocks.parse(context.assets.open("voice-blocks.txt").bufferedReader().use { it.readText() }) }

    /** The word [word] as it is said in [sentence]; by itself without one, or when it stands there twice and is said in two ways. */
    fun reading(word: String, sentence: String? = null): StressReading {
        val there = sentence?.let { s -> ConnectedSpeech.word.findAll(s).map { it.value }.zip(stress.inSentence(s).asSequence()).filter { (w, _) -> w.equals(word, true) }.map { it.second }.toList() }.orEmpty()
        val strong = there.map { (it as? StressReading.Known)?.stress?.strong }.distinct()
        return there.firstOrNull()?.takeIf { strong.size == 1 } ?: stress.of(word)
    }

    /** The words of [text], each with the reading that its neighbours tell, or that the sentence is known to be an example of. */
    private fun told(text: String): List<Pair<String, Reading?>> {
        val at = ConnectedSpeech.word.findAll(text).toList()
        val words = at.map { it.value }
        fun pause(i: Int) = i == at.lastIndex || text.substring(at[i].range.last + 1, at[i + 1].range.first).any { it != ' ' }
        return words.mapIndexed { i, w -> w to (knowledge.homographs.inSentence(words, i, ::pause) ?: knowledge.homographs.inExample(words, i)) }
    }

    /** Whether [word] is always said in one way. "Record", "used" and "live" are not: by themselves they are no example of anything. */
    fun oneWay(word: String): Boolean = knowledge.homographs.readings(word).map { it.said }.distinct().size <= 1

    /** The sounds of [word] in [sentence]; null when it can be said in two ways and nothing there tells which one. */
    fun sounds(word: String, sentence: String?): Pronunciation? = when {
        !oneWay(word) -> sentence?.let(::told)?.filter { it.first.equals(word, true) }?.map { it.second?.said }?.distinct()?.singleOrNull()
        else -> when (val r = reading(word, sentence)) {
            is StressReading.Known -> r.stress.said
            is StressReading.OneSyllable -> r.said
            else -> knowledge.lexicon.find(word)?.pronunciations?.first()
        }
    }

    /**
     * The one sentence of [text] in which [word] stands, for whoever touched it in a long caption: that one is explained and heard,
     * and not the whole turn. Null when several have the word and it is not the same in all of them.
     */
    fun sentence(word: String, text: String): String? {
        val some = Sentences.of(text).filter { s -> ConnectedSpeech.word.findAll(s).any { it.value.equals(word, true) } }
        return some.firstOrNull()?.takeIf { some.map { s -> (reading(word, s) as? StressReading.Known)?.stress?.strong }.distinct().size == 1 }
    }

    /**
     * Whoever says [text] as it is meant: [asked], if that voice may be its example, or else somebody of the same accent, or anybody.
     * Null when no voice of the app says it right: then it is better read than heard.
     */
    fun example(asked: Person, text: String, child: Boolean): Person? {
        val words = told(text)
        // A voice that nobody has examined may say what can only be said in one way.
        val plain by lazy { words.all { (w, _) -> oneWay(w) } }
        fun right(p: Person) = heardWith(p.id).all { e -> names(p, e)?.takeIf { some -> some.isNotEmpty() && blocks.examined(some.first(), sound(p, e)) && some.drop(1).all { blocks.examined(it) } }?.all { v -> blocks.says(v, text) { words[it].second?.roles?.firstOrNull() } } ?: plain }
        if (right(asked)) return asked
        return People.cast.filter { it.id != asked.id && (child || !it.child) && right(it) }.sortedBy { (if (it.accent == asked.accent) 0 else 2) + if (it.female == asked.female) 0 else 1 }.firstOrNull()
    }

    companion object {
        /** Which sound this voice has today: the list says with which one it was examined. */
        fun sound(p: Person, engine: Engine): String? = if (engine == Engine.PHONON) Timbre.CAST[p.id]?.version else Voices.ability(p.id).takeIf { it.engine == engine }?.version

        /** What voice-blocks.txt calls the voice that [p] has of this kind, and then the list it reads; null for a kind that was never examined. */
        fun names(p: Person, engine: Engine): List<String>? = when (engine) {
            Engine.PIPER, Engine.POCKET -> when (val t = Voices.throatOf(p.id)) {
                is Throat.Recording -> listOf("pocket ${t.number}")
                // Whoever reads a list of words says what the list says: its faults are those of everybody who reads it.
                is Throat.Speaker -> listOf("piper ${t.pack.name.lowercase()} ${t.id}", "words " + if (t.pack.british) "british" else "american")
            }
            Engine.PHONON -> listOfNotNull(Timbre.CAST[p.id]?.let { "phonon ${it.voice}" })
            Engine.QWEN -> null
        }
    }
}
