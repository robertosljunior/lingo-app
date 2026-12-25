package app.lingo.core.speech

/**
 * A place where the text lets two words touch, and what the sound says happened there. The first is an
 * opportunity, the second is a measure: only together do they say anything about the learner.
 */
class LinkHeard(val link: Link, /** Where the second of the two words is in [SpeechAssessment.Assessed.words]. */ val word: Int, val touch: Touch, val first: String, val second: String)

/** What became of the opportunities of a sentence. Those the sound cannot decide are left out of the count. */
class LinksHeard(val all: List<LinkHeard>) {
    val joined: Int get() = all.count { it.touch == Touch.JOINED }
    val apart: List<LinkHeard> get() = all.filter { it.touch == Touch.APART }
    val decided: Int get() = joined + apart.size

    /** By the place of the second word, for the screen. */
    val byWord: Map<Int, Touch> get() = all.filter { it.touch != Touch.UNSURE }.associate { it.word to it.touch }

    companion object {
        fun of(speech: ConnectedSpeech, a: SpeechAssessment.Assessed): LinksHeard {
            val f = speech.of(a.text)
            val free = Breaths.of(f.words)
            val stops = Breaths.stops(a)
            return LinksHeard(f.links.mapNotNull { l ->
                // "7:30" is one word on paper and two in the mouth: only plain words are compared.
                val i = a.words.indexOfFirst { it.at == f.at[l.after + 1].first }
                val touch = a.words.getOrNull(i)?.touch ?: return@mapNotNull null
                // Between two ideas anybody may breathe, and whoever stops to look for a word joins it to nothing: that is no link that was missed.
                // Only when the whole sentence comes out piece by piece do its pauses tell how somebody joins words.
                if (touch == Touch.APART && (l.after in free || stops[i].let { it == Breaths.Stop.IDEA || it == Breaths.Stop.SEARCH })) return@mapNotNull null
                if (i == 0 || a.words[i - 1].at != f.at[l.after].first) null else LinkHeard(l, i, touch, f.words[l.after], f.words[l.after + 1])
            })
        }
    }
}
