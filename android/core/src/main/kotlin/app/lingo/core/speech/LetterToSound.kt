package app.lingo.core.speech

/**
 * Rough letter-to-sound guess for words missing from the dictionary (names, brands). It only
 * keeps the alignment of the neighbouring words honest; a guessed word is never judged.
 */
internal object LetterToSound {
    private val rules = listOf(
        "tion" to "SH AH0 N", "sch" to "S K", "tch" to "CH", "igh" to "AY1", "ch" to "CH", "sh" to "SH", "th" to "TH", "ph" to "F",
        "ck" to "K", "ng" to "NG", "qu" to "K W", "ee" to "IY1", "ea" to "IY1", "oo" to "UW1", "ou" to "AW1", "ow" to "OW1",
        "ai" to "EY1", "ay" to "EY1", "oa" to "OW1", "oi" to "OY1", "oy" to "OY1", "au" to "AO1", "aw" to "AO1", "ei" to "EY1",
        "ie" to "IY1", "er" to "ER0", "ir" to "ER1", "ur" to "ER1", "wh" to "W", "kn" to "N", "wr" to "R",
        "a" to "AE1", "b" to "B", "c" to "K", "d" to "D", "e" to "EH1", "f" to "F", "g" to "G", "h" to "HH", "i" to "IH1", "j" to "JH",
        "k" to "K", "l" to "L", "m" to "M", "n" to "N", "o" to "AA1", "p" to "P", "q" to "K", "r" to "R", "s" to "S", "t" to "T",
        "u" to "AH1", "v" to "V", "w" to "W", "x" to "K S", "y" to "IY0", "z" to "Z",
    )

    fun guess(word: String): Pronunciation? {
        val w = word.lowercase().filter { it in 'a'..'z' }.replace(Regex("(.)\\1")) { m -> if (m.value == "ee" || m.value == "oo") m.value else m.value.take(1) }
        if (w.isEmpty()) return null
        val out = ArrayList<String>()
        var i = 0
        while (i < w.length) {
            if (i == w.length - 1 && w[i] == 'e' && out.size > 1) break // silent final e
            val (letters, sounds) = rules.first { w.startsWith(it.first, i) }
            out += sounds
            i += letters.length
        }
        return Lexicon.pronunciation(out.joinToString(" "))
    }
}
