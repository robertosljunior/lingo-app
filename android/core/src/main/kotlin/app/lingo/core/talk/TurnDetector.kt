package app.lingo.core.talk

/**
 * Decides when the learner has finished speaking, from the speech probability of each 32 ms.
 * Learners stop to think in the middle of a sentence, so the wait is generous for beginners and
 * grows a little after a short utterance: being cut off is worse than waiting half a second.
 */
class TurnDetector(level: Double, isChild: Boolean, private val frameMs: Int = 32) {
    enum class State { WAITING, SPEAKING, ENDED }

    private val patienceMs = (1900 - 230 * (level - 1).coerceIn(0.0, 4.0)).toInt() + if (isChild) 350 else 0
    private var speechMs = 0
    private var silenceMs = 0
    private var run = 0
    private var totalMs = 0

    var state = State.WAITING
        private set

    /** Milliseconds since the last sound of the voice. */
    val quietMs: Int get() = silenceMs

    fun feed(probability: Float): State {
        if (state == State.ENDED) return state
        val voice = probability > if (state == State.SPEAKING) 0.35f else 0.5f
        if (voice) {
            run += frameMs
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
        val patience = patienceMs + if (speechMs < 900) 500 else 0
        if (silenceMs >= patience || totalMs >= MAX_MS) state = if (speechMs >= MIN_SPEECH_MS) State.ENDED else State.WAITING
        if (state == State.WAITING) {
            speechMs = 0
            totalMs = 0
        }
        return state
    }

    companion object {
        const val MAX_MS = 24_000
        private const val MIN_SPEECH_MS = 190
    }
}
