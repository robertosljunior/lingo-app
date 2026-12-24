package app.lingo.core.talk

import app.lingo.core.speech.SpokenText

/**
 * "Thirteen" and "thirty" sound alike, for people and for recognisers, above all from somebody who is still learning. In doubt
 * people ask: a number that was misheard would go on living in the talk, in the report and in the next lesson.
 */
object Alike {
    private val teens = listOf("thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val tens = listOf("thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val ones = listOf("three", "four", "five", "six", "seven", "eight", "nine")

    /** Every way to write or to spell out the two numbers of a pair: the word, the digits, "one three" and "three oh". */
    private fun ways(i: Int, ten: Boolean) = if (ten) setOf(tens[i], "${i + 3}0", "${ones[i]} zero", "${ones[i]} oh") else setOf(teens[i], "1${i + 3}", "one ${ones[i]}")

    /** Under this the recogniser is asked not to decide alone. */
    private const val SURE = 0.8f

    class Doubt internal constructor(/** As it was heard. */ val sentence: String, private val word: String, private val pair: Int) {
        val question: String = "Sorry, ${teens[pair]} or ${tens[pair]}?"

        /** The sentence with the number that was meant. Null when [answer] names neither of them, or both. */
        fun settled(answer: String): String? {
            val said = " " + SpokenText.words(answer).joinToString(" ") { it.lowercase() } + " "
            // Digits are not words for everybody: they are looked for as they were written.
            val raw = " " + answer.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim() + " "
            val (teen, ten) = listOf(false, true).map { t -> ways(pair, t).any { " $it " in said || " $it " in raw } }
            if (teen == ten) return null
            val digits = word.first().isDigit()
            val meant = if (teen) (if (digits) "1${pair + 3}" else teens[pair]) else if (digits) "${pair + 3}0" else tens[pair]
            return sentence.replaceFirst(Regex("\\b$word\\b", RegexOption.IGNORE_CASE), meant)
        }
    }

    /** @param sure how sure the recogniser was of each word of [text] */
    fun doubt(text: String, sure: List<Float>): Doubt? {
        val words = text.split(' ').filter { it.isNotEmpty() }
        // Without a number for each word nobody knows which one was unclear.
        if (words.size != sure.size) return null
        for ((i, w) in words.withIndex()) {
            val plain = w.lowercase().trim { !it.isLetterOrDigit() }
            val pair = teens.indices.firstOrNull { plain == teens[it] || plain == tens[it] || plain == "1${it + 3}" || plain == "${it + 3}0" } ?: continue
            if (sure[i] < SURE) return Doubt(text, plain, pair)
        }
        return null
    }
}
