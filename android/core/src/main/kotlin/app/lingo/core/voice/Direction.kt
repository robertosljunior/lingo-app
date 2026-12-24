package app.lingo.core.voice

/**
 * What has just happened on a call, as the app knows it from the scene and from its own decisions. There is nothing in here
 * about how the learner sounds, looks or feels: that is never guessed.
 */
data class Moment(
    /** The very first words, and the goodbye. */
    val opening: Boolean = false, val closing: Boolean = false,
    /** The learner asked to hear it again, answered in Portuguese, or said nothing: somebody helps. */
    val lost: Boolean = false,
    /** A word is being explained. */
    val explaining: Boolean = false,
    /** What the learner said has reached a goal of the scene. */
    val reached: Boolean = false,
)

/**
 * How a line is meant, by what happened before it, by its place in the answer and by its punctuation. The words of a line are only
 * compared with a short list of how people begin when they are surprised or have to say no; they are never read as an order, so
 * nobody can write "say this angrily" into a scene and get it.
 */
object Direction {
    /** @param at which sentence of the answer it is, from 0 */
    fun of(m: Moment, text: String, at: Int): Intent {
        val t = text.trim()
        val low = t.lowercase()
        return when {
            m.explaining -> Intent.CLEAR
            m.lost -> if (at == 0) Intent.SUPPORT else Intent.CLEAR
            m.opening && at == 0 || m.closing && at > 0 -> Intent.WELCOME
            t.endsWith("?!") || t.endsWith("!?") || t.endsWith("!") && amazed.any { low.startsWith(it) } -> Intent.SURPRISED
            refusing.any { low.startsWith(it) } -> Intent.SERIOUS
            m.reached && at == 0 -> Intent.PLEASED
            t.endsWith("?") -> Intent.CURIOUS
            at >= 2 -> Intent.TELLING
            else -> Intent.PLAIN
        }
    }

    private val amazed = listOf("wow", "no way", "really", "oh my", "you're kidding", "you are kidding", "what a surprise")
    private val refusing = listOf("i'm afraid", "i am afraid", "unfortunately", "i'm sorry, but", "i am sorry, but", "that's not possible", "we can't", "i can't let")
}

/** Whoever explains or helps takes a little more time. A voice does it by itself; nothing is stretched. */
val Intent.pace: Float get() = if (this == Intent.CLEAR) 0.93f else if (this == Intent.SUPPORT) 0.96f else 1f
