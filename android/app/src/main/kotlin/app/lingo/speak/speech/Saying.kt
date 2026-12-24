package app.lingo.speak.speech

import android.content.Context
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Role
import app.lingo.core.speech.SentencePlanner
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.VoiceBlocks

/**
 * How words and sentences are said, for the screens that explain it: the strong syllable, the rhythm, and whose voice may be the
 * example. All of it comes from the text and from files of the app; nothing here has listened to the learner.
 */
class Saying(private val context: Context, private val knowledge: Knowledge) {
    private fun text(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    private val homographs: Homographs by lazy { Homographs.parse(text("homographs.txt")) }
    val stress: Stress by lazy { Stress(knowledge.lexicon, homographs) }
    val planner: SentencePlanner by lazy { SentencePlanner(stress, knowledge.connected) }

    /** What each voice was caught saying wrongly, see tools/lab/voice_check.py. */
    val blocks: VoiceBlocks by lazy { VoiceBlocks.parse(text("voice-blocks.txt")) }

    /** The word [word] as it is said in [sentence]; by itself without one, or when it stands there twice and is said in two ways. */
    fun reading(word: String, sentence: String? = null): StressReading {
        val there = sentence?.let { s -> ConnectedSpeech.word.findAll(s).map { it.value }.zip(stress.inSentence(s).asSequence()).filter { (w, _) -> w.equals(word, true) }.map { it.second }.toList() }.orEmpty()
        val strong = there.map { (it as? StressReading.Known)?.stress?.strong }.distinct()
        return there.firstOrNull()?.takeIf { strong.size == 1 } ?: stress.of(word)
    }

    /**
     * Whoever says [text] as it is meant: [asked], if that voice may be its example, or else somebody of the same accent, or anybody.
     * Null when no voice of the app says it right: then it is better read than heard.
     */
    fun example(asked: Person, text: String, child: Boolean): Person? {
        val at = ConnectedSpeech.word.findAll(text).map { it.value }.toList()
        val role: (Int) -> Role? = { i -> homographs.inSentence(at, i)?.roles?.firstOrNull() }
        fun right(p: Person) = voicesOf(p).all { blocks.says(it, text, role) }
        if (right(asked)) return asked
        return People.cast.filter { it.id != asked.id && (child || !it.child) && right(it) }.sortedBy { (if (it.accent == asked.accent) 0 else 2) + if (it.female == asked.female) 0 else 1 }.firstOrNull()
    }

    companion object {
        /**
         * The voices with which a person may speak, by the names of voice-blocks.txt. Somebody with more than one is an example only
         * for what all of them say right: which one will speak is decided later, by the phone and the options.
         */
        fun voicesOf(p: Person): List<String> = listOf(
            when (val t = Voices.CAST[p.id]) {
                is Throat.Recording -> "pocket ${t.number}"
                is Throat.Speaker -> "piper ${t.pack.name.lowercase()} ${t.id}"
                null -> "piper england 58"
            },
        )
    }
}
