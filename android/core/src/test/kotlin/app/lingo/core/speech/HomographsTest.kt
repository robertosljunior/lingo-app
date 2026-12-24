package app.lingo.core.speech

import app.lingo.core.TestData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomographsTest {
    private val book = Homographs.parse(TestData.asset("homographs.txt").readText())

    private fun words(text: String) = ConnectedSpeech.word.findAll(text).toList()

    /** The reading of [word] in [text], as the app would ask for it. */
    private fun read(text: String, word: String): Reading? {
        val all = words(text)
        val at = all.indexOfFirst { it.value.equals(word, true) }
        return book.inSentence(all.map { it.value }, at) { i -> text.substring(all[i].range.last + 1, all[i + 1].range.first).isNotBlank() }
    }

    private fun strong(r: Reading?) = r?.said?.let { p -> p.sounds.filter { it.phone.isVowel }.indexOfFirst { it.stress == 1 } }

    /** Every example of the book is read as what it is an example of, or not at all; never as the other word. */
    @Test
    fun theExamplesAreReadAsTheyShouldBe() {
        val silent = ArrayList<String>()
        for (w in book.all) for (r in book.readings(w)) {
            val all = words(r.example)
            assertTrue("${r.example} has no $w", all.any { it.value.equals(w, true) })
            val got = read(r.example, w)
            if (got == null) silent += "$w: ${r.example}" else assertEquals("$w in “${r.example}”", r.said, got.said)
        }
        println("${silent.size} examples say nothing: $silent")
        assertTrue("$silent", silent.size <= 12)
    }

    /** T10 to T14 of the plan, with what else a learner may meet: the same word named, done, alone. */
    @Test
    fun recordAndPresent() {
        assertEquals("REcord", 0, strong(read("I kept a record of the call.", "record")))
        assertEquals("reCORD", 1, strong(read("Please record the call.", "record")))
        assertEquals("PREsent", 0, strong(read("It's a birthday present.", "present")))
        assertEquals("preSENT", 1, strong(read("They will present the results.", "present")))
        assertNull("alone it may be either", read("record", "record"))
        assertNull(read("Present.", "present"))
        assertEquals(setOf(0, 1), book.readings("record").map(::strong).toSet())
        assertEquals("records, named", 0, strong(read("She sold her old records.", "records")))
        assertEquals("records, done", 1, strong(read("He records every call.", "records")))
        assertEquals(1, strong(read("We recorded it twice.", "recorded")))
        assertEquals(1, strong(read("They are presenting their ideas.", "presenting")))
        assertEquals("typographic apostrophe", 1, strong(read("Don’t record this.", "record")))
    }

    /** Where the first rules had been wrong; three draws of sentences by other people had shown it. */
    @Test
    fun whereItWasWrongBefore() {
        fun role(text: String, word: String) = read(text, word)?.roles
        assertTrue(Role.VERB in role("What time does this museum close?", "close")!!)
        assertTrue(Role.VERB in role("I heard the window close.", "close")!!)
        assertTrue(Role.ADJECTIVE in role("They are close friends.", "close")!!)
        assertTrue(Role.METAL in role("My bag is as heavy as lead.", "lead")!!)
        assertTrue(Role.VERB in role("I only live a few streets away.", "live")!!)
        assertTrue(Role.ADJECTIVE in role("We're live in five, four, three!", "live")!!)
        assertTrue(Role.VERB in role("No one lives in that castle.", "lives")!!)
        assertTrue(Role.VERB in role("It is an animal that uses tools.", "uses")!!)
        assertTrue(Role.VERB in role("My children refuse to sleep.", "refuse")!!)
        assertTrue(Role.PAST in role("I have never read that story.", "read")!!)
        assertTrue(Role.VERB in role("You'd better rewrite it.", "rewrite")!!)
        assertNull("either may be meant", role("I read about it on the internet.", "read"))
        assertNull(role("How many letters does a teacher project?", "project"))
    }

    /** Written for people to go through: what was decided in every sentence of the app that has such a word. */
    @Test
    fun decisions() {
        val out = StringBuilder()
        // Other sentences may be given, to see how the rules do where nobody has corrected them.
        val lines = System.getenv("LINGO_FRESH")?.let { File(it).readLines() } ?: (TestData.bank.sentences.map { it.english } + TestData.book.situations.flatMap { it.lines })
        var many = 0
        var told = 0
        for (text in lines) {
            val all = words(text)
            all.forEachIndexed { i, m ->
                val options = book.readings(m.value)
                if (options.map { it.said }.distinct().size < 2) return@forEachIndexed
                many++
                val r = book.inSentence(all.map { it.value }, i) { k -> text.substring(all[k].range.last + 1, all[k + 1].range.first).isNotBlank() }
                if (r != null) told++
                out.append("${m.value.lowercase()}\t${r?.roles?.joinToString("+") ?: "-"}\t${r?.said ?: "-"}\t$text\n")
            }
        }
        File("build").mkdirs()
        File("build/homographs.tsv").writeText(out.toString())
        println("$told of $many homographs in ${lines.size} sentences are told by their neighbours")
    }
}
