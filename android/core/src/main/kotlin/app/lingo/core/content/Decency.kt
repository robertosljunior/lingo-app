package app.lingo.core.content

/** Keeps rude words that nobody meant out of the screen, and unfit talk away from children. */
object Decency {
    /**
     * With a short Portuguese vowel "beach", "sheet" and "can't" come out as something rude, and the
     * recogniser writes the rude word. The learner meant the other one, and needs a lesson on the
     * vowel, not a shock.
     */
    private val meant = mapOf(
        "shit" to "sheet", "shits" to "sheets", "bitch" to "beach", "bitches" to "beaches", "cunt" to "can't", "piss" to "piece", "pissed" to "pieced", "cock" to "coke", "cocks" to "cokes",
        "ass" to "as", "whore" to "where", "slut" to "slot", "dick" to "thick", "fuck" to "folk", "fucks" to "folks", "fucking" to "walking", "sucks" to "socks", "crap" to "crab", "tits" to "teeth", "porn" to "born",
    )
    private val rude = Regex("\\b(${meant.keys.joinToString("|")})\\b", RegexOption.IGNORE_CASE)

    fun meant(heard: String): String = rude.replace(heard) { m ->
        val w = meant.getValue(m.value.lowercase())
        if (m.value.first().isUpperCase()) w.replaceFirstChar { it.uppercase() } else w
    }

    private val never = Regex(
        "\\b(shit\\w*|fuck\\w*|bitch\\w*|cunt\\w*|whore\\w*|slut\\w*|porn\\w*|sex(?:y|ual\\w*)?|nud(?:e|es|ity)|naked|orgasm\\w*|penis|vagina|rap(?:e|ed|ist)|suicid\\w*|cocaine|heroin|nigg\\w*|fagg\\w*)\\b", RegexOption.IGNORE_CASE,
    )
    private val notForChildren = Regex(
        "\\b(kill\\w*|murder\\w*|blood\\w*|gun|guns|shoot(?:ing)?|stab(?:bed|bing|s)?|corpse\\w*|dead body|drunk|beers?|wines?|vodka|whisk\\w*|cigarettes?|smok(?:e|ing) (?:a|weed)|drugs?|weed|boyfriend|girlfriend|dating|kiss\\w*|" +
            "stupid|idiot\\w*|dumb|ugly|hate you|shut up|hell|damn\\w*|tortur\\w*|hang(?:ed)? (?:him|her|my|your)self)\\b", RegexOption.IGNORE_CASE,
    )

    /** False for a sentence that must not be said to this learner. */
    fun fits(text: String, child: Boolean): Boolean = !never.containsMatchIn(text) && !(child && notForChildren.containsMatchIn(text))
}
