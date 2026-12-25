package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.Clips
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.IntonationResult
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only what is on the list reaches somebody, and as long as no exam was held the list is everything that reaches them today (P1-08). */
class ApprovedTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private val app = Approved.parse(TestData.asset("approved.json").readText())

    /** Dice for a mouth: every sound may come out in any way the judge knows a name for. */
    private fun drawn(text: String, r: Random): SpeechAssessment.Assessed {
        var at = 0
        val words = SpokenText.tokens(text).flatMap { t -> t.words.map { t to it } }.mapIndexed { k, (t, w) ->
            val sounds = TestData.lexicon.find(w)?.pronunciations?.first()?.sounds.orEmpty().map { s ->
                val v = if (r.nextDouble() < .5) SoundVerdict.GOOD else SoundVerdict.entries.random(r)
                at += 80
                SoundResult(
                    s.phone, s.symbol, s.stress, r.nextInt(101), v, r.nextBoolean(), if (v == SoundVerdict.WRONG && r.nextBoolean()) Phone.entries.random(r) else null, if (r.nextInt(12) == 0) SoundResult.ExtraVowel.entries.random(r) else null, at, at + 70,
                    if (v != SoundVerdict.GOOD && r.nextInt(4) == 0) SoundVerdict.GOOD else null,
                )
            }
            WordResult(t.written, w, if (sounds.isEmpty()) null else r.nextInt(101), sounds, "", at - 80 * sounds.size, at, pauseBeforeMs = if (k > 0 && r.nextInt(5) == 0) 250 + r.nextInt(1500) else 0, at = t.start, touch = if (k == 0) null else Touch.entries.random(r))
        }
        val m = SentenceScores(r.nextInt(101), r.nextInt(101), r.nextInt(101), r.nextInt(101))
        return SpeechAssessment.Assessed(text, Strictness.NORMAL, words, m, FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.entries.random(r)), IntonationResult(r.nextDouble() * 9, 0.0, IntonationResult.Ending.entries.random(r), true), 1.0, "dice")
    }

    private val many: List<SpeechAssessment.Assessed> by lazy {
        val r = Random(150)
        (TestData.bank.sentences.shuffled(r).take(4000).map { it.english } + listOf("Do you like it here now?", "Are you coming with us tonight?", "We stopped and worked and played.")).map { drawn(it, r) }
    }

    private fun evidence(a: SpeechAssessment.Assessed, s: Setting) = EvidenceMaker.fromSpeech(a, s, 0) + EvidenceMaker.fromLinks(LinksHeard.of(speech, a), a.text, s, 0)

    // -- while nobody held the exam ----------------------------------------------------------------

    @Test
    fun theListIsWhatTheAppCorrectsTodayNoMoreAndNoLess() {
        for (s in listOf(Setting.READING, Setting.DRILL, Setting.CONVERSATION)) assertEquals("$s", many.flatMap { evidence(it, s) }.map { it.skillId }.toSortedSet(), Approved.TODAY.of(s).toSortedSet())
        assertFalse("nobody is judged on the strong syllable", Approved.TODAY.has("mel.stress", Setting.READING))
    }

    @Test
    fun theFileInTheAppIsThatList() {
        assertNull("P1-07 was not held", app.held)
        for (s in Setting.entries) assertEquals(Approved.TODAY.of(s), app.of(s))
    }

    /** The same judgement, not one like it: nothing behind the door can tell that there is a door. */
    @Test
    fun nothingChangesForTheLearner() {
        for (a in many) for (s in listOf(Setting.READING, Setting.CONVERSATION)) {
            assertSame(a, app.told(a, s))
            evidence(a, s).let { assertSame(it, app.kept(it)) }
        }
        for ((clip, text) in Clips.expected) for (child in listOf(false, true)) {
            val a = Clips.judge().assess(text, Clips.pcm(clip), Clips.posteriors(clip), isChild = child).result
            assertSame(clip, a, app.told(a, Setting.CONVERSATION))
        }
    }

    @Test
    fun withoutAnExamNobodyTouchesTheList() {
        val text = TestData.asset("approved.json").readText()
        assertThrows(IllegalArgumentException::class.java) { Approved.parse(text.replaceFirst("\"snd.th\", ", "")) }
        assertThrows(IllegalArgumentException::class.java) { Approved.parse(text.replaceFirst("\"snd.th\", ", "\"snd.th\", \"mel.stress\", ")) }
        assertThrows(IllegalArgumentException::class.java) { Approved.parse(text.replaceFirst("\"snd.th\", ", "\"snd.thh\", ")) }
    }

    // -- once it was held ---------------------------------------------------------------------------

    private fun list(reading: Set<String>, talk: Set<String>) = Approved.parse("""{"version": 1, "name": "test", "held": "2027-03-01 0123456789abcdef", "reading": [${reading.joinToString { "\"$it\"" }}], "talk": [${talk.joinToString { "\"$it\"" }}]}""")

    /** Whatever the dice say: what is not on the list is in no issue, no evidence, no review and no link. Good news about it would be a judgement as well. */
    @Test
    fun whatDidNotPassIsNeverTold() {
        val strict = list(setOf("snd.th", "snd.ih_iy", "snd.final_cons", "mel.link"), setOf("snd.ih_iy"))
        for (a in many) for (s in listOf(Setting.READING, Setting.CONVERSATION)) {
            val t = strict.told(a, s) as SpeechAssessment.Assessed
            val told = t.words.flatMap { w -> SoundDiagnosis.issues(w) + SoundDiagnosis.issues(w.onNormalRuler()) }.map { it.skill.id }.toSet()
            assertTrue("$told", strict.of(s).containsAll(told))
            assertTrue(strict.kept(evidence(t, s)).all { it.skillId in strict.of(s) })
            if (s == Setting.CONVERSATION) assertTrue(LinksHeard.of(speech, t).all.isEmpty())
            for ((before, now) in a.words.zip(t.words)) {
                val left = SoundDiagnosis.issues(now)
                // What did pass is told in the very same words.
                assertEquals(SoundDiagnosis.issues(before).filter { strict.has(it.skill.id, s) }.map { it.message }, left.map { it.message })
                if (SoundDiagnosis.issues(before).isNotEmpty() && left.isEmpty()) assertNull("a word with a low mark and no reason: ${before.word}", now.score)
                if (now.score != null) assertEquals(before.score, now.score)
                assertEquals("where it is heard stays", before.startMs to before.endMs, now.startMs to now.endMs)
            }
            assertEquals("the marks of the sentence are another matter", a.scores, t.scores)
        }
    }

    /** Going back is another list and nothing else: the judgement that came in was never changed. */
    @Test
    fun goingBackBringsEverythingBack() {
        val none = list(emptySet(), emptySet())
        val a = many.first { SoundDiagnosis.issues(it.words[0]).isNotEmpty() }
        val before = a.copy()
        assertTrue((none.told(a, Setting.READING) as SpeechAssessment.Assessed).words.all { SoundDiagnosis.issues(it).isEmpty() })
        assertEquals(before, a)
        assertSame(a, Approved.TODAY.told(a, Setting.READING))
    }

    /** What somebody picks with their ears, and grammar, never went through the judge. A lesson about a sound that did not pass goes on being a lesson. */
    @Test
    fun trainingGoesOnWithoutADiagnosis() {
        val strict = list(setOf("snd.th"), setOf("snd.th"))
        val all = listOf(Evidence("snd.th", 0.0, .5, Setting.READING, 0), Evidence("snd.z", 0.0, .5, Setting.READING, 0), Evidence("snd.z", 1.0, .5, Setting.LISTENING, 0), Evidence("grm.past", 0.0, .5, Setting.CONVERSATION, 0))
        assertEquals(listOf(all[0], all[2], all[3]), strict.kept(all))
        assertTrue(strict.retired("snd.z") && strict.retired("mel.link") && !strict.retired("snd.th") && !strict.retired("grm.past") && !strict.retired("mel.stress"))
        assertTrue("today nothing is", (Skills.sounds + Skills.melodies).none { Approved.TODAY.retired(it.id) })
        assertFalse("passed where a sentence is read, and not in free talk", list(setOf("snd.th"), emptySet()).retired("snd.th"))
    }

    // -- the same sound somewhere else ------------------------------------------------------------------

    @Test
    fun aSoundComesBackInAnotherWordOfANewSentence() {
        val r = Random(8)
        // One of each kind: a difficulty and the sound it was about.
        val asked = many.take(1500).flatMap { a -> a.words.indices.mapNotNull { Elsewhere.told(a, it) } }.distinctBy { it.skill.id + it.sound.phone }
        var found = 0
        for (t in asked) for (child in listOf(false, true)) {
            val seen = HashSet<Int>()
            repeat(2) {
                val s = Elsewhere.sentence(t, TestData.bank, TestData.lexicon, 2.5, child, seen, r) ?: return@repeat
                found++
                assertTrue("${s.english} is new", seen.add(s.id))
                assertTrue("a sentence, and a short one: ${s.english}", s.words in 4..9 && (!child || s.kidSafe))
                val words = SpokenText.words(s.english).map { it.lowercase() }
                assertFalse("${t.word} again: ${s.english}", t.word.lowercase() in words)
                assertTrue("${t.skill.id} is not in ${s.english}", words.any { w -> TestData.lexicon.find(w)?.let { t.skill.places(w, it.pronunciations.first().sounds).isNotEmpty() } == true })
            }
        }
        println("$found sentences for ${asked.size} sounds, asked for twice by an adult and twice by a child")
        assertTrue("$found of ${asked.size * 4}", found >= asked.size * 4 * 0.97)
        val everything = TestData.bank.sentences.map { it.id }.toSet()
        assertNull("nothing new is left, and nothing old is sold as new", Elsewhere.sentence(asked.first(), TestData.bank, TestData.lexicon, 2.5, false, everything, r))
    }

    /** The sound the app is sure of is the one to train; about a word that nobody judged there is nothing. */
    @Test
    fun whatThereIsToTellAboutAWord() {
        val a = many.first { a -> a.words.any { w -> w.score != null && SoundDiagnosis.issues(w).let { i -> i.size > 1 && !i[0].sound.certain && i.any { it.sound.certain } } } }
        val at = a.words.indexOfFirst { w -> w.score != null && SoundDiagnosis.issues(w).let { i -> i.size > 1 && !i[0].sound.certain && i.any { it.sound.certain } } }
        assertTrue(Elsewhere.told(a, at)!!.sound.certain)
        assertNull(Elsewhere.told(a.copy(words = a.words.map { it.copy(score = null) }), at))
    }

    /** "That sound came out!" is said when it did, and not when the app has found something else to talk about. */
    @Test
    fun whatReallyCameOut() {
        val a = many.first { a -> a.words.indices.any { Elsewhere.told(a, it) != null } }
        val at = a.words.indices.first { Elsewhere.told(a, it) != null }
        val told = Elsewhere.told(a, at)!!
        fun with(change: (WordResult) -> WordResult) = a.copy(words = a.words.map { if (it.word.equals(told.word, true)) change(it) else it })
        assertFalse("the same try once more", Elsewhere.cameOut(told, a))
        assertFalse("nobody has judged the word", Elsewhere.cameOut(told, with { it.copy(score = null) }))
        assertFalse("nobody has said it", Elsewhere.cameOut(told, a.copy(words = a.words.filter { !it.word.equals(told.word, true) })))
        val well = with { w -> SoundDiagnosis.quiet(w, w.sounds.indices.toList()).copy(score = 95) }
        assertTrue("whatever may be wrong with the other words", Elsewhere.cameOut(told, well))
    }
}
