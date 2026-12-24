package app.lingo.core.talk

/**
 * Whether somebody has begun to talk while another person is still talking. Half a second of voice with hardly a gap is somebody
 * who wants to say something; a cough, an "mm" or a chair is not.
 */
class SpeakingUp {
    private val last = ArrayDeque<Boolean>()

    /** @param voice probability of a voice in the next 32 ms. @return true once it is clear, and from then on for as long as it lasts */
    fun feed(voice: Float): Boolean {
        last.addLast(voice >= SURE)
        if (last.size > FRAMES) last.removeFirst()
        return last.size == FRAMES && last.count { it } >= ENOUGH
    }

    companion object {
        /** About 450 ms: what has to be kept so that the first word is not lost. */
        const val FRAMES = 14
        private const val ENOUGH = 12
        private const val SURE = 0.7f
    }
}
