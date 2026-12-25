package app.lingo.core.speech

/** What a word is in its sentence, as far as that changes how it is said. */
enum class Role(val title: String) {
    NOUN("substantivo"), VERB("verbo"), ADJECTIVE("adjetivo"), PAST("verbo no passado"), HABIT("costume"), METAL("metal")
}

/** One way to say a word, what it is and means then, and a sentence in which it is that. */
class Reading(val roles: Set<Role>, val said: Pronunciation, /** Portuguese. */ val meaning: String, val example: String)

/**
 * Words that are written the same and said in another way: "I kept a REcord", "please reCORD it"; "where do you live?",
 * "live music". The words around usually tell which one it is, and when they do not, nothing is claimed.
 *
 * The list is homographs.txt. It also settles words with several ways and one meaning, "aDULT" and "ADult": one is
 * taught, the others are right as well.
 */
class Homographs private constructor(private val words: Map<String, List<Reading>>, private val free: Map<String, List<Pronunciation>>) {

    val all: Set<String> get() = words.keys

    /** All the ways to say [word] that differ in meaning; the commonest first, none for ordinary words. */
    fun readings(word: String): List<Reading> = words[plain(word)] ?: bent(plain(word))

    /** The ways to say [word] that all mean the same, the one that is taught first; null when the dictionary is enough. */
    fun settled(word: String): List<Pronunciation>? = free[plain(word)]

    /**
     * The reading of the word at [at] that its neighbours point to, or null when they do not tell.
     *
     * @param sentence plain words in order; [pause] tells whether something is written between a word and the next one
     */
    fun inSentence(sentence: List<String>, at: Int, pause: (Int) -> Boolean = { false }): Reading? {
        val options = readings(sentence[at]).ifEmpty { return null }
        val w = sentence.map(::plain)
        val before = if (at > 0 && !pause(at - 1)) w[at - 1] else null
        val before2 = if (before != null && at > 1 && !pause(at - 2)) w[at - 2] else null
        val next = if (at + 1 < w.size && !pause(at)) w[at + 1] else null
        own(w, at, before, before2, next)?.let { role -> return options.firstOrNull { role in it.roles } }
        if (w[at] in alone) return null
        val before3 = if (before2 != null && at > 2 && !pause(at - 3)) w[at - 3] else null
        return when (context(w[at], before, before2, before3, next)) {
            Role.VERB -> options.firstOrNull { Role.VERB in it.roles }
            Role.NOUN -> options.firstOrNull { Role.NOUN in it.roles } ?: options.firstOrNull { Role.ADJECTIVE in it.roles }
            Role.ADJECTIVE -> options.firstOrNull { Role.ADJECTIVE in it.roles } ?: options.firstOrNull { Role.NOUN in it.roles }
            else -> null
        }
    }

    /** The reading that a sentence was written for, when it is one of the examples of the list: "Metals contract in the cold" tells no rule. */
    fun inExample(sentence: List<String>, at: Int): Reading? = readings(sentence[at]).firstOrNull { r -> ConnectedSpeech.word.findAll(r.example).map { plain(it.value) }.toList() == sentence.map(::plain) }

    /** What stands before and after a word says whether something is done or named there. */
    private fun context(word: String, before: String?, before2: String?, before3: String?, next: String?): Role? {
        val ends = word.endsWith("s") && (word !in words || word.dropLast(1) in words)
        val done = word !in words && !ends
        if (done) return Role.VERB // "recorded" and "recording": only something that is done has these endings.
        val something = next in objects
        return when {
            // "A man that records everything": one of these cannot stand before several things, so something is done.
            ends && before in setOf("that", "which", "this", "a", "an", "one", "someone", "somebody", "everybody", "everyone", "nobody", "each", "every") -> if (before in setOf("a", "an", "each", "every", "this")) null else Role.VERB
            before == "better" && before2 != null && (before2.endsWith("'d") || before2 == "had") -> if (ends) null else Role.VERB
            before == "longer" && before2 == "no" -> if (ends) null else Role.VERB
            before == null -> if (!ends && (something && next !in setOf("that", "this") || next == "all")) Role.VERB else null
            // "Help her record it", but "her record".
            before in setOf("her", "him", "them", "us", "me", "it", "you") && before2 in causes -> if (ends) null else Role.VERB
            before == "to" -> if (before2 in towards || ends) null else Role.VERB
            before in modals || before.endsWith("'ll") || before.endsWith("n't") && before !in being -> if (ends) null else Role.VERB
            before in setOf("i", "you", "we", "they") -> if (ends) null else Role.VERB
            before in setOf("he", "she", "it", "who") -> if (ends) Role.VERB else null
            before in owners || before.endsWith("'s") && before !in being || before == "her" -> Role.NOUN
            before in being -> if (ends) null else Role.ADJECTIVE
            before in amounts || before in about || before in qualities -> Role.NOUN
            before in adverbs -> if (before2 in setOf("i", "you", "we", "they", "to") || before2 in modals) Role.VERB else if (before2 in being) Role.ADJECTIVE else null
            // "And record it": what goes on is done as well, when it has something to be done to.
            before in setOf("and", "or", "then") -> if (!ends && something) Role.VERB else null
            // "Giraffes use their speed": several of them do something to something.
            several(before) -> if (!ends && (something || word == "refuse")) Role.VERB else null
            // "A birthday present", "the school project": one thing named by two words. "Does a man produce it?" and "let the man
            // record it" are something else.
            before2 != null && (before2 in owners || before2 == "her" || before2 in amounts) && before3 !in modals && before3 !in causes && !ends && !something -> Role.NOUN
            else -> null
        }
    }

    private fun several(w: String) = w in many || w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("'s") && !w.endsWith("is")

    /** Words that go by rules of their own. */
    private fun own(w: List<String>, at: Int, before: String?, before2: String?, next: String?): Role? = when (w[at]) {
        "read" -> when {
            before in having || before in setOf("be", "was", "were", "been", "being") || before2 in having && (before in adverbs || before == "never") -> Role.PAST
            before == "to" || before in modals || before != null && (before.endsWith("n't") || before.endsWith("'ll")) || before2 in modals && before in persons -> Role.VERB
            before in setOf("he", "she", "it") -> Role.PAST
            w.any { it in setOf("yesterday", "ago", "last") } -> Role.PAST
            w.any { it in setOf("every", "usually", "often", "always", "never", "sometimes") } -> Role.VERB
            before == null && next != null -> Role.VERB
            else -> null
        }
        "used" -> when {
            next != "to" -> Role.VERB
            // "It is used to cut bread", "the tool most commonly used to cut it": something is done with it.
            before in setOf("is", "are", "was", "were", "be", "it's", "been", "being") || before != null && before.endsWith("ly") || before in adverbs && before2 in being -> if (before2 in persons || before2 in setOf("i'm", "you're", "we're", "they're", "he's", "she's")) Role.HABIT else null
            else -> Role.HABIT
        }
        "live" -> when {
            // "We're live" is never "we live": that would be "we're living".
            before in being || next in shows || next !in places && before in owners -> Role.ADJECTIVE
            before in persons || before == "to" || before in modals || before == "people" || before == "who" || before in adverbs && before2 in persons -> Role.VERB
            else -> if (next == null || next in places) Role.VERB else null
        }
        "lives" -> when {
            before in owners && before != "one" || before == "her" || before != null && before.endsWith("'s") || before in setOf("save", "saves", "saved", "saving", "lost", "lose", "own", "daily", "whole", "nine", "busy") -> Role.NOUN
            next in places || before in setOf("he", "she", "it", "who", "somebody", "nobody", "everybody", "someone", "everyone") -> Role.VERB
            before in amounts && before != "one" -> Role.NOUN
            else -> null
        }
        "use" -> if (before == null) Role.VERB else if (before in setOf("make", "makes", "made", "in", "of", "much", "more", "for", "any", "no") && next !in objects) Role.NOUN else null
        "close" -> when {
            before == null -> if (next in objects || next == "all" || next == null) Role.VERB else null
            before in modals || before.endsWith("n't") || before.endsWith("'ll") || before == "to" || before in persons || before2 in causes && before in objects -> Role.VERB
            before in setOf("so", "very", "too", "really", "quite", "pretty", "more", "how", "get", "gets", "got", "getting", "stay", "stand", "stood", "sit", "sat", "come", "came", "become", "became", "becomes", "not", "a", "my", "our", "as", "is", "are", "was", "were", "be", "it's", "that's", "we're", "i'm", "you're", "they're") -> Role.ADJECTIVE
            next == "to" -> Role.ADJECTIVE
            // "What time does the shop close?" and "the shops close at six".
            next == null && w.any { it in setOf("does", "do", "did", "will", "heard", "saw", "watched") } -> Role.VERB
            next in setOf("at", "early", "late", "soon", "now", "on") && before.endsWith("s") -> Role.VERB
            else -> null
        }
        "excuse" -> if (next in setOf("me", "us", "my", "him")) Role.VERB else if (before in owners || before in amounts || before in qualities || before in setOf("her", "poor", "lame")) Role.NOUN else null
        "lead" -> when {
            next in setOf("pipe", "pipes", "pencil", "pencils", "paint") || before == "of" && before2 == "made" || before == "as" && before2 == "heavy" -> Role.METAL
            next in setOf("to", "the", "a", "us", "me", "him", "them", "it", "you", "by", "into", "their", "our") || before in modals || before == "to" -> Role.VERB
            else -> null
        }
        "wind" -> if (next in setOf("up", "down") || before == "to" && next in objects) Role.VERB else if (before == "to" || before in modals) null else Role.NOUN
        "tear" -> if (next in setOf("it", "them", "up", "down", "off", "apart", "this", "the", "that") && (before == null || before == "to" || before in modals || before.endsWith("n't") || before in setOf("i", "you", "we", "they"))) Role.VERB else if (before in owners && next !in objects || before in setOf("her", "single")) Role.NOUN else null
        "tears" -> if (before in setOf("in", "of", "to", "into", "with", "her", "his", "my", "your", "their", "the", "no", "more", "happy", "those", "these", "of", "saw")) Role.NOUN else if (before in setOf("he", "she", "it") && next in objects) Role.VERB else null
        "content" -> if (before in being || before in setOf("feel", "feels", "felt", "look", "looks", "looked", "seem", "seems", "seemed", "quite", "perfectly", "very", "more")) Role.ADJECTIVE else null
        "minute" -> if (before in setOf("is", "are", "was", "were", "so", "very") && (next == null || next in setOf("and", "but", "compared"))) Role.ADJECTIVE else Role.NOUN
        "invalid" -> if (before in owners && (next == null || next in setOf("who", "for", "and", "since", "as", "is", "was", "has", "had", "could", "can") || next.endsWith("ed"))) Role.NOUN else Role.ADJECTIVE
        "upset" -> if (before in owners && next == null || before == "big") Role.NOUN else Role.ADJECTIVE
        "subject" -> if (next == "to" && before in being) Role.ADJECTIVE else null
        "object" -> if (next == "to" && (before == null || before in persons || before in modals || before == "to" || several(before))) Role.VERB else null
        "house" -> if (before in modals && next in objects || before == "to" && next in objects) Role.VERB else Role.NOUN
        "progress" -> if (before == "to" && before2 !in towards || before in modals || before in persons || before != null && before.endsWith("n't")) Role.VERB else Role.NOUN
        "produce" -> if (before in setOf("fresh", "local", "organic", "farm", "buy", "sell", "sells", "of", "more") && next !in objects) Role.NOUN else null
        else -> null
    }

    /** "Records", "recorded" and "recording" follow the word they come from. */
    private fun bent(word: String): List<Reading> {
        fun of(base: String, only: Set<Role>?, end: (Pronunciation) -> Pronunciation): List<Reading>? =
            words[base]?.filter { r -> r.roles.any { it == Role.NOUN || it == Role.VERB } }?.map { r -> Reading(only ?: r.roles.intersect(setOf(Role.NOUN, Role.VERB)), end(r.said), r.meaning, r.example) }?.let { l -> if (only == null) l else l.filter { r -> words.getValue(base).any { Role.VERB in it.roles && it.meaning == r.meaning } } }
        fun ending(p: Pronunciation, arpabet: String) = Pronunciation(p.sounds + Lexicon.pronunciation(arpabet).sounds)
        val plural = { p: Pronunciation ->
            ending(p, when (p.sounds.last().phone) { Phone.S, Phone.Z, Phone.SH, Phone.CH, Phone.JH -> "IH0 Z"; Phone.P, Phone.T, Phone.K, Phone.F, Phone.TH -> "S"; else -> "Z" })
        }
        val past = { p: Pronunciation ->
            ending(p, when (p.sounds.last().phone) { Phone.T, Phone.D -> "IH0 D"; Phone.S, Phone.SH, Phone.CH, Phone.P, Phone.K, Phone.F, Phone.TH -> "T"; else -> "D" })
        }
        val going = { p: Pronunciation -> ending(p, "IH0 NG") }
        val verb = setOf(Role.VERB)
        return when {
            word in simple -> null
            word.endsWith("s") -> of(word.dropLast(1), null, plural) ?: if (word.endsWith("es")) of(word.dropLast(2), null, plural) else null
            word.endsWith("ed") -> of(word.dropLast(2), verb, past) ?: of(word.dropLast(1), verb, past)
            word.endsWith("ing") -> of(word.dropLast(3), verb, going) ?: of(word.dropLast(3) + "e", verb, going)
            else -> null
        }.orEmpty()
    }

    companion object {
        /** These look like a word of the list with an ending, and are said in one way only. */
        private val simple = "used using closed closing lived living leads leading winds winding houses housing reads reading tearing".split(' ').toSet()

        private val owners = "a an the my your his its our their this that these those no every each another whose".split(' ').toSet()
        private val amounts = "some any one two three four five many few several more most both all other last first next new old big small good great best better".split(' ').toSet()
        private val qualities = "nice little long short bad personal public real special beautiful important perfect main strong hard high low huge full whole free own only same different wrong right fresh".split(' ').toSet()
        private val about = "of in on at for with from by about without under into after before during like as than per between against through over".split(' ').toSet()
        private val modals = "can could will would shall should may might must cannot do does did don't doesn't didn't won't can't couldn't wouldn't shouldn't let's please gonna wanna gotta i'll you'll we'll they'll he'll she'll it'll i'd you'd we'd they'd he'd she'd never".split(' ').toSet()
        private val being = "am is are was were be been being i'm you're he's she's it's we're they're that's there's isn't aren't wasn't weren't".split(' ').toSet()
        private val having = "have has had i've you've we've they've haven't hasn't hadn't having".split(' ').toSet()
        private val many = "people children men women police folks mice teeth feet both some".split(' ').toSet()
        private val persons = "i you he she we they".split(' ').toSet()

        /** For these the rules of their own are all there is. */
        private val alone = "read used live lives close lead wind tear tears excuse house minute invalid upset progress".split(' ').toSet()
        private val adverbs = "always usually often sometimes just really also only still already ever not actually even very so too quite".split(' ').toSet()
        private val causes = "let lets make makes made help helps helped see saw watch watched hear heard have had".split(' ').toSet()

        /** After these "to" leads to a thing and not to something that is done. */
        private val towards = "according due thanks up back next close compared amount key listen listening object objected addicted contribute lead leads led similar road way listened related".split(' ').toSet()
        private val objects = "it them him her us me you this that these those the a an my your his our their its some".split(' ').toSet()
        private val places = "in with near here there at on alone together next far across by under above upstairs downstairs without like for abroad".split(' ').toSet()
        private val shows = "music show shows concert concerts band game games event events broadcast stream tv performance audience report animals".split(' ').toSet()

        private fun plain(w: String) = w.lowercase().replace('’', '\'')
        private val roles = mapOf("noun" to Role.NOUN, "verb" to Role.VERB, "adj" to Role.ADJECTIVE, "past" to Role.PAST, "habit" to Role.HABIT, "metal" to Role.METAL)

        fun parse(text: String): Homographs {
            val words = LinkedHashMap<String, ArrayList<Reading>>()
            val free = LinkedHashMap<String, List<Pronunciation>>()
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { l ->
                val f = l.split('|').map { it.trim() }
                if (f.size == 5) {
                    words.getOrPut(f[0]) { ArrayList() } += Reading(f[1].split(',').map { roles.getValue(it.trim()) }.toSet(), Lexicon.pronunciation(f[2]), f[3], f[4])
                } else {
                    val (w, p) = l.split('=', limit = 2).also { require(it.size == 2) { "homographs.txt: $l" } }
                    free[w.trim()] = p.split(';').map { Lexicon.pronunciation(it) }
                }
            }
            words.forEach { (w, r) -> require(r.size > 1) { "$w has a single way" } }
            return Homographs(words, free)
        }
    }
}
