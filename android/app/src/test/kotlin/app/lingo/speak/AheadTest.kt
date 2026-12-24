package app.lingo.speak

import app.lingo.speak.talk.Ahead
import app.lingo.speak.talk.notInSilence
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The words are looked for while the learner is still silent. */
class AheadTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = AtomicInteger()

    @Test
    fun nothingIsHeardTwiceWhenNothingFollowed() = runBlocking {
        val a = Ahead(scope) { asked.incrementAndGet(); "said ${it.size}" }
        assertNotNull(a.begin(FloatArray(100)))
        assertEquals("said 100", a.of(FloatArray(100)))
        assertEquals(1, asked.get())
    }

    @Test
    fun whateverFollowedIsHeardToo() = runBlocking {
        val a = Ahead(scope) { asked.incrementAndGet(); "said ${it.size}" }
        a.begin(FloatArray(100))!!.await()
        assertEquals("said 250", a.of(FloatArray(250)))
        assertEquals(2, asked.get())
    }

    @Test
    fun slowEarsAreNotAskedAgainBeforeTheyAreDone() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val a = Ahead(scope) { asked.incrementAndGet(); gate.await(); it.size }
        val first = a.begin(FloatArray(10))!!
        assertNull(a.begin(FloatArray(20)))
        gate.complete(Unit)
        first.await()
        assertEquals(20, a.of(FloatArray(20)))
        assertEquals(2, asked.get())
    }

    @Test
    fun aGuessThatFailedIsMadeAgain() = runBlocking {
        val a = Ahead(scope) { if (asked.incrementAndGet() == 1) error("the first time it fails") else "fine" }
        a.begin(FloatArray(5))
        assertEquals("fine", a.of(FloatArray(5)))
    }

    @Test
    fun aLongSilenceIsFilledOnce() = runBlocking {
        val slow = flow { delay(400); emit("It is red."); delay(300); emit("And big.") }
        assertEquals(listOf("Let me think.", "It is red.", "And big."), slow.notInSilence(100) { "Let me think." }.toList())
        val quick = flow { emit("It is red."); delay(300); emit("And big.") }
        assertEquals(listOf("It is red.", "And big."), quick.notInSilence(100) { "Let me think." }.toList())
        assertEquals("nothing to say aloud", listOf("It is red.", "And big."), slow.notInSilence(100) { null }.toList())
        assertEquals("an answer that never comes", listOf("Let me think."), flow<String> { delay(300) }.notInSilence(100) { "Let me think." }.toList())
    }
}
