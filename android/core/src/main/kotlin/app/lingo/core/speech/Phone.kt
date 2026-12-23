package app.lingo.core.speech

/** Broad articulatory class, used for tips, scoring weights and prosody. */
enum class PhoneKind { VOWEL, DIPHTHONG, STOP, FRICATIVE, AFFRICATE, NASAL, APPROXIMANT }

/**
 * The 37 English sounds the acoustic model can tell apart. The order is a contract shared with
 * tools/lab/ctc_gop.py and with the calibration weights: never reorder, only append.
 *
 * AO is folded into AA and ZH into SH because the acoustic model does not separate them, so the
 * app must not claim to judge those contrasts.
 */
enum class Phone(val ipa: String, val kind: PhoneKind, val example: String) {
    AA("ɑ", PhoneKind.VOWEL, "hot"),
    AE("æ", PhoneKind.VOWEL, "cat"),
    AH("ʌ", PhoneKind.VOWEL, "cup"),
    AW("aʊ", PhoneKind.DIPHTHONG, "now"),
    AY("aɪ", PhoneKind.DIPHTHONG, "my"),
    B("b", PhoneKind.STOP, "bed"),
    CH("tʃ", PhoneKind.AFFRICATE, "chair"),
    D("d", PhoneKind.STOP, "dog"),
    DH("ð", PhoneKind.FRICATIVE, "this"),
    EH("ɛ", PhoneKind.VOWEL, "bed"),
    ER("ɝ", PhoneKind.VOWEL, "bird"),
    EY("eɪ", PhoneKind.DIPHTHONG, "day"),
    F("f", PhoneKind.FRICATIVE, "fish"),
    G("ɡ", PhoneKind.STOP, "go"),
    HH("h", PhoneKind.FRICATIVE, "house"),
    IH("ɪ", PhoneKind.VOWEL, "sit"),
    IY("iː", PhoneKind.VOWEL, "see"),
    JH("dʒ", PhoneKind.AFFRICATE, "job"),
    K("k", PhoneKind.STOP, "key"),
    L("l", PhoneKind.APPROXIMANT, "light"),
    M("m", PhoneKind.NASAL, "man"),
    N("n", PhoneKind.NASAL, "no"),
    NG("ŋ", PhoneKind.NASAL, "sing"),
    OW("oʊ", PhoneKind.DIPHTHONG, "go"),
    OY("ɔɪ", PhoneKind.DIPHTHONG, "boy"),
    P("p", PhoneKind.STOP, "pen"),
    R("ɹ", PhoneKind.APPROXIMANT, "red"),
    S("s", PhoneKind.FRICATIVE, "sun"),
    SH("ʃ", PhoneKind.FRICATIVE, "she"),
    T("t", PhoneKind.STOP, "time"),
    TH("θ", PhoneKind.FRICATIVE, "think"),
    UH("ʊ", PhoneKind.VOWEL, "book"),
    UW("uː", PhoneKind.VOWEL, "food"),
    V("v", PhoneKind.FRICATIVE, "very"),
    W("w", PhoneKind.APPROXIMANT, "we"),
    Y("j", PhoneKind.APPROXIMANT, "yes"),
    Z("z", PhoneKind.FRICATIVE, "zoo");

    val isVowel: Boolean get() = kind == PhoneKind.VOWEL || kind == PhoneKind.DIPHTHONG

    companion object {
        val COUNT = entries.size

        /** Vowels Brazilian speakers tend to add around consonants ("eschool", "bigui"). */
        val INSERTABLE = listOf(IY, IH, EH, AH)

        private val merged = mapOf("AO" to AA, "ZH" to SH, "DX" to T, "AX" to AH)
        private val byName = entries.associateBy { it.name }

        /** Parses "IY1", "AO0", "T"… Returns null for symbols outside the inventory. */
        fun parse(symbol: String): Phone? {
            val base = symbol.trimEnd('0', '1', '2')
            return merged[base] ?: byName[base]
        }
    }
}

/** A canonical phone with its lexical stress (1 primary, 2 secondary, 0 none, -1 consonant). */
data class StressedPhone(val phone: Phone, val stress: Int)

/** Vowel symbol as shown to the learner: an unstressed AH is a schwa. */
fun StressedPhone.displayIpa(): String = when {
    phone == Phone.AH && stress <= 0 -> "ə"
    phone == Phone.ER && stress <= 0 -> "ɚ"
    else -> phone.ipa
}
