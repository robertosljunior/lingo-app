package app.lingo.core.speech

/**
 * Finds which letters of a written word are its strong syllable: GEnius, toMORrow, phoTOgrapher.
 * English spelling does not say it, so each letter is matched with the sound it most likely stands for
 * and the syllable is cut where the dictionary cuts the sounds.
 */
object StrongSyllable {

    /**
     * "Transport" and "subject" are strong at the beginning or at the end, by what they mean there. When the ways to say
     * a word disagree, nothing is marked: no help is better than the wrong one.
     */
    fun of(word: String, all: List<Pronunciation>): IntRange? {
        val found = all.filter { it.syllables > 1 }.map { of(word, it) }
        val first = found.firstOrNull() ?: return null
        fun vowel(r: IntRange?) = r?.firstOrNull { word[it].lowercaseChar() in "aeiouy" }
        return first.takeIf { found.all { r -> vowel(r) == vowel(first) } }
    }

    /** Null for words of one syllable and when the letters cannot be matched with confidence. */
    fun of(word: String, p: Pronunciation): IntRange? {
        if (p.syllables < 2) return null
        val strong = p.sounds.filter { it.phone.isVowel }.indexOfFirst { it.stress == 1 }.takeIf { it >= 0 } ?: return null
        val (a, b) = starts(word, p)?.let { it[strong] to it[strong + 1] } ?: return null
        return if (b > a) a until b else null
    }

    /** The letters of every syllable, in order and without gaps; null when they cannot be matched with confidence, or one would have no vowel to read. */
    fun cuts(word: String, p: Pronunciation): List<IntRange>? {
        val low = word.lowercase()
        return starts(word, p)?.zipWithNext { a, b -> if (b > a) a until b else return null }?.takeIf { c -> c.all { r -> r.any { low[it] in "aeiouy" } || low.substring(r) in vowelless } }
    }

    /** Where each syllable begins in the letters, and where the last one ends. */
    private fun starts(word: String, p: Pronunciation): List<Int>? {
        val low = word.lowercase()
        val first = letters(low, p.sounds.map { it.phone }) ?: return null
        fun cut(i: Int): Int = when {
            // A double consonant is cut in the middle: recom-MEND, HAP-pened.
            i + 1 < low.length && low[i] == low[i + 1] && low[i] !in "aeiouy" -> i + 1
            // No English word begins with these letters, and no syllable is read with them in front: BACK-ward, KITCH-en.
            low.startsWith("ck", i) && i + 2 < low.length -> i + 2
            low.startsWith("tch", i) && i + 3 < low.length -> i + 3
            // COULD-n't, THAT-'ll, OP-ti-mis-m.
            low.startsWith("n't", i + 1) -> i + 1
            i + 1 < low.length && low[i + 1] == '\'' && low[i] !in "aeiouy" -> i + 1
            low.substring(i) in setOf("sm", "sms", "thm", "thms") -> low.indexOf('m', i)
            else -> i
        }
        val at = p.syllableStarts().mapIndexed { k, s -> if (k == 0) 0 else cut(first[s]) }.toIntArray() + word.length
        // "A" alone looks like any first letter. A short vowel takes the next consonant with it: AN-imal, OTH-er; a long one does not: O-ver.
        val vowels = p.sounds.filter { it.phone.isVowel }
        val k = vowels.indexOfFirst { it.stress == 1 }
        if (k in 0 until at.size - 2 && at[k + 1] == at[k] + 1 && vowels[k].phone in short) {
            val n = at[k + 1]
            val more = if (low.length > n + 1 && low.substring(n, n + 2) in setOf("th", "ch", "sh", "ph")) 2 else 1
            if (low[n] !in "aeiouy" && (n + more until at[k + 2]).any { low[it] in "aeiouy" }) at[k + 1] = n + more
        }
        return at.toList()
    }

    /** For each sound, the first letter that writes it. */
    private fun letters(w: String, sounds: List<Phone>): IntArray? {
        val n = w.length
        val m = sounds.size
        val far = 1e9
        val cost = Array(n + 1) { DoubleArray(m + 1) { far } }
        val step = Array(n + 1) { IntArray(m + 1) }
        cost[0][0] = 0.0
        for (i in 0..n) for (j in 0..m) {
            val here = cost[i][j]
            if (here >= far) continue
            fun reach(a: Int, b: Int, c: Double, s: Int) {
                if (here + c < cost[a][b]) { cost[a][b] = here + c; step[a][b] = s }
            }
            // One to four letters write one sound: "sh", "igh", "ough".
            // "Walked" ends in a T that is written ED; in "bleeding" the E belongs to the vowel.
            if (j < m) for (k in 1..minOf(4, n - i)) if (i + k == n || w[i] != 'e' || w[i + k - 1] != 'd') reach(i + k, j + 1, write(w.substring(i, i + k), sounds[j]), k)
            // One letter writes two sounds: the X of "expect", the U of "music", the O of "one".
            if (i < n && j + 1 < m && double(w[i], sounds[j], sounds[j + 1])) reach(i + 1, j + 2, 0.2, DOUBLE)
            // Silent letters stay with the sound before them; a sound nobody wrote is rare.
            if (i < n) reach(i + 1, j, if (w[i] == 'e' || w[i] == '\'') 0.6 else 1.0, SILENT)
            if (j < m) reach(i, j + 1, 2.0, UNWRITTEN)
        }
        if (cost[n][m] > 0.55 * n + 1) return null
        val first = IntArray(m)
        var i = n
        var j = m
        while (i > 0 || j > 0) when (val s = step[i][j]) {
            DOUBLE -> { i--; first[j - 1] = if (w[i] == 'x') i + 1 else i; first[j - 2] = i; j -= 2 }
            SILENT -> i--
            UNWRITTEN -> { j--; first[j] = i }
            else -> { i -= s; j--; first[j] = i }
        }
        return first
    }

    private fun double(c: Char, a: Phone, b: Phone) = when (c) {
        'x' -> a == Phone.K && b == Phone.S || a == Phone.G && b == Phone.Z || a == Phone.K && b == Phone.SH
        'u' -> a == Phone.Y && (b == Phone.UW || b == Phone.AH || b == Phone.UH || b == Phone.ER)
        'o' -> a == Phone.W && b == Phone.AH
        else -> false
    }

    /** How strange it is to write [p] with these letters. */
    private fun write(s: String, p: Phone): Double {
        if (p.isVowel) {
            val vowels = s.count { it in "aeiouy" }
            if (vowels == 0) return if (p == Phone.ER && s == "r" || p == Phone.AH && s.length == 1) 1.5 else 9.0
            if (s.first() !in "aeiouy") return 9.0
            val rest = s.dropWhile { it in "aeiouy" }
            val vowelPart = s.length - rest.length
            // "ia", "io", "ua" are usually two syllables; "ea", "ou", "ai" are one sound.
            val group = if (vowelPart == 1) 0.0 else if (s.take(vowelPart) in teams) 0.05 else 1.2
            return group + when (rest) {
                "" -> if (p == Phone.ER) 0.8 else 0.0
                "r" -> if (p == Phone.ER) 0.0 else 2.0
                "rr" -> if (p == Phone.ER) 0.1 else 9.0
                "w" -> if (p in round) 0.0 else 1.5
                "gh" -> 0.0
                "h", "l" -> 1.1
                else -> 9.0
            }
        }
        return if (s in spellings.getValue(p)) 0.0 else 9.0
    }

    private val short = setOf(Phone.AE, Phone.EH, Phone.IH, Phone.AH, Phone.AA, Phone.UH)
    private val vowelless = "n't 'll 'd 's 've m ms".split(' ').toSet()
    private const val DOUBLE = -1
    private const val SILENT = -2
    private const val UNWRITTEN = -3
    private val round = setOf(Phone.OW, Phone.AW, Phone.UW, Phone.AA)
    private val teams = "ai ay au aw ea ee ei eu ey ie oa oe oi oo ou oy ue ui eau eye uy ye".split(' ').toSet()
    private val spellings: Map<Phone, Set<String>> = mapOf(
        Phone.B to "b bb", Phone.CH to "ch tch t c", Phone.D to "d dd ed", Phone.DH to "th", Phone.F to "f ff ph gh", Phone.G to "g gg gu gh", Phone.HH to "h wh", Phone.JH to "j g dg d gg dj",
        Phone.K to "k c ck cc ch q qu", Phone.L to "l ll", Phone.M to "m mm mb mn", Phone.N to "n nn kn gn", Phone.NG to "ng n", Phone.P to "p pp", Phone.R to "r rr wr rh", Phone.S to "s ss c sc st ps",
        Phone.SH to "sh s ss c ch t ti ci si ssi sci g", Phone.T to "t tt ed bt th", Phone.TH to "th", Phone.V to "v vv f", Phone.W to "w wh u", Phone.Y to "y i", Phone.Z to "z zz s ss x",
    ).mapValues { it.value.split(' ').toSet() }
}
