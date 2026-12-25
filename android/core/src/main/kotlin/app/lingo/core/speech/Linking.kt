package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How two neighbouring words met in the sound. [UNSURE] is an answer too: it is never shown as right or wrong. */
@Serializable
enum class Touch { JOINED, APART, UNSURE }

/** Hears a whole sentence once, and says for each boundary between two words how open it was: the higher, the further apart. */
fun interface LinkEar {
    /** @param at the boundaries, in the order of the answers */
    fun listen(pcm: FloatArray, at: List<Boundary>): FloatArray
}

/** Where one word may touch the next: the middle of its last sound and of the first of the other, in steps of 5 ms, and which sounds they are. */
class Boundary(val from: Int, val to: Int, val last: Phone, val first: Phone)

/**
 * Hears whether two words were said in one breath ("pick‿it‿up") or in blocks. The transcript is the same both
 * times, so only the sound can tell, and not by how quiet it gets: the closed T of somebody who speaks slowly is as
 * long as the pause of somebody who speaks quickly. So a small network hears the whole sentence, the pace of that
 * person and the noise of that room, and is told which two sounds meet.
 *
 * The network is made by tools/lab/links_gpu.py. The limits come from tools/lab/links.py, which sets them with some
 * readers and voices and judges them with others, slow speech by itself.
 */
class Linking(private val ear: LinkEar, limits: String) {
    /** Quick and slow speech have limits of their own: the closed sounds of somebody slow are as long as the pauses of somebody quick. */
    @Serializable
    private class Limits(
        val version: Int,
        /** From so many milliseconds a sound on, pauses included, somebody speaks slowly. */
        val slow: Int,
        /** Under the first the words were joined, over the second they were apart; for quick speech, and for slow. */
        val joined: List<Double>, val apart: List<Double>,
    )

    private val limits = json.decodeFromString(Limits.serializer(), limits).also { l ->
        require(l.version == 3 && l.joined.size == 2 && l.apart.size == 2 && l.joined.zip(l.apart).all { (j, a) -> j <= a }) { "links.json was made for something else" }
    }

    /** For each word, how it met the one before it. Null for the first word and where a sound was not found. */
    fun touches(pcm: FloatArray, sounds: List<Phone>, wordOf: IntArray, spans: List<FrameSpan>): List<Touch?> {
        val at = boundaries(sounds, wordOf, spans)
        val there = at.filterNotNull()
        // A word by itself meets nobody, and no network can be asked about nothing.
        if (there.isEmpty()) return at.map { null }
        val heard = ear.listen(pcm, there).iterator()
        val k = if (pace(spans) >= limits.slow) 1 else 0
        return at.map { b -> if (b == null) null else heard.next().let { if (it > limits.apart[k]) Touch.APART else if (it < limits.joined[k]) Touch.JOINED else Touch.UNSURE } }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** One for each word: its boundary with the word before it. */
        internal fun boundaries(sounds: List<Phone>, wordOf: IntArray, spans: List<FrameSpan>): List<Boundary?> = List((wordOf.lastOrNull() ?: -1) + 1) { w ->
            val b = wordOf.indexOf(w)
            val a = b - 1
            if (a < 0 || spans[a].isEmpty || spans[b].isEmpty) null else Boundary(middle(spans[a]), middle(spans[b]), sounds[a], sounds[b])
        }

        /** Milliseconds for each sound of the sentence, pauses included, from the first that was found to the last. */
        internal fun pace(spans: List<FrameSpan>): Double {
            val found = spans.filter { !it.isEmpty }
            return if (found.isEmpty()) 0.0 else (found.last().end + 1 - found.first().start) * 20.0 / spans.size
        }

        /** Spans are counted in frames of 20 ms. */
        private fun middle(s: FrameSpan) = (s.start + s.end + 1) * 2
    }
}
