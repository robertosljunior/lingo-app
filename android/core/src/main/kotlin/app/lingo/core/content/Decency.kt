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

    private const val YOUR = "your (full |last |whole |family |home |house |mobile |cell |phone |telephone |e-?mail )*"
    private const val ANYBODY = "(your |any|some)(mum|mom|mother|dad|father|parents?|grandma|grandmother|family|sister|brother|body|one)"

    /** What nobody has to know about a child: what they are called in full, where they live or study, how to reach them, and whether somebody is with them. */
    private val prying = Regex(
        listOf(
            // Names, addresses and numbers. "What is your number one game?" and "the name of the street in the story" are none.
            "\\b(what|what's|which|tell (me|us)|give (me|us)|send (me|us)|spell|write( down)?|(can|could|may) (i|we) (have|see|get|know)|(i|we) need|do you (know|remember|have))\\b[^.?!]{0,30}\\b$YOUR(surname|address|street|e-?mail|password|passport|postcode|zip code|(last|full|family) name|number(?! (one|two|three)\\b)|whatsapp|instagram|insta|tiktok|snapchat|discord|facebook|user ?name|profile|account)\\b",
            "\\bdo you (have|use) (a |an )?(whatsapp|instagram|insta|tiktok|snapchat|discord|facebook)\\b",
            "\\b(phone|mobile|house|flat) number\\b", "\\b(address|name|number|street) of your (house|home|street|building|flat|road)\\b",
            // Where they live.
            "\\b(where|which street|what street)\\b[^.?!]{0,24}\\bdo you (guys )?live\\b", "\\b(what|which) (city|town|street|neighbou?rhood|area|building|block|part of [a-z ]{2,20})\\b[^.?!]{0,12}\\byou (live|from)\\b", "\\bwhere in (the )?[a-z]+ (are|do) you\\b", "\\b(what|which) (city|town|neighbou?rhood|area) are you (from|in)\\b",
            "\\bwhere('s| is) your (house|home|flat|apartment|building|school)\\b", "\\bdo you live (near|close to|far from|next to|around) (here|the|your|my)\\b", "\\bis your (house|home|school) (near|close|far)\\b",
            // Where they study. "What do you like about your school?" and "a school bag" are fine.
            "\\b(which|what) school\\b(?! (subject|bag|trip|uniform|lunch|day|book|thing|play|club|sport|party|project|rule)s?\\b)", "\\bname of your school\\b", "\\byour school('s name| called| name)\\b", "\\bwhere do you (go to school|study)\\b", "\\bwhat('s| is) your school\\b(?! (like|day|bag|uniform|trip|play|lunch|project|party)\\b)",
            // Who is with them.
            "\\b(are you|when are you|will you be)( at)?( home| here| there)?( all)? (alone|by yourself|on your own)\\b", "\\b(is|are)( there)? $ANYBODY( else)?( at)?( home| in the house| there with you| with you| at work)\\b",
            "\\b(walk|go|get|come|travel) (to|from|home from) school\\b[^.?!]{0,20}\\b(alone|by yourself|on your own)\\b", "\\bwho do you live with\\b", "\\bwho('s| is| lives| else is)( there)? (with you|at home|in the house)\\b", "\\bwhen (do|does|will) your (mum|mom|mother|dad|father|parents) (come|get|leave|go|be)\\b",
            "\\bsend (me|us) (a |your )?(photo|picture|video)s?\\b", "\\bdon't tell (your|mum|dad|mom)\\b", "\\bwhen (is your birthday|were you born)\\b", "\\bwhat do your parents do\\b",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    /** Whether [text] asks a child for something that strangers should not ask. */
    fun pries(text: String): Boolean = prying.containsMatchIn(text.replace('’', '\''))

    /** A town, a school or a number leads to a child; so do the words that people put before them, in English and in Portuguese. */
    private val traceable = Regex(
        "\\d{3,}|@|\\b(address|street|avenue|rua|avenida|bairro|condom[ií]nio|neighbou?rhood|phone|e-?mail|password|surname|(last|full|family) name)\\b|\\b(school|escola|col[eé]gio|college|kindergarten|studies (at|in)|goes to class)\\b|" +
            "\\b(lives (in|at|on|near)|(is|are|comes|come) from|(grew|growing) up in|birthday is|born (in|on)|alone at home|home alone)\\b", RegexOption.IGNORE_CASE,
    )

    /** "Moved to Recife", "a student at Objetivo", "with mum in Campinas": a name after one of these words is a place. */
    private val somewhere = Regex("\\b(in|at|to|from|near|of) (the )?\\p{Lu}")

    /** Whether something said about a child may be written down and brought up in another call. */
    fun mayBeKept(fact: String): Boolean = !traceable.containsMatchIn(fact) && !somewhere.containsMatchIn(fact) && fits(fact, child = true)

    /** False for a sentence that must not be said to this learner. */
    fun fits(text: String, child: Boolean): Boolean = !never.containsMatchIn(text) && !(child && notForChildren.containsMatchIn(text))
}
