package app.lingo.core.speech

import kotlin.math.exp
import kotlin.math.ln
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One way in which a word comes out when somebody reads it letter by letter, as Portuguese is read: "walk" with its L, "author" with an "au".
 *
 * @param trap the id of the [SpellingTraps.Trap] behind it
 * @param at the place among the sounds of the dictionary: [sound] stands before that one when it is [added], and instead of it otherwise
 */
class Misread(val trap: String, val added: Boolean, val at: Int, val sound: Phone) {
    /** The word as it is read then. The sound that gives it away is at [at]. */
    fun of(right: List<Phone>): List<Phone> = right.take(at) + sound + right.drop(if (added) at else at + 1)

    /** What would be heard there instead of [sound] if the word were right: the sound itself, or the two that the added one stands between. */
    fun instead(right: List<Phone>): List<Phone> = if (added) listOfNotNull(right.getOrNull(at - 1), right.getOrNull(at)) else listOf(right[at])
}

/** A word that was read letter by letter. @param certain clear enough to say so; otherwise it is only worth a look */
@Serializable
data class ReadAsWritten(val trap: String, val sound: Phone, val certain: Boolean) {
    /** In Portuguese, about the word as it stands in the sentence. */
    fun message(written: String): String = if (certain) "“$written” saiu como se escreve." else "“$written” pode ter saído como se escreve."

    fun tip(written: String): String? = SpellingTraps[trap]?.tip(written)
}

/**
 * The words that the letters mislead about, how each is misread, and from which evidence on that counts as heard. After the strong syllable nothing costs
 * Brazilians more words (docs/android-next/pos-0.5/erros-de-brasileiros.md), and nothing in a mark of single sounds shows it: the L of "walk" is a good L.
 *
 * @param table written by tools/content/build_misread.py. @param limits written by tools/lab/misread.py; a way without them is never told
 */
class Misreadings(table: Sequence<String>, limits: String) {
    /** @param weight how much the second ear counts, and [floor] the probability below which it only guesses, as in [Habits.EarTrust] */
    @Serializable
    class Limit(val trap: String, val sound: Phone, val limit: Double, val sure: Double, val weight: Double, val floor: Double, val found: Double = 0.0)

    private val words: Map<String, List<Misread>> = table.filter { it.isNotBlank() }.map { l ->
        val (word, trap, how) = l.split('\t')
        val (place, sound) = how.split(' ')
        word to Misread(trap, place[0] == '+', place.drop(1).toInt(), Phone.valueOf(sound))
    }.groupBy({ it.first }, { it.second })

    private val limits: Map<Pair<String, Phone>, Limit> = Json { ignoreUnknownKeys = true }.decodeFromString<List<Limit>>(limits).associateBy { it.trap to it.sound }

    fun of(word: String): List<Misread> = words[word.lowercase().replace('’', '\'')].orEmpty()

    /** Whether the lab has measured this way of misreading: about the others the app knows nothing, neither good nor bad. */
    fun measured(m: Misread): Boolean = (m.trap to m.sound) in limits

    /** Only then can it be said that a word was read well. "Walk" has two ways of going wrong, and the one with a U, "uóuk", sounds too much like the English of the English. */
    fun hearsAll(word: String): Boolean = of(word).all(::measured)

    /**
     * @param gain how much better the misread word explains the recording than the right one, in nats
     * @param ear what the second ear heard at the sound that gives it away
     */
    fun judged(m: Misread, right: List<Phone>, gain: Double, ear: FloatArray): ReadAsWritten? {
        val l = limits[m.trap to m.sound] ?: return null
        val v = gain + l.weight * ln((exp(ear[m.sound.ordinal].toDouble()) + l.floor) / (exp(m.instead(right).maxOf { ear[it.ordinal] }.toDouble()) + l.floor))
        // Where neither the right sound nor the expected one was said, the balance between them says nothing: then it is not sure, however high.
        return if (v > l.limit) ReadAsWritten(m.trap, m.sound, v > l.sure && Phone.entries.all { ear[it.ordinal] <= ear[m.sound.ordinal] }) else null
    }
}
