package app.lingo.core.speech

/**
 * What arrives when a sound goes wrong. "Three" with a T is "tree", and that is the word whoever listens gets; "think" with a T is no word at all, and is
 * understood as what it is. The first is worth telling before anything else, the second is an accent.
 *
 * @param known the common words that somebody may think of, one a line (assets/known_words.txt, made by tools/content/build_known_words.py): a dictionary is
 * full of names
 */
class AnotherWord(private val lexicon: Lexicon, known: Sequence<String>) {
    private class Known(val word: String, val zipf: Double)

    /** The words by their sounds, without the stress: nobody waits for that to understand another word. */
    private val bySound: Map<String, List<Known>> by lazy {
        val out = HashMap<String, MutableList<Known>>()
        for (w in known) {
            val e = lexicon.find(w.trim().ifEmpty { continue }) ?: continue
            for (p in e.pronunciations) out.getOrPut(key(p.sounds.map { it.phone })) { ArrayList(1) }.add(Known(e.word, e.zipf))
        }
        out
    }

    /** The common word that [word] became by what happened to its sound [i], or null when it became none that anybody would think of. */
    fun of(word: WordResult, i: Int): String? {
        // "And" without its D and "his" without its H are how natives say them.
        if (Habits.isLittle(word.word)) return null
        val meant = lexicon.find(word.word)?.zipf ?: return null
        val s = word.sounds[i]
        val sounds = word.sounds.map { it.phone }
        val before = sounds.subList(0, i)
        val after = sounds.subList(i + 1, sounds.size)
        val heard = when {
            s.extraVowel == SoundResult.ExtraVowel.BEFORE -> SUPPORT.map { before + it + s.phone + after }
            s.extraVowel == SoundResult.ExtraVowel.AFTER -> SUPPORT.map { before + s.phone + it + after }
            s.verdict == SoundVerdict.GOOD -> return null
            s.verdict == SoundVerdict.MISSING -> listOf(before + after)
            s.heardAs != null -> listOf(before + s.heardAs + after)
            else -> return null
        }
        return heard.flatMap { bySound[key(it)].orEmpty() }.filter { it.word != word.word.lowercase() && it.zipf >= meant - RARER }.maxByOrNull { it.zipf }?.word
    }

    private fun key(sounds: List<Phone>) = String(CharArray(sounds.size) { ('A'.code + sounds[it].ordinal).toChar() })

    private companion object {
        /** Ten times rarer than the word that was meant, and whoever listens does not think of it. */
        const val RARER = 1.0

        /** What Portuguese puts beside a consonant that stands alone. */
        val SUPPORT = listOf(Phone.IY, Phone.IH)
    }
}
