package app.lingo.core.speech

/**
 * Places where two sounds of English meet, so that either of them is right: the vowel of "near" and of "thing", of "marry" and of "sure", the middle of
 * "conscious" and of "question". Natives blur them, and there the judge blamed them up to a third of the time, while everywhere else it is two sounds in a
 * thousand (tools/lab/marks.py, 1,600 sentences of readers who may teach). What nobody has to tell apart is neither a mistake nor an accent.
 */
internal object Meeting {
    /** "Marry" and "character" have the vowel of "cat" for some and that of "bed" for others; "very" has one. */
    fun marries(word: String): Boolean = "arr" in word.lowercase() || "chara" in word.lowercase()

    /** What else the sound at place [k] of a word may be. Nothing, nearly everywhere. */
    fun twins(word: String, sounds: List<Sound>, k: Int): Set<Phone> {
        val before = sounds.getOrNull(k - 1)?.phone
        val next = sounds.getOrNull(k + 1)?.phone
        return when (sounds[k].phone) {
            Phone.IH -> if (next == Phone.R || next == Phone.NG) setOf(Phone.IY) else emptySet()
            Phone.IY -> if (next == Phone.R || next == Phone.NG) setOf(Phone.IH) else emptySet()
            Phone.AE -> if (next == Phone.R) setOf(Phone.EH) else emptySet()
            Phone.EH -> if (next == Phone.R && marries(word)) setOf(Phone.AE) else emptySet()
            Phone.UH -> if (next == Phone.R) setOf(Phone.UW, Phone.AA, Phone.ER) else emptySet()
            Phone.UW -> if (next == Phone.R) setOf(Phone.UH, Phone.AA) else emptySet()
            // Between an N and an SH the tongue makes a T by itself, "conchous", and from "lunch" and "question" it may take one away.
            Phone.SH -> if (before == Phone.N) setOf(Phone.CH) else emptySet()
            Phone.CH -> if (before == Phone.N || before == Phone.S) setOf(Phone.SH) else emptySet()
            // The V of the commonest little word is hardly more than the lips coming near.
            Phone.V -> if (word.equals("of", true)) setOf(Phone.B) else emptySet()
            else -> emptySet()
        }
    }

    /** "Some more", "from me": two of the same are said as one, and nobody can say that the first is missing. */
    fun doubled(last: Phone, next: Phone?): Boolean = last == next && !last.isVowel
}
