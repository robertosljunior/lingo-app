package app.lingo.core.speech

/**
 * Places where two sounds of English meet, so that either of them is right: the vowel of "near" and of "thing", of "marry" and of "sure", the middle of
 * "conscious" and of "question". Natives blur them, and there the judge blamed them up to a third of the time, while everywhere else it is two sounds in a
 * thousand (tools/lab/marks.py, 1,600 sentences of readers who may teach). What nobody has to tell apart is neither a mistake nor an accent.
 *
 * And places where two words meet. "Have to" is "haf to", "in Paris" is "im Paris", "going to" is "goin' to": every book on connected speech has them, and
 * whoever speaks well does it without noticing. 29 natives reading the news (VCTK) were blamed for the F of "have to" 73 times out of 133, for the M of "in
 * place" in 11 of 100, for the short vowel of "review" in 17 of 100. A learner who gets there is praised for it, and not corrected.
 */
internal object Meeting {
    /** "Marry" and "character" have the vowel of "cat" for some and that of "bed" for others; "very" has one. */
    fun marries(word: String): Boolean = "arr" in word.lowercase() || "chara" in word.lowercase()

    /** Sounds that take the voice away from a V, a Z or a DH right before them. */
    private val voiceless = setOf(Phone.P, Phone.T, Phone.K, Phone.F, Phone.TH, Phone.S, Phone.SH, Phone.CH, Phone.HH)

    /** Sounds for which the tongue goes up while the lips are still closed: "I'm not" is "I'n not", and "I'm going" ends in the back of the mouth. */
    private val tongue = setOf(Phone.N, Phone.T, Phone.D, Phone.S, Phone.Z, Phone.SH, Phone.CH, Phone.JH, Phone.TH, Phone.DH, Phone.L, Phone.R, Phone.Y, Phone.K, Phone.G)

    /**
     * What else the sound at place [k] of a word may be. Nothing, nearly everywhere.
     *
     * @param then the first sound of the word that follows without a pause
     */
    fun twins(word: String, sounds: List<Sound>, k: Int, then: Phone? = null): Set<Phone> {
        val before = sounds.getOrNull(k - 1)?.phone
        val next = sounds.getOrNull(k + 1)?.phone
        val last = k == sounds.lastIndex
        val after = if (last) then else next
        return when (sounds[k].phone) {
            Phone.IH -> if (next == Phone.R || next == Phone.NG) setOf(Phone.IY) else emptySet()
            // "Idea", "being" and "theatre" glide on; in "review" and "happy" the vowel is weak, and short for half of the English.
            Phone.IY -> if (next == Phone.R || next == Phone.NG || next?.isVowel == true || weak(sounds, k)) setOf(Phone.IH) else emptySet()
            // "They were" and "they're" are said in a hurry by everybody.
            Phone.EY -> if (word.startsWith("they", true)) setOf(Phone.EH) else emptySet()
            Phone.AE -> if (next == Phone.R) setOf(Phone.EH) else emptySet()
            Phone.EH -> if (next == Phone.R && marries(word)) setOf(Phone.AE) else emptySet()
            Phone.UH -> if (next == Phone.R) setOf(Phone.UW, Phone.AA, Phone.ER) else emptySet()
            Phone.UW -> if (next == Phone.R) setOf(Phone.UH, Phone.AA) else emptySet()
            // Between an N and an SH the tongue makes a T by itself, "conchous", and from "lunch" and "question" it may take one away.
            Phone.SH -> if (before == Phone.N) setOf(Phone.CH) else emptySet()
            Phone.CH -> if (before == Phone.N || before == Phone.S) setOf(Phone.SH) else emptySet()
            // The V of the commonest little word is hardly more than the lips coming near. And "have to", "of course", "has to", "with some": no voice before
            // a sound that has none.
            Phone.V -> (if (word.equals("of", true)) setOf(Phone.B) else emptySet()) + if (last && after in voiceless) setOf(Phone.F) else emptySet()
            Phone.Z -> if (last && after in voiceless) setOf(Phone.S) else emptySet()
            Phone.DH -> if (last && after in voiceless) setOf(Phone.TH) else emptySet()
            // "Im Paris", "tem men", "om fire": the lips are on their way already.
            Phone.N -> if (after == Phone.P || after == Phone.B || after == Phone.M || after == Phone.F || after == Phone.V) setOf(Phone.M) else emptySet()
            Phone.M -> if (word.lowercase().replace('’', '\'') == "i'm" && after in tongue) setOf(Phone.N, Phone.NG) else emptySet()
            Phone.NG -> if (last && ing(word, sounds)) setOf(Phone.N) else emptySet()
            // "People were": the tongue never gets up.
            Phone.L -> if (last && after == Phone.W) setOf(Phone.UW, Phone.OW) else emptySet()
            else -> emptySet()
        }
    }

    /** The ending of "going" and "nothing", which half of the world says as "goin'". Never that of "thing" and "bring": there it would be another word. */
    fun ing(word: String, sounds: List<Sound>): Boolean = word.endsWith("ing", true) && sounds.last().phone == Phone.NG && sounds.count { it.phone.isVowel } > 1

    /** No strong vowel: that of "happy", and that of "review" and "replace", where the strong one is still to come. */
    private fun weak(sounds: List<Sound>, k: Int): Boolean = sounds[k].stress == 0 || sounds[k].stress == 2 && sounds.take(k).none { it.phone.isVowel } && sounds.drop(k + 1).any { it.stress == 1 }

    /** "Some more", "from me": two of the same are said as one, and nobody can say that the first is missing. */
    fun doubled(last: Phone, next: Phone?): Boolean = last == next && !last.isVowel
}
