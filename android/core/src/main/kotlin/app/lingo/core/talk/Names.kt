package app.lingo.core.talk

import app.lingo.core.speech.LetterToSound
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Pronunciation
import java.text.Normalizer

/**
 * How the voices say names and little noises that no dictionary has. Without this a voice that
 * works from a word list would skip them in silence, and nobody likes to lose their own name.
 */
object Names {
    /** Names of the people of the app and sounds people make, in the alphabet of the dictionary. */
    val known: Map<String, String> = mapOf(
        "aoife" to "IY1 F AH0", "lindiwe" to "L IH0 N D IY1 W EY0", "mei" to "M EY1", "rohan" to "R OW1 HH AH0 N", "camila" to "K AH0 M IY1 L AH0", "leila" to "L EY1 L AH0", "amina" to "AH0 M IY1 N AH0", "zoe" to "Z OW1 IY0",
        "stockport" to "S T AA1 K P AO2 R T", "leicester" to "L EH1 S T ER0", "atlanta" to "AH0 T L AE1 N T AH0", "aww" to "AO1", "aaah" to "AA1", "ooh" to "UW1", "nooo" to "N OW1", "noooo" to "N OW1", "ew" to "IY1 UW0", "mmm" to "M AH1 M",
        "hmm" to "HH AH1 M", "shh" to "SH", "yay" to "Y EY1", "yum" to "Y AH1 M", "hiya" to "HH AY1 Y AH0", "phew" to "F Y UW1", "haha" to "HH AA1 HH AA0", "priya" to "P R IY1 AH0", "maths" to "M AE1 TH S",
        "wifi" to "W AY1 F AY2", "tiktok" to "T IH1 K T AA2 K", "youtube" to "Y UW1 T UW2 B", "whatsapp" to "W AA1 T S AE2 P", "minecraft" to "M AY1 N K R AE2 F T", "roblox" to "R OW1 B L AA2 K S",
    )

    private val vowels = "aeiou"
    private val whole = listOf(
        "nh" to "N Y", "lh" to "L Y", "ch" to "SH", "rr" to "HH", "ss" to "S", "qu" to "K", "gu(?=[ei])" to "G", "ph" to "F", "th" to "T", "sh" to "SH", "x" to "SH", "\u00e7" to "S", "c(?=[eiy])" to "S", "c" to "K", "g(?=[eiy])" to "ZH", "g" to "G",
        "j" to "ZH", "h" to "", "ll" to "L", "nn" to "N", "tt" to "T", "s(?=[aeiou])(?<=[aeiou]s)" to "Z", "z" to "Z", "w" to "W", "k" to "K", "b" to "B", "d" to "D", "f" to "F", "l" to "L", "m" to "M", "n" to "N", "p" to "P", "q" to "K",
        "r" to "R", "s" to "S", "t" to "T", "v" to "V", "y" to "IY",
    ).map { Regex(it.first) to it.second }

    /**
     * Reads a Brazilian name aloud the way a kind English speaker would. Portuguese spelling is
     * regular, so a few rules are enough; the result only feeds the voices, never the marks.
     */
    fun read(name: String): Pronunciation? {
        val w = name.lowercase().trim()
        known[w]?.let { return Lexicon.pronunciation(it) }
        if (w.none { it.isLetter() }) return null
        val sounds = ArrayList<String>()
        var stressed = -1
        val marked = Normalizer.normalize(w, Normalizer.Form.NFD)
        var i = 0
        while (i < marked.length) {
            val c = marked[i]
            val accents = marked.drop(i + 1).takeWhile { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            if (c == 'c' && '\u0327' in accents) {
                sounds += "S"
                i += 1 + accents.length
                continue
            }
            if (c in vowels) {
                val tilde = '\u0303' in accents
                i += 1 + accents.length
                val next = marked.getOrNull(i)
                var v = when (c) {
                    'a' -> "AA"
                    'e' -> if ('\u0301' in accents) "EH" else "EY"
                    'i' -> "IY"
                    'o' -> "OW"
                    else -> "UW"
                }
                // "ao" with a tilde, "ei", "ai", "eu": one syllable each.
                if (tilde && c == 'a' && next == 'o' || c == 'a' && next == 'u') { v = "AW"; i++ } else if (c == 'a' && next == 'i') { v = "AY"; i++ } else if (c == 'e' && next == 'i') { v = "EY"; i++ } else if (c == 'o' && next == 'i') { v = "OY"; i++ }
                if (accents.any { it != '\u0327' }) stressed = sounds.size
                sounds += v
                if (tilde && v == "AW") sounds += "N"
                continue
            }
            val rest = marked.substring(i)
            val m = whole.firstNotNullOfOrNull { (r, p) -> r.find(rest)?.takeIf { it.range.first == 0 }?.let { it.value.length to p } }
            if (m == null) {
                i++
                continue
            }
            // An R at the beginning of a name is breathed, as in Roberto.
            sounds += (if (i == 0 && c == 'r' && m.second == "R") "HH" else m.second).split(' ').filter { it.isNotEmpty() }
            i += m.first
        }
        val at = sounds.indices.filter { sounds[it] in vowelSounds }
        if (at.isEmpty()) return null
        if (stressed < 0) {
            // Stress falls near the end: on the last syllable after r, l, z, i, u and in Renan, on the one before it otherwise.
            val end = w.last()
            stressed = if (at.size == 1 || end in "rlziu" || w.endsWith("an")) at.last() else at[at.size - 2]
        }
        // A weak final "a" is a schwa and a weak final "o" stays an open "oh", as in Marco.
        val text = sounds.mapIndexed { k, s -> if (s !in vowelSounds) s else if (k == stressed) s + "1" else if (s == "AA" && k == at.last() && w.last() == 'a') "AH0" else s + "0" }
        return Lexicon.pronunciation(text.joinToString(" "))
    }

    /** What the dictionary of English says of these is Spanish, Italian or nothing at all: "Joe-oh", "Hoh-ZAY", "HAR-hay". */
    private val brazilian = mapOf(
        "joao" to "ZH OW0 AW1 N", "jose" to "ZH OW0 Z EH1", "jorge" to "ZH AO1 R ZH IY0", "joaquim" to "ZH OW0 AA0 K IY1 N", "marcelo" to "M AA0 R S EH1 L OW0", "felipe" to "F EY0 L IY1 P IY0", "luiz" to "L UW0 IY1 S",
        "luis" to "L UW0 IY1 S", "davi" to "D AA0 V IY1", "andre" to "AA0 N D R EH1", "vinicius" to "V IY0 N IY1 S IY0 UH0 S", "guilherme" to "G IY0 L Y EH1 R M IY0", "joana" to "ZH OW0 AH1 N AH0", "caua" to "K AA0 W AH1",
    )
    private val portuguese = Regex("[\u00e0-\u00e3\u00e7-\u00ea\u00ed\u00f3-\u00f5\u00fa]")

    /**
     * How somebody wants to hear their own name: as it is said at home, and not as the dictionary of English reads it. Null when
     * nothing says that the name is Portuguese, or when both are alike.
     */
    fun own(name: String): Pronunciation? {
        val w = name.lowercase().trim()
        return brazilian[plain(w)]?.let(Lexicon::pronunciation) ?: if (portuguese.containsMatchIn(Normalizer.normalize(w, Normalizer.Form.NFC))) read(w) else null
    }

    private fun parts(name: String) = name.split(' ', '-').filter { it.any(Char::isLetter) }

    /** The words of a learner's name that are said as at home, in plain small letters, and how. */
    fun ownWords(name: String): Map<String, Pronunciation> = parts(name).mapNotNull { w -> own(w)?.let { plain(w).lowercase() to it } }.toMap()

    /**
     * How the words of a learner's name are written for a voice that reads letters, where the usual letters would mislead it.
     *
     * @param best what was tried and heard, see tools/lab/names_spelled.py; @param knows whether English has the word
     */
    fun forReaders(name: String, best: Map<String, String>, knows: (String) -> Boolean): Map<String, String> = parts(name).mapNotNull { w ->
        val low = plain(w).lowercase()
        (best[low] ?: own(w)?.let(::spelled) ?: if (knows(low)) null else read(w)?.let(::spelled))?.let { low to it }
    }.toMap()

    /** [text] with the words of a name written as [forms] has them. The screen never shows that. */
    fun written(text: String, forms: Map<String, String>): String = if (forms.isEmpty()) text else word.replace(text) { m ->
        val w = plain(m.value).lowercase()
        val base = w.removeSuffix("'s")
        forms[base]?.let { it + if (base != w) "'s" else "" } ?: m.value
    }

    private val vowelSounds = setOf("AA", "EH", "EY", "IY", "OW", "UW", "AW", "AY", "OY")

    /**
     * A name in letters that an English reader says right: "João" as "Zhoh-oun", "Luiz" as "Loo-eez". For the voices that read
     * letters and make "Joe-ow" of the first. [p] is how it should sound.
     *
     * @param between what stands between two syllables
     */
    fun spelled(p: Pronunciation, between: String = "-"): String {
        val out = ArrayList<StringBuilder>()
        var onset = StringBuilder()
        for ((i, sound) in p.sounds.withIndex()) {
            val s = sound.phone
            val next = p.sounds.getOrNull(i + 1)?.phone
            if (s.isVowel) {
                val v = when (s) {
                    Phone.AA -> if (sound.symbol == "ɔː") (if (next == Phone.R) "o" else "aw") else if (next == Phone.R) "a" else "ah"
                    Phone.AE -> "a"
                    Phone.AH -> "uh"
                    // "Own" would be said like "bone", and "oun" is said like "noun".
                    Phone.AW -> if (next == Phone.N) "ou" else "ow"
                    Phone.AY -> if (onset.isEmpty()) "eye" else "y"
                    Phone.EH -> "eh"
                    Phone.ER -> "er"
                    Phone.EY -> "ay"
                    Phone.IH -> "ih"
                    Phone.IY -> "ee"
                    Phone.OW -> if (next == Phone.R) "o" else "oh"
                    Phone.OY -> "oy"
                    else -> "oo"
                }
                out += onset.append(v)
                onset = StringBuilder()
            } else {
                val c = when (s) {
                    Phone.HH -> "h"
                    Phone.JH -> "j"
                    Phone.NG -> "ng"
                    Phone.DH -> "th"
                    else -> if (sound.symbol == "ʒ") "zh" else s.name.lowercase()
                }
                // A consonant before another consonant or at the end belongs to the syllable that is there already; "ny", "tr" and the like stay together.
                val closes = out.isNotEmpty() && onset.isEmpty() && (next == null || !next.isVowel && !(next == Phone.Y || next == Phone.R || next == Phone.L && s != Phone.L && s != Phone.N))
                if (closes) out.last().append(c) else onset.append(c)
            }
        }
        if (onset.isNotEmpty()) if (out.isEmpty()) out += onset else out.last().append(onset)
        return out.joinToString(between).replaceFirstChar(Char::uppercase)
    }

    /** "Zoe" as "Zoe's": the ending follows the last sound. */
    fun possessive(p: Pronunciation): Pronunciation {
        val end = when (p.sounds.last().phone) {
            Phone.S, Phone.Z, Phone.SH, Phone.CH, Phone.JH -> "IH0 Z"
            Phone.P, Phone.T, Phone.K, Phone.F, Phone.TH -> "S"
            else -> "Z"
        }
        return Pronunciation(p.sounds + Lexicon.pronunciation(end).sounds)
    }

    /** Any other word that no list has, from its spelling. Good enough to be understood, not to judge anybody. */
    fun guess(word: String): Pronunciation? = LetterToSound.guess(word) ?: read(word)

    private val marks = Regex("\\p{Mn}+")

    /** "João" as "Joao": the word lists of the voices only have plain letters. */
    fun plain(text: String): String = if (text.all { it.code < 128 }) text else marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").replace('\u2019', '\'')

    private val word = Regex("[A-Za-z\\u00c0-\\u024f]+(?:['\\u2019][A-Za-z]+)?")

    /**
     * Writes words that a voice does not know in a way it can say: "summarise" as "summarize",
     * "goosebumps" as "goose bumps". What nothing can be done about stays, see [read].
     */
    fun respell(text: String, knows: (String) -> Boolean): String = word.replace(text) { m ->
        val w = m.value.replace('\u2019', '\'')
        val low = w.lowercase()
        when {
            knows(low) || low.endsWith("'s") && knows(low.dropLast(2)) -> m.value
            else -> american(low).firstOrNull(knows)?.let { if (w.first().isUpperCase()) it.replaceFirstChar(Char::uppercase) else it }
                ?: (low.length - 3 downTo 3).firstOrNull { knows(low.substring(0, it)) && knows(low.substring(it)) }?.let { w.substring(0, it) + " " + w.substring(it) } ?: m.value
        }
    }

    private fun american(w: String): List<String> = listOf(
        w.replace(Regex("is(e|es|ed|ing|ation|ations|er|ers)$"), "iz$1"), w.replace(Regex("ys(e|es|ed|ing)$"), "yz$1"), w.replace("our", "or"), w.replace(Regex("ll(ed|ing|er|ers)$"), "l$1"), w.replace(Regex("tre$"), "ter"), w.replace(Regex("ogue$"), "og"),
        w.replace("ae", "e"), w.replace("oe", "e"), w.replace(Regex("(.)\\1{2,}"), "$1"), w.replace(Regex("(.)\\1{2,}"), "$1$1"),
    ).filter { it != w }

    /** The marks the voices learned from: one symbol at a time, with the stress just before its vowel. */
    fun symbols(p: Pronunciation, british: Boolean): String = p.sounds.withIndex().joinToString("") { (i, s) ->
        val strong = s.stress > 0
        // The end of "Anna" and "gonna", as the British voices learned it.
        if (british && i == p.sounds.lastIndex && s.phone == Phone.AH && !strong && i > 0 && !p.sounds[i - 1].phone.isVowel) return@joinToString "ɐ"
        // The dictionary keeps "caught" and the "s" of "measure" in the symbol only: they are marked like their neighbours. The others
        // are the vowels of England, see WordList.
        val v = if (s.symbol in kept) s.symbol else when (s.phone) {
            Phone.AA -> "ɑː"
            Phone.AE -> if (british) "a" else "\u00e6"
            Phone.AH -> if (strong) "ʌ" else "ə"
            Phone.AW -> "aʊ"
            Phone.AY -> "aɪ"
            Phone.EH -> "ɛ"
            Phone.ER -> if (british) (if (strong) "ɜː" else "ə") else if (strong) "ɜː" else "ɚ"
            Phone.EY -> "eɪ"
            Phone.IH -> "ɪ"
            Phone.IY -> if (strong) "iː" else "i"
            Phone.OW -> if (british) "əʊ" else "oʊ"
            Phone.OY -> "ɔɪ"
            Phone.UH -> "ʊ"
            Phone.UW -> "uː"
            Phone.CH -> "tʃ"
            Phone.JH -> "dʒ"
            Phone.SH -> "ʃ"
            Phone.TH -> "θ"
            Phone.DH -> "\u00f0"
            Phone.NG -> "\u014b"
            Phone.G -> "ɡ"
            Phone.R -> "ɹ"
            Phone.HH -> "h"
            Phone.Y -> "j"
            else -> s.phone.name.lowercase()
        }
        // "EXport" has a second accent that is weaker. Two alike would leave nobody sure which syllable is the strong one.
        if (s.stress == 1) "ˈ$v" else if (strong) "ˌ$v" else v
    }.toList().joinToString(" ")

    private val kept = setOf("ɔː", "ʒ", "ɒ", "iə", "eə")
}
