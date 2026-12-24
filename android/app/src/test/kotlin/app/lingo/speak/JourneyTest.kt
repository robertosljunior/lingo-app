package app.lingo.speak

import app.lingo.core.grammar.GrammarIssue
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.LessonFlow
import app.lingo.core.learning.PlanItem
import app.lingo.core.learning.Setting
import app.lingo.core.learning.StepKind
import app.lingo.core.learning.StepResult
import app.lingo.core.scenario.GroupScene
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.Study
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 95. Twenty days of somebody who uses the app: a call, a lesson and what is due, twelve turns each day, with everything kept in
 * the database as on a phone. It counts what that person meets again.
 *
 * What the app shows or says is one turn. A turn is "again" when the very same text was met on an earlier day. Meeting a review
 * again is the point of a review, so reviews are counted apart. The seeds are fixed, the clock moves a day at a time.
 */
@RunWith(RobolectricTestRunner::class)
class JourneyTest {
    private var now = LocalDateTime.of(2027, 1, 4, 19, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** What learners say, some of it wrong in the ways of Brazilians. */
    private val answers = listOf(
        "I think it is a good idea for me", "Yes, please, with a little milk", "I have twenty five years and I live in Brazil", "Can you repeat, please?", "No, thank you, not today", "How much is it?",
        "I go there yesterday with my son", "It is very important for me", "I am agree with you", "What do you recommend?", "I would like the blue one", "She don't like it", "Maybe tomorrow in the morning",
        "I am looking for something cheap", "Because my work is far from here", "I have hungry now", "We are here since Monday", "Is there a bus?", "I need more time to think", "That sounds great",
    )

    private class Met(val day: Int, val kind: String, val text: String)

    private fun journey(child: Boolean, level: Double, seed: Int): List<Met> = runBlocking {
        val r = Random(seed)
        val study = Study(kit.dao, kit.settings, kit.knowledge, File(kit.app.cacheDir, "journey").apply { mkdirs() }, { work -> work() }) { now }
        val p = newProfile(if (child) "Leo" else "Ana", child, level)
        val met = ArrayList<Met>()
        for (day in 1..20) {
            var turns = 0
            fun meet(kind: String, text: String) {
                met += Met(day, kind, text)
                turns++
            }
            // The call comes first, as on the first screen: six turns of the other side.
            val s = study.plan(p).filterIsInstance<PlanItem.Call>().first().scenario
            val id = study.startCall(p, s)
            var at = 0
            val said = answers.shuffled(r).take(6)
            val group: GroupTalk? = kit.knowledge.groups[s.situation.id]?.let { g: GroupScene -> GroupTalk(g, s.cast, p.name, Random(seed + day), kit.knowledge.meaning) }
            val guided = if (group == null) GuidedTalk(s, p.name, Random(seed + day), kit.knowledge.situations.talk(s.situation.id), kit.knowledge.meaning) else null
            var line = group?.open()?.joinToString(" ") { it.text } ?: s.opener
            for (a in said) {
                meet("call", line)
                study.addTurn(id, at++, false, line)
                study.addTurn(id, at, true, a)
                val fixed = when { "have twenty" in a -> "I am twenty five years old and I live in Brazil"; "am agree" in a -> "I agree with you"; "go there yesterday" in a -> "I went there yesterday with my son"; "She don't" in a -> "She doesn't like it"; "have hungry" in a -> "I am hungry now"; "here since" in a -> "We have been here since Monday"; else -> a }
                val issue = listOf(GrammarIssue(if ("yesterday" in a) "grm.past" else "grm.other", a, fixed, 0, 1)).filter { fixed != a }
                study.saveJudgement(id, at++, assessed(kit, a, marks = 60 + r.nextInt(38), cut = if (r.nextInt(3) == 0) setOf(a.lowercase().split(' ').first { it.length > 1 }) else emptySet()), GrammarResult(a, fixed, issue))
                line = group?.answer(a)?.cues?.joinToString(" ") { it.text } ?: guided!!.answer(a).text
            }
            now += 5 * 60_000
            study.finishCall(p, id, listOf(true, false, r.nextBoolean()))
            // What is due comes next, up to three.
            val due = study.reviews(p, 3)
            if (due.isNotEmpty()) {
                val sitting = study.beginReviews(p)
                due.forEach { t ->
                    meet(if (t.row.kind == ReviewKind.USE) "review, new sentence" else "review", t.sentence)
                    study.reviewed(p, t, Attempt.Scored(if (r.nextInt(4) > 0) 90 else 45), null, sitting)
                }
                study.finishReviews(p, sitting, due.size, due.size * 3000L)
            }
            // And a lesson with the rest of the time.
            val lesson = study.plan(p).filterIsInstance<PlanItem.Lesson>().firstOrNull()
            if (lesson != null) {
                val m = lesson.moduleId?.let { study.module(it) } ?: study.lesson(p, lesson.skill, lesson.slips)
                val flow = LessonFlow(m, kit.knowledge.connected, Random(seed * 100 + day))
                val found = ArrayList<Evidence>()
                val scores = ArrayList<Int>()
                while (turns < 12) {
                    val step = flow.current ?: break
                    // Tapped away, never said.
                    if (step.kind != StepKind.MINI_CALL) meet("lesson", step.text)
                    val score = 55 + r.nextInt(43)
                    scores += score
                    found += EvidenceMaker.fromSpeech(assessed(kit, step.text, marks = score), Setting.READING, now)
                    flow.next(StepResult(score, step.text.split(' ').filter { it.length > 3 }.map { w -> w.lowercase().trim { !it.isLetter() } }.take(2)))
                }
                study.finishLesson(p, m, found, scores, 60_000, flow.sentencesSaid, now)
            }
            now += 86_400_000L
        }
        met
    }

    private fun count(title: String, met: List<Met>, least: Double) {
        val before = HashMap<String, Int>()
        var again = 0
        var fresh = 0
        val worst = HashMap<String, MutableSet<Int>>()
        for (m in met) {
            val day = before.getOrPut(m.text) { m.day }
            worst.getOrPut(m.text) { HashSet() } += m.day
            if (m.kind == "review") continue
            if (day < m.day) again++ else fresh++
        }
        val planned = met.count { it.kind == "review" }
        println("JOURNEY $title: ${met.size} turns in 20 days, ${met.map { it.text }.toSet().size} different texts; ${100 * fresh / (fresh + again)}% never met before that day, $again met again, $planned planned repetitions")
        worst.filter { it.value.size > 2 }.entries.sortedByDescending { it.value.size }.take(6).forEach { println("JOURNEY   on ${it.value.size} days: ${it.key.take(90)}") }
        assertTrue("$title: $fresh new, $again again", fresh >= least * (fresh + again))
        assertTrue("$title: something came on ${worst.values.maxOf { it.size }} days", worst.values.maxOf { it.size } <= 6)
    }

    @Test
    fun anAdult() = count("adult", journey(child = false, level = 2.4, seed = 7), 0.9)

    @Test
    fun aChild() = count("child", journey(child = true, level = 1.4, seed = 11), 0.9)
}
