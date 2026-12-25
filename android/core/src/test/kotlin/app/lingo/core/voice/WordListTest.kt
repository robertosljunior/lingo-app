package app.lingo.core.voice

import app.lingo.core.TestData
import app.lingo.core.speech.Homographs
import app.lingo.core.talk.Names
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the voices that read a list of words are given to read. */
class WordListTest {
    private val homographs = Homographs.parse(File("../app/src/main/assets/homographs.txt").readText())
    private val list = WordList(homographs, british = false)

    /** How each word that got a name is said then. */
    private fun said(text: String) = Regex("[a-z]+xq[a-z]").findAll(list.write(text)).map { it.value.substringBefore("xq") to list.names.getValue(it.value).sounds.joinToString(" ") { s -> s.symbol + if (s.stress > 0) "'" else "" } }.toMap()

    @Test
    fun aWordIsSaidAsItsSentenceNeedsIt() {
        assertEquals("l ɪ' v", said("Where do you live?")["live"])
        assertEquals("l aɪ' v", said("There is live music tonight.")["live"])
        assertEquals("j uː' z", said("Can I use your phone?")["use"])
        assertTrue(said("Is it close to the station?").getValue("close").endsWith(" s"))
        assertTrue(said("Close the door.").getValue("close").endsWith(" z"))
        assertTrue(said("I need to record this.").getValue("record").endsWith("ɔː' r d") || said("I need to record this.").getValue("record").endsWith("ɔː' ɹ d"))
        // Nothing is claimed where the sentence does not tell, and nothing is touched that has one sound.
        assertEquals("The train leaves at ten, doesn't it?", list.write("The train leaves at ten, doesn't it?"))
    }

    /** What is shown as an example has to be heard as one, also where the neighbours of the word say nothing. */
    @Test
    fun everyExampleIsSaidAsWhatItIsAnExampleOf() {
        for (w in homographs.all) homographs.readings(w).forEachIndexed { k, r ->
            val words = Regex("[\\p{L}'’]+").findAll(list.write(r.example)).map { it.value.lowercase() }.toList()
            assertTrue("$w in “${r.example}”: $words", WordList.name(w, k) in words)
        }
        assertEquals("no example, and nothing tells", "Contract.", list.write("Contract."))
    }

    @Test
    fun littleWordsAreWholeAtTheEnd() {
        assertTrue(said("What are you waiting for?").getValue("for").startsWith("f ɔː' "))
        assertEquals("k æ' n", said("Yes, I can.")["can"])
        assertEquals("an Englishman does not say the r", "f ɔː'", WordList(homographs, british = true).names.getValue("forxqz").sounds.joinToString(" ") { it.symbol + if (it.stress > 0) "'" else "" })
        assertEquals("What are you waiting forxqz? I'm here for you.", list.write("What are you waiting for? I'm here for you."))
        assertEquals("alone it is no end of a sentence", "To?", list.write("To?"))
        assertEquals("Can you, please?", list.write("Can you, please?"))
    }

    /** Heard by tools/lab/voice_check.py: "ðˈɛ" for "there" was hardly understood, and "ˈɛkspˈɔːɹt" had two strong syllables. */
    @Test
    fun aNameIsWrittenLikeTheWordsOfItsVoice() {
        val england = WordList(homographs, british = true)
        fun marks(l: WordList, name: String, british: Boolean) = Names.symbols(l.names.getValue(name), british).replace(" ", "")
        for ((name, marks) in listOf("therexqz" to "ðˈeə", "tearxqa" to "tˈiə", "tearxqb" to "tˈeə", "recordxqb" to "ɹɪkˈɔːd", "contestxqa" to "kˈɒntɛst", "fromxqz" to "fɹˈɒm", "arexqz" to "ˈɑː", "exportxqa" to "ˈɛkspˌɔːt", "separatexqb" to "sˈɛpəɹˌeɪt"))
            assertEquals(name, marks, marks(england, name, true))
        for ((name, marks) in listOf("therexqz" to "ðˈɛɹ", "tearxqa" to "tˈɪɹ", "recordxqb" to "ɹɪkˈɔːɹd", "contestxqa" to "kˈɑːntɛst", "fromxqz" to "fɹˈʌm", "exportxqa" to "ˈɛkspˌɔːɹt"))
            assertEquals(name, marks, marks(list, name, false))
        for ((l, british) in listOf(england to true, list to false)) for ((name, p) in l.names) assertEquals("$name has one strong syllable", 1, Names.symbols(p, british).count { it == 'ˈ' })
    }

    /** A name that a voice does not have in its list would be skipped in silence. */
    @Test
    fun everyNameIsInTheListAndNobodyElseHasIt() {
        assertTrue("${list.names.size}", list.names.size > 150)
        for ((name, p) in list.names) {
            assertTrue(name, WordList.isName(name) && name !in TestData.lexicon)
            for (british in listOf(true, false)) assertTrue(name, Names.symbols(p, british).isNotBlank())
        }
        assertFalse(WordList.isName("exquisite"))
        var written = 0
        for (s in TestData.bank.sentences) for (m in Regex("[a-z]+xq[a-z]").findAll(list.write(s.english))) { written++; assertTrue(m.value, m.value in list.names) }
        println("$written words of the sentences of the app are said as their sentence needs it")
        assertTrue(written > 300)
    }

    @Test
    fun oneSentenceAtATime() {
        assertEquals(listOf("Well, hi!", "How are you?"), Breath.sentences("Well, hi! How are you?"))
        assertEquals(listOf("It's 8:15.", "Really?!"), Breath.sentences("It's 8:15. Really?!"))
        assertEquals(listOf("It costs 3.50.", "No, wait"), Breath.sentences("It costs 3.50. No, wait"))
        assertEquals(listOf("So...", "yes."), Breath.sentences("So... yes."))
        assertEquals(emptyList<String>(), Breath.sentences("...!"))
        // A point that ends nothing: nobody breathes between "Mr." and "Smith".
        for (whole in listOf("Good morning, Mr. Smith.", "Dr. Lee and Mrs. Hall live in St. Louis.", "We open at 8 a.m. on Monday.", "It's room No. 5.", "Look at lingo.app today."))
            assertEquals(listOf(whole), Breath.sentences(whole))
        assertEquals(listOf("It was 8 p.m.", "We left."), Breath.sentences("It was 8 p.m. We left."))
        assertEquals(listOf("No.", "I'm fine."), Breath.sentences("No. I'm fine."))
        assertEquals(listOf("I saw it.", "So did he!"), Breath.sentences("I saw it. So did he!"))
    }

    @Test
    fun theSilenceAroundASentenceGoesAndItsEndsStay() {
        val rate = 22_050
        val x = FloatArray(rate * 2) { i -> if (i in rate / 2 until rate) 0.3f * sin(i * 0.1f) else 0.0002f * sin(i * 1.7f) }
        val y = Breath.trim(x, rate)
        assertTrue("${y.size}", abs(y.size / rate.toFloat() - 0.57f) < 0.03f)
        assertTrue("no click", abs(y.first()) < 1e-3f && abs(y.last()) < 1e-3f)
        assertEquals("silence stays what it is", rate, Breath.trim(FloatArray(rate), rate).size)
        assertEquals(50, Breath.trim(FloatArray(50) { 1f }, rate).size)
    }
}
