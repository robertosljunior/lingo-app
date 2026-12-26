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
            for (p in e.pronunciations) out.getOrPut(key(p.sounds.map { code(it.phone, it.symbol) })) { ArrayList(1) }.add(Known(e.word, e.zipf))
        }
        out
    }

    /** Reads the words, some hundredths of a second: whoever does it before the first mistake keeps nobody waiting. */
    fun warm() {
        bySound
    }

    /** The common word that [word] became by what happened to its sound [i], or null when it became none that anybody would think of. */
    fun of(word: WordResult, i: Int): String? {
        // "And" without its D and "his" without its H are how natives say them.
        if (Habits.isLittle(word.word)) return null
        val meant = lexicon.find(word.word)?.zipf ?: return null
        val s = word.sounds[i]
        val sounds = word.sounds.map { code(it.phone, it.symbol) }
        val before = sounds.subList(0, i)
        val after = sounds.subList(i + 1, sounds.size)
        // The judge does not know which of its two vowels an "ah" was. What was heard may be either; what was not touched is what the dictionary has.
        fun either(p: Phone) = if (p == Phone.AA) listOf(p.ordinal, OPEN_O) else listOf(p.ordinal)
        val support = if (s.vowel == null || s.vowel in SUPPORT) SUPPORT else listOf(s.vowel)
        val heard = when {
            s.extraVowel == SoundResult.ExtraVowel.BEFORE -> support.map { before + it.ordinal + sounds[i] + after }
            s.extraVowel == SoundResult.ExtraVowel.AFTER -> support.map { before + sounds[i] + it.ordinal + after }
            s.verdict == SoundVerdict.GOOD -> return null
            s.verdict == SoundVerdict.MISSING -> listOf(before + after)
            s.heardAs != null -> either(s.heardAs).map { before + it + after }
            else -> return null
        }
        return heard.flatMap { bySound[key(it)].orEmpty() }.filter { it.word != word.word.lowercase() && it.zipf >= meant - RARER }.maxByOrNull { it.zipf }?.word
    }

    private fun key(sounds: List<Int>) = String(CharArray(sounds.size) { ('A'.code + sounds[it]).toChar() })

    /** The judge has one name for the vowels of "far" and "for" (see [Phone]), and whoever listens has two. */
    private fun code(p: Phone, symbol: String) = if (p == Phone.AA && symbol.startsWith('ɔ')) OPEN_O else p.ordinal

    private companion object {
        /** Ten times rarer than the word that was meant, and whoever listens does not think of it. */
        const val RARER = 1.0

        val OPEN_O = Phone.COUNT

        /** What Portuguese puts beside a consonant that stands alone. */
        val SUPPORT = listOf(Phone.IY, Phone.IH)
    }
}
