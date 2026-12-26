package app.lingo.speak

import app.lingo.core.learning.Approved
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Skills
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.people.People
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.speak.data.EvidenceRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study.Companion.speech
import app.lingo.speak.talk.Booth
import app.lingo.speak.talk.Take
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The list of what may be corrected, from the judge to the lesson, the report and the review, and the way back (P1-08). */
@RunWith(RobolectricTestRunner::class)
class OnlyWhatPassedTest {
    private lateinit var ana: Profile
    private val four = listOf("I bought a red cup at the market yesterday morning.", "My friend found a small cat in the old garden.", "She kept the gift at home for her little sister.", "We slept a lot last night because it was cold.")
    private val cut = setOf("cup", "found", "kept", "gift", "slept", "last")

    @Before
    fun someone() {
        ana = runBlocking { newProfile() }
        kit.knowledge.approved = Approved.TODAY
    }

    @After
    fun asItWas() {
        kit.knowledge.approved = Approved.TODAY
    }

    /** As after an exam that the endings of words did not pass. */
    private fun without(skill: String): Approved {
        fun ids(s: Setting) = (Approved.TODAY.of(s) - skill).joinToString { "\"$it\"" }
        return Approved.parse("""{"version": 1, "name": "test", "held": "2027-03-01 0123456789abcdef", "reading": [${ids(Setting.READING)}], "talk": [${ids(Setting.CONVERSATION)}]}""")
    }

    private fun call(): Long = runBlocking { pretendCall(ana, kit.knowledge.situations.situations.first().id, "olivia", *four.map { "And then?" to Said(it, 40, cut) }.toTypedArray()) }
    private fun evidence(call: Long): List<EvidenceRow> = runBlocking { kit.dao.evidenceOf(call) }
    private fun told(call: Long) = runBlocking { kit.dao.turns(call) }.mapNotNull { it.speech() as? SpeechAssessment.Assessed }.flatMap { it.words }
    private fun reviews() = runBlocking { kit.dao.allReviews(ana.id) }

    /** Every line that a call left behind. */
    private fun history(call: Long) = runBlocking { listOf(kit.dao.session(call), kit.dao.turns(call), kit.dao.evidenceOf(call)) }.toString()

    @Test
    fun theAppShipsTodaysList() {
        kit.knowledge.javaClass.getDeclaredField("list").apply { isAccessible = true }.set(kit.knowledge, null)
        val app = kit.knowledge.approved
        assertNull("P1-07 was not held", app.held)
        for (s in Setting.entries) assertEquals(Approved.TODAY.of(s), app.of(s))
    }

    @Test
    fun whatDidNotPassReachesNothingAndGoingBackTouchesNoHistory() {
        val first = call()
        assertTrue(evidence(first).any { it.skillId == "snd.final_cons" && it.outcome < .5 })
        assertTrue("hard words come back", reviews().isNotEmpty())
        val history = history(first)
        val waiting = reviews()

        kit.knowledge.approved = without("snd.final_cons")
        val second = call()
        assertTrue("neither bad news nor good", evidence(second).none { it.skillId == "snd.final_cons" })
        assertTrue("the report says nothing", told(second).flatMap(SoundDiagnosis::issues).none { it.skill.id == "snd.final_cons" })
        assertTrue("nor does it show a red word without a reason", told(second).filter { it.word in cut }.all { it.score == null })
        assertEquals("nothing else comes back", waiting, reviews())
        assertEquals("what was kept stays as it was", history, history(first))

        kit.knowledge.approved = Approved.TODAY
        val third = call()
        fun shape(call: Long) = evidence(call).map { listOf(it.skillId, it.outcome, it.weight, it.said, it.sentence) }
        assertEquals("the judge of before is back", shape(first), shape(third))
        assertEquals(history, history(first))
        assertTrue("and what was told meanwhile stays as it was told", told(second).filter { it.word in cut }.all { it.score == null })
    }

    /** The same door in front of a lesson: what is weak, what there is to tell, and what is remembered. */
    @Test
    fun aLessonTellsOnlyWhatPassed() {
        val m = runBlocking { kit.study.lesson(ana, Skills["snd.th"]!!) }
        var began = 1000L
        fun attempt(): Pair<Take, List<EvidenceRow>> = runBlocking {
            kit.senses = PretendSenses(kit, Said(four[0], 40, setOf("cup")))
            val booth = Booth(kit, ana)
            try {
                val t = booth.take(four[0])!!
                val before = kit.dao.allEvidence(ana.id).map { it.id }.toSet()
                kit.study.finishLesson(ana, m, booth.evidence(t, Setting.READING), listOfNotNull(t.score), 3000, emptySet(), began++)
                t to kit.dao.allEvidence(ana.id).filter { it.id !in before }
            } finally {
                booth.close()
            }
        }
        val (t, learned) = attempt()
        assertTrue("cup" in t.weak && learned.any { it.skillId == "snd.final_cons" && it.outcome < .5 })
        val a = t.assessed!!
        val cup = a.words.indexOfFirst { it.word == "cup" }
        // An example by somebody who says it right, and then the same ending in a sentence she has not met.
        assertNotNull(kit.saying.example(People["olivia"], a.text, false))
        val s = runBlocking { kit.study.elsewhere(ana, SoundDiagnosis.issues(a.words[cup]).first()) }!!
        assertFalse(s.english, "cup" in SpokenText.words(s.english).map { it.lowercase() })
        assertFalse("not met yet", s.id in runBlocking { kit.dao.seen(ana.id) })

        kit.knowledge.approved = without("snd.final_cons")
        val (quiet, rest) = attempt()
        assertTrue("neither bad news nor good is remembered", rest.isNotEmpty() && rest.none { it.skillId == "snd.final_cons" })
        assertFalse("cup" in quiet.weak)
        assertTrue(SoundDiagnosis.issues(quiet.assessed!!.words[cup]).isEmpty())
        assertTrue("what was a slip before makes no lesson now", runBlocking { kit.study.needs(ana) }.none { it.skill.id == "snd.final_cons" })
    }
}
