package app.lingo.core.voice

/**
 * One of the ready-made voices of Phonon, as a person of the app speaks with it. All of it was measured, see
 * tools/lab/voice_cast.py, runs 51670126754 and 51677554862 of 24/12/2026; nobody real is imitated, the voices are the ones
 * their makers give away with the network.
 *
 * @param voice its file; @param gain brings everybody to the loudness of the other voices of the app
 * @param speeds words a minute when it is asked for no more time, and for 0.3, 0.6, 1 and 1.6 more
 * @param talk words a minute at the pace of a conversation, of this person
 * @param pitch a smaller throat than the one of the voice, for the children: said slower, played faster by as much
 */
class Timbre(val voice: String, val gain: Float, private val speeds: List<Int>, private val talk: Int = 185, val pitch: Float = 1f) {
    // Two readings differ a little by chance: nobody becomes quicker by asking for more time.
    private val pace = speeds.runningFold(Float.MAX_VALUE) { a, b -> minOf(a, b * pitch / talk) }.drop(1)

    /** What it can do by itself. Slower than this the player has to draw it out. */
    val paces: ClosedFloatingPointRange<Float> = pace.last()..pace.first()

    /** How much more time to ask for, in tenths, so that few different ones have to be kept ready. */
    fun delta(wanted: Float): Float {
        val w = wanted.coerceIn(paces)
        for (k in 0 until TIMES.lastIndex) if (w >= pace[k + 1]) {
            val f = if (pace[k] == pace[k + 1]) 0f else (pace[k] - w) / (pace[k] - pace[k + 1])
            return Math.round((TIMES[k] + f * (TIMES[k + 1] - TIMES[k])) * 10) / 10f
        }
        return TIMES.last()
    }

    companion object {
        private val TIMES = listOf(0f, 0.3f, 0.6f, 1f, 1.6f)

        /**
         * Who has one. Everybody sounds different from everybody, and from the people they are called with. Aoife, Isla and those who
         * have no face yet stay as they are: there is no voice from Ireland, Scotland, Australia or South Africa among them.
         */
        val CAST: Map<String, Timbre> = mapOf(
            "grace" to Timbre("4SZHfMpw-p46Ywgs", 1.07f, listOf(232, 191, 184, 176, 173)), "marcus" to Timbre("qIxlZ7Ei8KvWlyQH", 1.02f, listOf(228, 193, 189, 184, 171)),
            "mei" to Timbre("NbpkqMVS3CJeq2j8", 1.04f, listOf(237, 196, 193, 183, 179)), "sofia" to Timbre("nGzMHMPAWGaJFHOo", 0.99f, listOf(230, 193, 181, 181, 173)),
            "leila" to Timbre("bXwrkHhURL1VFJdG", 1.17f, listOf(217, 182, 178, 172, 165)), "elena" to Timbre("vjFyp2BcCyTlUmYb", 1.14f, listOf(220, 182, 172, 167, 159), talk = 175),
            "olivia" to Timbre("6PWnV0Nq4wu7RVBT", 1.01f, listOf(224, 185, 177, 172, 167)), "priya" to Timbre("uem82D50GRv2Dwma", 1.05f, listOf(221, 192, 187, 183, 174)),
            "lindiwe" to Timbre("gDT1nz7Ie36ZhL-C", 0.91f, listOf(230, 197, 180, 184, 175)), "amina" to Timbre("GgfEkEJtxZR7gnpy", 1.06f, listOf(225, 189, 180, 176, 171), talk = 190),
            "tom" to Timbre("YyKcxPG7iIgS3jsK", 0.86f, listOf(223, 186, 179, 174, 170), talk = 180), "dorothy" to Timbre("QXNr0SvkukLB4wPq", 1.26f, listOf(164, 137, 130, 124, 117), talk = 140),
            "arjun" to Timbre("PvPzJDkSRwW4LuQK", 0.77f, listOf(233, 198, 188, 183, 174)),
            // The children talk a little faster, as children do. The boys are a woman's and a young man's voice with a smaller throat.
            "zoe" to Timbre("Bla6SbVMczYnOhfK", 1.2f, listOf(228, 190, 176, 175, 169), talk = 200, pitch = 1.22f), "camila" to Timbre("D6COLz20Hw7uh3UK", 1.15f, listOf(230, 192, 185, 175, 167), talk = 200, pitch = 1.22f),
            "noah" to Timbre("NIWIOv5vTi5eRMj8", 1.18f, listOf(230, 195, 190, 186, 177), talk = 200, pitch = 1.12f), "lily" to Timbre("y9bQqIDnyxwqK01t", 1.1f, listOf(222, 192, 187, 182, 175), talk = 200, pitch = 1.22f),
            "rohan" to Timbre("dME3IWyZBvmh1n1q", 1.08f, listOf(232, 199, 191, 190, 182), talk = 205, pitch = 1.25f),
        )
    }
}
