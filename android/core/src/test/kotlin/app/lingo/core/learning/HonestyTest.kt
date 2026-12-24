package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.grammar.GrammarIssue
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.IntonationResult
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.WordResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** What was not measured is not claimed, not taught and not remembered. Each case failed in version 0.2.1. */
class HonestyTest {
    private val t0 = 1_800_000_000_000L

    private fun sound(s: app.lingo.core.speech.Sound, v: SoundVerdict = SoundVerdict.GOOD, sure: Boolean = v != SoundVerdict.GOOD) = SoundResult(s.phone, s.symbol, s.stress, if (v == SoundVerdict.GOOD) 95 else 20, v, sure, startMs = 0, endMs = 50)

    /** A word that came out well, except the last sound when [end] says so. */
    private fun word(w: String, end: SoundVerdict = SoundVerdict.GOOD, sure: Boolean = true): WordResult {
        val s = TestData.lexicon.find(w)?.pronunciations?.first()?.sounds ?: Lexicon.pronunciation("B AA1").sounds
        return WordResult(w, w, 90, s.mapIndexed { i, x -> if (i == s.lastIndex) sound(x, end, end != SoundVerdict.GOOD && sure) else sound(x) }, "", 0, 500)
    }

    private fun said(text: String, intonation: IntonationResult? = null, score: Int = 89, wpm: Int = 120, words: List<WordResult> = SpokenText.words(text).map { word(it) }) = SpeechAssessment.Assessed(
        text, Strictness.NORMAL, words, SentenceScores(score, score, score, score), FluencyResult(4.0, wpm, 0, 0, 0.0, FluencyResult.Pace.NATURAL), intonation, 1.0, "test",
    )

    private fun turn(text: String, grammar: GrammarResult? = GrammarResult(text, text, emptyList()), score: Int = 80, wpm: Int = 120) = SpokenTurn(text, said(text, score = score, wpm = wpm), grammar)

    // -- 01 --------------------------------------------------------------------------------------

    @Test
    fun reviewingWithoutAMarkChangesNothing() {
        val m = Memory().review(Recall.GOOD, t0)
        for (a in listOf(Attempt.NotAssessed, Attempt.Skipped)) assertEquals(m, m.after(a, t0 + 3 * Memory.DAY))
        // The next valid try counts once, as if the silence had never happened.
        val now = t0 + 3 * Memory.DAY
        assertEquals(m.review(Recall.GOOD, now), m.after(Attempt.NotAssessed, now).after(Attempt.Scored(80), now))
        assertTrue(m.after(Attempt.Scored(60), now).difficulty > m.difficulty)
    }

    // -- 02 --------------------------------------------------------------------------------------

    /** Two mistakes, one of them found: "She have two dog in home". */
    private val half = GrammarResult("She have two dog in home", "She has two dog in home", listOf(GrammarIssue("grm.sva", "have", "has", 1, 2)), complete = false)

    @Test
    fun aHalfCorrectedSentenceIsNeverAModel() {
        assertNull(half.model)
        assertEquals("She works here.", GrammarResult("She work here", "She works here.", listOf(GrammarIssue("grm.sva", "work", "works", 1, 2))).model)
        assertNull("nothing to correct", GrammarResult("I like it", "I like it", emptyList()).model)

        val e = EvidenceMaker.fromGrammar(half, Setting.CONVERSATION, t0).single()
        assertEquals("what was found stays", "grm.sva" to 0.0, e.skillId to e.outcome)
        assertNull(e.better)
        val steps = (0 until 30).flatMap { seed ->
            ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(Skills["grm.sva"]!!, 2.0, false, t0, listOf(OwnExample(e.said!!, e.better)), 2)).steps
        }
        assertTrue(steps.none { "two dog in" in it.text })
    }

    // -- 03 --------------------------------------------------------------------------------------

    private val target = "She works here every single day."
    private val judge = KeyWord(TestData.lexicon)

    private fun verdict(heard: String, end: SoundVerdict, sure: Boolean = true, key: String = "works", of: String = target): KeyWord.Verdict {
        val c = SpokenAnswer.compare(of, heard, key)
        return judge.judge(key, c, said(of, words = SpokenText.words(of).map { if (it.equals(key, true)) word(it, end, sure) else word(it) }))
    }

    @Test
    fun fiveGoodWordsDoNotSolveTheGap() {
        assertEquals(KeyWord.Verdict.SAID, verdict("She works here every single day", SoundVerdict.GOOD))
        assertEquals(KeyWord.Verdict.MISSED, verdict("She work here every single day", SoundVerdict.MISSING))
        // The words and the sounds disagree: ask, do not guess.
        assertEquals(KeyWord.Verdict.UNSURE, verdict("She work here every single day", SoundVerdict.GOOD))
        assertEquals(KeyWord.Verdict.UNSURE, verdict("She works here every single day", SoundVerdict.MISSING))
        assertEquals("a weak doubt is not enough to doubt the words", KeyWord.Verdict.SAID, verdict("She works here every single day", SoundVerdict.MISSING, sure = false))
        // Another word altogether.
        assertEquals(KeyWord.Verdict.MISSED, verdict("Yesterday I go home", SoundVerdict.MISSING, key = "went", of = "Yesterday I went home."))
        assertEquals("nothing to listen to", KeyWord.Verdict.MISSED, judge.judge("works", SpokenAnswer.compare(target, "She work here", "works"), null))

        val c = SpokenAnswer.compare(target, "She work here every single day", "works")
        assertEquals("work", c.instead)
        assertEquals(1, c.keyAt)
        assertFalse(c.hasKey)
        // The word said somewhere else does not count, and a word said twice is looked for in its own place.
        assertFalse(SpokenAnswer.compare("It works because she works hard.", "It works because she work hard", "works", place = 4).hasKey)
        assertTrue(SpokenAnswer.compare("I don't like it.", "I do not like it", "don't").hasKey)
    }

    @Test
    fun aGoodSoundDoesNotPassTheWrongForm() {
        val speech = ConnectedSpeech(TestData.lexicon)
        var tested = 0
        for (seed in 0 until 30) {
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(Skills["grm.sva"]!!, 2.0, false, t0, slips = 2))
            val f = LessonFlow(m, speech, Random(seed))
            while (f.current != null && f.current!!.kind != StepKind.GAP) f.next(StepResult(90))
            val gap = f.current ?: continue
            tested++
            val again = f.next(StepResult(score = 95, key = KeyWord.Verdict.MISSED))
            assertEquals("the same gap comes back", gap.text, again?.text)
            assertTrue(gap.answer!! in f.remark!!)
            assertTrue("solved at the second try", f.next(StepResult(score = 60, key = KeyWord.Verdict.SAID))?.let { it.kind != StepKind.GAP || it.text != gap.text } != false)
        }
        assertTrue("$tested", tested > 10)
    }

    // -- 05 --------------------------------------------------------------------------------------

    private fun melody(text: String, i: IntonationResult?, setting: Setting = Setting.CONVERSATION) = EvidenceMaker.fromSpeech(said(text, i), setting, t0).filter { it.skillId.startsWith("mel.") }.associate { it.skillId to it.outcome }
    private fun voice(range: Double, e: IntonationResult.Ending) = IntonationResult(range, 0.0, e, range >= 4.5)

    @Test
    fun noCurveOfTheVoiceNoCreditForMelody() {
        val long = "I really like the food in this place very much."
        assertNull(melody(long, null)["mel.expressive"])
        assertNull("too short to be flat or lively", melody("I like it.", voice(6.0, IntonationResult.Ending.FALLING))["mel.expressive"])
        assertEquals(1.0, melody(long, voice(6.0, IntonationResult.Ending.FALLING))["mel.expressive"]!!, 0.0)
        assertEquals(0.0, melody(long, voice(2.0, IntonationResult.Ending.FALLING))["mel.expressive"]!!, 0.0)
        // The strict ruler asks for more on the screen, and changes nothing here.
        val strict = said(long, voice(5.0, IntonationResult.Ending.FALLING).copy(expressive = false)).copy(strictness = Strictness.ADVANCED)
        assertEquals(1.0, EvidenceMaker.fromSpeech(strict, Setting.CONVERSATION, t0).first { it.skillId == "mel.expressive" }.outcome, 0.0)
    }

    @Test
    fun inFreeTalkAQuestionMayFall() {
        val fall = voice(6.0, IntonationResult.Ending.FALLING)
        assertNull(melody("Are you going to the party tonight?", fall)["mel.question"])
        assertEquals(0.0, melody("Are you going to the party tonight?", fall, Setting.READING)["mel.question"]!!, 0.0)
        assertNull("the recogniser put that full stop", melody("I went home and then.", voice(6.0, IntonationResult.Ending.RISING))["mel.statement"])
    }

    // -- 06, 07 and 102 --------------------------------------------------------------------------

    private val slip = "I go to the beach yesterday with my friends and we play football there all day long"
    private val slips = GrammarResult(slip, slip, listOf(GrammarIssue("grm.past", "go", "went", 1, 2), GrammarIssue("grm.past", "play", "played", 9, 10)))

    @Test
    fun aShortCallHasNoMark() {
        val s = CallSummary.of(listOf(turn("What do you mean?", score = 89)), TestData.lexicon)
        assertNull(s.overall)
        assertNull(s.pronunciation)
        assertNull(s.fluency)
        assertNull(s.wordsPerMinute)
        assertNull(s.level)
        assertEquals(4, s.judgedWords)
        val long = CallSummary.of(List(4) { turn(slip) }, TestData.lexicon)
        assertNotNull(long.overall)
        assertTrue(s.margin(false) > long.margin(false))
    }

    @Test
    fun theLevelComesFromWhatWasSaidAloud() {
        val typed = SpokenTurn(List(60) { "wonderful" }.joinToString(" "), null, null)
        assertNull(CallSummary.of(listOf(turn("I like it here"), typed), TestData.lexicon).level)
        val spoken = List(4) { turn(slip, slips) }
        val alone = CallSummary.of(spoken, TestData.lexicon)
        val mixed = CallSummary.of(spoken + typed, TestData.lexicon)
        assertEquals(alone.level!!, mixed.level!!, 0.0)
        assertEquals(60, mixed.typedWords)
        // Nobody spoke: the written answers still get their grammar.
        val written = List(3) { SpokenTurn(slip, null, slips) }
        val quiet = CallSummary.of(written, TestData.lexicon)
        assertNull(quiet.overall)
        assertNotNull(quiet.grammar)
    }

    @Test
    fun aMissingCheckerDoesNotMakeAnybodyBetter() {
        val checked = CallSummary.of(List(6) { turn(slip, slips) }, TestData.lexicon)
        val half = CallSummary.of(List(4) { turn(slip, slips) } + List(2) { turn(slip, null) }, TestData.lexicon)
        assertEquals(checked.level!!, half.level!!, 1e-9)
        assertEquals(checked.grammar, half.grammar)
        assertNull("most of it unread", CallSummary.of(List(2) { turn(slip, slips) } + List(4) { turn(slip, null) }, TestData.lexicon).level)
        // Read only by our own rules: neither right nor wrong.
        assertNull(CallSummary.of(List(6) { turn(slip, slips.copy(complete = false)) }, TestData.lexicon).grammar)
    }

    // -- 10 --------------------------------------------------------------------------------------

    @Test
    fun theHarderRulerChangesTheScreenAndNotThePast() {
        val w = word("think")
        val strict = w.copy(sounds = w.sounds.mapIndexed { i, s -> if (i == 0) s.copy(verdict = SoundVerdict.ACCENTED, normal = SoundVerdict.GOOD) else s })
        assertEquals(1, SoundDiagnosis.issues(strict).size)
        fun kept(x: WordResult, s: Strictness) = EvidenceMaker.fromSpeech(said("think", words = listOf(x)).copy(strictness = s), Setting.CONVERSATION, t0)
        assertEquals(kept(w, Strictness.NORMAL), kept(strict, Strictness.ADVANCED))
        // Old results kept only the harder marks: they can be turned back.
        val old = said("think", score = 72).copy(strictness = Strictness.ADVANCED)
        assertEquals(80, old.onNormalRuler().overall)
        assertEquals(64, said("think", score = 50).copy(strictness = Strictness.ADVANCED, normal = SentenceScores(64, 64, 64, 64)).onNormalRuler().fluency)
        val a = CallSummary.of(List(4) { turn(slip, slips) }, TestData.lexicon).level!!
        val b = CallSummary.of(List(4) { SpokenTurn(slip, said(slip, score = 72).copy(strictness = Strictness.ADVANCED, normal = SentenceScores(80, 80, 80, 80)), slips) }, TestData.lexicon).level!!
        assertEquals(a, b, 1e-9)
    }

    // -- 77: the same word over and over ----------------------------------------------------------

    @Test
    fun theSameWordTwiceIsOneDifficulty() {
        fun slip(w: String, sentence: String) = Evidence("snd.extra_vowel", 0.0, 0.6, Setting.CONVERSATION, t0, w, "x", sentence)
        val twice = EvidenceMaker.settle(listOf(slip("spoiling", "a"), slip("spoiling", "b"), slip("spoiling", "c")))
        assertEquals(1, twice.size)
        assertTrue(twice.single().weight in 0.61..1.0)
        assertEquals(2, EvidenceMaker.settle(listOf(slip("spoiling", "a"), slip("school", "a"))).size)
        val good = Evidence("snd.th", 1.0, 0.35, Setting.CONVERSATION, t0)
        assertEquals(3, EvidenceMaker.settle(listOf(good, good, good)).size)
    }

    // -- 106 -------------------------------------------------------------------------------------

    @Test
    fun soundLessonsPointAtTheRightPlace() {
        fun places(id: String, w: String) = Skills[id]!!.places(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds).isNotEmpty()
        for (w in listOf("genius", "mathematics", "national")) assertFalse(w, places("snd.nasal_end", w))
        for (w in listOf("song", "him")) assertTrue(w, places("snd.nasal_end", w))
        assertTrue(places("snd.ti", "tea") && places("snd.ti", "city") && !places("snd.ti", "terms") && !places("snd.ti", "stop"))
        assertTrue(places("snd.final_l", "school") && places("snd.final_l", "help") && !places("snd.final_l", "life"))
        assertTrue(places("snd.extra_vowel", "school") && places("snd.extra_vowel", "job") && !places("snd.extra_vowel", "seven"))
        assertTrue(places("snd.r", "red") && !places("snd.r", "car"))
        for (s in Skills.sounds) for (seed in 0..2) {
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(s, 2.5, false, t0, slips = 2))
            m.steps.filter { it.sentenceId != null }.forEach { x ->
                assertTrue("${s.id}: ${x.text}", x.words.isNotEmpty())
                x.words.forEach { w -> assertTrue("${s.id}: $w in '${x.text}'", s.places(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds).isNotEmpty()) }
            }
        }
    }

    @Test
    fun onlyWhatWasSaidIsNoLongerNew() {
        val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(1)).create(ModuleFactory.Request(Skills["snd.th"]!!, 2.5, false, t0, slips = 2))
        val f = LessonFlow(m, ConnectedSpeech(TestData.lexicon), Random(1))
        val first = generateSequence(f.current) { if (it.sentenceId == null) f.next(StepResult()) else null }.last()
        f.next(StepResult(skipped = true))
        val second = generateSequence(f.current) { if (it.sentenceId == null) f.next(StepResult()) else null }.last()
        f.next(StepResult(score = 90))
        assertEquals(setOf(second.sentenceId), f.sentencesSaid)
        assertFalse(first.sentenceId in f.sentencesSaid && first.sentenceId != second.sentenceId)
    }

    @Test
    fun difficultiesCanAlsoBeOvercome() {
        fun won(w: String) = EvidenceMaker.fromSpeech(said(w, words = listOf(word(w))), Setting.CONVERSATION, t0).filter { it.outcome == 1.0 }.map { it.skillId }
        assertTrue("snd.extra_vowel" in won("school"))
        assertTrue("snd.ti" in won("tea"))
        assertTrue("snd.nasal_end" in won("song"))
        assertTrue("snd.sh_ch" in won("shoe"))
        assertEquals(Phone.S, Skills["snd.extra_vowel"]!!.phones.first())
    }
}
