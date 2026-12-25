package app.lingo.core.floor

import app.lingo.core.TestData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What people choose, and what they only name. In docs/android-next/pos-0.5/respostas.tsv is every sentence that was misread once, and those of two exams that were
 * written by somebody who had not seen the code. How well unseen answers are understood was measured when nobody had seen them yet (P3-03), and not here.
 */
class ReadingTest {
    private class Row(val scene: String, val about: String, val heard: String, val plan: String, val answer: String)

    private fun question(scene: String, about: String): Question {
        val (id, what) = about.split(' ')
        return TestData.groups.scenes.first { it.situation.title == scene }.matters.first { it.id == id }.asks.first { it.about == what }
    }

    private fun rows(file: File): List<Row> = file.readLines().drop(1).filter { it.isNotBlank() }.map { l -> l.split('\t').let { Row(it[0], it[1], it[2], it[3], it[4]) } }

    /** @return right, left open where something was meant, and wrong */
    private fun judge(r: Row): String {
        val read = question(r.scene, r.about).read(r.heard)
        val plan = read.firstNotNullOfOrNull { it as? Decides }?.yes
        val answer = read.firstNotNullOfOrNull { it as? Settles }?.value
        val planFits = when (r.plan) {
            "sim" -> plan == true || plan == null && r.about in later
            "não" -> plan == false
            "aberto" -> plan == null
            "não é sim" -> plan != true
            "não é não" -> plan != false
            else -> true
        }
        val answerFits = r.answer == "tanto faz" || r.answer == (answer ?: "nenhuma")
        return if (planFits && answerFits) "right" else if (answer == null && plan == null) "open" else "wrong"
    }

    /** They were asked when the plan was agreed on already: it holds as long as nobody says no to it. */
    private val later = setOf("cabin day", "pilot date", "launch date", "party bring", "pet yes", "big count")

    private fun report(rows: List<Row>): Pair<Map<String, Int>, String> {
        val bad = StringBuilder()
        val n = rows.groupingBy { r ->
            judge(r).also { v -> if (v != "right") bad.append("$v\t${r.about}\t${r.heard}\tmeant ${r.plan}, ${r.answer}\tread ${question(r.scene, r.about).read(r.heard).joinToString { it.toString().substringAfter('(').removeSuffix(")") }}\n") }
        }.eachCount()
        return n to bad.toString()
    }

    /** Every two answers of every question, in the ways in which people choose one of them; and the same as an ear writes it that puts no commas. */
    @Test
    fun oneOfTwo() {
        val ways = listOf(
            "I like {a}, but I prefer {b}.", "{a} is good, but {b} is better.", "{a} is nice, but I'd rather take {b}.", "{a} is too expensive, so {b}.", "I had {a} last time, so {b}.", "{a}. No, {b}.", "{a}? No, {b}.", "{a}, sorry, {b}.",
            "What about {b}?", "How about {b}?", "Why not {b}?", "Not {a}, {b}.", "{b}, not {a}.", "I prefer {b} to {a}.", "I don't like {a}, so {b}.", "{b}, because {a} is boring.", "Let me think. {b}.", "For me is better {b}.", "I prefer {b} than {a}.",
            "Not {a}. Maybe {b}.", "{b}, please. {a} is nice too.", "I don't want {a}, I want {b}.", "Hmm, {b}, I think.", "{a} or {b}? {b}.", "{b} is cheaper than {a}, so {b}.", "Yes, but {b}.", "No, {b}, please.", "I'm not sure. Maybe {b}.",
        )
        val wrong = HashMap<String, Int>()
        val open = HashMap<String, Int>()
        val example = HashMap<String, String>()
        var all = 0
        val written = TestData.asset("groups.txt").readLines().filter { it.startsWith("%? ") }
        for (g in TestData.groups.scenes) for (q in g.matters.flatMap { it.asks }) {
            val line = written.first { it.substringAfter(": ").substringBefore(" => ").trim() == q.text }
            val words = line.substringAfter(" => ").split(" ; ").filter { "?" !in it }.map { it.substringBefore(":").split(",").first().trim() }.filter { it !in setOf("yes", "no", "another one", "nobody.") }
            fun thing(x: String) = if (x.endsWith("day") || x.startsWith("two") || x.startsWith("one") || x.startsWith("my ") || x.startsWith("next") || x.startsWith("in ") || x.startsWith("all ") || x in setOf("june", "july", "september", "everybody", "stay here", "home")) x.replaceFirstChar { it.uppercase() }.let { if (x.startsWith("stay") || x in setOf("home") || x.startsWith("in ")) x else it } else "the $x"
            fun value(s: String) = q.read(s).firstNotNullOfOrNull { (it as? Settles)?.value }
            for (a in words) for (b in words) if (a != b) {
                val meant = value(thing(b) + ".")
                assertTrue("${q.text}: ${thing(b)}", meant != null)
                for (w in ways) for (plain in listOf(false, true)) {
                    var said = w.replace("{a}", thing(a)).replace("{b}", thing(b)).replaceFirstChar { it.uppercase() }
                    if (plain) said = said.lowercase().replace(Regex("[.,?]"), "").replace(Regex(" +"), " ").trim()
                    val got = value(said)
                    all++
                    if (got == meant) continue
                    val k = if (plain) "$w (no commas)" else w
                    (if (got == null) open else wrong).merge(k, 1, Int::plus)
                    example.putIfAbsent(k + (got == null), "$said -> $got")
                }
            }
        }
        fun told(m: Map<String, Int>, isOpen: Boolean) = m.entries.sortedByDescending { it.value }.joinToString("\n") { "  ${it.value} ${it.key}: ${example[it.key + isOpen]}" }
        println("ONE OF TWO: $all, wrong ${wrong.values.sum()}, open ${open.values.sum()}\nwrong\n${told(wrong, false)}\nopen\n${told(open, true)}")
        assertTrue("${wrong.values.sum()} of $all\n${told(wrong, false)}", wrong.values.sum() <= all / 200)
        assertTrue("${open.values.sum()} of $all\n${told(open, true)}", open.values.sum() <= all / 20)
    }

    @Test
    fun whatWasChosen() {
        val rows = rows(File("../../docs/android-next/pos-0.5/respostas.tsv"))
        val (n, bad) = report(rows)
        println("READING: $n of ${rows.size}\n$bad")
        assertTrue(rows.size > 900)
        assertEquals(bad, emptyMap<String, Int>(), n - "right")
    }
}
