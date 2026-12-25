package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T01 to T14 of the plan, and what else an English word can do. */
class WordStressTest {
    private val homographs = Homographs.parse(TestData.asset("homographs.txt").readText())
    private val stress = Stress(TestData.lexicon, homographs)

    private fun known(word: String) = (stress.of(word) as StressReading.Known).stress
    private fun of(text: String, word: String): StressReading = stress.inSentence(text)[ConnectedSpeech.word.findAll(text).indexOfFirst { it.value.equals(word, true) }]
    private fun shown(text: String, word: String) = (of(text, word) as StressReading.Known).stress.shown

    private fun check(word: String, shown: String, fromEnd: Int, place: StressPlace) {
        val s = known(word)
        assertEquals(shown, s.shown)
        assertEquals("$word: syllables after the strong one", fromEnd, s.fromEnd)
        assertEquals(place, s.place)
    }

    @Test
    fun countedFromTheEnd() {
        check("hotel", "ho·TEL", 0, StressPlace.LAST)
        check("relax", "re·LAX", 0, StressPlace.LAST)
        check("table", "TA·ble", 1, StressPlace.SECOND_LAST)
        check("paper", "PA·per", 1, StressPlace.SECOND_LAST)
        check("animal", "AN·i·mal", 2, StressPlace.THIRD_LAST)
        check("cinema", "CI·ne·ma", 2, StressPlace.THIRD_LAST)
        check("calculator", "CAL·cu·la·tor", 3, StressPlace.EARLIER)
        assertEquals("a lesser force later in the word is not the strong syllable", listOf(2), known("calculator").secondary)
        assertEquals(4, known("calculator").syllables)
    }

    @Test
    fun oneSyllableHasNoPlace() {
        assertTrue(stress.of("book") is StressReading.OneSyllable)
        assertTrue("written with two vowels, said with one", stress.of("great") is StressReading.OneSyllable)
        assertTrue(of("I found your book.", "book") is StressReading.OneSyllable)
        assertTrue("a sound changes, and it still has one syllable", stress.of("use") is StressReading.OneSyllable)
        for (w in listOf("it'd", "That’ll", "there'd", "what'll")) assertTrue("$w: nobody leans on it", stress.of(w) is StressReading.OneSyllable)
        assertTrue("I thought it'd be worth it.", stress.inSentence("I thought it'd be worth it.").none { it is StressReading.Known })
    }

    @Test
    fun whatIsNotKnownIsNotSaid() {
        assertEquals(StressReading.Why.UNKNOWN_WORD, (stress.of("Zelquorin") as StressReading.Unsure).why)
        // The dictionary gives this one two main accents, and "marketers" none.
        assertEquals(StressReading.Why.SEVERAL_STRONG_SYLLABLES, (stress.of("alongside") as StressReading.Unsure).why)
        assertEquals(StressReading.Why.NO_STRONG_SYLLABLE, (stress.of("marketers") as StressReading.Unsure).why)
        assertEquals(StressReading.Why.WAYS_DISAGREE, (stress.of("dictator") as StressReading.Unsure).why)
    }

    @Test
    fun theSentenceTellsRecordFromRecord() {
        assertEquals("RE·cord", shown("I kept a record of the call.", "record"))
        assertEquals("re·CORD", shown("Please record the call.", "record"))
        assertEquals("PRE·sent", shown("It's a birthday present.", "present"))
        assertEquals("pre·SENT", shown("They will present the results.", "present"))
        val alone = stress.of("record") as StressReading.Several
        assertEquals(listOf("RE·cord", "re·CORD"), alone.options.map { it.second.shown })
        assertEquals("each with what it means", listOf("registro, recorde", "gravar"), alone.options.map { it.first.meaning })
        assertTrue("said alone, both are told", of("record", "record") is StressReading.Several)
    }

    /** "ADult" and "aDULT" mean the same: one is taught and the other is right too. */
    @Test
    fun severalWaysAndOneMeaning() {
        val adult = known("adult")
        assertEquals("a·DULT", adult.shown)
        assertEquals(1, adult.others.size)
        assertEquals(StressSource.BOOK, adult.source)
        val family = known("family")
        assertEquals("strong in the first, however many follow", 0, family.strong)
        assertEquals("some say it with two syllables", listOf(2), family.otherCounts)
        assertEquals("a longer word of the book", "in·for·MA·tion", known("information").shown)
    }

    @Test
    fun accentsAndApostrophes() {
        val composed = "café"
        val apart = "café"
        for (w in listOf(composed, apart)) {
            val s = known(w)
            assertEquals("the accent belongs to its letter", w.length - 1, s.letters!!.last)
            assertEquals(w.substring(s.letters!!).uppercase(), s.shown!!.substringAfter('·'))
        }
        assertEquals("one word, not two pieces of one", listOf(composed), ConnectedSpeech.word.findAll("A $composed, please.").map { it.value }.toList().drop(1).take(1))
        assertEquals("COULD·n’t", known("couldn’t").shown)
        assertEquals("o'·CLOCK", known("o'clock").shown)
        assertEquals("BACK·ward KITCH·en BLEE·ding OTH·er O·ver AN·y", "backward kitchen bleeding other over any".split(' ').joinToString(" ") { known(it).shown!! })
    }

    /** "Doncha wanna go?" is for the voice alone. What is shown and explained is what is written, and a word like that that somebody writes has its own strong syllable. */
    @Test
    fun reducedForms() {
        val text = "Don't you want to go? Please record it."
        val form = ConnectedSpeech(TestData.lexicon).of(text)
        assertTrue("the voice melts it: ${form.voiced}", form.voiced!!.contains("wanna"))
        val written = ConnectedSpeech.word.findAll(text).map { it.value }.toList()
        assertEquals("a reading for each written word, and for no other", written.size, stress.inSentence(text).size)
        assertEquals("with the arcs as well", written, ConnectedSpeech.word.findAll(form.marked).map { it.value }.toList())
        assertEquals("re·CORD", shown(form.marked, "record"))
        assertEquals("GON·na", known("gonna").shown)
        assertEquals("WAN·na", known("wanna").shown)
        assertTrue("what no dictionary has is not explained", stress.of("whatcha") is StressReading.Unsure)
    }

    /** Every common word: the cuts hold together, each syllable has its vowel, and only one is strong. */
    @Test
    fun commonWordsHoldTogether() {
        val words = (TestData.bank.sentences.map { it.english } + TestData.book.situations.flatMap { it.lines }).flatMap { t -> ConnectedSpeech.word.findAll(t).map { it.value.lowercase() } }.distinct()
        val count = HashMap<String, Int>()
        val odd = ArrayList<String>()
        val vowelless = ArrayList<String>()
        for (w in words) when (val r = stress.of(w)) {
            is StressReading.Known -> {
                val s = r.stress
                count.merge(if (s.letters == null) "strong syllable without letters" else if (s.cuts == null) "only the strong syllable" else "shown", 1, Int::plus)
                assertEquals(s.fromEnd, s.syllables - 1 - s.strong)
                assertFalse(s.strong in s.secondary)
                val c = s.cuts ?: continue
                assertEquals("$w is covered", w.length, c.sumOf { it.count() })
                assertEquals(s.syllables, c.size)
                assertEquals("$w: the strong syllable is one of the cuts", s.letters, c[s.strong])
                if (w.substring(s.letters!!).none { it in "aeiouy" }) odd += s.shown!!
                if (c.any { q -> w.substring(q).none { it in "aeiouy" } }) vowelless += s.shown!!
            }
            is StressReading.OneSyllable -> count.merge("one syllable", 1, Int::plus)
            is StressReading.Several -> count.merge("depends on the meaning", 1, Int::plus)
            is StressReading.Unsure -> count.merge("unsure, ${r.why}", 1, Int::plus)
        }
        println("${words.size} words of the app: $count; strong syllable without a written vowel: $odd; other syllable without one: ${vowelless.take(40)}")
        println("examples: " + words.filter { stress.of(it) is StressReading.Known }.shuffled(kotlin.random.Random(4)).take(160).joinToString(" ") { known(it).shown ?: "$it?" })
        assertTrue("$odd", odd.size <= 3)
        val many = count.getValue("shown")
        assertTrue("$count", many >= 0.93 * (words.size - count.getValue("one syllable")))
    }

    /** What is coloured on the screen comes from the same place, and never from a guess. */
    @Test
    fun nothingIsColouredWithoutLetters() {
        assertNull((stress.of("colonel") as? StressReading.Known)?.stress?.letters?.takeIf { it.isEmpty() })
        for (w in listOf("hotel", "photographer", "recommend")) assertEquals(StrongSyllable.of(w, TestData.lexicon.find(w)!!.pronunciations.first()), known(w).letters)
    }
}
