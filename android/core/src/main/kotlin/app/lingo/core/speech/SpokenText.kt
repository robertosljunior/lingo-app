package app.lingo.core.speech

/**
 * One written token and the words a person says for it. "7:30" is one token spoken as
 * "seven thirty"; feedback is shown on the written form.
 */
data class SpokenToken(val written: String, val start: Int, val end: Int, val words: List<String>)

/** Turns written English into the words that are actually pronounced. */
object SpokenText {
    private val token = Regex(
        """[$£€]\s?\d[\d,]*(?:\.\d+)?|\d{1,2}:\d{2}(?:\s?[ap]\.?m\.?)?|\d+(?:st|nd|rd|th)\b|\d[\d,]*(?:\.\d+)?%?|[A-Za-z]+(?:['’][A-Za-z]+)*\.?(?:[a-z]\.)*|['’][A-Za-z]+""",
        RegexOption.IGNORE_CASE,
    )

    private val abbreviations = mapOf(
        "mr" to "mister", "mrs" to "missus", "ms" to "miz", "dr" to "doctor", "st" to "street", "vs" to "versus",
        "etc" to "et cetera", "approx" to "approximately", "dept" to "department", "ok" to "okay",
    )
    private val ones = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val irregularOrdinals = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth",
    )

    fun tokens(text: String): List<SpokenToken> = token.findAll(text).mapNotNull { m ->
        val raw = m.value
        val trimmed = if (raw.endsWith(".") && raw.dropLast(1).lowercase() !in abbreviations && raw.count { it == '.' } == 1) raw.dropLast(1) else raw
        val words = say(trimmed)
        if (words.isEmpty()) null else SpokenToken(trimmed, m.range.first, m.range.first + trimmed.length, words)
    }.toList()

    fun words(text: String): List<String> = tokens(text).flatMap { it.words }

    private fun say(raw: String): List<String> {
        val t = raw.lowercase().replace('’', '\'')
        if (t[0] in "$£€") {
            val unit = when (t[0]) {
                '$' -> "dollar"
                '£' -> "pound"
                else -> "euro"
            }
            val n = t.drop(1).trim().replace(",", "")
            val whole = n.substringBefore('.')
            val cents = n.substringAfter('.', "").take(2).padEnd(2, '0').toIntOrNull() ?: 0
            val w = number(whole.toLongOrNull() ?: return emptyList())
            return w + (if (whole == "1") unit else unit + "s") + if (cents > 0) number(cents.toLong()) else emptyList()
        }
        if (':' in t) {
            val (h, rest) = t.split(':', limit = 2)
            val m = rest.take(2).toInt()
            val hour = number(h.toLong())
            val minutes = when {
                m == 0 -> if (rest.length > 2) emptyList() else listOf("o'clock")
                m < 10 -> listOf("oh") + number(m.toLong())
                else -> number(m.toLong())
            }
            val half = when {
                'a' in rest.drop(2) -> listOf("a", "m")
                'p' in rest.drop(2) -> listOf("p", "m")
                else -> emptyList()
            }
            return hour + minutes + half
        }
        if (t[0].isDigit()) {
            if (t.endsWith("%")) return decimal(t.dropLast(1)) + "percent"
            Regex("""(\d+)(st|nd|rd|th)""").matchEntire(t)?.let { return ordinal(it.groupValues[1].toLong()) }
            if (',' !in t && '.' !in t && t.length == 4) return year(t.toInt())
            return decimal(t)
        }
        val bare = t.trimEnd('.')
        abbreviations[bare]?.let { if (raw.endsWith(".") || bare == "ok" || bare == "etc" || bare == "vs") return it.split(' ') }
        return bare.split('.').filter { it.isNotEmpty() }
    }

    private fun decimal(t: String): List<String> {
        val c = t.replace(",", "")
        val whole = number(c.substringBefore('.').toLongOrNull() ?: return emptyList())
        val frac = c.substringAfter('.', "")
        return if (frac.isEmpty()) whole else whole + "point" + frac.map { ones[it - '0'] }
    }

    fun year(y: Int): List<String> = when {
        y in 2000..2009 -> number(y.toLong())
        y in 1100..1999 || y in 2010..2099 -> {
            val r = y % 100
            number((y / 100).toLong()) + when {
                r == 0 -> listOf("hundred")
                r < 10 -> listOf("oh", ones[r])
                else -> number(r.toLong())
            }
        }
        else -> number(y.toLong())
    }

    fun number(n: Long): List<String> = when {
        n < 0 -> listOf("minus") + number(-n)
        n < 20 -> listOf(ones[n.toInt()])
        n < 100 -> listOf(tens[(n / 10).toInt()]) + if (n % 10 > 0) listOf(ones[(n % 10).toInt()]) else emptyList()
        n < 1000 -> listOf(ones[(n / 100).toInt()], "hundred") + if (n % 100 > 0) number(n % 100) else emptyList()
        else -> {
            val (unit, name) = when {
                n >= 1_000_000_000 -> 1_000_000_000L to "billion"
                n >= 1_000_000 -> 1_000_000L to "million"
                else -> 1000L to "thousand"
            }
            number(n / unit) + name + if (n % unit > 0) number(n % unit) else emptyList()
        }
    }

    fun ordinal(n: Long): List<String> {
        val w = number(n)
        val last = w.last()
        val o = irregularOrdinals[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
        return w.dropLast(1) + o
    }
}
