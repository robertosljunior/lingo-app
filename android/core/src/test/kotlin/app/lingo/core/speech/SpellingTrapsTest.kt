package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.content.SentenceBank
import app.lingo.core.learning.ModuleFactory
import app.lingo.core.learning.Skills
import app.lingo.core.learning.StepKind
import app.lingo.core.speech.Phone.*
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is taught about letters is true of every word it is taught with: the dictionary decides, not the list. */
class SpellingTrapsTest {
    private fun ways(w: String) = TestData.lexicon.find(w)!!.pronunciations.map { p -> p.sounds }
    private fun trap(id: String) = SpellingTraps.all.single { it.id == id }

    /** Every way of the dictionary to say each of these words. */
    private fun all(id: String, what: String, holds: (List<Sound>) -> Boolean) {
        for (w in trap(id).words) for (s in ways(w)) assertTrue("$id, $what: $w ${s.map { it.symbol }}", holds(s))
    }

    /** At least one way: for some words the dictionary knows a second one that nobody has to learn. */
    private fun one(id: String, what: String, holds: (List<Sound>) -> Boolean) {
        for (w in trap(id).words) assertTrue("$id, $what: $w ${ways(w).map { s -> s.map { it.symbol } }}", ways(w).any(holds))
    }

    private fun List<Sound>.has(p: Phone) = any { it.phone == p }

    @Test
    fun aLetterThatIsOnlyOnPaperIsNowhereInTheSounds() {
        all("l", "no L") { !it.has(L) }
        all("b", "no B after M, none before T") { s -> s.zipWithNext().none { (a, b) -> a.phone == M && b.phone == B || a.phone == B && b.phone == T } }
        all("k", "begins with N") { it.first().phone == N }
        all("w", "no W") { !it.has(W) }
        one("t", "no T") { !it.has(T) }
        all("g", "no G") { !it.has(G) }
        all("p", "no P before the rest") { s -> !s.has(P) }
        all("s mudo", "neither S nor Z") { !it.has(S) && !it.has(Z) }
        all("gu", "no W") { !it.has(W) }
        for (w in trap("h").words) assertTrue(w, ways(w).all { it.first().phone != HH && it.drop(1).none { s -> s.phone == HH } })
    }

    @Test
    fun theLettersSayWhatTheRuleSays() {
        one("au", "the sound of “author”") { it.has(AA) }
        all("au", "never “au”") { !it.has(AW) }
        for (id in listOf("ou", "o", "u")) one(id, "the strong vowel of “cup”") { s -> s.any { it.phone == AH && it.stress > 0 } }
        one("ate", "a weak ending") { s -> s.indices.any { i -> s[i].phone == T && i > 0 && s[i - 1].phone in setOf(AH, IH) && s[i - 1].stress <= 0 } }
        one("age", "a weak ending") { s -> s.indices.any { i -> s[i].phone == JH && i > 0 && s[i - 1].phone in setOf(AH, IH) && s[i - 1].stress <= 0 } }
        all("ous", "ends in a weak “us”") { s -> s.last().phone == S && s[s.size - 2].let { it.phone in setOf(AH, IH) && it.stress <= 0 } }
        one("s", "an S after a vowel, and no Z") { s -> !s.has(Z) && s.zipWithNext().any { (a, b) -> a.phone.isVowel && b.phone == S } }
        all("tion", "SH, a weak vowel and N") { s -> s.windowed(3).any { (a, b, c) -> a.phone in setOf(SH, CH) && b.phone in setOf(AH, IH) && b.stress <= 0 && c.phone == N } }
        one("ea", "the vowel of “bed”") { s -> s.any { it.phone == EH && it.stress > 0 } }
        one("ui", "one long “u”") { s -> s.any { it.phone == UW && it.stress > 0 } && !s.has(IH) }
        one("ei", "a long “i”") { s -> s.any { it.phone == IY && it.stress > 0 } }
    }

    @Test
    fun everyWordIsMetInTheSentences() {
        val said = TestData.bank.sentences.flatMapTo(HashSet()) { s -> SentenceBank.WORD.findAll(s.english.lowercase()).map { it.value } }
        assertEquals(emptyMap<String, List<String>>(), SpellingTraps.all.associate { t -> t.id to t.words.filter { it !in said } }.filterValues { it.isNotEmpty() })
        assertEquals("O L de “walk” não se fala.", SpellingTraps.of("Walk")!!.tip("walk"))
        assertEquals("“knife” começa no N: o K do começo não se fala.", SpellingTraps.of("knife")!!.tip("knife"))
        assertNull(SpellingTraps.of("table"))
        assertTrue(SpellingTraps.all.all { it.rule.endsWith(".") && it.tip("x").endsWith(".") })
    }

    /** One lesson is about one trap, in whole sentences and with more than one word. */
    @Test
    fun aLessonIsAboutOneTrap() {
        val seen = HashSet<String>()
        for (seed in 1..40) {
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(Skills["snd.letters"]!!, 2.5, seed % 4 == 0, 1L * seed))
            val taught = m.steps.filter { it.sentenceId != null || it.kind == StepKind.LEARN }
            val words = taught.flatMap { it.words }.map { it.lowercase() }
            assertTrue("$seed ${taught.map { it.text to it.words }}", taught.size >= 3 && taught.all { it.words.isNotEmpty() })
            val learn = m.steps.first { it.kind == StepKind.LEARN }
            val here = SpellingTraps.all.single { it.rule == learn.hint }
            assertTrue("$seed ${here.id}: $words", words.all { it in here.words } && words.toSet().size >= 2)
            assertFalse("a word is never the exercise", m.steps.any { it.kind == StepKind.WORDS || ' ' !in it.text && it.kind != StepKind.MINI_CALL })
            assertNotNull(m.steps.last { it.kind == StepKind.MINI_CALL })
            seen += here.id
        }
        assertTrue("$seen", seen.size >= 8)
        assertTrue("what Brazilians were counted doing comes most often", listOf("l", "ate", "ous").all { it in seen })
    }
}
