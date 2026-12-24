package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.talk.Names
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals("D OW N CH AH", sounds("doncha"))
        assertEquals("G AA CH AH", sounds("gotcha"))
        assertEquals("Didja see it?", speech.of("Did you see it?").voiced)
        assertEquals("What are you gonna do?", speech.of("What are you going to do?").voiced)
        // Nobody wrote down how "knitcha" sounds: the voice says both words.
        assertNull(speech.of("I knit you a hat.").voiced)
        assertNull(speech.of("I'm going to Lisbon.").voiced)
    }

    /** Whatever is given to a voice is either a word of the dictionary or on the list. */
    @Test
    fun noVoiceGetsAWordItDoesNotKnow() {
        val unknown = TestData.bank.sentences.mapNotNull { speech.of(it.english).voiced }.flatMap { t -> ConnectedSpeech.word.findAll(t).map { it.value.lowercase().replace('’', '\'') } }
            .filter { it !in TestData.lexicon && it !in speech.melted }.toSet()
        val before = TestData.bank.sentences.flatMap { t -> ConnectedSpeech.word.findAll(t.english).map { it.value.lowercase().replace('’', '\'') } }.filter { it !in TestData.lexicon }.toSet()
        assertEquals(emptySet<String>(), unknown - before)
    }

    /** For tools/lab/everyday.py: the sentences in both forms, and the words as each pack reads them. */
    @Test
    fun dump() {
        val dir = File("build/everyday").apply { mkdirs() }
        val pairs = TestData.bank.sentences.mapNotNull { s -> speech.of(s.english).let { f -> f.voiced?.let { v -> Triple(s.english, v, f.links.filter { it.sounds != null }.joinToString(",") { it.sounds!! }) } } }
        assertTrue("${pairs.size} sentences", pairs.size > 500)
        File(dir, "sentences.tsv").writeText(pairs.joinToString("\n", postfix = "\n") { "${it.first}\t${it.second}\t${it.third}" })
        for (british in listOf(true, false)) File(dir, if (british) "words-british.txt" else "words-american.txt").writeText(
            (speech.melted + Reduction.shorts.keys.associateWith { TestData.lexicon.find(it)!!.pronunciations.first() }).entries.joinToString("\n", postfix = "\n") { (w, p) -> "$w || ${Names.symbols(p, british)}" },
        )
    }
}
