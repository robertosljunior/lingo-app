package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.talk.Names
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the voices are given so that they say "didja" and not "did you", and the lab's copy of it. */
class MeltedTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private fun sounds(w: String) = speech.melted.getValue(w).sounds.joinToString(" ") { it.phone.name }

    @Test
    fun theVoiceIsToldHowToSayIt() {
        assertEquals("D IH JH AH", sounds("didja"))
        assertEquals("W UH JH ER", sounds("wouldjer"))
        assertEquals("this one was only understood with its whole vowel", "D OW N CH UW", sounds("doncha"))
        assertEquals("G AA CH AH", sounds("gotcha"))
        assertEquals("D IH JH UW", speech.melted(full = true).getValue("didja").sounds.joinToString(" ") { it.phone.name })
        // Weak words stay weak, the others keep their strength.
        assertEquals("d ɪ d ʒ ɐ", Names.symbols(speech.melted.getValue("didja"), british = true))
        assertEquals("d ˈ o ʊ n t ʃ ə", Names.symbols(speech.melted(full = false).getValue("doncha"), british = false))
    }

    /** What passed tools/lab/everyday.py is said; what did not is said word by word, and not written under the sentence either. */
    @Test
    fun onlyWhatIsUnderstoodIsMelted() {
        assertEquals("Didja see it? I dunno.", speech.of("Did you see it? I don't know.").voiced)
        assertEquals("Doncha wanna go?", speech.of("Don't you want to go?").voiced)
        assertEquals("I'm going to call, but I hafta eat.", speech.of("I'm going to call, but I have to eat.").voiced)
        for (t in listOf("She has to go.", "Let me see.", "What you said is right.", "It is late.")) assertEquals(t, null, speech.of(t).voiced)
    }

    /** Whatever is given to a voice is either a word of the dictionary or on the list. */
    @Test
    fun noVoiceGetsAWordItDoesNotKnow() {
        fun words(t: String) = ConnectedSpeech.word.findAll(t).map { it.value.lowercase().replace('’', '\'') }.toList()
        val given = TestData.bank.sentences.flatMap { s -> speech.of(s.english).voiced?.let(::words).orEmpty() }.filter { it !in TestData.lexicon && it !in speech.melted }.toSet()
        assertEquals(emptySet<String>(), given - TestData.bank.sentences.flatMap { words(it.english) }.toSet())
    }

    /** For tools/lab/everyday.py: the sentences in both forms, and the made-up words as each pack reads them, in two ways. */
    @Test
    fun dump() {
        val dir = File("build/everyday").apply { mkdirs() }
        val lines = TestData.bank.sentences.mapNotNull { s ->
            val f = speech.of(s.english)
            f.sounding?.let { all ->
                val melts = f.links.filter { it.sounds != null }
                // Only sentences where every form can be given to a voice.
                if (melts.any { it.kind != LinkKind.REDUCTION && it.sounds !in speech.melted }) null
                else "${s.english}\t$all\t" + melts.joinToString(",") { "${it.sounds}=${f.words[it.after].lowercase()} ${f.words[it.after + 1].lowercase()}" }
            }
        }
        assertTrue("${lines.size} sentences", lines.size > 500)
        File(dir, "sentences.tsv").writeText(lines.joinToString("\n", postfix = "\n"))
        for (british in listOf(true, false)) for (full in listOf(false, true)) File(dir, "words-${if (british) "british" else "american"}-${if (full) "didju" else "didja"}.txt")
            .writeText(speech.melted(full).filterKeys { it !in TestData.lexicon }.entries.joinToString("\n", postfix = "\n") { (w, p) -> "$w || ${Names.symbols(p, british)}" })
    }
}
