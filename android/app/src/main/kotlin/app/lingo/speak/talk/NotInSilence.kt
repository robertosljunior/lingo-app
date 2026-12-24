package app.lingo.speak.talk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Nobody who was asked something stays silent for long: when nothing has come after [ms], [aloud] says so, once. */
internal fun <T : Any> Flow<T>.notInSilence(ms: Long, aloud: suspend () -> T?): Flow<T> = channelFlow {
    val begun = CompletableDeferred<Unit>()
    val waiting = launch { if (withTimeoutOrNull(ms) { begun.await() } == null) aloud()?.let { if (!begun.isCompleted) send(it) } }
    collect {
        begun.complete(Unit)
        // Whatever is being said aloud comes first, whole.
        waiting.join()
        send(it)
    }
    begun.complete(Unit)
}
