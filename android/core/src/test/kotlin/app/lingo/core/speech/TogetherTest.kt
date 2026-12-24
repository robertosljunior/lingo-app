package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.learning.SoundDiagnosis
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 37, 38 and 40. Sounds that move from one word to the next are accepted in both words at once, and careful speech stays as good. */
class TogetherTest {
    private val assessor = PronunciationAssessor(TestData.lexicon, Calibration.parse(TestData.asset("calibration.json").readText()), Habits.parse(TestData.asset("habits.json").readText()), "test")

    /** A recording in which exactly these sounds were heard, each for 40 ms with 40 ms of nothing after it. */
    private fun said(arpa: String): PhonePosteriors {
        val seq = Lexicon.pronunciation(arpa).sounds.map { it.phone.ordinal }
        val frames = 4 * seq.size + 8
        val rare = ln(0.02f / Phone.COUNT)
        val phones = FloatArray(frames * Phone.COUNT) { rare }
        val blank = FloatArray(frames) { ln(0.98f) }
        seq.forEachIndexed { i, q -> for (f in 4 * i + 4..4 * i + 5) { phones[f * Phone.COUNT + q] = ln(0.96f); blank[f] = ln(0.02f) } }
        return PhonePosteriors(phones, blank, 20.0)
    }

    /** Something with a voice, as long as the sounds need. */
    private fun voice(frames: Int) = FloatArray(frames * 320) { i -> (1..12).sumOf { h -> sin(2 * PI * 120 * h * i / 16_000) / h }.toFloat() * 0.12f }

    /** The second ear hears the same sounds, one for each that was looked for. */
    private fun ear(arpa: String): SecondEar {
        val seq = Lexicon.pronunciation(arpa).sounds.map { it.phone.ordinal }
        return SecondEar { windows -> Array(windows.size) { i -> FloatArray(Phone.COUNT) { q -> ln(if (q == seq.getOrNull(i)) 0.9f else 0.1f / Phone.COUNT) } } }
    }

    private fun judge(text: String, arpa: String): SpeechAssessment.Assessed = said(arpa).let { p -> assessor.assess(text, voice(p.frames), p, ear = ear(arpa)).result as SpeechAssessment.Assessed }
    private fun blamed(a: SpeechAssessment.Assessed) = a.words.flatMap { w -> SoundDiagnosis.issues(w).map { "${w.word}: ${it.message}" } }

    @Test
    fun didYouMayMeltIntoDidja() {
        for ((text, arpa) in listOf(
            "Did you see it?" to "D IH1 JH UW0 S IY1 IH0 T",
            "Did you see it?" to "D IH1 JH AH0 S IY1 IH0 T",
            "Would you like it?" to "W UH1 JH UW0 L AY1 K IH0 T",
            "Don't you like it?" to "D OW1 N CH UW0 L AY1 K IH0 T",
        )) {
            val a = judge(text, arpa)
            assertEquals(text, listOf(Variant.Origin.LINKED, Variant.Origin.LINKED), a.words.take(2).map { it.form })
            assertTrue("$text: ${blamed(a)}", blamed(a).isEmpty())
        }
    }

    @Test
    fun sayingEveryWordClearlyIsJustAsGood() {
        for ((text, arpa) in listOf("Did you see it?" to "D IH1 D Y UW1 S IY1 IH1 T", "Don't you like it?" to "D OW1 N T Y UW1 L AY1 K IH1 T", "It was a good day." to "IH1 T W AH1 Z AH0 G UH1 D D EY1")) {
            val a = judge(text, arpa)
            assertTrue("$text: ${blamed(a)}", blamed(a).isEmpty())
            assertTrue(text, a.words.none { it.form == Variant.Origin.LINKED })
        }
    }

    /** One G for two words is one sound that both share, and nobody lost anything. */
    @Test
    fun oneSoundMayServeTwoWords() {
        for ((text, arpa) in listOf("It is a big game." to "IH1 T IH1 Z AH0 B IH1 G EY1 M", "It was a good day." to "IH1 T W AH1 Z AH0 G UH1 D EY1", "I like black coffee." to "AY1 L AY1 K B L AE1 K AA1 F IY0")) {
            val a = judge(text, arpa)
            assertTrue("$text: ${blamed(a)}", blamed(a).isEmpty())
        }
    }

    /** The T of "last week" may be heard or not. */
    @Test
    fun aStopMayDisappearBeforeAConsonant() {
        for ((text, arpa) in listOf(
            "I saw him last week." to "AY1 S AA1 HH IH1 M L AE1 S W IY1 K", "I saw him last week." to "AY1 S AA1 HH IH1 M L AE1 S T W IY1 K",
            "The next day was better." to "DH AH0 N EH1 K S D EY1 W AH1 Z B EH1 T ER0", "The next day was better." to "DH AH0 N EH1 K S T D EY1 W AH1 Z B EH1 T ER0",
        )) assertTrue("$text as $arpa", blamed(judge(text, arpa)).isEmpty())
    }

    /** "Go out" may slide through a W and "see it" through a Y. Both are fine, and nobody has to make one up. */
    @Test
    fun aGlideBetweenVowelsIsNeitherAskedForNorAMistake() {
        for ((text, arpa) in listOf(
            "Let's go out tonight." to "L EH1 T S G OW1 W AW1 T T AH0 N AY1 T", "Let's go out tonight." to "L EH1 T S G OW1 AW1 T T AH0 N AY1 T",
            "I can see it now." to "AY1 K AE1 N S IY1 Y IH1 T N AW1", "I can see it now." to "AY1 K AE1 N S IY1 IH1 T N AW1",
        )) assertTrue("$text as $arpa", blamed(judge(text, arpa)).isEmpty())
    }

    @Test
    fun twoOfThemInOneSentence() {
        val a = judge("I don't know what you want to eat.", "AY1 D AH0 N OW1 W AH1 CH AH0 W AA1 N AH0 IY1 T")
        assertTrue("${blamed(a)}", blamed(a).isEmpty())
        assertEquals(listOf("don't", "what", "you", "want", "to"), a.words.filter { it.form == Variant.Origin.LINKED }.map { it.word })
    }

    /**
     * Every sentence of the bank in which two neighbours can melt, said melted. Words are tried one after the other, each with
     * its neighbours as they stand: this shows that the way both changed is found all the same.
     */
    @Test
    fun bothHalvesAreFoundInEveryPairOfTheBank() {
        val pronouncer = Pronouncer(TestData.lexicon)
        val linked = { v: Variant -> v.origin == Variant.Origin.LINKED }
        val pairs = LinkedHashMap<String, Triple<String, Int, String>>()
        for (s in TestData.bank.sentences) {
            val words = SpokenText.words(s.english)
            if (words.size !in 3..9) continue
            for (i in 0 until words.size - 1) {
                val a = pronouncer.variants(words, i, AccentTarget.ANY).filter(linked)
                val b = pronouncer.variants(words, i + 1, AccentTarget.ANY).filter(linked)
                if (a.isEmpty() || b.isEmpty()) continue
                pairs.putIfAbsent("${words[i]} ${words[i + 1]}", Triple(s.english, i, words[i]))
            }
        }
        println("${pairs.size} pairs of words that can melt into each other")
        assertTrue("${pairs.size} pairs", pairs.size >= 40)
        val missed = ArrayList<String>()
        for ((pair, where) in pairs) {
            val (text, at) = where
            val words = SpokenText.words(text)
            val first = pronouncer.variants(words, at, AccentTarget.ANY).filter(linked).first()
            val second = pronouncer.variants(words, at + 1, AccentTarget.ANY).filter(linked).first()
            val sounds = words.indices.flatMap { i -> (if (i == at) first else if (i == at + 1) second else pronouncer.variants(words, i, AccentTarget.ANY).firstOrNull() ?: return@flatMap emptyList()).pronunciation.sounds }
            val arpa = sounds.joinToString(" ") { it.phone.name }
            val a = assessor.assess(text, voice(4 * sounds.size + 8), said(arpa), ear = ear(arpa)).result as? SpeechAssessment.Assessed ?: continue
            val wrong = a.words.drop(at).take(2).flatMap { w -> SoundDiagnosis.issues(w).map { "${w.word}: ${it.message}" } }
            if (wrong.isNotEmpty()) missed += "$pair in \"$text\": $wrong"
        }
        assertTrue("${missed.size} of ${pairs.size}:\n${missed.take(12).joinToString("\n")}", missed.isEmpty())
    }

    /** A sound that makes another word is no way of joining words. */
    @Test
    fun anotherWordIsNotAccepted() {
        val a = judge("I think so.", "AY1 S IH1 NG K S OW1")
        assertTrue("sink is not think", blamed(a).any { it.startsWith("think") })
        assertNull(a.words[1].form)
    }
}
