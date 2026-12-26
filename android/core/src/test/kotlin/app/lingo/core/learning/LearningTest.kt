package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.IntonationResult
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.WordResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LearningTest {
    private val day = Memory.DAY
    private val t0 = 1_800_000_000_000L
    private fun factory(seed: Int = 1) = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed))

    private fun sound(p: Phone, v: SoundVerdict = SoundVerdict.GOOD, heard: Phone? = null, extra: SoundResult.ExtraVowel? = null) =
        SoundResult(p, p.ipa, 1, if (v == SoundVerdict.GOOD) 95 else 20, v, v != SoundVerdict.GOOD, heard, extra, 0, 100)

    private fun word(w: String, vararg s: SoundResult) = WordResult(w, w, 80, s.toList(), "", 0, 500)

    private fun assessed(vararg w: WordResult, text: String = w.joinToString(" ") { it.word } + ".", ending: IntonationResult.Ending = IntonationResult.Ending.FALLING) =
        SpeechAssessment.Assessed(
            text, Strictness.NORMAL, w.toList(), SentenceScores(80, 80, 80, 80), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL),
            IntonationResult(6.0, -3.0, ending, true), 1.0, "test",
        )

    @Test
    fun brazilianHabitsAreRecognised() {
        fun id(w: WordResult, i: Int) = SoundDiagnosis.skillFor(w, i)?.id
        assertEquals("snd.th", id(word("think", sound(Phone.TH, SoundVerdict.WRONG, Phone.S), sound(Phone.IH), sound(Phone.NG), sound(Phone.K)), 0))
        assertEquals("snd.ti", id(word("tea", sound(Phone.T, SoundVerdict.WRONG, Phone.CH), sound(Phone.IY)), 0))
        assertEquals("snd.extra_vowel", id(word("school", sound(Phone.S, extra = SoundResult.ExtraVowel.BEFORE), sound(Phone.K), sound(Phone.UW), sound(Phone.L)), 0))
        assertEquals("snd.final_cons", id(word("cold", sound(Phone.K), sound(Phone.OW), sound(Phone.L), sound(Phone.D, SoundVerdict.MISSING)), 3))
        assertEquals("snd.nasal_end", id(word("song", sound(Phone.S), sound(Phone.AA), sound(Phone.NG, SoundVerdict.MISSING)), 2))
        assertEquals("snd.final_l", id(word("feel", sound(Phone.F), sound(Phone.IY), sound(Phone.L, SoundVerdict.MISSING)), 2))
        assertEquals("snd.ed", id(word("worked", sound(Phone.W), sound(Phone.ER), sound(Phone.K), sound(Phone.T, SoundVerdict.MISSING)), 3))
        assertEquals("snd.r", id(word("red", sound(Phone.R, SoundVerdict.WRONG, Phone.HH), sound(Phone.EH), sound(Phone.D)), 0))
        assertNull(id(word("red", sound(Phone.R), sound(Phone.EH), sound(Phone.D)), 0))
    }

    @Test
    fun messagesOnlyClaimWhatWasMeasured() {
        val w = word("think", sound(Phone.TH, SoundVerdict.WRONG, Phone.S), sound(Phone.IH, SoundVerdict.WRONG), sound(Phone.NG), sound(Phone.K))
        val i = SoundDiagnosis.issues(w)
        assertTrue(i[0].message.contains("soou como /s/"))
        assertTrue(i[1].message.contains("não ficou claro"))
    }

    @Test
    fun yesNoQuestionsShouldRise() {
        val w = Array(4) { word("you", sound(Phone.Y), sound(Phone.UW)) }
        fun ids(text: String, e: IntonationResult.Ending) = SoundDiagnosis.melody(assessed(*w, text = text, ending = e)).filter { it.value == SoundDiagnosis.Reading.OFF }.keys
        assertTrue("mel.question" in ids("Are you coming home?", IntonationResult.Ending.FALLING))
        assertFalse("mel.question" in ids("Where are you going?", IntonationResult.Ending.FALLING))
        assertFalse("mel.question" in ids("Are you coming home?", IntonationResult.Ending.RISING))
    }

    @Test
    fun evidenceBuildsAPictureAndFades() {
        val m = LearnerModel()
        val bad = assessed(
            word("think", sound(Phone.TH, SoundVerdict.WRONG, Phone.S), sound(Phone.IH), sound(Phone.NG), sound(Phone.K)),
            word("red", sound(Phone.R), sound(Phone.EH), sound(Phone.D)),
        )
        repeat(6) { m.addAll(EvidenceMaker.fromSpeech(bad, Setting.CONVERSATION, t0 + it)) }
        val need = m.needs(t0 + 10).first()
        assertEquals("snd.th", need.skill.id)
        assertEquals(6, need.state.slips)
        assertTrue(m["snd.th"].mastery < 0.45)
        assertTrue(m["snd.r"].mastery > 0.8)
        // Practice brings it back, and time makes old mistakes weigh less.
        val before = m["snd.th"].mastery
        repeat(25) { m.add(Evidence("snd.th", 1.0, 0.6, Setting.CONVERSATION, t0 + 3 * day + it)) }
        assertTrue(m["snd.th"].mastery > before + 0.25)
        assertTrue(m["snd.th"].faded(t0 + 90 * day).certainty < m["snd.th"].certainty)
    }

    @Test
    fun nothingIsInventedWithoutAMeasurement() {
        assertTrue(EvidenceMaker.fromSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.NOISY), Setting.CONVERSATION, t0).isEmpty())
        assertTrue(LearnerModel().needs(t0).isEmpty())
        assertNull(LearnerModel().area(SkillArea.SOUNDS))
        assertNull(LevelEstimator.fromConversation(LevelEstimator.Sample(10, 120, 0, 90, 90, 0.2, 5.0)))
    }

    @Test
    fun everySkillProducesAUsefulLesson() {
        for (s in Skills.all) for (kid in listOf(false, true)) for (seed in 0..4) {
            val m = factory(seed).create(ModuleFactory.Request(s, 2.0, kid, t0, listOf(OwnExample("I have hungry now", "I am hungry now")), slips = 3))
            assertTrue("${s.id} ${m.steps.size}", m.steps.size >= 6)
            assertTrue(s.id, m.steps.any { it.kind == StepKind.LEARN })
            assertEquals(s.id, StepKind.MINI_CALL, m.steps.last().kind)
            assertTrue("${s.id} ${m.shape} uses real sentences", m.steps.count { it.sentenceId != null } >= 2)
            m.steps.filter { it.kind == StepKind.LISTEN_PICK }.forEach { assertTrue(it.answer in it.options && it.options.toSet().size == 2 && ' ' in it.text) }
            m.steps.filter { it.kind == StepKind.LINKED }.forEach { assertTrue(it.text, it.spoken!!.replace('‿', ' ').replace(" | ", " ") == it.text && '‿' in it.spoken!!) }
            m.steps.filter { it.kind == StepKind.GAP }.forEach {
                assertTrue(it.options.single().contains("____"))
                assertEquals(it.text, it.options.single().replace("____", it.answer!!))
            }
            assertTrue(m.title.isNotBlank() && m.reason.isNotBlank())
        }
    }

    @Test
    fun soundLessonsTrainTheirSound() {
        for (s in Skills.sounds.filter { it.phones.size == 1 }) for (seed in 0..3) {
            val said = factory(seed).create(ModuleFactory.Request(s, 2.5, false, t0, slips = 2)).steps.filter { it.sentenceId != null }
            val hit = said.count { x ->
                app.lingo.core.speech.SpokenText.words(x.text).any { w -> TestData.lexicon.find(w)?.pronunciations?.any { p -> p.sounds.any { it.phone == s.phones[0] } } == true }
            }
            assertTrue("${s.id} $hit of ${said.size}", hit == said.size)
        }
    }

    /** Plan target: at least 200 different texts in 240 activities. */
    @Test
    fun practiceDoesNotGoRoundInCircles() {
        val seen = HashSet<Int>()
        val texts = ArrayList<String>()
        val f = factory(8)
        val order = Skills.all.shuffled(Random(2))
        var i = 0
        while (texts.size < 240) {
            val m = f.create(ModuleFactory.Request(order[i++ % order.size], 2.5, false, t0 + i, slips = 2, seenSentences = seen))
            m.steps.mapNotNull { it.sentenceId }.forEach { seen += it }
            texts += m.steps.filter { it.sentenceId != null }.map { it.text }
        }
        val distinct = texts.take(240).toSet().size
        println("distinct texts in 240 activities: $distinct")
        // Some repetition is wanted: a sentence just learned comes back once at natural speed.
        assertTrue("$distinct", distinct >= 215)
        // The same lesson a month later has other sentences.
        val s = Skills["snd.th"]!!
        val a = f.create(ModuleFactory.Request(s, 2.0, false, t0, seenSentences = seen))
        val b = f.create(ModuleFactory.Request(s, 2.0, false, t0 + 1, seenSentences = seen + a.steps.mapNotNull { it.sentenceId }))
        assertTrue(a.steps.mapNotNull { it.sentenceId }.intersect(b.steps.mapNotNull { it.sentenceId }.toSet()).isEmpty())
    }

    @Test
    fun childrenGetChildSafeSentences() {
        val safe = TestData.bank.sentences.filter { it.kidSafe }.map { it.id }.toSet()
        for (s in Skills.all) factory(3).create(ModuleFactory.Request(s, 1.5, true, t0, slips = 1)).steps.mapNotNull { it.sentenceId }.forEach { assertTrue(it in safe) }
    }

    @Test
    fun memoryIntervalsGrowAndCollapse() {
        var m = Memory().review(Recall.GOOD, t0)
        val gaps = ArrayList<Long>()
        repeat(5) {
            gaps += (m.dueMillis - m.lastMillis) / day
            m = m.review(Recall.GOOD, m.dueMillis)
        }
        println("review gaps in days: $gaps")
        assertTrue(gaps.zipWithNext().all { (a, b) -> b > a })
        assertTrue(gaps[0] in 2..5 && gaps[4] > 60)
        val lapsed = m.review(Recall.FORGOT, m.dueMillis)
        assertTrue(lapsed.stability < m.stability / 3)
        assertEquals(1, lapsed.lapses)
        assertEquals(0.9, Memory().review(Recall.EASY, t0).let { it.recallChance(t0 + (it.stability * day).toLong()) }, 1e-3)
    }

    @Test
    fun levelMovesSlowlyAndInTheRightDirection() {
        val beginner = LevelEstimator.fromConversation(LevelEstimator.Sample(60, 55, 9, 55, 50, 0.05, 4.0))!!
        val middle = LevelEstimator.fromConversation(LevelEstimator.Sample(200, 100, 9, 75, 75, 0.14, 9.0))!!
        val fluent = LevelEstimator.fromConversation(LevelEstimator.Sample(400, 150, 1, 93, 95, 0.27, 14.0))!!
        println("levels $beginner $middle $fluent")
        assertTrue(beginner < 2.3 && middle in 2.6..4.2 && fluent > 4.6)
        assertTrue(LevelEstimator.update(3.0, 1.0, 40) > 2.7)
    }

    @Test
    fun answersAreCheckedByWords() {
        assertTrue(SpokenAnswer.compare("She works here.", "she works here", "works").ok)
        assertFalse(SpokenAnswer.compare("She works here.", "she work here", "works").ok)
        val c = SpokenAnswer.compare("I would like a glass of water.", "I'd like glass of cold water")
        assertEquals(listOf("a"), c.missing)
        assertEquals(listOf("cold"), c.extra)
        assertTrue(SpokenAnswer.compare("I am not sure.", "I'm not sure").matched == 1.0)
    }

    @Test
    fun streaksForgiveToday() {
        assertEquals(3, Streak.current(listOf(10, 11, 12), 13))
        assertEquals(0, Streak.current(listOf(10, 11, 12), 14))
        assertEquals(4, Streak.current(listOf(10, 11, 12, 13), 13))
        assertEquals(3, Streak.best(listOf(1, 2, 3, 7, 8)))
    }

    @Test
    fun ranksAndBadgesMakeSense() {
        assertEquals(Rank.TOURIST, Rank.of(0))
        assertEquals(Rank.CITIZEN, Rank.of(1_000_000))
        assertTrue(Rank.entries.zipWithNext().all { (a, b) -> a.fromXp < b.fromXp })
        assertTrue(Xp.forCall(300, 12, 3, true) > Xp.forCall(300, 12, 3, false))
        assertEquals(Badges.all.size, Badges.all.map { it.id }.toSet().size)
    }

    @Test
    fun theDayStartsWithTalking() {
        val call = ScenarioFactory(TestData.book, Random(1)).next(PlayerContext(2.0, false))
        assertEquals(1, DayPlanner.plan(10, call, emptyList(), emptyMap(), 0, firstTime = true).size)
        val m = LearnerModel()
        listOf("snd.th", "grm.sva", "grm.past", "snd.r").forEach { id -> repeat(4) { m.add(Evidence(id, 0.0, 0.9, Setting.CONVERSATION, t0)) } }
        val plan = DayPlanner.plan(20, call, m.needs(t0), emptyMap(), 6, firstTime = false)
        assertTrue(plan[0] is PlanItem.Review && plan[1] is PlanItem.Call && plan.count { it is PlanItem.Lesson } in 1..3)
        // Nobody hears where the learner puts the force of a word, so it never goes wrong, and is offered all the same: once, last, and where there is room.
        val strong = Skills["mel.stress"]!!
        fun lessons(m: LearnerModel) = DayPlanner.plan(20, call, m.needs(t0), mapOf("mel.stress" to "waiting"), 6, firstTime = false, unheard = strong).filterIsInstance<PlanItem.Lesson>()
        assertEquals(listOf("mel.stress"), lessons(LearnerModel()).map { it.skill.id })
        assertEquals("waiting", lessons(LearnerModel()).single().moduleId)
        assertTrue(lessons(m).size <= 3 && lessons(m).count { it.skill === strong } <= 1)
        val one = LearnerModel().also { x -> repeat(4) { x.add(Evidence("snd.th", 0.0, 0.9, Setting.CONVERSATION, t0)) } }
        assertEquals("ten minutes hold a call and one lesson, not two", listOf("snd.th"), DayPlanner.plan(10, call, one.needs(t0), emptyMap(), 0, firstTime = false, unheard = strong).filterIsInstance<PlanItem.Lesson>().map { it.skill.id })
        assertEquals("the first call comes before any lesson", 1, DayPlanner.plan(10, call, emptyList(), emptyMap(), 0, firstTime = true, unheard = strong).size)
    }
}
