package app.lingo.core.speech

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** A sound of a dictionary pronunciation: what is scored ([phone]) and what is shown ([symbol]). */
data class Sound(val phone: Phone, val stress: Int, val symbol: String) {
    val isStressed: Boolean get() = stress > 0
}

class Pronunciation(val sounds: List<Sound>) {
    val syllables: Int = sounds.count { it.phone.isVowel }

    /** IPA with stress marks placed before the onset of stressed syllables. */
    val ipa: String by lazy {
        val out = StringBuilder()
        val onsets = syllableOnsets()
        sounds.forEachIndexed { i, s ->
            onsets[i]?.let { if (syllables > 1) out.append(if (it == 1) 'ˈ' else 'ˌ') }
            out.append(s.symbol)
        }
        out.toString()
    }

    /** The first sound of each syllable. */
    fun syllableStarts(): List<Int> {
        val out = ArrayList<Int>()
        sounds.forEachIndexed { i, s ->
            if (!s.phone.isVowel) return@forEachIndexed
            var k = i
            while (k > 0 && !sounds[k - 1].phone.isVowel && isOnset(sounds.subList(k - 1, i).map { it.phone })) k--
            out += if (out.isEmpty()) 0 else k
        }
        return out
    }

    private fun syllableOnsets(): Map<Int, Int> {
        val marks = HashMap<Int, Int>()
        sounds.forEachIndexed { i, s ->
            if (s.phone.isVowel && s.stress > 0) {
                var k = i
                // Pull in the consonants that can start an English syllable, e.g. "str", "pl", "k".
                while (k > 0 && !sounds[k - 1].phone.isVowel && isOnset(sounds.subList(k - 1, i).map { it.phone })) k--
                marks[k] = s.stress
            }
        }
        return marks
    }

    override fun equals(other: Any?) = other is Pronunciation && other.sounds == sounds
    override fun hashCode() = sounds.hashCode()
    override fun toString() = ipa

    private companion object {
        val pairs = setOf(
            "P R", "B R", "T R", "D R", "K R", "G R", "F R", "TH R", "SH R", "P L", "B L", "K L", "G L", "F L", "S L",
            "S P", "S T", "S K", "S M", "S N", "S W", "T W", "K W", "D W", "TH W", "HH Y", "N Y", "K Y", "M Y", "F Y", "V Y", "P Y", "B Y",
        )
        val triples = setOf("S P R", "S T R", "S K R", "S P L", "S K W")

        fun isOnset(c: List<Phone>): Boolean = when (c.size) {
            1 -> c[0] != Phone.NG
            2 -> c.joinToString(" ") { it.name } in pairs
            3 -> c.joinToString(" ") { it.name } in triples
            else -> false
        }
    }
}

/**
 * CMU Pronouncing Dictionary, kept as sorted bytes and binary-searched: 130k words cost ~3 MB
 * instead of a heap full of objects. Built by tools/content/build_lexicon.py.
 */
class Lexicon private constructor(private val data: ByteArray, private val lines: IntArray) {

    class Entry(val word: String, /** Zipf scale, 0 = unknown, ~3 rare, ~7 very common. */ val zipf: Double, val pronunciations: List<Pronunciation>)

    val size: Int get() = lines.size

    fun find(word: String): Entry? {
        val key = word.lowercase().replace('’', '\'')
        if (key.isEmpty()) return null
        val k = key.encodeToByteArray()
        var lo = 0
        var hi = lines.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = compare(lines[mid], k)
            if (c == 0) return parse(lines[mid])
            if (c < 0) lo = mid + 1 else hi = mid - 1
        }
        return null
    }

    operator fun contains(word: String): Boolean = find(word) != null

    private fun compare(at: Int, key: ByteArray): Int {
        var i = 0
        while (true) {
            val a = data[at + i].toInt() and 0xff
            val end = a == TAB
            if (i == key.size) return if (end) 0 else 1
            if (end) return -1
            val b = key[i].toInt() and 0xff
            if (a != b) return a - b
            i++
        }
    }

    private fun parse(at: Int): Entry {
        var e = at
        while (data[e].toInt() != NL) e++
        val (w, z, p) = data.decodeToString(at, e).split('\t')
        return Entry(w, (z[0].code - 48) / 5.0, p.split('|').map(::decode))
    }

    companion object {
        private const val TAB = 9
        private const val NL = 10
        private val SOUNDS = Phone.entries.map { it.name } + listOf("AO", "ZH")

        fun load(gz: InputStream): Lexicon {
            val out = ByteArrayOutputStream(4 shl 20)
            GZIPInputStream(gz).use { it.copyTo(out) }
            val d = out.toByteArray()
            var n = 0
            for (b in d) if (b.toInt() == NL) n++
            val idx = IntArray(n)
            var line = 0
            var start = 0
            for (i in d.indices) if (d[i].toInt() == NL) {
                idx[line++] = start
                start = i + 1
            }
            return Lexicon(d, idx)
        }

        private fun decode(s: String): Pronunciation {
            val out = ArrayList<Sound>(s.length)
            var i = 0
            while (i < s.length) {
                val name = SOUNDS[s[i].code - 64]
                i++
                val stress = if (i < s.length && s[i] in '0'..'2') s[i++] - '0' else -1
                out += sound(name, stress)
            }
            return Pronunciation(out)
        }

        /** Builds a sound from ARPAbet, e.g. sound("AO", 1). */
        fun sound(arpabet: String, stress: Int = -1): Sound {
            val phone = requireNotNull(Phone.parse(arpabet)) { arpabet }
            val symbol = when {
                arpabet == "AO" -> "ɔː"
                arpabet == "ZH" -> "ʒ"
                phone == Phone.AH && stress <= 0 -> "ə"
                phone == Phone.ER && stress <= 0 -> "ɚ"
                phone == Phone.IY && stress <= 0 -> "i"
                else -> phone.ipa
            }
            return Sound(phone, stress, symbol)
        }

        /** Parses "K AE1 T". */
        fun pronunciation(arpabet: String): Pronunciation = Pronunciation(
            arpabet.trim().split(' ').map { p ->
                val base = p.trimEnd('0', '1', '2')
                sound(base, if (base.length < p.length) p.last() - '0' else -1)
            },
        )
    }
}
