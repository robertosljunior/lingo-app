package app.lingo.core.speech

import app.lingo.core.learning.SoundDiagnosis
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The small network of tools/lab/inner.py. For each sound, how good it was: 0 is another sound, 2 is what a teacher would let pass. */
fun interface HeadNet {
    /**
     * @param inner what the chosen layers of the phonetic network heard over each sound, one layer after the other
     * @param signs what the judge of today marks the same sound by
     * @param phone which sound it should have been; those of little words have numbers of their own
     */
    fun marks(inner: Array<FloatArray>, signs: Array<FloatArray>, phone: LongArray): FloatArray
}

/**
 * Another judge of the sounds, who also listens to what the phonetic network hears inside and not only to what it writes down (P1-04). It has a limit of
 * its own for each difficulty, set so that it raises no more false alarms than the judge of today, and has a say only where it found more than that one.
 *
 * It decides nothing in the app: it stands beside the judge and is compared with it, see [SideBySide]. What the judge excuses is excused here as well:
 * the question is which of them hears better, and not whether "hearing" may be said with the vowel of "sit".
 */
class InnerHead(private val net: HeadNet, rules: String) {
    @Serializable
    private class Limits(val adult: Double, val child: Double)

    @Serializable
    private class Rules(val version: Int, val layers: List<Int>, val reach: Int, val families: Map<String, Limits>, @SerialName("goes on") val goesOn: List<String>,
        /** It takes the place of the marks alone: what is told by the habits of Brazilians is told as before. */
        @SerialName("beside habits") val besideHabits: Boolean = false)

    private val rules = json.decodeFromString(Rules.serializer(), rules).also { require(it.version == 1 && it.layers.isNotEmpty()) { "a head made for something else" } }

    /** Which layers it listens to; the network has to tell them in this order. */
    val layers: List<Int> get() = rules.layers

    /** The difficulties in which it found more than the judge of today, at the same number of false alarms. */
    val families: Set<String> get() = rules.goesOn.toSet()

    /** The marks of every sound that both could hear; null for the others. In the order of [AlignedSentence.sounds]. */
    fun marks(a: AssessedSpeech, inside: List<Inside>): List<Float?> {
        val line = a.alignment ?: return emptyList()
        val signs = a.signs ?: return emptyList()
        val words = (a.result as? SpeechAssessment.Assessed)?.words ?: return emptyList()
        if (inside.size != rules.layers.size) return emptyList()
        val heard = line.sounds.indices.map { i -> inside.mapNotNull { it.of(line.spans, i, rules.reach) }.takeIf { it.size == inside.size }?.reduce { x, y -> x + y } }
        val at = heard.indices.filter { heard[it] != null }
        if (at.isEmpty()) return heard.map { null }
        val marks = net.marks(Array(at.size) { heard[at[it]]!! }, Array(at.size) { signs[at[it]] }, LongArray(at.size) { k -> line.sounds[at[k]].phone.ordinal + if (Habits.isLittle(words[line.wordOf[at[k]]].word)) Phone.COUNT.toLong() else 0L })
        val by = at.withIndex().associate { (k, i) -> i to marks[k] }
        return heard.indices.map { by[it] }
    }

    /** What both judges say about each sound of a sentence that this one may have an opinion on. */
    fun beside(a: AssessedSpeech, inside: List<Inside>, isChild: Boolean): List<SideBySide.Both> {
        val r = a.result as? SpeechAssessment.Assessed ?: return emptyList()
        val line = a.alignment ?: return emptyList()
        return marks(a, inside).mapIndexedNotNull { i, m ->
            val word = r.words[line.wordOf[i]].onNormalRuler()
            if (m == null || word.sounds.isEmpty()) return@mapIndexedNotNull null
            val k = i - line.wordOf.indexOf(line.wordOf[i])
            val family = SoundDiagnosis.difficulty(word, k).id
            val limit = rules.families[family]?.takeIf { family in families } ?: return@mapIndexedNotNull null
            SideBySide.Both(family, today = word.sounds[k].verdict != SoundVerdict.GOOD, new = m < (if (isChild) limit.child else limit.adult) && a.excused?.get(i) != true || rules.besideHabits && a.slipped?.get(i) == true, at = i)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * How often two judges of the same sounds agree, counted on the phone and nowhere else. It holds numbers and names of difficulties: no word, no sentence
 * and no sound that anybody said.
 */
@Serializable
data class SideBySide(val counts: Map<String, List<Int>> = emptyMap()) {
    /** @param at which sound of the sentence, for whoever compares both with a person who listened; it is never kept */
    class Both(val family: String, val today: Boolean, val new: Boolean, val at: Int = -1)

    /** With what one more sentence says. */
    operator fun plus(some: List<Both>): SideBySide = SideBySide(
        counts.toMutableMap().also { m -> for (p in some) m[p.family] = m[p.family].orEmpty().ifEmpty { listOf(0, 0, 0, 0) }.mapIndexed { k, n -> if (k == (if (p.today) 0 else 2) + (if (p.new) 0 else 1)) n + 1 else n } },
    )

    val sounds: Int get() = counts.values.sumOf { it.sum() }

    /** Of all sounds, in percent; null before there are any. */
    val agree: Double? get() = if (sounds == 0) null else 100.0 * counts.values.sumOf { it[0] + it[3] } / sounds

    /** One line for the notes of the app: difficulty, both warn, only the judge of today, only the new one, neither. */
    fun line(): String = if (sounds == 0) "nada comparado ainda" else "$sounds sons, concordam em ${"%.1f".format(java.util.Locale.ROOT, agree)}%: " + counts.entries.sortedBy { it.key }.joinToString("; ") { (f, n) -> "$f ${n.joinToString("/")}" }

    fun write(): String = Json.encodeToString(serializer(), this)

    companion object {
        /** What cannot be read is begun again: these numbers are nobody's progress. */
        fun read(text: String?): SideBySide = text?.let { runCatching { Json.decodeFromString(serializer(), it) }.getOrNull() } ?: SideBySide()
    }
}
