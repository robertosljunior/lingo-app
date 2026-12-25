package app.lingo.core.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One main thing on the first screen, and always for the same reason (P2-03). */
class NextUpTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private fun lesson(id: String, hoursAgo: Long, left: Int = 3) = Begun(Begun.Kind.LESSON, id, "O TH de “think”", left, 0.4f, now - hoursAgo * hour)
    private fun call(id: String, hoursAgo: Long, left: Int = 2) = Begun(Begun.Kind.CALL, id, "Reunião", left, 0.3f, now - hoursAgo * hour)

    @Test
    fun theOrderIsAlwaysTheSame() {
        val a = lesson("a", 5)
        assertEquals(listOf(NextUp.GoOn(a), NextUp.Review(4), NextUp.New), NextUp.of(listOf(a), 4, now))
        assertEquals(listOf(NextUp.Review(1), NextUp.New), NextUp.of(emptyList(), 1, now))
        assertEquals("there is always something new", listOf(NextUp.New), NextUp.of(emptyList(), 0, now))
    }

    @Test
    fun whatWasLeftLastComesFirst() {
        val (a, b, c) = Triple(lesson("a", 30), call("b", 2), lesson("c", 9))
        assertEquals(listOf("b", "c", "a"), NextUp.of(listOf(a, b, c), 0, now).filterIsInstance<NextUp.GoOn>().map { it.what.id })
    }

    /** A lesson that only had its goodbye left, and one of last month, stand in nobody's way. */
    @Test
    fun whatAsksForNothingOrIsOldIsNotInFront() {
        assertEquals(listOf(NextUp.New), NextUp.of(listOf(lesson("a", 1, left = 0)), 0, now))
        assertEquals(1, NextUp.of(listOf(lesson("a", 7 * 24)), 0, now).size)
        assertEquals(2, NextUp.of(listOf(lesson("a", 7 * 24 - 1)), 0, now).size)
        assertEquals("a clock that was put back does not hide it", 2, NextUp.of(listOf(lesson("a", -3)), 0, now).size)
    }

    @Test
    fun answersAreCountedAndPages() {
        fun step(k: StepKind) = Step(k, "I think so.")
        val m = LearningModule("m", "snd.th", "TH", "", emptyList(), listOf(StepKind.SAY_SENTENCE, StepKind.LEARN, StepKind.LINKED, StepKind.LISTEN_PICK, StepKind.ANSWER, StepKind.MINI_CALL).map(::step), 2, 1)
        assertEquals(listOf(4, 3, 3, 2, 1, 0, 0), (0..6).map { NextUp.answersLeft(m, it) })
        assertEquals(listOf("falta uma resposta", "faltam duas respostas", "faltam 3 respostas"), (1..3).map { NextUp.missing(it) })
        assertEquals("faltam dois objetivos", NextUp.missing(2, "objetivo", "objetivos", feminine = false))
        assertTrue(NextUp.missing(1, "objetivo", "objetivos", feminine = false) == "falta um objetivo")
    }
}
