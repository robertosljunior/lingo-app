package app.lingo.core.speech

import app.lingo.core.speech.ShipAndSheep.Verdict
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.random.Random

/** One "i" or two? Told from all the words somebody said, never from one. */
class ShipAndSheepTest {
    private fun opinion(sheep: Double, ship: Double) = FloatArray(Phone.COUNT) { ln(1e-6).toFloat() }.also { it[Phone.IY.ordinal] = ln(sheep).toFloat(); it[Phone.IH.ordinal] = ln(ship).toFloat() }
    private fun sounds(arpa: String) = Lexicon.pronunciation(arpa).sounds

    private fun word(w: String, phone: Phone, lean: Double?) = WordResult(
        w, w, 90, listOf(SoundResult(phone, phone.ipa, 1, 90, SoundVerdict.GOOD, startMs = 0, endMs = 80, lean = lean?.toFloat())), "", 0, 80,
    )

    private fun sentence(vararg words: WordResult) = SpeechAssessment.Assessed("", Strictness.NORMAL, words.toList(), SentenceScores(80, 80, 80, 80), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test")

    /** A talk with [n] words of each kind, whose vowels lie around [sheep] and [ship]. */
    private fun talk(n: Int, sheep: Double, ship: Double, width: Double, seed: Int = 1): List<SpeechAssessment.Assessed> {
        val r = java.util.Random(seed.toLong())
        return List(n) { sentence(word("leave", Phone.IY, sheep + width * r.nextGaussian()), word("live", Phone.IH, ship + width * r.nextGaussian())) }
    }

    @Test
    fun whoeverKeepsTheTwoApartIsToldSoAndWhoeverMixesThemToo() {
        val native = ShipAndSheep.of(talk(14, 4.0, -4.0, 2.0))
        assertEquals(Verdict.APART, native.verdict)
        assertEquals(28, native.words)
        assertTrue(native.apart > 0.97)
        val same = ShipAndSheep.of(talk(14, 2.0, 1.5, 2.0))
        assertEquals(Verdict.ALIKE, same.verdict)
        assertEquals(1.0, ShipAndSheep.of(talk(3, 4.0, -4.0, 0.1)).apart, 1e-9)
        assertEquals(0.5, ShipAndSheep.of(talk(3, 1.0, 1.0, 0.0)).apart, 1e-9)
    }

    @Test
    fun aHandfulOfWordsProvesNothing() {
        assertEquals(Verdict.UNKNOWN, ShipAndSheep.of(emptyList()).verdict)
        assertEquals(Verdict.UNKNOWN, ShipAndSheep.of(talk(ShipAndSheep.LEAST - 1, 1.0, 1.0, 1.0)).verdict)
        // Many of one kind and none of the other: nothing to compare.
        assertEquals(Verdict.UNKNOWN, ShipAndSheep.of(List(30) { sentence(word("see", Phone.IY, 1.0)) }).verdict)
        // With a child it waits for more words, and speaks only when it is plain.
        assertEquals(Verdict.UNKNOWN, ShipAndSheep.of(talk(10, 1.0, 1.0, 1.0), isChild = true).verdict)
        assertEquals(Verdict.ALIKE, ShipAndSheep.of(talk(20, 1.0, 1.0, 1.0), isChild = true).verdict)
    }

    @Test
    fun oneWordThatSlippedDoesNotMakeAHabit() {
        val slip = sentence(word("big", Phone.IH, 5.0))
        assertEquals(Verdict.UNKNOWN, ShipAndSheep.of(listOf(slip) + talk(10, 4.0, -4.0, 1.0)).verdict)
        assertEquals(Verdict.APART, ShipAndSheep.of(listOf(slip) + talk(30, 4.0, -4.0, 1.0)).verdict)
    }

    /** In a thousand talks of somebody whose two vowels lie as far apart as those of the natives in the laboratory, nobody is accused. */
    @Test
    fun nativesAreNotAccused() {
        val r = Random(3)
        val told = List(1000) { ShipAndSheep.of(talk(8 + r.nextInt(20), 3.6, -4.2, 2.4, seed = it)).verdict }
        assertEquals(0, told.count { it == Verdict.ALIKE })
        assertTrue("${told.count { it == Verdict.APART }}", told.count { it == Verdict.APART } > 900)
    }

    @Test
    fun whatWasLearnedReplacesWhatWasOnceMixed() {
        val before = talk(60, 1.0, 1.0, 1.0)
        assertEquals(Verdict.ALIKE, ShipAndSheep.of(before).verdict)
        assertEquals(Verdict.APART, ShipAndSheep.of(talk(40, 4.0, -4.0, 1.0) + before).verdict)
    }

    @Test
    fun onlyClearPlacesCount() {
        val heard = opinion(0.9, 0.05)
        fun lean(w: String, arpa: String, k: Int) = ShipAndSheep.lean(w, sounds(arpa), k, heard)
        assertTrue(lean("live", "L IH1 V", 1)!! > 2)
        assertTrue(lean("leave", "L IY1 V", 1)!! > 2)
        assertTrue(ShipAndSheep.lean("live", sounds("L IH1 V"), 1, opinion(0.05, 0.9))!! < -2)
        // Little words, weak syllables, other sounds, and the places where natives let the two meet.
        assertNull(lean("is", "IH1 Z", 0))
        assertNull(lean("coffee", "K AA1 F IY0", 3))
        assertNull(lean("bed", "B EH1 D", 1))
        assertNull(lean("here", "HH IY1 R", 1))
        assertNull(lean("thing", "TH IH1 NG", 1))
        // Where the ear heard neither of them, it has no opinion.
        assertEquals(0.0, ShipAndSheep.lean("live", sounds("L IH1 V"), 1, opinion(1e-6, 1e-6))!!, 1e-6)
    }

    @Test
    fun oldResultsOpenAndSayNothing() {
        val json = Json { ignoreUnknownKeys = true }
        val s = sentence(word("live", Phone.IH, null))
        val text = json.encodeToString(SpeechAssessment.serializer(), s)
        assertTrue(text, "lean" !in text)
        assertEquals(0, ShipAndSheep.of(listOf(json.decodeFromString(SpeechAssessment.serializer(), text) as SpeechAssessment.Assessed)).words)
        val kept = json.decodeFromString(SpeechAssessment.serializer(), json.encodeToString(SpeechAssessment.serializer(), sentence(word("live", Phone.IH, -2.25)))) as SpeechAssessment.Assessed
        assertNotNull(kept.words.single().sounds.single().lean)
        assertEquals(-2.25, ShipAndSheep.of(listOf(kept)).ship.single().lean, 1e-6)
    }
}
