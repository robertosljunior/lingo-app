package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class HabitsTest {
    private val limits = Habits.Limits(-2.0, 1.0)
    private fun habit(sound: Phone, becomes: Phone?, little: Boolean = false) = Habit(sound, becomes, Habit.Where.ANY, little, limit = 0.0, sure = 3.0)
    private val word = Lexicon.pronunciation("TH IH1 NG K").sounds
    private val the = Lexicon.pronunciation("DH AH0").sounds

    /** Ratios of one word where sound [i] came out as [q] with [evidence]; everything else is far from any slip. */
    private fun ratios(n: Int, i: Int, q: Phone, evidence: Double): CtcRatios {
        val sub = DoubleArray(n * Phone.COUNT) { -20.0 }
        sub[i * Phone.COUNT + q.ordinal] = evidence
        return CtcRatios(n, -1.0, sub, DoubleArray(n) { -20.0 }, DoubleArray((n + 1) * Phone.INSERTABLE.size) { -20.0 })
    }

    private fun opinion(vararg heard: Pair<Phone, Double>) = FloatArray(Phone.COUNT) { ln(1e-6).toFloat() }.also { p -> heard.forEach { (q, share) -> p[q.ordinal] = ln(share).toFloat() } }

    @Test
    fun theSecondEarDecidesWhenTheFirstOneGuessedTheWord() {
        val h = Habits(listOf(habit(Phone.TH, Phone.S)), limits, limits, Habits.EarTrust(weight = 2.0, floor = 0.02))
        // The sentence made the first ear hear "think"; the second one heard a clear S.
        val r = ratios(4, 0, Phone.S, -3.0)
        assertTrue(h.at(0, 0, word, false, null, r, opinion(Phone.S to 0.98))!!.certain)
        assertNull(h.at(0, 0, word, false, null, r, opinion(Phone.TH to 0.95, Phone.S to 0.02)))
        // It heard neither: whatever it prefers is a guess.
        assertNull(h.at(0, 0, word, false, null, r, opinion(Phone.M to 0.9, Phone.S to 0.004, Phone.TH to 0.0001)))
        // Limits measured with two ears mean nothing for one.
        assertNull(h.at(0, 0, word, false, null, ratios(4, 0, Phone.S, 9.0), null))
    }

    @Test
    fun aHabitMayHaveItsOwnBalanceOfTheEars() {
        val alike = habit(Phone.TH, Phone.S)
        val r = ratios(4, 0, Phone.S, -3.0)
        val heard = opinion(Phone.S to 0.6, Phone.TH to 0.3)
        assertNull(Habits(listOf(alike), limits, limits, Habits.EarTrust(weight = 2.0, floor = 0.02)).at(0, 0, word, false, null, r, heard))
        assertNotNull(Habits(listOf(alike.copy(ear = Habits.EarTrust(weight = 16.0, floor = 0.02))), limits, limits, Habits.EarTrust(weight = 2.0, floor = 0.02)).at(0, 0, word, false, null, r, heard))
        assertTrue(Habits(listOf(alike.copy(ear = Habits.EarTrust(1.0, 0.02))), limits, limits).needsEar)
    }

    @Test
    fun anSBeforeNIsSearchedForAZ() {
        val h = Habits(listOf(Habit(Phone.S, Phone.Z, Habit.Where.HUMMING, limit = 0.0, sure = 3.0)), limits, limits)
        assertTrue(h.at(0, 0, Lexicon.pronunciation("S N OW1").sounds, false, null, ratios(3, 0, Phone.Z, 5.0))!!.certain)
        assertNull(h.at(0, 0, Lexicon.pronunciation("S T AA1 P").sounds, false, null, ratios(4, 0, Phone.Z, 5.0)))
        assertNull(h.at(0, 0, Lexicon.pronunciation("S OW1").sounds, false, null, ratios(2, 0, Phone.Z, 5.0)))
    }

    @Test
    fun littleWordsHaveTheirOwnLimits() {
        val content = Habits(listOf(habit(Phone.DH, Phone.D)), limits, limits)
        val little = Habits(listOf(habit(Phone.DH, Phone.D, little = true)), limits, limits)
        val r = ratios(2, 0, Phone.D, 5.0)
        assertNull(content.at(0, 0, the, true, null, r))
        assertNotNull(little.at(0, 0, the, true, null, r))
        // "in the": the TH melts into the N in every native mouth.
        assertNull(little.at(0, 0, the, true, Phone.N, r))
        assertNotNull(little.at(0, 0, the, true, Phone.K, r))
        assertTrue(Habits.isLittle("The"))
        assertTrue(Habits.isLittle("don’t"))
        assertFalse(Habits.isLittle("think"))
    }

    @Test
    fun theLimitsOfTheAppMakeSense() {
        val h = Habits.parse(TestData.asset("habits.json").readText())
        assertEquals(h.needsEar, TestData.asset("ear.onnx").exists() && h.needsEar)
        assertTrue(h.vowelAfter.sure >= h.vowelAfter.limit)
    }
}