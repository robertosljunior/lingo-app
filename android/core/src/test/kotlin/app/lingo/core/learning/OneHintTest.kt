package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.AnotherWord
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.Phone
import app.lingo.core.speech.ReadAsWritten
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One thing at a time, the most useful one, and nothing that nobody is sure of (P2-04). */
class OneHintTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private val text = "I will think about it, but not today."

    /** @param wrong the first sound of these words went wrong; @param sure whether the app is certain about that; @param alone words that did not touch the one before them */
    private fun assessed(text: String, wrong: Set<String> = emptySet(), sure: Boolean = true, score: Int = 40, alone: Set<String> = emptySet()): SpeechAssessment.Assessed {
        val words = SpokenText.tokens(text).map { t ->
            val w = t.words.first()
            val bad = w in wrong
            val sounds = TestData.lexicon.find(w)!!.pronunciations.first().sounds.mapIndexed { i, s -> SoundResult(s.phone, s.symbol, s.stress, if (bad && i == 0) 15 else 95, if (bad && i == 0) SoundVerdict.WRONG else SoundVerdict.GOOD, bad && i == 0 && sure, startMs = 0, endMs = 50) }
            WordResult(t.written, w, if (bad) score else 92, sounds, "", 0, 100, at = t.start, touch = if (t.start == 0) null else if (w in alone) Touch.APART else Touch.JOINED)
        }
        return SpeechAssessment.Assessed(text, Strictness.NORMAL, words, SentenceScores(80, 80, 80, 80), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test")
    }

    private fun hint(a: SpeechAssessment.Assessed, missing: List<String> = emptyList(), linking: Boolean = false, of: String = text) = OneHint.of(of, a, missing, LinksHeard.of(speech, a), linking)

    @Test
    fun whatIsMissingComesFirst() {
        val h = hint(assessed(text, wrong = setOf("think")), listOf("not", "today"))!!
        assertEquals("Não ouvi “not” e “today”.", h.say)
        assertTrue(h.piece!!, "not" in h.piece!!)
        assertEquals("a contraction is said as it is written", "Não ouvi “don't”.", hint(assessed("I don't like cold coffee."), listOf("do", "not"), of = "I don't like cold coffee.")!!.say)
        assertEquals("Não ouvi “at”, “eight” e “please”.", hint(assessed("Call me at eight please."), listOf("at", "eight", "please"), of = "Call me at eight please.")!!.say)
    }

    /** The piece is something people say, and both the voice and the learner can be heard there. */
    @Test
    fun aSoundThatWentWrongIsHeardInItsPiece() {
        // The lesson takes the commas out before it listens.
        val a = assessed(text.replace(",", ""), wrong = setOf("think"))
        val h = hint(a)!!
        assertTrue(h.say, "“think”" in h.say)
        assertEquals("think about it", h.piece)
        assertEquals(listOf("think", "about", "it"), h.words!!.map { a.words[it].written })
        assertEquals("think", a.words[h.word!!].written)
        assertNotNull(h.todo)
        assertNull("a short sentence is its own piece", hint(assessed("I think so.", wrong = setOf("think")), of = "I think so.")!!.piece)
    }

    /** Of two that hurt alike. */
    @Test
    fun theWorstOfTwoIsTold() {
        val s = "You can read it right there."
        fun told(read: Int, right: Int) = slipped(s, Triple("read", Phone.HH, read), Triple("right", Phone.HH, right)).let { a -> a.words[hint(a, of = s)!!.word!!].written }
        assertEquals("right", told(55, 30))
        assertEquals("read", told(30, 55))
    }

    private val another = AnotherWord(TestData.lexicon, TestData.asset("known_words.txt").readText().lineSequence())

    /** @param slips word -> its first sound came out as this one, and the mark of the word */
    private fun slipped(text: String, vararg slips: Triple<String, Phone, Int>): SpeechAssessment.Assessed = assessed(text, slips.map { it.first }.toSet()).let { a ->
        a.copy(words = a.words.map { w -> slips.firstOrNull { it.first == w.word }?.let { (_, heard, score) -> w.copy(score = score, sounds = w.sounds.mapIndexed { i, s -> if (i == 0) s.copy(heardAs = heard) else s }) } ?: w })
    }

    /** "Tink" is understood, and "tree" is another word: that is told first, however bad the other one sounded. */
    @Test
    fun anotherWordIsToldBeforeAnAccent() {
        val s = "I think three of them are here."
        val a = slipped(s, Triple("think", Phone.T, 25), Triple("three", Phone.T, 60))
        fun hint(about: String? = null) = OneHint.of(s, a, emptyList(), null, about = about, another = another::of)!!
        assertEquals("“three” soou como “tree”, que é outra palavra.", hint().say)
        assertEquals("three", a.words[hint().word!!].written)
        assertEquals("snd.th", hint().sound!!.skill.id)
        assertEquals("without the dictionary it is the worst one, as before", "think", a.words[OneHint.of(s, a, emptyList(), null)!!.word!!].written)
    }

    /** Nobody has to lose an accent, and it is said so; in a lesson about that very sound there is no need to. */
    @Test
    fun anAccentIsCalledAnAccent() {
        val s = "I think so, but not today."
        val a = slipped(s, Triple("think", Phone.T, 40))
        val h = OneHint.of(s, a, emptyList(), null, another = another::of)!!
        assertTrue(h.say, "“think”" in h.say)
        assertTrue(h.todo!!, h.todo!!.startsWith("É sotaque, e quem ouve entende. Se quiser mudar: encoste a ponta da língua"))
        assertEquals(Skills["snd.th"]!!.howTo, OneHint.of(s, a, emptyList(), null, about = "snd.th", another = another::of)!!.todo)
        val other = slipped("I need three of them.", Triple("three", Phone.T, 40))
        assertEquals("another word is no accent", Skills["snd.th"]!!.howTo, OneHint.of("I need three of them.", other, emptyList(), null, another = another::of)!!.todo)
    }

    /** By what listeners made of Brazilians: what costs the word weighs most. */
    @Test
    fun whatHurtsUnderstandingWeighsMore() {
        fun impact(id: String) = Skills["snd.$id"]!!.impact
        assertTrue(listOf("r", "final_cons", "extra_vowel", "ih_iy").all { strong -> listOf("th", "dh", "z", "snow").all { impact(strong) >= impact(it) + 0.5 } })
        assertEquals(setOf("th", "dh", "z", "snow", "w", "y"), Skills.sounds.filter { it.isAccent }.map { it.id.removePrefix("snd.") }.toSet())
        assertTrue(Skills.all.all { it.impact in 0.5..1.5 })
        assertEquals(1.5, Skills["mel.stress"]!!.impact, 0.0)
    }

    /** "Walk" with its L: no sound of it is wrong, and whoever listens is lost. What made another word of it comes before, and so does the sound of the lesson. */
    @Test
    fun aWordReadLetterByLetterIsTold() {
        fun read(a: SpeechAssessment.Assessed, sure: Boolean) = a.copy(words = a.words.map { if (it.word == "walk") it.copy(readAs = ReadAsWritten("l", Phone.L, sure)) else it })
        val s = "I think we walk to three places."
        fun told(a: SpeechAssessment.Assessed, about: String? = null) = OneHint.of(s, a, emptyList(), null, about = about, another = another::of)
        val h = told(read(assessed(s), true))!!
        assertEquals("“walk” saiu como se escreve." to "O L de “walk” não se fala.", h.say to h.todo)
        assertTrue(h.piece!!, "walk" in h.piece!!.split(' ') && ' ' in h.piece!!)
        assertNull("what is only suspected is not told as a mistake", told(read(assessed(s), false)))
        assertEquals("before an accent", h.say, told(read(slipped(s, Triple("think", Phone.T, 30)), true))!!.say)
        assertTrue("another word comes first", "“tree”" in told(read(slipped(s, Triple("three", Phone.T, 60)), true))!!.say)
        assertTrue("so does the sound of the lesson", "“think”" in told(read(slipped(s, Triple("think", Phone.T, 30)), true), "snd.th")!!.say)
        assertEquals("and in the lesson about letters nothing does", h.say, told(read(slipped(s, Triple("three", Phone.T, 60)), true), "snd.letters")!!.say)
    }

    /** Of "eschool" every sound is good, and that is what there is to tell. It comes before an accent and after another word, like everything that hurts. */
    @Test
    fun aVowelTooManyIsTold() {
        val s = "I think I go to school now."
        fun more(a: SpeechAssessment.Assessed) = a.copy(words = a.words.map { w -> if (w.word != "school") w else w.copy(score = 70, sounds = w.sounds.mapIndexed { i, x -> if (i == 0) x.copy(extraVowel = SoundResult.ExtraVowel.BEFORE, vowel = Phone.EH) else x }) })
        val h = OneHint.of(s, more(slipped(s, Triple("think", Phone.T, 30))), emptyList(), null, another = another::of)!!
        assertEquals("Entrou um “i” antes de “school”. Comece direto no /s/.", h.say)
        assertEquals("snd.extra_vowel", h.sound!!.skill.id)
        assertEquals("the lesson about it says so too", h.say, OneHint.of(s, more(assessed(s)), emptyList(), null, about = "snd.extra_vowel", another = another::of)!!.say)
    }

    /** "Work" for "worked" is no other word: it is the same one without what says when. */
    @Test
    fun theEndingThatIsGoneIsNoOtherWord() {
        fun hint(s: String, w: String, last: Phone): String {
            val a = assessed(s, setOf(w)).let { a -> a.copy(words = a.words.map { x -> if (x.word != w) x else x.copy(sounds = x.sounds.mapIndexed { i, y -> if (i < x.sounds.lastIndex) y.copy(score = 95, verdict = SoundVerdict.GOOD, certain = false) else y.copy(score = 10, verdict = SoundVerdict.MISSING, certain = true) }) }) }
            check(a.words.first { it.word == w }.sounds.last().phone == last)
            return OneHint.of(s, a, emptyList(), null, another = another::of)!!.say
        }
        assertEquals("“worked” soou como “work”: faltou o final.", hint("We worked at home.", "worked", Phone.T))
        assertEquals("“cats” soou como “cat”: faltou o final.", hint("Your cats are here.", "cats", Phone.S))
        assertEquals("“find” soou como “fine”, que é outra palavra.", hint("You can find it here.", "find", Phone.D))
    }

    /** The letters are blamed only while nobody has heard that they were read well; and "100" has none that could mislead. */
    @Test
    fun theLettersAreNotBlamedForNothing() {
        fun hint(change: (WordResult) -> WordResult) = OneHint.of("The station is here.", assessed("The station is here.", setOf("station"), sure = false).let { a -> a.copy(words = a.words.map { if (it.word == "station") change(it) else it }) }, emptyList(), null)!!.todo!!
        assertTrue(hint { it }, hint { it }.startsWith("Pode ser a escrita."))
        assertEquals("Ouça este pedaço e diga de novo, com calma.", hint { it.copy(readWell = true) })
        assertTrue("the word, and not its number", "“hundred”" in hint { it.copy(written = "100", word = "hundred") })
    }

    /** It is remembered like any other difficulty, for better and for worse; what the app cannot hear leaves no trace. */
    @Test
    fun whatTheLettersDidIsRemembered() {
        val s = "We walk to the station."
        fun letters(change: (WordResult) -> WordResult) = EvidenceMaker.fromSpeech(assessed(s).let { a -> a.copy(words = a.words.map { if (it.word == "walk") change(it) else it }) }, Setting.READING, 0).filter { it.skillId == "snd.letters" }
        assertEquals(listOf(0.0 to "walk"), letters { it.copy(readAs = ReadAsWritten("l", Phone.L, true)) }.map { it.outcome to it.said })
        assertEquals(listOf(1.0), letters { it.copy(readWell = true) }.map { it.outcome })
        assertEquals("only suspected", emptyList<Evidence>(), letters { it.copy(readAs = ReadAsWritten("l", Phone.L, false)) })
        assertEquals("never measured", emptyList<Evidence>(), letters { it })
    }

    /** Whoever is in a lesson about the R hears about the R; elsewhere what hurts understanding most comes first. */
    @Test
    fun theLessonComesFirstAndThenWhatHurtsMost() {
        val s = "They really have very nice voices."
        val a = slipped(s, Triple("very", Phone.B, 20), Triple("really", Phone.HH, 60))
        fun told(about: String?) = a.words[OneHint.of(s, a, emptyList(), null, about = about, another = another::of)!!.word!!].written
        assertEquals("really", told(null))
        assertEquals("very", told("snd.vf"))
        assertEquals("really", told("snd.r"))
        assertEquals("a lesson about something else changes nothing", "really", told("snd.th"))
    }

    /** "It did not come out clearly" is all that can be said, and it is not said about a word that came out well enough. */
    @Test
    fun whatIsOnlySuspectedIsNotToldAsAMistake() {
        val h = hint(assessed(text, wrong = setOf("think"), sure = false))!!
        assertEquals("“think” ainda não ficou claro para mim.", h.say)
        assertEquals("think about it", h.piece)
        assertNull(hint(assessed(text, wrong = setOf("think"), sure = false, score = 75)))
    }

    @Test
    fun wordsThatStandApart() {
        val s = "Could you pick it up at eight?"
        val a = assessed(s, wrong = setOf("eight"), alone = setOf("it"))
        assertTrue("a sound first", "“eight”" in hint(a, of = s)!!.say)
        val h = hint(a, linking = true, of = s)!!
        assertEquals("“pick” e “it” saíram separadas.", h.say)
        assertEquals("you pick it up", h.piece)
        assertEquals(listOf("you", "pick", "it", "up"), h.words!!.map { a.words[it].written })
        assertEquals("“pick” e “it” saíram separadas.", hint(assessed(s, alone = setOf("it")), of = s)!!.say)
    }

    @Test
    fun aboutAGoodSentenceThereIsNothingToSay() = assertNull(hint(assessed(text)))
}
