package app.lingo.core.speech

/**
 * Which way of speaking the learner is judged against. "ANY" accepts every standard variety
 * below, because intelligibility matters more than imitating one accent.
 */
enum class AccentTarget { ANY, AMERICAN, BRITISH }

/** One acceptable way to say a word and where it comes from (shown when it was the one used). */
data class Variant(val pronunciation: Pronunciation, val origin: Origin) {
    enum class Origin { DICTIONARY, WEAK_FORM, LINKED, NON_RHOTIC, BRITISH_VOWEL, YOD, REDUCED, FLAP }
}

/**
 * Lists every pronunciation that counts as correct for a word in its context, so that a British
 * "car" without R or a natural "gonna"-style reduction is never reported as a mistake.
 *
 * @param homographs words that are said in two ways, "I used a pen" and "I used to live here": the dictionary knows one of them, and both are right somewhere
 */
class Pronouncer(private val lexicon: Lexicon, private val homographs: Homographs? = null) {

    /** One word with only its neighbours known. */
    fun variants(word: String, next: String?, accent: AccentTarget, previous: String? = null): List<Variant> = listOfNotNull(previous, word, next).let { variants(it, if (previous == null) 0 else 1, accent) }

    /** Everything word [i] of a sentence may sound like. Empty when it is unknown: the caller must then leave it out of the assessment. */
    fun variants(sentence: List<String>, i: Int, accent: AccentTarget): List<Variant> {
        val words = sentence.map(ConnectedSpeech::plain)
        val key = words[i]
        val next = words.getOrNull(i + 1)
        val melted = Reduction.spoken[key].orEmpty()
        val known = lexicon.find(key)?.pronunciations ?: possessive(key) ?: melted.ifEmpty { return emptyList() }
        val other = homographs?.let { h -> h.readings(key).map { it.said } + h.settled(key).orEmpty() }.orEmpty() + everyday[key].orEmpty()
        fun phones(p: Pronunciation) = p.sounds.map { it.phone }
        val base = known + other.filter { o -> known.none { phones(it) == phones(o) } }
        val out = LinkedHashMap<Pronunciation, Variant>()
        fun add(p: Pronunciation, o: Variant.Origin) {
            if (p.sounds.isNotEmpty()) out.getOrPut(p) { Variant(p, o) }
        }
        base.forEach { add(it, Variant.Origin.DICTIONARY) }
        weak[key]?.forEach { add(it, Variant.Origin.WEAK_FORM) }
        // "We will" is "we'll" and "it would" is "it'd", whether it is written like that or not. At the beginning of a question both keep their W.
        if (i > 0) contracted[key]?.let { (glued, alone) -> add(if (lexicon.find(words[i - 1])?.pronunciations?.first()?.sounds?.last()?.phone?.isVowel == true) glued else alone, Variant.Origin.WEAK_FORM) }
        melted.forEach { add(it, Variant.Origin.REDUCED) }
        linked(words, i, base).forEach { add(it, Variant.Origin.LINKED) }
        out.keys.toList().forEach { p -> met(key, p).forEach { add(it, Variant.Origin.DICTIONARY) } }

        if (accent != AccentTarget.AMERICAN) {
            if (key in bath) out.keys.toList().forEach { p -> add(replaceStressed(p, Phone.AE, "AA"), Variant.Origin.BRITISH_VOWEL) }
            britishOnly[key]?.forEach { add(it, Variant.Origin.BRITISH_VOWEL) }
            val nextVowel = next?.let { n -> lexicon.find(n)?.pronunciations?.first()?.sounds?.first()?.phone?.isVowel } ?: false
            out.keys.toList().forEach { p -> add(dropCodaR(p, nextVowel), Variant.Origin.NON_RHOTIC) }
        }
        out.keys.toList().forEach { p -> yod(p)?.forEach { add(it, Variant.Origin.YOD) } }
        out.keys.toList().forEach { p -> if (Meeting.ing(key, p.sounds)) add(Pronunciation(p.sounds.dropLast(1) + Lexicon.sound("N")), Variant.Origin.REDUCED) }
        // American flap: a T between vowels before an unstressed one sounds like a quick D ("water").
        val nextStartsWithVowel = next?.let { n -> lexicon.find(n)?.pronunciations?.first()?.sounds?.first()?.phone?.isVowel } ?: false
        if (accent != AccentTarget.BRITISH) out.keys.toList().forEach { p -> flap(p, nextStartsWithVowel)?.let { add(it, Variant.Origin.FLAP) } }
        // Final T or D is often unreleased or lost before another consonant ("last week", "and then").
        val nextConsonant = next?.let { n -> lexicon.find(n)?.pronunciations?.first()?.sounds?.first()?.phone?.isVowel == false } ?: false
        if (nextConsonant) {
            out.keys.toList().forEach { p ->
                val s = p.sounds
                if (s.size > 2 && (s.last().phone == Phone.T || s.last().phone == Phone.D) && !s[s.size - 2].phone.isVowel) {
                    add(Pronunciation(s.dropLast(1)), Variant.Origin.REDUCED)
                }
            }
        }
        return out.values.take(MAX_VARIANTS)
    }

    /**
     * What words turn into when they touch their neighbours: "want to" as wanna, "did you" as didja,
     * "big game" with a single G. This is how English is spoken, so it is never marked as a mistake.
     */
    private fun linked(words: List<String>, i: Int, base: List<Pronunciation>): List<Pronunciation> {
        val out = ArrayList<Pronunciation>()
        Reduction.at(words, i)?.let { out += it.first }
        if (i > 0) Reduction.at(words, i - 1)?.let { out += it.second }
        val starts = words.getOrNull(i + 1)?.let { n -> lexicon.find(n)?.pronunciations?.first()?.sounds?.first()?.phone }
        val ends = words.getOrNull(i - 1)?.let { n -> lexicon.find(n)?.pronunciations?.first()?.sounds?.last()?.phone }
        for (p in base) {
            val s = p.sounds
            val last = s.last().phone
            if (starts == Phone.Y) blends[last]?.let { out += Pronunciation(s.dropLast(1) + Lexicon.sound(it)) }
            if (ends in blends && s.first().phone == Phone.Y && s.size > 1) out += Pronunciation(s.drop(1))
            if (starts == last && !last.isVowel && s.size > 2) out += Pronunciation(s.dropLast(1))
            // "Supposed to" is "suposta": the T takes the voice away from what stands before it.
            if (words.getOrNull(i + 1) == "to" && last == Phone.D && s.size > 3 && s[s.size - 2].phone == Phone.Z) (s.dropLast(2) + Lexicon.sound("S")).let { out += Pronunciation(it); out += Pronunciation(it + Lexicon.sound("T")) }
        }
        if (words[i] == "you" && ends in blends) out += p("AH0")
        return out
    }

    private fun possessive(key: String): List<Pronunciation>? {
        if (!key.endsWith("'s")) return null
        val stem = lexicon.find(key.dropLast(2)) ?: return null
        return stem.pronunciations.map { p ->
            val end = when (p.sounds.last().phone) {
                Phone.S, Phone.Z, Phone.SH, Phone.CH, Phone.JH -> listOf(Lexicon.sound("IH", 0), Lexicon.sound("Z"))
                Phone.P, Phone.T, Phone.K, Phone.F, Phone.TH -> listOf(Lexicon.sound("S"))
                else -> listOf(Lexicon.sound("Z"))
            }
            Pronunciation(p.sounds + end)
        }
    }

    /**
     * Where two vowels of English meet. Before an R or an NG nobody has to tell those of "sit" and "see" apart: "near" has one and "here" the other in
     * the dictionary, and they rhyme (see also [Meeting]). "Sure" may rhyme with "shore" or with "her", and "marry" with "merry" or not.
     */
    private fun met(key: String, p: Pronunciation): List<Pronunciation> {
        val s = p.sounds
        if ((0 until s.size - 1).any { s[it].phone == Phone.IH && s[it + 1].phone == Phone.NG }) return listOf(Pronunciation(s.mapIndexed { i, x -> if (x.phone == Phone.IH && s.getOrNull(i + 1)?.phone == Phone.NG) Lexicon.sound("IY", x.stress) else x }))
        val i = (0 until s.size - 1).firstOrNull { s[it + 1].phone == Phone.R && s[it].phone.isVowel } ?: return emptyList()
        fun with(vararg vowel: String, drop: Int = 0) = Pronunciation(s.take(i) + vowel.map { Lexicon.sound(it, s[i].stress) } + s.drop(i + 1 + drop))
        return when (s[i].phone) {
            Phone.IH -> listOf(with("IY"))
            Phone.IY -> listOf(with("IH"))
            Phone.UH -> listOf(with("AO"), with("ER", drop = 1))
            Phone.EH -> if (Meeting.marries(key)) listOf(with("AE")) else emptyList()
            Phone.AE -> listOf(with("EH"))
            else -> emptyList()
        }
    }

    private fun replaceStressed(p: Pronunciation, from: Phone, to: String) =
        Pronunciation(p.sounds.map { if (it.phone == from && it.stress > 0) Lexicon.sound(to, it.stress) else it })

    /** "car" -> k ɑ, "water" -> w ɔ t ə; an R survives before a vowel, also across words. */
    private fun dropCodaR(p: Pronunciation, nextVowel: Boolean): Pronunciation {
        val s = p.sounds
        val out = ArrayList<Sound>(s.size)
        s.forEachIndexed { i, x ->
            val followedByVowel = if (i + 1 < s.size) s[i + 1].phone.isVowel else nextVowel
            when {
                x.phone == Phone.R && i > 0 && s[i - 1].phone.isVowel && !followedByVowel -> Unit
                x.phone == Phone.ER && x.stress <= 0 && !followedByVowel -> out += Lexicon.sound("AH", 0)
                else -> out += x
            }
        }
        return Pronunciation(out)
    }

    /** "new" with or without Y, "Tuesday" with CH: all standard. */
    private fun yod(p: Pronunciation): List<Pronunciation>? {
        val s = p.sounds
        val res = ArrayList<Pronunciation>()
        for (i in 0 until s.size - 1) {
            val c = s[i].phone
            if (s[i + 1].phone == Phone.UW && s[i + 1].stress > 0 && (c == Phone.T || c == Phone.D || c == Phone.N)) {
                res += Pronunciation(s.take(i + 1) + Lexicon.sound("Y") + s.drop(i + 1))
                if (c == Phone.T) res += Pronunciation(s.take(i) + Lexicon.sound("CH") + s.drop(i + 1))
                if (c == Phone.D) res += Pronunciation(s.take(i) + Lexicon.sound("JH") + s.drop(i + 1))
            }
        }
        return res.ifEmpty { null }
    }

    /** @param nextVowel the following word begins with a vowel: "get it" has the same quick D as "water" */
    private fun flap(p: Pronunciation, nextVowel: Boolean): Pronunciation? {
        val s = p.sounds
        var changed = false
        val out = s.mapIndexed { i, x ->
            val after = i > 0 && (s[i - 1].phone.isVowel || s[i - 1].phone == Phone.R)
            val between = after && if (i + 1 < s.size) s[i + 1].phone.isVowel && s[i + 1].stress <= 0 else nextVowel
            if (x.phone == Phone.T && between) {
                changed = true
                Lexicon.sound("D")
            } else {
                x
            }
        }
        return if (changed) Pronunciation(out) else null
    }

    companion object {
        private const val MAX_VARIANTS = 14
        private fun p(vararg s: String) = s.map(Lexicon::pronunciation)

        /** What these sounds become before a Y: "did you", "don't you", "miss you", "as you". */
        private val blends = mapOf(Phone.T to "CH", Phone.D to "JH", Phone.S to "SH", Phone.Z to "ZH")

        /** How function words are said inside a sentence. */
        private val weak = mapOf(
            "a" to p("AH0", "EY1"), "an" to p("AH0 N", "AE1 N"), "and" to p("AH0 N", "AH0 N D", "AE1 N D", "AE1 N"),
            "the" to p("DH AH0", "DH IY0"), "to" to p("T UW1", "T AH0", "T IH0", "D AH0"), "of" to p("AH1 V", "AH0 V", "AA1 V", "AH0"),
            "for" to p("F AO1 R", "F ER0"), "or" to p("AO1 R", "ER0"), "at" to p("AE1 T", "AH0 T"), "as" to p("AE1 Z", "AH0 Z"),
            "from" to p("F R AH1 M", "F R AA1 M", "F R AH0 M"), "can" to p("K AE1 N", "K AH0 N", "K IH0 N"), "but" to p("B AH1 T", "B AH0 T"),
            "was" to p("W AA1 Z", "W AH1 Z", "W AH0 Z"), "were" to p("W ER1", "W ER0"), "are" to p("AA1 R", "ER0"),
            "have" to p("HH AE1 V", "HH AH0 V", "AH0 V"), "has" to p("HH AE1 Z", "HH AH0 Z", "AH0 Z"), "had" to p("HH AE1 D", "HH AH0 D", "AH0 D"),
            "do" to p("D UW1", "D AH0"), "does" to p("D AH1 Z", "D AH0 Z"), "that" to p("DH AE1 T", "DH AH0 T"), "than" to p("DH AE1 N", "DH AH0 N"),
            "them" to p("DH EH1 M", "DH AH0 M", "AH0 M"), "him" to p("HH IH1 M", "IH0 M"), "his" to p("HH IH1 Z", "IH0 Z"), "her" to p("HH ER1", "HH ER0", "ER0"),
            "he" to p("HH IY1", "IY0"), "you" to p("Y UW1", "Y AH0", "Y UH0"), "your" to p("Y AO1 R", "Y UH1 R", "Y ER0"), "us" to p("AH1 S", "AH0 S"),
            "our" to p("AW1 ER0", "AA1 R"), "just" to p("JH AH1 S T", "JH AH0 S T", "JH IH0 S T", "JH AH1 S"), "some" to p("S AH1 M", "S AH0 M"),
            "would" to p("W UH1 D", "W AH0 D"), "could" to p("K UH1 D", "K AH0 D"), "should" to p("SH UH1 D", "SH AH0 D"),
            "i'm" to p("AY1 M", "AH0 M"), "going" to p("G OW1 IH0 NG", "G OW1 IH0 N", "G OW1 AH0 N"), "because" to p("B IH0 K AO1 Z", "B IH0 K AH1 Z", "K AH0 Z"),
            "it's" to p("IH1 T S", "IH0 T S"), "don't" to p("D OW1 N T", "D OW1 N"), "not" to p("N AA1 T"), "what" to p("W AH1 T", "W AA1 T", "HH W AH1 T"),
        )

        /** What is left of these after a vowel, and after a consonant. */
        private val contracted = mapOf("will" to p("L", "AH0 L"), "would" to p("D", "AH0 D"))

        /** What Brazilians leave of these when only the W is gone. */
        private val lost = mapOf("will" to p("IY1 L", "UW1 L", "IY1 UW0"), "would" to p("UH1 D", "UW1 D", "OW1 D"))

        /** When [said] is the short form of "will" or "would": how the whole word sounds without its W, which is a slip and no short form. Nothing otherwise. */
        fun withoutW(word: String, said: Pronunciation): List<Pronunciation> = ConnectedSpeech.plain(word).let { w -> if (contracted[w].orEmpty().any { c -> c.sounds.map { it.phone } == said.sounds.map { it.phone } }) lost.getValue(w) else emptyList() }

        /** Words where most of England says ɑː and America says æ. */
        private val bath = (
            "after afternoon afterwards answer ask asked asking asks aunt basket bath branch brass can't cast castle chance class classes " +
                "classroom command craft dance dancing daft demand example fast faster father france glass glasses grant grass half halves last " +
                "laugh laughed laughing mask master nasty pass passed past pastor path photograph plant plants plaster rather sample shan't slant " +
                "staff task vast advance advantage disaster giraffe raft"
            ).split(' ').toSet()

        /** What everybody says and the dictionary has not. */
        private val everyday = mapOf("yeah" to p("Y EH1", "Y EH1 AH0", "Y AE1 AH0"), "yep" to p("Y EH1 P", "Y AH1 P"), "nope" to p("N OW1 P"))

        private val britishOnly = mapOf(
            "tomato" to p("T AH0 M AA1 T OW0"), "vase" to p("V AA1 Z"), "schedule" to p("SH EH1 JH UW0 L"), "either" to p("AY1 DH ER0"),
            "neither" to p("N AY1 DH ER0"), "leisure" to p("L EH1 ZH ER0"), "privacy" to p("P R IH1 V AH0 S IY0"), "vitamin" to p("V IH1 T AH0 M IH0 N"),
            "advertisement" to p("AH0 D V ER1 T IH0 S M AH0 N T"), "garage" to p("G AE1 R AA0 ZH", "G AE1 R IH0 JH"), "zebra" to p("Z EH1 B R AH0"),
            "mobile" to p("M OW1 B AY0 L"), "herb" to p("HH ER1 B"), "lieutenant" to p("L EH0 F T EH1 N AH0 N T"), "yogurt" to p("Y AA1 G ER0 T"),
            "ate" to p("EH1 T"), "been" to p("B IY1 N"), "again" to p("AH0 G EY1 N"), "patriotic" to p("P AE2 T R IY0 AA1 T IH0 K"),
            "process" to p("P R OW1 S EH2 S"), "progress" to p("P R OW1 G R EH2 S"), "route" to p("R UW1 T"), "z" to p("Z EH1 D"),
            "resource" to p("R IH0 Z AO1 R S"), "resources" to p("R IH0 Z AO1 R S IH0 Z"), "details" to p("D IY1 T EY2 L Z"), "theatre" to p("TH IH1 AH0 T ER0"),
        )
    }
}
