package app.lingo.core.talk

/**
 * Decides when the learner has finished speaking, from the speech probability of each 32 ms.
 * Learners stop to think in the middle of a sentence, so the wait is generous for beginners and
 * grows a little after a short utterance: being cut off is worse than waiting half a second.
 *
 * Silence alone cannot tell somebody who has finished from somebody who is looking for a word. After half a second
 * [asks] is true once: whoever listened to what was said so far may answer with [opinion], and the wait of this one
 * silence becomes shorter or longer.
 */
class TurnDetector(level: Double, isChild: Boolean, /** 1 for most people; more for somebody who asked for time, or was cut before. */ more: Double = 1.0, private val frameMs: Int = 32) {
    enum class State { WAITING, SPEAKING, ENDED }

    private val patienceMs = ((1900 - 230 * (level - 1).coerceIn(0.0, 4.0) + if (isChild) 350 else 0) * more).toInt()
    private var speechMs = 0
    private var silenceMs = 0
    private var run = 0
    private var totalMs = 0
    private var stretch = 1.0

    var state = State.WAITING
        private set

    /** Milliseconds since the last sound of the voice. */
    val quietMs: Int get() = silenceMs

    /** Which silence of the answer this is. What was thought about an earlier one says nothing about this one. */
    var pause = 0
        private set

    val asks: Boolean get() = state == State.SPEAKING && silenceMs in ASK_MS until ASK_MS + frameMs

    /** @param stretch how much longer than usual to wait, 1 as usual; it comes from another thread, and may come too late */
    @Synchronized
    fun opinion(pause: Int, stretch: Double) {
        if (pause == this.pause) this.stretch = stretch
    }

    @Synchronized
    fun feed(probability: Float): State {
        if (state == State.ENDED) return state
        val voice = probability > if (state == State.SPEAKING) 0.35f else 0.5f
        if (voice) {
            run += frameMs
            if (silenceMs > 0) {
                pause++
                stretch = 1.0
            }
            silenceMs = 0
        } else {
            run = 0
            silenceMs += frameMs
        }
        if (state == State.WAITING) {
            // A click or a cough is not an answer.
            if (run >= 96) {
                state = State.SPEAKING
                speechMs = run
                totalMs = run
            }
            return state
        }
        totalMs += frameMs
        if (voice) speechMs += frameMs
        if (silenceMs >= patience() || totalMs >= MAX_MS) state = if (speechMs >= MIN_SPEECH_MS) State.ENDED else State.WAITING
        if (state == State.WAITING) {
            speechMs = 0
            totalMs = 0
        }
        return state
    }

    /** Whoever has talked for long is not cut in the middle of a word: the next breath is taken for the end. */
    private fun patience(): Int = if (totalMs >= LONG_MS) BREATH_MS else maxOf(LEAST_MS, ((patienceMs + if (speechMs < 900) 500 else 0) * stretch).toInt())

    companion object {
        /** Longer sounds would take more memory from the recogniser than a phone may have left next to a language model. */
        const val MAX_MS = 30_000
        const val ASK_MS = 480
        private const val LONG_MS = 24_000
        private const val BREATH_MS = 400
        private const val LEAST_MS = 600
        private const val MIN_SPEECH_MS = 190
    }
}
