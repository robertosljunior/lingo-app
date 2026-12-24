package app.lingo.speak.talk

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A real phone call comes in while the other person is in the middle of an answer. */
class ScriptTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Test
    fun theRestIsStillThereAfterAPause() = runBlocking {
        val asked = AtomicInteger()
        val more = CompletableDeferred<Unit>()
        val script = Script(
            scope,
            flow {
                asked.incrementAndGet()
                emit("I'm sorry, the room is taken.")
                more.await()
                emit("But I have another one.")
                emit("Do you want to see it?")
            },
        )
        assertEquals("I'm sorry, the room is taken.", script.from(0).first())
        // Nobody listens now, and the answer is written to its end.
        more.complete(Unit)
        delay(50)
        assertEquals(listOf("I'm sorry, the room is taken.", "But I have another one.", "Do you want to see it?"), withTimeout(5000) { script.from(0).toList() })
        assertEquals(listOf("But I have another one.", "Do you want to see it?"), withTimeout(5000) { script.from(1).toList() })
        assertEquals("nobody was asked twice", 1, asked.get())
    }

    @Test
    fun aPauseBeforeTheFirstWordLosesNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val script = Script(scope, flow { gate.await(); emit("Yes!"); emit("Come in.") })
        val early = scope.launch { script.from(0).toList() }
        delay(30)
        early.cancel()
        gate.complete(Unit)
        assertEquals(listOf("Yes!", "Come in."), withTimeout(5000) { script.from(0).toList() })
        assertEquals(1, script.indexOf(script.from(1).first()))
    }

    @Test
    fun whoeverIsInterruptedWritesNoMore() = runBlocking {
        val written = AtomicInteger()
        val script = Script(scope, flow { while (true) { emit("line ${written.incrementAndGet()}"); delay(5) } })
        script.from(0).take(2).toList()
        script.close()
        delay(40)
        val n = written.get()
        delay(60)
        assertEquals(n, written.get())
    }

    /** A model that breaks in the middle ends the call with a word of explanation, as before: it does not leave it hanging. */
    @Test
    fun whatBreaksIsNotHidden() = runBlocking {
        var told: Throwable? = null
        val heard = ArrayList<String>()
        try {
            coroutineScope {
                val script = Script(this, flow<String> { emit("Well,"); error("out of memory") })
                script.from(0).collect { line -> heard.add(line) }
                delay(5000)
            }
        } catch (e: IllegalStateException) {
            told = e
        }
        assertTrue("$told", told?.message == "out of memory")
        assertFalse(heard.size > 1)
    }
}
