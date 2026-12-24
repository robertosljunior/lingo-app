package app.lingo.core.grammar

import app.lingo.core.learning.Skill
import app.lingo.core.learning.Skills
import kotlinx.serialization.Serializable

/** One change between what was said and the corrected sentence, in words. */
@Serializable
data class GrammarIssue(
    val skillId: String,
    val said: String,
    val better: String,
    /** Word positions in the original sentence, end exclusive; an insertion has start == end. */
    val start: Int,
    val end: Int,
) {
    val skill: Skill get() = Skills[skillId] ?: Skills["grm.other"]!!
}

/**
 * @param complete false when only our own rules read the sentence: what they changed was wrong, but
 *   something else may still be, so [corrected] must not be practised as a model.
 */
@Serializable
data class GrammarResult(val original: String, val corrected: String, val issues: List<GrammarIssue>, val complete: Boolean = true) {
    val isCorrect: Boolean get() = issues.isEmpty()

    /** The sentence as it should have been said, when it may be shown and practised as right. A half corrected one may not. */
    val model: String? get() = corrected.takeIf { complete && !isCorrect }
}

class GrammarChecker(private val corrector: SentenceCorrector?) {
    /** How sure the corrector has to be; see [Correction.boldness]. The bench tries others. */
    internal var bold = BOLD

    suspend fun check(sentence: String): GrammarResult {
        val clean = SpokenGrammar.clean(sentence)
        if (SpokenGrammar.words(clean).size < 2) return GrammarResult(sentence, sentence, emptyList())
        val (patched, found) = BrazilianHabits.apply(clean)
        val answer = corrector?.let { runCatching { it.correct(PlainLetters.of(patched)) }.getOrNull() }
        // Who made one mistake probably made another, so a second change needs less proof.
        val sureEnough = answer != null && answer.boldness >= if (found.isEmpty()) bold else bold / 3
        val fixed = if (sureEnough) PlainLetters.undo(SpokenGrammar.glue(answer.text), patched).takeIf { plausible(patched, it) }?.let(BrazilianHabits::finish) else patched
        val sure = GrammarDiff.withoutGuesses(patched, fixed ?: patched)
        val issues = GrammarDiff.issues(clean, sure, found)
        return GrammarResult(clean, if (issues.isEmpty()) clean else SpokenGrammar.tidy(sure), issues, complete = answer != null && fixed != null)
    }

    /** A correction that rewrites half of the sentence is a guess about meaning, not grammar. */
    private fun plausible(a: String, b: String): Boolean {
        val x = SpokenGrammar.words(a)
        val y = SpokenGrammar.words(b)
        if (y.isEmpty()) return false
        val changed = GrammarDiff.align(x, y).sumOf { maxOf(it.aEnd - it.aStart, it.bEnd - it.bStart) }
        return changed <= maxOf(3, x.size / 2)
    }

    private companion object {
        /** Belongs to the network that is in models.json; measured with core/…/bench/GrammarBench.kt. */
        const val BOLD = 3f
    }
}

/** Speech is not writing: hesitations, repeated words and punctuation are not grammar mistakes. */
object SpokenGrammar {
    private val fillers = Regex("""\b(um+|uh+|er+m*|hm+|mm+|ah|eh)\b[,.]?\s*""", RegexOption.IGNORE_CASE)
    private val repeated = Regex("""\b(\w+(?:'\w+)?)(?:[,.]?\s+\1\b)+""", RegexOption.IGNORE_CASE)
    private val word = Regex("""[\p{L}0-9]+(?:['’]\p{L}+)*""")
    private val mayRepeat = setOf("very", "that", "had", "no", "yes", "really", "so", "bye", "ha", "well")

    fun clean(s: String): String {
        val t = s.replace('’', '\'').replace(fillers, "").trim()
        return repeated.replace(t) { m -> if (m.groupValues[1].lowercase() in mayRepeat) m.value else m.groupValues[1] }.replace(Regex("\\s+"), " ")
    }

    fun words(s: String): List<String> = word.findAll(s).map { it.value }.toList()
    fun wordRanges(s: String): List<IntRange> = word.findAll(s).map { it.range }.toList()

    /** The corrector sometimes answers "was n't" and "o' clock". */
    fun glue(s: String): String = s.replace(Regex("""\s+n't\b"""), "n't").replace(Regex("""\s+'(s|re|m|ve|ll|d|t)\b"""), "'$1").replace(Regex("""\b([oO])'\s+clock\b"""), "$1'clock")

    fun tidy(s: String): String {
        val t = s.replace(Regex("""\s+([,.?!;:])"""), "$1").replace(Regex("""\s+'\s*(\w+)"""), "'$1").replace(Regex("\\s+"), " ").trim()
        return t.replaceFirstChar { it.uppercase() }
    }

    private val expansions = mapOf(
        "i'm" to "i am", "you're" to "you are", "we're" to "we are", "they're" to "they are", "he's" to "he is", "she's" to "she is", "it's" to "it is",
        "that's" to "that is", "there's" to "there is", "what's" to "what is", "who's" to "who is", "where's" to "where is", "how's" to "how is", "let's" to "let us",
        "i've" to "i have", "you've" to "you have", "we've" to "we have", "they've" to "they have", "i'll" to "i will", "you'll" to "you will", "he'll" to "he will",
        "she'll" to "she will", "we'll" to "we will", "they'll" to "they will", "it'll" to "it will", "i'd" to "i would", "you'd" to "you would", "he'd" to "he would",
        "she'd" to "she would", "we'd" to "we would", "they'd" to "they would", "can't" to "can not", "cannot" to "can not", "won't" to "will not", "don't" to "do not",
        "doesn't" to "does not", "didn't" to "did not", "isn't" to "is not", "aren't" to "are not", "wasn't" to "was not", "weren't" to "were not", "haven't" to "have not",
        "hasn't" to "has not", "hadn't" to "had not", "couldn't" to "could not", "wouldn't" to "would not", "shouldn't" to "should not", "mustn't" to "must not",
        "gonna" to "going to", "wanna" to "want to", "gotta" to "got to", "hafta" to "have to", "hasta" to "has to", "lemme" to "let me", "gimme" to "give me",
        "kinda" to "kind of", "outta" to "out of", "lotta" to "lot of", "dunno" to "do not know", "cause" to "because", "'cause" to "because", "okay" to "ok",
    )

    /** Contractions and their long forms are the same thing. */
    fun canonical(w: String): List<String> = (expansions[w.lowercase()] ?: Spelling.american(w.lowercase())).split(' ')
}

/**
 * Word-for-word translations from Portuguese that a general corrector lets through. Each rule is
 * narrow on purpose: it must never touch a correct sentence.
 */
object BrazilianHabits {
    class Rule(val skillId: String, pattern: String, private val build: (MatchResult) -> String) {
        private val regex = Regex(pattern, RegexOption.IGNORE_CASE)
        fun apply(s: String): String? {
            val m = regex.find(s) ?: return null
            val r = build(m)
            val out = s.replaceRange(m.range, if (m.range.first == 0) r.replaceFirstChar { it.uppercase() } else r)
            return out.takeIf { !it.equals(s, ignoreCase = true) }
        }
    }

    private val people = "(I|you|he|she|we|they|my \\w+|the \\w+|his \\w+|her \\w+)"
    private val number = "((?:almost |about |only )?(?:\\d{1,3}|(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[- ]\\w+)?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|\\w+teen))"

    private fun be(who: String, past: Boolean = false) = when (who.lowercase()) {
        "i" -> if (past) "was" else "am"
        "you", "we", "they" -> if (past) "were" else "are"
        else -> if (past) "was" else "is"
    }

    val rules = listOf(
        Rule("grm.be_have", "\\b$people (have|has|had) $number years?(?: old)?\\b(?! of\\b| experience| in\\b| left| ago)") { m ->
            "${m.groupValues[1]} ${be(m.groupValues[1], m.groupValues[2].equals("had", true))} ${m.groupValues[3]} years old"
        },
        Rule("grm.be_have", "\\b$people (have|has|had) (hungry|hunger|thirsty|thirst|cold|hot|fear|sleepy|sleep|right|reason)\\b(?! \\w+ing)(?=[.!?,]|$| now| and| because)") { m ->
            val feel = mapOf("hunger" to "hungry", "thirst" to "thirsty", "fear" to "afraid", "sleep" to "sleepy", "reason" to "right")
            "${m.groupValues[1]} ${be(m.groupValues[1], m.groupValues[2].equals("had", true))} ${feel[m.groupValues[3].lowercase()] ?: m.groupValues[3]}"
        },
        Rule("grm.there_is", "^(has) (a|an|one)\\b(?!.*\\?)|^(have) (a|an|one) (?!good|nice|great|lovely|safe|happy|fun|seat|look|drink|rest|go|try|think|pleasant|wonderful|cookie|piece|bite)(?=.*\\b(?:in|on|at|near|here|outside|inside|with)\\b)(?!.*\\?)") { m -> "there is ${m.groupValues[2] + m.groupValues[4]}${if (m.groupValues[4].isEmpty()) "" else " "}" },
        Rule("grm.there_is", "^(have(?! some)|has) (many|some|two|three|four|five|a lot of|lots of|several|few)\\b") { m -> "there are ${m.groupValues[2]}" },
        Rule("grm.there_is", "^((?:in|on|at|near) (?:\\w+ ){1,3}?\\w+),? (?:have|has) (a|an|one)\\b") { m -> "${m.groupValues[1]}, there is ${m.groupValues[2]}" },
        Rule("grm.there_is", "^((?:in|on|at|near) (?:\\w+ ){1,3}?\\w+),? (?:have|has) (many|some|two|three|a lot of|lots of|several)\\b") { m -> "${m.groupValues[1]}, there are ${m.groupValues[2]}" },
        Rule("grm.modal", "^(?:do|does|did) (I|you|he|she|it|we|they) (can|could|must|should|will|would)\\b") { m -> "${m.groupValues[2]} ${m.groupValues[1]}" },
        Rule("grm.make_do", "\\b(make|makes|made|making) ((?:my|your|his|her|our|their|the|some|this) )?homeworks?\\b") { m ->
            val v = mapOf("make" to "do", "makes" to "does", "made" to "did", "making" to "doing")
            "${v[m.groupValues[1].lowercase()]} ${m.groupValues[2]}homework"
        },
        Rule("grm.verb_to", "\\b(before|after|without) to (?!the\\b|my\\b)([a-z]+)\\b") { m -> if (Verbs.isKnown(m.groupValues[2])) "${m.groupValues[1]} ${Verbs.ing(m.groupValues[2])}" else m.value },
        Rule("grm.negative", "\\b((?:do|does|did|ca|could|wo|would|have|has|had)n't|cannot|never) ([a-z]+(?: (?:to|with|about|for|at|me|him|her|you|us|them))?) (nobody|nothing|nowhere|no one)\\b") { m ->
            val v = mapOf("nobody" to "anybody", "nothing" to "anything", "nowhere" to "anywhere", "no one" to "anyone")
            "${m.groupValues[1]} ${m.groupValues[2]} ${v[m.groupValues[3].lowercase()]}"
        },
        Rule("grm.question", "^what means (.+?)\\?*$") { m -> "what does ${m.groupValues[1]} mean?" },
        Rule("grm.question", "^how (?:do you|can I|I) (?:say|call) (.+?) in english\\??$") { m -> "how do you say ${m.groupValues[1]} in English?" },
        Rule("grm.say_tell", "\\b(explain|explained) (me|him|us|them|her(?= (?:a|an|the|this|that|what|how|why|where|when|my|our|everything|it)\\b)) ([^,.;?!]+?)(?=[,.;?!]|$| (?:and|but|because|so|when|before|after|if)\\b)") { m -> "${m.groupValues[1]} ${m.groupValues[3]} to ${m.groupValues[2]}" },
        Rule("grm.say_tell", "\\b(say|said) (me|him|her|us|them)\\b") { m -> "${if (m.groupValues[1].equals("say", true)) "tell" else "told"} ${m.groupValues[2]}" },
        Rule("grm.say_tell", "\\b(I|he|she|we|they|you) told that\\b") { m -> "${m.groupValues[1]} said that" },
        Rule("grm.word_choice", "\\b(lose|lost|losing) (the|my|our|his|her) (bus|train|flight|plane|class|metro|subway)\\b(?! of)") { m ->
            val v = mapOf("lose" to "miss", "lost" to "missed", "losing" to "missing")
            "${v[m.groupValues[1].lowercase()]} ${m.groupValues[2]} ${m.groupValues[3]}"
        },
        Rule("grm.word_choice", "\\bborrow (me|him|us|them|her(?= (?:a|an|the|some|my|your|money)\\b))\\b") { m -> "lend ${m.groupValues[1]}" },
        Rule("grm.word_choice", "\\b(make|made|making) (a|an|some|the|one|many) questions?\\b") { m ->
            val v = mapOf("make" to "ask", "made" to "asked", "making" to "asking")
            "${v[m.groupValues[1].lowercase()]} ${m.groupValues[2]} ${if (m.value.endsWith("s", true)) "questions" else "question"}"
        },
        Rule("grm.word_choice", "\\bassist(ed|ing)? (a|an|the|my|this|that) (movie|film|game|match|show|series|class|concert|video)\\b") { m -> "watch${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[3]}" },
        Rule("grm.word_choice", "\\bpretend to (travel|go|buy|study|work|change|visit|learn|start|finish)\\b") { m -> "intend to ${m.groupValues[1]}" },
        Rule("grm.word_choice", "\\b(?:make|do) (a |my )?(?:aniversary|birthday)\\b") { _ -> "have a birthday" },
        Rule("grm.possessive", "\\bthe (car|house|name|wife|husband|son|daughter|job|dog|friend|birthday|phone|room|mother|father|brother|sister|family) of (my|his|her|our|your) (\\w+)\\b(?! of)") { m ->
            "${m.groupValues[2]} ${m.groupValues[3]}'s ${m.groupValues[1]}"
        },
        Rule("grm.ing_now", "\\b(I am|I'm|you are|you're|he is|he's|she is|she's|we are|we're|they are|they're) (knowing|wanting|needing|believing|understanding|preferring|owning)\\b") { m ->
            val who = m.groupValues[1].split(' ', '\'')[0]
            val base = m.groupValues[2].lowercase().removeSuffix("ing").let { if (it == "believ") "believe" else if (it == "preferr") "prefer" else it }
            "$who $base${if (who.lowercase() in setOf("he", "she")) "s" else ""}"
        },
        Rule("grm.verb_to", "\\b(am|'m|is|'s|are|'re|get|got|getting) used to (wake|work|live|drive|eat|speak|be|get|go|do|study|sleep|cook|travel)\\b") { m ->
            val v = m.groupValues[2].lowercase()
            val ing = when (v) {
                "be" -> "being"
                "get" -> "getting"
                else -> (if (v.endsWith("e")) v.dropLast(1) else v) + "ing"
            }
            "${m.groupValues[1]} used to $ing"
        },
        Rule("grm.compare", "\\bas (\\w+) than\\b") { m -> "as ${m.groupValues[1]} as" },
        Rule("grm.pronoun", "\\b(of|for|with|to) (I|he|she|we|they)(?=[.?!,]|$)") { m ->
            val o = mapOf("i" to "me", "he" to "him", "she" to "her", "we" to "us", "they" to "them")
            "${m.groupValues[1]} ${o[m.groupValues[2].lowercase()]}"
        },
        Rule("grm.countable", "\\b(?:an|a) (information|advice|furniture|homework|luggage|news|equipment|software)\\b(?=[.!?,]|$| (?:about|for|to|from|that|on|in|is|was|of|with|and|or|please|today|now|tomorrow)\\b)") { m -> "some ${m.groupValues[1]}" },
        Rule("grm.countable", "\\bthese (information|advice|furniture|homework|luggage)s? are\\b") { m -> "this ${m.groupValues[1]} is" },
        Rule("grm.embedded", "\\b(know|remember|tell me|wonder|understand) (where|what|when|who|how much|how) (is|are|was|were) ((?:the|my|your|his|her|this|that|our|their) \\w+|it|he|she|they)\\b(?! \\w+ing)") { m ->
            "${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[4]} ${m.groupValues[3]}"
        },
    )

    /** What the corrector leaves half done: "I have never go" becomes "I have never been". */
    fun finish(s: String): String = Regex("\\b(have|has|'ve|haven't|hasn't) ((?:never|ever|already|just|always|not) )(\\w+)( to)?\\b", RegexOption.IGNORE_CASE).replace(s) { m ->
        val (have, adverb, verb, to) = m.destructured
        val done = Verbs.participle(verb)
        if (done == null || Verbs.isParticiple(verb)) m.value else "$have $adverb${if (verb.equals("go", true) && to.isNotEmpty()) "been" else done}$to"
    }

    /** One rule that fired: which skill it belongs to and the words it removed or added. */
    class Fired(val skillId: String, val touched: Set<String>)

    /** Returns the patched sentence and the rules that fired. */
    fun apply(sentence: String): Pair<String, List<Fired>> {
        var s = sentence
        val fired = ArrayList<Fired>()
        for (r in rules) r.apply(s)?.let { next ->
            val a = SpokenGrammar.words(s)
            val b = SpokenGrammar.words(next)
            val touched = GrammarDiff.align(a, b).flatMap { e -> a.subList(e.aStart, e.aEnd) + b.subList(e.bStart, e.bEnd) }.map { it.lowercase() }.toSet()
            fired += Fired(r.skillId, touched)
            s = next
        }
        return s to fired
    }
}

/** Aligns two sentences word by word and names the rule behind every difference. */
object GrammarDiff {
    data class Edit(val aStart: Int, val aEnd: Int, val bStart: Int, val bEnd: Int)

    fun align(a: List<String>, b: List<String>): List<Edit> {
        val n = a.size
        val m = b.size
        fun same(x: String, y: String) = SpokenGrammar.canonical(x) == SpokenGrammar.canonical(y)
        // Similar words ("work"/"works") substitute cheaply, so edits stay small and local.
        fun cost(x: String, y: String): Double = when {
            same(x, y) -> 0.0
            x.take(3).equals(y.take(3), true) -> 1.0
            else -> 1.6
        }
        val d = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) d[i][0] = i.toDouble()
        for (j in 1..m) d[0][j] = j.toDouble()
        for (i in 1..n) for (j in 1..m) d[i][j] = minOf(d[i - 1][j - 1] + cost(a[i - 1], b[j - 1]), d[i - 1][j] + 1, d[i][j - 1] + 1)
        val steps = ArrayList<IntArray>()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + cost(a[i - 1], b[j - 1]) -> {
                    if (!same(a[i - 1], b[j - 1])) steps += intArrayOf(i - 1, i, j - 1, j)
                    i--; j--
                }
                i > 0 && d[i][j] == d[i - 1][j] + 1 -> { steps += intArrayOf(i - 1, i, j, j); i-- }
                else -> { steps += intArrayOf(i, i, j - 1, j); j-- }
            }
        }
        steps.reverse()
        val out = ArrayList<Edit>()
        for (s in steps) {
            val last = out.lastOrNull()
            if (last != null && last.aEnd == s[0] && last.bEnd == s[2]) out[out.lastIndex] = last.copy(aEnd = s[1], bEnd = s[3]) else out += Edit(s[0], s[1], s[2], s[3])
        }
        return out.filter { e ->
            val x = a.subList(e.aStart, e.aEnd)
            val y = b.subList(e.bStart, e.bEnd)
            x.flatMap(SpokenGrammar::canonical) != y.flatMap(SpokenGrammar::canonical) && !Spelling.soundsAlike(x, y)
        }
    }

    /**
     * Undoes changes of [fixed] that are a matter of taste or that the small corrector gets wrong
     * too often: telling somebody that a right sentence is wrong is worse than missing a mistake.
     */
    fun withoutGuesses(spoken: String, fixed: String): String {
        val a = SpokenGrammar.words(spoken)
        val b = SpokenGrammar.words(fixed)
        val at = SpokenGrammar.wordRanges(fixed)
        if (ErrorNames.endsOnPurpose(a, b)) return spoken
        var out = fixed
        val edits = align(a, b)
        val moved = edits.flatMap { a.subList(it.aStart, it.aEnd) }.map { it.lowercase() }.toSet() intersect edits.flatMap { b.subList(it.bStart, it.bEnd) }.map { it.lowercase() }.toSet()
        for (e in edits.reversed()) {
            if (!ErrorNames.isGuess(a, b, e, moved)) continue
            val said = a.subList(e.aStart, e.aEnd).joinToString(" ")
            out = when {
                e.bEnd > e.bStart -> out.replaceRange(at[e.bStart].first..at[e.bEnd - 1].last, said)
                e.bStart < at.size -> out.replaceRange(at[e.bStart].first, at[e.bStart].first, "$said ")
                else -> out.replaceRange(at.last().last + 1, at.last().last + 1, " $said")
            }
        }
        return out
    }

    fun issues(original: String, corrected: String, fired: List<BrazilianHabits.Fired> = emptyList()): List<GrammarIssue> {
        val a = SpokenGrammar.words(original)
        val b = SpokenGrammar.words(corrected)
        val edits = align(a, b)
        if (edits.isEmpty()) return emptyList()
        fun issue(skill: String, es: List<Edit>): GrammarIssue {
            val (s, t) = es.minOf { it.aStart } to es.maxOf { it.aEnd }
            return GrammarIssue(skill, a.subList(s, t).joinToString(" "), b.subList(es.minOf { it.bStart }, es.maxOf { it.bEnd }).joinToString(" "), s, t)
        }
        // Same words in another order: one mistake, not two.
        if (fired.isEmpty() && a.flatMap(SpokenGrammar::canonical).sorted() == b.flatMap(SpokenGrammar::canonical).sorted()) {
            return listOf(issue(ErrorNames.moved(b), edits))
        }
        // Edits made by one of our rules belong together; the rest is named one by one.
        val groups = LinkedHashMap<Any, MutableList<Edit>>()
        for (e in edits) {
            val words = (a.subList(e.aStart, e.aEnd) + b.subList(e.bStart, e.bEnd)).map { it.lowercase() }
            val rule = fired.filter { f -> words.any { it in f.touched } }.maxByOrNull { f -> words.count { it in f.touched } }
            groups.getOrPut(rule ?: ErrorNames.classify(a, b, e)) { ArrayList() } += e
        }
        return groups.flatMap { (key, es) ->
            if (key is BrazilianHabits.Fired) listOf(issue(key.skillId, es)) else es.map { issue(key as String, listOf(it)) }
        }.sortedBy { it.start }
    }
}

/** Names the rule behind an edit from the words involved: closed word lists and verb forms, no tagger. */
object ErrorNames {
    private val articles = setOf("a", "an", "the")
    private val preps = "in on at to for of with from by about into over under since during between through after before".split(' ').toSet()
    private val be = setOf("am", "is", "are", "was", "were", "be", "been", "being")
    private val doForms = setOf("do", "does", "did")
    private val haveForms = setOf("have", "has", "had")
    private val modals = setOf("can", "could", "must", "should", "may", "might", "will", "would", "shall")
    private val subject = setOf("i", "you", "he", "she", "it", "we", "they")
    private val otherPronouns = setOf("me", "him", "her", "us", "them", "my", "your", "his", "our", "their", "its", "mine", "yours", "hers", "ours", "theirs")
    private val question = setOf("what", "where", "when", "why", "how", "who", "which")
    private val uncountable = setOf("information", "advice", "furniture", "homework", "luggage", "equipment", "news", "money", "bread", "research", "software", "traffic", "progress")
    private val toVerbs = "want need decide plan hope learn try agree refuse promise expect".split(' ').toSet()
    private val ingVerbs = "enjoy stop finish avoid suggest mind keep consider practise practice".split(' ').toSet()

    /** Every word is right, only the order is not. */
    fun moved(b: List<String>): String {
        val w = b.map { it.lowercase() }
        return "grm." + when {
            w.first() in question || w.first() in doForms || w.first() in be -> if (w.drop(2).any { it in question }) "embedded" else "question"
            w.drop(1).any { it in question } -> "embedded"
            else -> "order"
        }
    }

    private fun related(a: String, b: String): Boolean {
        if (Verbs.base(a) == Verbs.base(b)) return true
        return a.commonPrefixWith(b).length >= maxOf(3, minOf(a.length, b.length) - 3)
    }

    private val function = articles + preps + be + doForms + haveForms + modals + subject + otherPronouns + question +
        setOf("not", "no", "there", "this", "that", "these", "those", "much", "many", "any", "some", "few", "little", "more", "most", "than", "as", "so", "very", "too", "good", "well", "anything", "nothing", "and", "or")

    /** Words Portuguese speakers really mix up; any other swap of content words is a guess about meaning. */
    private val mixedUp = listOf(
        "make do have take get give throw", "say tell speak talk explain", "borrow lend", "lose miss waste", "know meet", "learn teach", "look see watch", "hear listen", "win earn gain",
        "stay be keep", "go come arrive", "remember remind", "pretend intend", "assist watch", "fun funny", "job work", "travel trip journey", "people person", "child children",
    ).map { it.split(' ').toSet() }
    private val plurals = setOf("i", "you", "we", "they", "there", "who", "what", "where", "when", "why", "how", "people", "children", "men", "women", "and", "but", "so", "to")
    private val soft = setOf("only", "quite", "also", "just", "really", "too")
    private val taste = setOf(setOf("this", "there"), setOf("loud", "loudly"), setOf("slow", "slowly"), setOf("quick", "quickly"), setOf("who", "whom"), setOf("my", "our"))
    private val several = ("two three four five six seven eight nine ten eleven twelve twenty thirty hundred many several few some these those all both other of more most lot lots any no").split(' ').toSet() + (2..99).map { "$it" }
    private val single = "a an one this that every each another".split(' ').toSet()
    private val stative = "agree know want need like believe understand prefer own love hate mean belong have".split(' ').toSet()
    private val timeCue = setOf("yesterday", "ago", "last", "when", "then", "now", "today", "since", "before", "already", "while", "tomorrow", "was", "were", "had")

    /** "Who are you buying that for?" is how people ask. */
    fun endsOnPurpose(a: List<String>, b: List<String>) = a.first().lowercase() in question && a.last().lowercase() in preps && b.last().lowercase() !in preps

    /** @param moved words that only changed places: taking them out of one place and not putting them in the other would lose them */
    fun isGuess(a: List<String>, b: List<String>, e: GrammarDiff.Edit, moved: Set<String> = emptySet()): Boolean {
        val said = a.subList(e.aStart, e.aEnd).flatMap(SpokenGrammar::canonical)
        val better = b.subList(e.bStart, e.bEnd).flatMap(SpokenGrammar::canonical)
        val places = (said + better).filter { it in moved }
        if (places.isNotEmpty()) return places.size == said.size + better.size && places.all { it in soft }
        // "can't" and "couldn't" differ in one word, not in two.
        val x = if (said.size == 2 && better.size == 2 && said[1] == "not" && better[1] == "not") said.take(1) else said
        val y = if (x.size < said.size) better.take(1) else better
        val rest = (a.take(e.aStart) + a.drop(e.aEnd)).map { it.lowercase() }
        if (x.size == 1 && y.size == 1) {
            val (p, q) = x[0] to y[0]
            // "Were there any witnesses?" is as right as "Are there any witnesses?"
            val tense = setOf(setOf("were", "are"), setOf("was", "is"), setOf("was", "am"), setOf("has", "had"), setOf("have", "had"), setOf("do", "did"), setOf("does", "did"), setOf("can", "could"), setOf("will", "would"))
            val previous = a.getOrNull(e.aStart - 1)?.lowercase() ?: ""
            // "He don't" is wrong in any tense.
            val disagrees = p in setOf("do", "have", "am", "are", "were") && previous.isNotEmpty() && previous !in plurals && !previous.endsWith("s")
            if (setOf(p, q) in tense && !disagrees && rest.none { it in timeCue }) return true
            // "I forget his name" may be about now: without a word about the past nobody can know.
            if (Verbs.isPast(q) && Verbs.base(q) == p && previous in setOf("i", "you", "we", "they") && rest.none { it in timeCue || Verbs.isPast(it) }) return true
            if (setOf(p, q) in taste) return true
            // One flight or many? Only a number or a determiner tells.
            if (p !in function && !Verbs.irregularPlural(p) && !Verbs.isKnown(p) && previous !in setOf("he", "she", "it", "who", "everybody", "everyone", "nobody", "somebody", "someone")) {
                val more = addsS(p, q)
                val less = addsS(q, p)
                val near = a.subList(maxOf(0, e.aStart - 3), e.aStart).map { it.lowercase() }
                if (more && near.none { it in several } && rest.none { it in setOf("are", "were") }) return true
                if (less && near.none { it in single } && p !in uncountable && q !in uncountable && rest.none { it in setOf("is", "was") }) return true
            }
            if (p !in function && q !in function && !related(p, q)) {
                val (m, n) = Verbs.base(p) to Verbs.base(q)
                return mixedUp.none { m in it && n in it }
            }
        }
        // "I'm living with them" and "I live with them", "it has been found" and "it was found": both are said.
        if (y.size <= 2 && x.size == y.size + 1 && x.last().endsWith("ing") && x[x.size - 2] in be && Verbs.base(x.last()) == Verbs.base(y.last()) && Verbs.base(y.last()) !in stative && rest.none { it in timeCue }) return true
        if (x.size == 2 && x[0] in haveForms && x[1] == "been" && y.size == 1 && y[0] in be && rest.none { it in timeCue }) return true
        if (x == listOf("no") && y == listOf("not", "a") || x == listOf("in") && b.getOrNull(e.bStart)?.lowercase() in setOf("here", "there")) return true
        if (x.isEmpty() && (y.all { it !in function } || y.last() in preps && e.bEnd == b.size || y == listOf("a") && b.getOrNull(e.bEnd)?.lowercase() == "noise")) return true
        if ("not" in x && x.size > 2 && x.sorted() == y.sorted()) return true
        if (x.size == 1 && x[0].endsWith("ing") && y == listOf("to", Verbs.base(x[0])) && a.getOrNull(e.aStart - 1)?.lowercase() in be) return true
        // A content word replaced by a small word changes what was said.
        if (x.size == 1 && x[0] !in function && y.isNotEmpty() && y.all { it in function }) return y != listOf("been") || Verbs.base(x[0]) != "go"
        // "sat down to watch" and "sat down watching" are both fine.
        if (x.size == 2 && x[0] == "to" && y.size == 1 && y[0].endsWith("ing")) return Verbs.base(b.getOrNull(e.bStart - 1)?.lowercase() ?: "") !in ingVerbs
        return false
    }

    private fun addsS(a: String, b: String) = b == a + "s" || b == a + "es" || (a.endsWith("y") && b == a.dropLast(1) + "ies")

    private val wantThat = Regex("\\b(want|wants|wanted|need|needs|expect|like)\\s+that\\s+(i|you|he|she|it|we|they|my|the|your)\\b")

    fun classify(a: List<String>, b: List<String>, e: GrammarDiff.Edit): String {
        val x = a.subList(e.aStart, e.aEnd).flatMap(SpokenGrammar::canonical)
        val y = b.subList(e.bStart, e.bEnd).flatMap(SpokenGrammar::canonical)
        val out = x - y.toSet()
        val inn = y - x.toSet()
        val all = (out + inn).toSet()
        val before = b.take(e.bStart).lastOrNull()?.lowercase() ?: ""
        val after = b.drop(e.bEnd).firstOrNull()?.lowercase() ?: ""
        val whole = b.map { it.lowercase() }
        val isQuestion = whole.firstOrNull() in question || whole.firstOrNull() in doForms
        val previous = b.take(e.bStart).takeLast(3).map { it.lowercase() }
        val following = b.drop(e.bEnd).take(2).map { it.lowercase() }
        val sameWordOtherForm = out.size == 1 && inn.size == 1 && related(out[0], inn[0])
        val negated = "not" in x || "not" in y

        return "grm." + when {
            x.sorted() == y.sorted() && x.isNotEmpty() -> if (question.any { it in whole.drop(1) }) "embedded" else "order"
            all == setOf("since", "for") -> "since_for"
            "there" in inn -> "there_is"
            wantThat.containsMatchIn(a.joinToString(" ").lowercase()) && (all - otherPronouns - subject - setOf("that", "to")).isEmpty() -> "want_you"
            out == listOf("to") && previous.any { Verbs.base(it) == "make" || it == "let" } -> "want_you"
            "if" in whole && out.any { it == "will" || it == "would" } -> "conditional"
            all.any { it in uncountable || it.removeSuffix("s") in uncountable } -> "countable"
            all.isNotEmpty() && all.all { it in setOf("much", "many", "few", "little", "lot", "a", "of") } && all.any { it != "a" && it != "of" } -> "much_many"
            all.any { it in setOf("say", "said", "tell", "told") } && out.isNotEmpty() -> "say_tell"
            out.isNotEmpty() && inn.isNotEmpty() && Verbs.base(out[0]) != Verbs.base(inn[0]) && Verbs.base(out[0]) in setOf("make", "do") && Verbs.base(inn[0]) in setOf("make", "do", "have", "throw") -> "make_do"
            isQuestion && inn.any { it in doForms } && out.none { it in haveForms } -> "question"
            isQuestion && whole.any { it in doForms } && sameWordOtherForm -> "question"
            "not" in inn || "not" in out || all.any { it in setOf("nothing", "anything", "nobody", "anybody", "nowhere", "never") } -> "negative"
            negated && inn.any { it in doForms } && out.none { it in doForms } -> "negative"
            sameWordOtherForm && before in setOf("don't", "doesn't", "didn't") -> "negative"
            inn.any { it in haveForms } && (inn.any(Verbs::isParticiple) || x.any { it in be } || following.any(Verbs::isParticiple)) -> "perfect"
            previous.takeLast(2).any { it in haveForms } && (sameWordOtherForm && Verbs.isKnown(inn[0]) || inn.any(Verbs::isParticiple)) -> "perfect"
            before in modals && (sameWordOtherForm || "to" in out) || out == listOf("cans") -> "modal"
            inn == listOf("it") || (inn.firstOrNull() == "it" && inn.drop(1).all { it in be }) -> "subject"
            all.isNotEmpty() && all.all { it in articles } -> "article"
            inn.any { it.endsWith("er") || it.endsWith("est") } && out.any { it == "more" || it == "most" } || all.any { it in setOf("than", "more", "most") } || "as" in all && "than" in all -> "compare"
            "to" in all && (before in ingVerbs || Verbs.base(before) in ingVerbs || Verbs.base(before) in toVerbs || inn.any { it.endsWith("ing") }) -> "verb_to"
            "that" in out && inn.any { it == "to" || it in otherPronouns } || Verbs.base(before) == "make" && out == listOf("to") -> "want_you"
            all.any { it in be } && inn.any { it.endsWith("ing") || after.endsWith("ing") } -> if (after == "going" || "going" in y) "future" else "ing_now"
            all.isNotEmpty() && all.all { it in preps } -> if (after in timeWords || whole.any { it in timeWords } && all.any { it in setOf("in", "on", "at") }) "prep_time" else "prep"
            all.any { it in otherPronouns || it in subject } && all.none { it in be } -> "pronoun"
            sameWordOtherForm && setOf(out[0].takeLast(2), inn[0].takeLast(2)) == setOf("ed", "ng") && before in be + setOf("very", "so", "really") -> "ed_ing"
            sameWordOtherForm && all.all { it in be } -> "sva"
            sameWordOtherForm && Verbs.isPast(inn[0]) -> "past"
            sameWordOtherForm && (addsS(out[0], inn[0]) || inn[0] == "has") -> if (Verbs.isKnown(out[0]) && before !in numbers && before !in articles) "sva" else "plural"
            sameWordOtherForm && addsS(inn[0], out[0]) -> if (before in articles || before in setOf("this", "that")) "plural" else "sva"
            out.any { Verbs.irregularPlural(it) } || inn.any { it in setOf("children", "people", "men", "women", "feet", "teeth", "mice") } -> "plural"
            all.isNotEmpty() && all.all { it in be || it in doForms || it in haveForms } -> "sva"
            sameWordOtherForm && (inn[0] == out[0] + "ly" || out[0] == inn[0] + "ly") || out == listOf("good") && inn == listOf("well") -> "adverb"
            inn.any { it.endsWith("ing") } && before in preps -> "verb_to"
            inn.any { it == "would" || it == "had" } && "if" in whole -> "conditional"
            all.any { it in setOf("who", "which", "that") } -> "embedded"
            inn.any { it.endsWith("'s") } -> "possessive"
            all.any { it in setOf("will", "going") } -> "future"
            sameWordOtherForm && inn[0].endsWith("ing") -> "verb_to"
            all.any { it in preps } -> "prep"
            else -> "word_choice"
        }
    }

    private val timeWords = ("monday tuesday wednesday thursday friday saturday sunday january february march april may june july august september october november december " +
        "morning afternoon evening night noon weekend o'clock one two three four five six seven eight nine ten eleven twelve").split(' ').toSet()
    private val numbers = "two three four five six seven eight nine ten many several few some these those all".split(' ').toSet()
}
