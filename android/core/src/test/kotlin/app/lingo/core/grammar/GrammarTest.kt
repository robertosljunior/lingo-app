package app.lingo.core.grammar

import app.lingo.core.TestData
import app.lingo.core.learning.Skills
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrammarTest {
    private val pairs = TestData.grammarPairs

    private fun same(a: String, b: String) =
        SpokenGrammar.words(a).flatMap(SpokenGrammar::canonical) == SpokenGrammar.words(b).flatMap(SpokenGrammar::canonical)

    @Test
    fun ownRulesNeverTouchCorrectSentences() {
        val right = pairs.filter { it.type == "ok" }.map { it.wrong } + pairs.flatMap { it.right } + TestData.bank.sentences.map { it.english }
        val hurt = right.mapNotNull { s ->
            val c = SpokenGrammar.clean(s)
            BrazilianHabits.apply(c).takeIf { it.second.isNotEmpty() }?.let { "$s => ${it.first}" }
        }
        println("own rules changed ${hurt.size} of ${right.size} correct sentences")
        hurt.take(40).forEach(::println)
        assertTrue("${hurt.size}", hurt.size <= right.size / 1000)
    }

    @Test
    fun ownRulesFixWhatTheCorrectorMisses() {
        val must = listOf(
            "My son has ten years." to "My son is ten years old.",
            "What means this word?" to "What does this word mean?",
            "Can you explain me this?" to "Can you explain this to me?",
            "I lost the bus this morning." to "I missed the bus this morning.",
            "Can you borrow me your pen?" to "Can you lend me your pen?",
            "The car of my father is blue." to "My father's car is blue.",
            "I am knowing the answer." to "I know the answer.",
            "She said me the truth." to "She told me the truth.",
            "He told that he was tired." to "He said that he was tired.",
            "I am used to wake up early." to "I am used to waking up early.",
            "In my city have a big park." to "In my city, there is a big park.",
            "I don't know where is the station." to "I don't know where the station is.",
        )
        for ((wrong, right) in must) assertTrue("$wrong => ${BrazilianHabits.apply(wrong).first}", same(right, BrazilianHabits.apply(wrong).first))
    }

    @Test
    fun namesTheRuleBehindTheMistake() {
        val expected = mapOf(
            "subject_missing" to setOf("subject"), "there_is" to setOf("there_is"), "age_have" to setOf("be_have"), "sva" to setOf("sva", "negative"),
            "aux_question" to setOf("question"), "aux_negative" to setOf("negative"), "past_tense" to setOf("past"), "present_perfect" to setOf("perfect", "since_for", "past"),
            "since_for" to setOf("since_for", "perfect"), "article_missing" to setOf("article"), "article_extra" to setOf("article"), "article_a_an" to setOf("article"),
            "preposition" to setOf("prep", "prep_time", "verb_to"), "word_order" to setOf("order", "embedded"), "plural" to setOf("plural", "countable"),
            "countable" to setOf("countable"), "much_many" to setOf("much_many"), "gerund_inf" to setOf("verb_to", "prep"), "modal" to setOf("modal"),
            "verb_pattern" to setOf("want_you", "say_tell"), "make_do" to setOf("make_do"), "lexical" to setOf("word_choice"), "comparative" to setOf("compare"),
            "pronoun" to setOf("pronoun"), "possessive" to setOf("possessive", "pronoun"), "adverb" to setOf("adverb"), "participle_adj" to setOf("ed_ing"),
            "future" to setOf("future", "modal"), "progressive" to setOf("ing_now", "question", "order"), "conditional" to setOf("conditional", "perfect"),
            "relative" to setOf("embedded"), "be_state" to setOf("be_have", "sva", "ing_now", "word_choice", "prep"),
        )
        var right = 0
        var total = 0
        for (p in pairs.filter { it.type in expected && it.right.isNotEmpty() }) {
            val fix = p.right.first()
            val (patched, fired) = BrazilianHabits.apply(p.wrong)
            val issues = GrammarDiff.issues(p.wrong, fix, if (same(patched, fix)) fired else emptyList())
            assertTrue(p.wrong, issues.isNotEmpty())
            issues.forEach { assertNotNull(it.skillId, Skills[it.skillId]) }
            total++
            val got = issues.map { it.skillId.removePrefix("grm.") }
            if (got.any { it in expected.getValue(p.type) }) right++ else println("${p.type}: ${p.wrong} -> $fix  named $got")
        }
        println("rule named correctly for $right of $total")
        assertTrue("$right of $total", right >= total * 0.85)
    }

    @Serializable
    private class Checked(val text: String, val ids: List<Int>, val out: List<Int>, val fixed: String)

    private val checked = Json.decodeFromString<List<Checked>>(javaClass.getResource("/grammar-check.json")!!.readText())

    @Test
    fun tokenizerMatchesTheOriginalLibrary() {
        val t = PieceTokenizer.load(TestData.asset("grammar-vocab.tsv").readText())
        for (c in checked) {
            assertEquals(c.text, c.ids, t.encode(PieceTokenizer.PREFIX + c.text).toList() + PieceTokenizer.END)
            assertEquals(c.fixed, t.decode(c.out.toIntArray()))
        }
        assertEquals("olá 🐉", listOf(2), t.encode("🐉🐉").toList().filter { it == 2 })
    }

    /** The real corrector's answers, recorded in the laboratory, through the whole checker. */
    @Test
    fun rulesAndCorrectorTogether() = runBlocking {
        val answers = checked.associate { it.text to it.fixed }
        val checker = GrammarChecker { answers[it] ?: it }
        val errors = pairs.filter { it.type != "ok" }
        val fixed = errors.count { p -> checker.check(p.wrong).let { r -> p.right.any { same(it, r.corrected) } } }
        val alarms = (pairs.filter { it.type == "ok" }.map { it.wrong } + checked.drop(pairs.size).map { it.text }).count { !checker.check(it).isCorrect }
        println("fixed $fixed of ${errors.size}; false alarms $alarms of ${pairs.count { it.type == "ok" } + checked.size - pairs.size}")
        assertTrue("$fixed", fixed >= 128)
    }

    @Test
    fun speechIsNotPunished() {
        assertEquals("I want to go home", SpokenGrammar.clean("Um, I I want to to go uh home"))
        assertTrue(GrammarDiff.issues("I'm gonna call you", "I am going to call you.").isEmpty())
        assertTrue(GrammarDiff.issues("i cant swim", "I cant swim!").isEmpty())
        assertEquals("very very good", SpokenGrammar.clean("very very good"))
    }

    @Test
    fun checkerCombinesBothAndDistrustsWildRewrites() = runBlocking {
        val fixed = GrammarChecker { it.replace("She work", "She works") }.check("She work with the car of my father.")
        assertEquals("She works with my father's car.", fixed.corrected)
        assertEquals(setOf("grm.sva", "grm.possessive"), fixed.issues.map { it.skillId }.toSet())
        val wild = GrammarChecker { "Completely different words that nobody has ever said before." }.check("I like my new house very much.")
        assertTrue(wild.isCorrect)
        val broken = GrammarChecker { error("model died") }.check("I am knowing the answer.")
        assertEquals("I know the answer.", broken.corrected)
    }
}
