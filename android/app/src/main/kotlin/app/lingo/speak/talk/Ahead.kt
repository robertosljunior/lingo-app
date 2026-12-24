package app.lingo.speak.talk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/**
 * Understands an answer while the learner is still silent, without knowing yet whether it is over. When nothing follows, the
 * words are there the moment the silence is long enough, and the other person does not have to think about them first.
 */
class Ahead<T>(private val scope: CoroutineScope, private val understand: suspend (FloatArray) -> T) {
    private class Guess<T>(val sound: FloatArray, val result: Deferred<Result<T>>)

    @Volatile private var last: Guess<T>? = null

    /**
     * The learner stopped: [soFar] is the whole answer if nothing follows.
     *
     * @return null when the ears are still busy with an earlier silence: a phone that is slower than the pauses are long
     *   would only fall behind
     */
    fun begin(soFar: FloatArray): Deferred<Result<T>>? {
        if (last?.result?.isActive == true) return null
        return scope.async(Dispatchers.Default) { runCatching { understand(soFar) } }.also { last = Guess(soFar, it) }
    }

    /** What [whole] says: known already when nothing was added since the last silence. Another answer may be just as long, so the sounds are compared. */
    suspend fun of(whole: FloatArray): T = last?.takeIf { it.sound.contentEquals(whole) }?.result?.await()?.getOrNull() ?: understand(whole)
}
