package app.lingo.speak.talk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * What somebody is going to say in one turn. It goes on being written while nobody listens: whoever comes back after a real
 * phone call hears the rest of the answer, and the language model is not asked the same thing twice.
 */
internal class Script<T : Any>(scope: CoroutineScope, source: Flow<T>) {
    private class Written<T>(val lines: List<T>, val over: Boolean)

    private val now = MutableStateFlow(Written<T>(emptyList(), false))
    private val writer = scope.launch {
        source.collect { now.value = Written(now.value.lines + it, false) }
        now.value = Written(now.value.lines, true)
    }

    /** What was written so far. */
    val lines: List<T> get() = now.value.lines

    fun indexOf(line: T): Int = now.value.lines.indexOfFirst { it === line }

    /** The lines from number [line] on, those that are written already and those that are still to come. */
    fun from(line: Int): Flow<T> = flow {
        var i = line
        while (true) {
            val w = now.first { it.lines.size > i || it.over }
            while (i < w.lines.size) emit(w.lines[i++])
            if (w.over) break
        }
    }

    /** Nobody wants to hear the rest. */
    fun close() = writer.cancel()
}
