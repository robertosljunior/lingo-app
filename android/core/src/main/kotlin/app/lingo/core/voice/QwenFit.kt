package app.lingo.core.voice

/** What a phone can do with the experiment, by what was measured on that very phone, never by its name. */
enum class Fit {
    /** Quick enough to answer in a call. */
    CALLS,

    /** Good to be compared and listened to, for who is ready to wait. */
    PREVIEW,

    /** Not even that. */
    NOWHERE,
}

/**
 * @param firstMs until the first sound; @param wholeMs until the last; @param seconds of sound; @param silent when nothing was heard of it
 */
class Trial(val firstMs: Long, val wholeMs: Long, val seconds: Float, val silent: Boolean = false) {
    /** Seconds of work for each second of sound: over 1 the voice cannot keep up with itself. */
    val ratio: Float get() = if (seconds > 0) wholeMs / 1000f / seconds else Float.POSITIVE_INFINITY

    companion object {
        /** Whoever calls waits so long for the first word, no longer. The same limit as in the plan of version 0.5. */
        const val FIRST_MS = 1500L

        /** Fewer good lines than this prove nothing. */
        const val LINES = 3

        /** So many seconds of work for one of speech are no preview any more. */
        const val HOPELESS = 10f

        /**
         * Judges by the worst of [warm] lines that nobody had prepared: one that stops in the middle spoils a call, whatever the others
         * did. For the same reason one bad line settles it, and nobody has to wait for the rest; null while only good ones came, and
         * too few of them.
         */
        fun judge(warm: List<Trial>): Fit? = when {
            warm.any { it.silent || it.seconds <= 0f || it.ratio >= HOPELESS } -> Fit.NOWHERE
            warm.any { it.firstMs > FIRST_MS || it.ratio >= 1f } -> Fit.PREVIEW
            warm.size < LINES -> null
            else -> Fit.CALLS
        }
    }
}

/**
 * Keeps the experiment from taking the app down twice. Before its networks are opened, and until they have said something, a note is
 * left; if the note is still there when the app begins again, that was the end of it. Then the experiment rests until the learner asks
 * for it anew. The guard of the language model knows nothing of this one, and this one nothing of it.
 */
class QwenGuard(private val notes: Notes) {
    /** Kept over the end of the app. */
    interface Notes {
        var trying: Boolean
        var falls: Int
    }

    /** Asked once when the app begins, before anything is opened. */
    fun begin() {
        if (!notes.trying) return
        notes.trying = false
        notes.falls++
    }

    val resting: Boolean get() = notes.falls > 0

    /** The learner has read what happened, and wants to try again. */
    fun forgive() {
        notes.falls = 0
    }

    /** Around everything that has ended apps before: opening the networks, and the first line. An error that comes back as one is no fall. */
    suspend fun <T> around(work: suspend () -> T): T {
        notes.trying = true
        return try {
            work()
        } finally {
            notes.trying = false
        }
    }
}
