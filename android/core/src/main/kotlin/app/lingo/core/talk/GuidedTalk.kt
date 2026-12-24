package app.lingo.core.talk

import app.lingo.core.people.Person
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.scenario.WordNote
import app.lingo.core.speech.SpokenText
import kotlin.random.Random

/** What a learner may say in any conversation, and what it means for whoever listens. */
internal object Talk {
    private val bye = Regex("\\b(bye|goodbye)\\b|^(okay |well |so |thanks |thank you )*see you\\b|\\bsee you (soon|later|tomorrow|then|next|on)\\b|\\b(have to|need to|got to|gotta|must|should) go( now| then| sorry| thanks| thank you)*$")

    /** Saying goodbye. "I have to go to work" and "do I have to go by bus?" are part of the talk. */
    fun leaving(heard: String): Boolean = SpokenText.words(heard).let { w -> w.size <= 7 && bye.containsMatchIn(w.joinToString(" ") { it.lowercase() }) } && Gist.of(heard).asks != true

    /** Not "is the bus slower?". */
    val slowDown = Regex("\\b(repeat|again please|say (it|that) again|slow down|one more time|pardon)\\b|\\b(speak|talk|say|go|it|that|bit|little|more) (more )?(slower|slowly)\\b|^(slower|slowly)( please)?$")
    val lost = Regex("\\b(don't|do not|didn't|not) (understand|get it|know what)\\b|^(help|help me|i'm lost|what|sorry|excuse me)$")

    /** Something was said that was not clear, without naming a word. */
    val unclear = Regex("^(sorry )?(what do you mean|what does (that|this|it) mean|can you explain|could you explain|explain please|i don't follow|say that in another way)( please| that| it| by| with)*$")

    /** A word somebody wants explained. After "what's the price?" nobody can be [sure] that the word is the problem. */
    class Asked(val word: String, val sure: Boolean)

    private val meaning = listOf(
        "\\bwhat (?:do|did) you mean (?:by |with )?(?:the word |saying )?(.+)$", "\\bwhat (?:does|do|is|means?) (?:the word |the )?(.+?) means?\\b", "^(?:sorry |but )?what means? (.+)$",
        "\\bmeaning of (?:the word )?(.+)$", "\\bdon't (?:know|understand) (?:the word|what is|what) (.+?)(?: is| means?)?$", "\\bthe word (.+)$",
    ).map(::Regex)
    private val whatIs = Regex("^(?:sorry |but |and )?what(?:'s| is| are) (?:a |an |the )?(\\w+(?: \\w+)?)$")
    private val nothing = setOf("that", "this", "it", "you", "", "your name", "the time", "your job")

    /** The word somebody wants explained; null when they ask for something else. */
    fun wordAsked(text: String): Asked? {
        fun Regex.word() = findAll(text).lastOrNull()?.groupValues?.get(1)?.trim()?.removePrefix("the word ")?.takeIf { it !in nothing && it.count { c -> c == ' ' } < 4 }
        return meaning.firstNotNullOfOrNull { it.word() }?.let { Asked(it, true) } ?: whatIs.word()?.let { Asked(it, false) }
    }

    fun sameWord(a: String, b: String): Boolean {
        val (x, y) = stems(a) to stems(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x.all { it in y } || y.all { it in x })
    }

    /** Whether [note] is what was [asked]. "What are viewers saying?" is not about the word "viewers". */
    fun explains(note: String, asked: Asked): Boolean = if (asked.sure) sameWord(note, asked.word) else stems(note).toSet() == stems(asked.word).toSet()

    private fun stems(s: String) = SpokenText.words(s).map { Gist.stem(it.lowercase()) }.filter { it !in setOf("a", "an", "the", "to", "of", "by") }

    val yesNo = Regex("(?i)(^|[.!?] )(do|does|did|is|are|was|were|can|could|will|would|should|have|has)\\b[^.?!]*\\?\\s*$")

    /** Questions that hope for more than two words. "How many?", "when?" and "which one?" are answered by one. */
    val open = Regex("\\b(why|tell me|tell us|describe|explain|what (happened|makes|made|was it|is it|were|do you (think|like|do|want|see|usually)|did you|would you|will you)|how (was|were|did|do you (feel|do)|does|is|are|has|have|would|will))\\b", RegexOption.IGNORE_CASE)
    val numbers = ("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen " +
        "twenty thirty forty fifty sixty seventy eighty ninety hundred thousand half").split(' ').toSet()
    val yesOrNo = Regex("^(yes|yeah|yep|no|nope|sure|of course|not really|i do|i don't)\\b")
    val sad = Regex("\\b(sad|bad|terrible|awful|sick|ill|died|death|lost|problem|hurt|pain|worried|afraid|angry|hate|difficult|horrible|tired|broken)\\b")
    val happy = Regex("\\b(love|loved|great|good|happy|amazing|beautiful|fun|funny|excited|best|wonderful|nice|won|enjoy|enjoyed|delicious|cool)\\b")

    /** Words that are kind and say nothing: they do not answer a question. */
    val greeting = Regex("^((hello|hi|hey|good (morning|afternoon|evening|night|day)|excuse me|sorry|please|thanks|thank you( very much| so much)?|okay|oh|great|nice to meet you|sir|madam|miss)( there| again)? ?)+$")

    /** "I'm fine, and you?" */
    val andYou = Regex("\\b(and|how about|what about) (you|yours|yourself)$")

    /** Something is being offered to the other person. */
    val offer = Regex("\\b(would you like|do you want|can i (get|bring|help|give|show) you|shall i)\\b")

    /** An idea for both: it answers "when?" or "what shall we do?" as well as any statement. */
    val proposal = Regex("\\b((how|what) about (?!(you|yours|yourself)\\b)|(can|could|shall|should) we|why don't (we|you)|would .{1,30} (be better|work|suit you))\\b")
}

/** What the partner says next and whether the call is over. */
data class Reply(val text: String, val ends: Boolean = false, /** Say it slowly: the learner asked for help. */ val slow: Boolean = false, /** The word that was explained, for the screen. */ val note: WordNote? = null)

/**
 * A call without a language model. The situation brings its lines and what the other person knows; this
 * class makes them a talk: it explains words, says things again in an easier way, answers questions about
 * the scene, accepts what is asked for, reacts to what was said, and admits when it does not know.
 */
class GuidedTalk(private val scenario: Scenario, private val learnerName: String, private val random: Random = Random.Default, private val talk: SceneTalk? = null) {
    private val lines = scenario.situation.lines
    private val person: Person = scenario.person
    private var next = 1
    private var pushes = 0
    private var last = scenario.opener

    /** The line being answered; null for the surprise, which is not one of them. */
    private var at: Int? = 0
    private var surpriseAfter = if (talk?.surprise != null && random.nextFloat() < 0.6f) 3 else -1
    private var unanswered = 0

    /** Questions answered since the talk last moved on. */
    private var asides = 0

    /** Everything was said and the learner was asked if there is anything else. */
    private var closing = false
    private val usedReactions = HashSet<String>()

    /** Share of the scene already played, 0..1. */
    val progress: Float get() = next / (lines.size + 1f)

    fun answer(heard: String): Reply {
        val words = SpokenText.words(heard).map { it.lowercase() }
        val text = words.joinToString(" ")
        if (words.isEmpty()) return Reply(pick(notHeard) + " " + question(last), slow = true)

        if (Talk.leaving(heard) && next >= 3) return finish()
        val parts = Gist.sentences(heard)
        // Word for word a question of the scene: no general rule may take it for something else. A monster asked who it is says so.
        val expected = parts.firstNotNullOfOrNull { s -> plain(s).let { p -> facts.firstOrNull { f -> f.ways.any { it.first == p } } } }?.answer
        if (expected == null) {
            explain(text)?.let { return it }
            when {
                Talk.slowDown.containsMatchIn(text) -> return Reply("Of course. $last", slow = true)
                Talk.lost.containsMatchIn(text) || Talk.unclear.containsMatchIn(text) -> return Reply(pick(again) + " " + easier(), slow = true)
                mayIAsk.containsMatchIn(text) -> return Reply("Of course! Go ahead.")
            }
        }

        val reaction = at?.let { i -> talk?.reactions?.getOrNull(i)?.firstOrNull { it.fits(text) } }?.text
        var known: String? = null
        var lead: String? = null
        val asking = parts.filter { s -> s.endsWith("?") || Gist.of(s).asks != false }.ifEmpty { if (expected != null) parts else emptyList() }
        if (asking.isNotEmpty()) {
            known = expected ?: personal(text) ?: asking.firstNotNullOfOrNull(::fact)
            // A wish or an idea moves the talk forward by itself. A question only comes back to what was being asked when nobody had answered that yet.
            val wish = asking.all { Gist.of(it).asks == null || Talk.offer.containsMatchIn(plain(it)) || Talk.proposal.containsMatchIn(plain(it)) }
            val goesOn = wish || answeredToo(parts) || offersHelp.containsMatchIn(last) || wantsQuestions.containsMatchIn(last)
            when {
                known != null -> if (!goesOn || next >= lines.size) return aside(known)
                reaction != null -> Unit
                Talk.offer.containsMatchIn(text) -> lead = pick(accepts)
                Talk.proposal.containsMatchIn(text) -> if (next >= lines.size) lead = pick(agreed)
                // Often the very thing the scene is about, so it is never refused.
                wish -> if (asking.any { it.endsWith("?") }) lead = pick(granted)
                // The next line is what a shop assistant says after "Where is the milk?".
                offersHelp.containsMatchIn(last) && next < lines.size -> Unit
                goesOn || next >= lines.size || unanswered++ >= 1 -> lead = pick(noIdea)
                // Saying "I think so, yes" to a question nobody understood is worse than saying so.
                else -> return Reply(pick(noIdea) + " " + easier())
            }
            if (next >= lines.size && lead != null && !Talk.proposal.containsMatchIn(text)) return aside(lead)
        } else {
            unanswered = 0
        }
        if (closing) return finish()

        // A very short answer to an open question gets a friendly push, twice per call at most.
        if (known == null && reaction == null && lead == null && words.size <= 2 && pushes < 2 && next > 1 && Talk.open.containsMatchIn(last) && words.none { it in Talk.numbers }) {
            pushes++
            return Reply(pick(more))
        }
        asides = 0
        val first = known ?: reaction ?: lead
        if (next == surpriseAfter) {
            surpriseAfter = -1
            at = null
            last = talk!!.surprise!!
            return Reply(listOfNotNull(first, last).joinToString(" "))
        }
        if (next >= lines.size) return finish(first)
        at = next
        val line = lines[next++]
        last = line
        first?.let { return Reply("$it " + withoutGreeting(line)) }
        return Reply(if (startsWithReaction.containsMatchIn(line)) line else react(text, words) + " " + line)
    }

    /** Answers, and comes back to what was being asked; not every time, because nobody repeats the same question three times in a row. */
    private fun aside(answer: String): Reply {
        if (next >= lines.size) {
            closing = true
            return Reply("$answer " + pick(anythingElse))
        }
        if (asides++ % 2 == 1) return Reply(answer)
        val back = easier()
        return Reply("$answer " + if (random.nextFloat() < 0.4f && !back.startsWith("I ") && !back.startsWith("I'")) "But tell me: " + back.replaceFirstChar(Char::lowercase) else back)
    }

    private fun finish(first: String? = null): Reply = Reply(listOfNotNull(first, pick(goodbyes).replace("{name}", learnerName)).joinToString(" "), ends = true)

    private fun react(text: String, words: List<String>): String = when {
        Talk.sad.containsMatchIn(text) -> pick(sorry)
        Talk.happy.containsMatchIn(text) -> pick(great)
        words.first() in setOf("no", "nope", "not", "never") -> pick(noted)
        words.size >= 14 -> pick(impressed)
        else -> pick(neutral)
    }

    /** Besides asking, did they answer us? "Yes" answers a yes or no question; a greeting answers nothing. */
    private fun answeredToo(parts: List<String>): Boolean = parts.any { s ->
        val g = Gist.of(s)
        val p = plain(s)
        g.asks == false && !s.endsWith("?") && !Talk.greeting.matches(p) && (g.about.isNotEmpty() || Talk.yesNo.containsMatchIn(last) && Talk.yesOrNo.containsMatchIn(p))
    }

    private fun plain(s: String): String = SpokenText.words(s).joinToString(" ") { it.lowercase() }

    /** "What do you mean by spoiling?" gets an explanation, and then the question again, without the hard word. */
    private fun explain(text: String): Reply? {
        val about = Talk.wordAsked(text) ?: return null
        val note = talk?.words?.firstOrNull { Talk.explains(it.word, about) }
        if (note != null) return Reply("${note.word.replaceFirstChar { it.uppercase() }}? It means ${note.simple}. " + easier(), slow = true, note = note)
        person.localWords.firstOrNull { Talk.explains(it.word, about) }?.let { return Reply("Ah, that's a word we use here. You can see it on your screen. " + easier(), slow = true, note = WordNote(it.word, "", it.meaning)) }
        // Only a word of ours can be explained by saying the same thing without it.
        val ours = about.sure && SpokenText.words(last).any { Talk.sameWord(it, about.word) }
        return if (ours) Reply("Let me say it without that word. " + easier(), slow = true) else null
    }

    /** What the other person knows, with every way to ask it already read. */
    private class Known(val answer: String, val ways: List<Pair<String, Gist>>)

    private val facts: List<Known> by lazy { talk?.facts.orEmpty().map { f -> Known(f.answer, f.questions.map { plain(it) to Gist.of(it) }) } }

    private fun fact(sentence: String): String? {
        val g = Gist.of(sentence)
        val p = plain(sentence)
        return facts.map { f -> f to f.ways.maxOf { (q, gist) -> if (g.about.isEmpty()) alike(p, q) else g.like(gist) } }.maxByOrNull { it.second }?.takeIf { it.second >= 0.5 }?.first?.answer
    }

    /** "What should I do?" has no word that says what it is about: there the whole sentence has to be nearly the same. */
    private fun alike(a: String, b: String): Double {
        val (x, y) = a.split(' ').toSet() to b.split(' ').toSet()
        return (x intersect y).size.toDouble() / (x union y).size * 0.7
    }

    /** Simple questions about the partner have real answers. */
    private fun personal(text: String): String? = when {
        Regex("\\bhow old are you\\b").containsMatchIn(text) -> "I'm ${SpokenText.number(person.age.toLong()).joinToString("-")}. Don't tell anyone!"
        Regex("\\bwhere (are|do) you (from|live)\\b|\\bwhere you (from|live)\\b").containsMatchIn(text) -> "I live in ${person.cityInEnglish}."
        Regex("\\bwhat('s| is) your name\\b|\\bwho are you\\b").containsMatchIn(text) -> "I'm ${person.name}."
        Regex("\\bhow are you\\b(?!.*\\b(going|getting)\\b)").containsMatchIn(text) && text.split(' ').size <= 9 -> "I'm very well, thank you."
        Regex("\\bare you (a )?(real|robot|human|ai|an ai|a robot|a person)\\b").containsMatchIn(text) -> "I'm a character in the Lingo app, but I love talking to you."
        Regex("\\b(can|could) you help me( please)?$").containsMatchIn(text) -> "Of course I can."
        Talk.andYou.containsMatchIn(text) -> if (howAreYou.containsMatchIn(last)) "I'm very well, thank you." else pick(aboutMe)
        else -> null
    }

    /** What is being asked, in easier words when the scene has them, and without saying hello again. */
    private fun easier(): String {
        val e = at?.let { talk?.easier?.getOrNull(it) } ?: question(last)
        return Gist.sentences(e).dropWhile { hello.containsMatchIn(it) && !it.endsWith("?") }.joinToString(" ").ifEmpty { e }
    }

    /** The question inside a line, which is what has to be repeated. */
    private fun question(line: String): String = Regex("[^.!?]*[?]").findAll(line).lastOrNull()?.value?.trim() ?: line

    /** "Lovely. How many nights?" after a reaction of its own needs no "lovely". */
    private fun withoutGreeting(line: String): String {
        val first = Regex("^[^.!?]*[.!]").find(line)?.value ?: return line
        return if (startsWithReaction.containsMatchIn(line) && first.count { it == ' ' } < 7 && first.length < line.length - 3) line.substring(first.length).trim() else line
    }

    private fun pick(options: List<String>): String {
        val fresh = options.filter { it !in usedReactions }.ifEmpty { options.also { usedReactions.removeAll(it.toSet()) } }
        return fresh.random(random).also { usedReactions += it }
    }

    companion object {
        /** What people say while they think; also hides the time the models need. */
        val fillers = listOf("Mm-hm.", "Okay, right.", "Hmm, I see.")

        /** Lines after which a question or a wish is just what was expected. */
        private val offersHelp = Regex("\\b(help you|get you|get for you|do for you|looking for|on your list|do you need|do you have today|ready to order|are we doing|like to see|something to eat|anything else|do you say)\\b", RegexOption.IGNORE_CASE)
        private val wantsQuestions = Regex("\\b(questions?|like to know|want to know|ask me|to ask)\\b", RegexOption.IGNORE_CASE)
        private val howAreYou = Regex("\\bhow (are|have) you\\b|\\bhow('s| is) (it going|everything|life)\\b", RegexOption.IGNORE_CASE)
        private val mayIAsk = Regex("^(sorry |excuse me |so |and |but )*(can|could|may) i ask (you )?(a|one|another|something|some|you)( quick)?( question| questions| something| thing)?( please)?$")
        private val hello = Regex("^(hello|hi|hey|oh, hi|good (morning|afternoon|evening)|welcome|come in)\\b", RegexOption.IGNORE_CASE)

        private val notHeard = listOf("Sorry, I didn't catch that.", "Hmm, I couldn't hear you.", "Oh, the line is bad. Say it again?")
        private val more = listOf("Tell me a bit more!", "Oh? Go on, I'm listening.", "And why is that?", "Interesting. Can you give me an example?")
        private val noIdea = listOf("Hmm, I'm not sure about that one.", "Good question, but I really don't know.", "Hmm, I'd have to check that.")
        private val granted = listOf("Of course.", "Sure.", "No problem.", "Yes, of course.")
        private val accepts = listOf("Oh, yes, please!", "That's very kind. Thank you.", "Yes, why not?")
        private val agreed = listOf("That sounds good to me!", "Perfect, let's do that.", "Yes! I'll be there.")
        private val aboutMe = listOf("Me? Oh, that depends on the day.", "Me? I think the same as you.", "Me? I'm still thinking about it.")
        private val anythingElse = listOf("Anything else?", "Is there anything else?", "Do you want to know anything else?")
        private val again = listOf("Sorry! Let me say it in another way.", "No problem.", "Of course, let me make it easier.")
        private val sorry = listOf("Oh, I'm sorry to hear that.", "Oh no. That sounds hard.", "I understand. That's not easy.")
        private val great = listOf("Oh, that's wonderful!", "Ha, I love that!", "That sounds great!", "Brilliant!")
        private val noted = listOf("All right, fair enough.", "Okay, no problem.", "I see, that's fine.")
        private val impressed = listOf("Wow, thanks for telling me all that.", "You explained that really well.", "Now I understand much better.")
        private val neutral = listOf("I see.", "Okay, good.", "Right, got it.", "Nice.", "Ah, interesting.", "All right.")
        private val goodbyes = listOf(
            "It was lovely talking to you, {name}. See you soon!", "Well, {name}, that was fun. Take care and call me again!", "Thank you, {name}. You did really well. Bye for now!",
        )
        private val startsWithReaction = Regex("^(oh|ah|wow|great|good|lovely|nice|okay|right|i see|all right|of course|hmm|haha|ha|perfect|excellent|brilliant|thank|sorry|i'm sorry|no way|really|interesting|well|sure|certainly)\\b", RegexOption.IGNORE_CASE)
    }
}

/** Ways to start an answer, for a learner who is stuck and has no language model on the phone. */
object Starters {
    fun forQuestion(line: String): List<String> {
        val q = Regex("[^.!?]*\\?").findAll(line).lastOrNull()?.value?.trim()?.lowercase() ?: return listOf("I think…", "For me,…")
        return when {
            Regex("\\bwhy\\b").containsMatchIn(q) -> listOf("Because…", "The main reason is…")
            q.contains("would you like") || q.contains("can i get") || q.contains("do you want") -> listOf("Yes, please. I'd like…", "No, thank you. Could I have…")
            Regex("\\bwhere\\b").containsMatchIn(q) -> listOf("I'm going to…", "It's near…")
            Regex("\\bwhen\\b|what time").containsMatchIn(q) -> listOf("On…, at…", "I think it was…")
            Regex("how (many|much|long|often|old)").containsMatchIn(q) -> listOf("About…", "I'm not sure, maybe…")
            Regex("\\bhow (do|did|are|was) you\\b|how was").containsMatchIn(q) -> listOf("I feel…", "It was…, because…")
            Regex("what happened|tell me").containsMatchIn(q) -> listOf("Well, first I…", "I was…, and then…")
            Regex("^(so |and |okay,? )?(do|does|did|are|is|was|were|have|has|can|will|would|could)\\b").containsMatchIn(q) -> listOf("Yes, I…", "Not really. I prefer…")
            Regex("\\bwho\\b").containsMatchIn(q) -> listOf("My…", "It's a person who…")
            Regex("\\bwhat\\b|\\bwhich\\b").containsMatchIn(q) -> listOf("I think it's…", "I'd like…")
            else -> listOf("I think…", "For me,…")
        }
    }
}

/**
 * Follows the three things to do in a scene. A goal is reached by what was meant: a long sentence at the
 * right moment is not enough, a question is not an answer, and "I don't need the price" does not ask for it.
 *
 * @param examples for each goal, ways to reach it; without them its own words have to do
 * @param intention the network that knows what was meant; without it only the words speak
 */
class GoalTracker(private val goals: List<String>, examples: List<List<String>> = emptyList(), private val intention: Intention? = null) {
    private val done = BooleanArray(goals.size)
    private val asked = goals.mapIndexed { i, g -> Intention.shown(g, examples.getOrNull(i).orEmpty()) }
    private val ways = goals.mapIndexed { i, g -> examples.getOrNull(i)?.map(Gist::of) ?: listOf(Gist.of(g + if (g.startsWith("Ask", true)) "?" else "")) }

    val achieved: List<Boolean> get() = done.toList()

    fun hear(text: String) {
        // Each sentence on its own: "Hello, I have a booking. Is breakfast included?" does two things.
        for (s in Gist.sentences(text)) {
            val g = Gist.of(s)
            val best = goals.indices.filter { !done[it] }.map { i -> i to ways[i].maxOf { g.like(it) } }.maxByOrNull { it.second } ?: return
            if (best.second >= ENOUGH) {
                done[best.first] = true
            } else if (intention != null && g.about.isNotEmpty()) {
                // One sentence does one thing: the likeliest goal, if it is likely at all.
                goals.indices.filter { !done[it] }.map { it to intention.of(asked[it], s) }.maxByOrNull { it.second }?.takeIf { it.second >= SURE }?.let { done[it.first] = true }
            }
        }
    }

    private companion object {
        const val ENOUGH = 0.6
        const val SURE = 0.5f
    }
}

/** Cuts a growing reply into pieces that can be spoken while the rest is still being written. */
class SentenceSplitter {
    private val buffer = StringBuilder()

    /** Returns the sentences completed by [chunk]. */
    fun add(chunk: String): List<String> {
        buffer.append(chunk)
        val out = ArrayList<String>()
        while (true) {
            val m = end.find(buffer) ?: break
            val cut = m.range.last + 1
            val s = buffer.substring(0, cut).trim()
            // "Mr." or "p.m." do not end a sentence, and very short pieces sound chopped.
            if (abbreviation.containsMatchIn(s) || s.count { it == ' ' } < 1 && buffer.length < 60 && !s.endsWith("!") && !s.endsWith("?")) {
                val next = end.find(buffer, cut) ?: break
                val both = buffer.substring(0, next.range.last + 1).trim()
                buffer.delete(0, next.range.last + 1)
                out += both
                continue
            }
            buffer.delete(0, cut)
            if (s.isNotEmpty()) out += s
        }
        return out
    }

    fun rest(): String? = buffer.toString().trim().ifEmpty { null }.also { buffer.clear() }

    private companion object {
        val end = Regex("""[.!?…]+["')\]]*(?=\s)""")
        val abbreviation = Regex("""\b(?:Mr|Mrs|Ms|Dr|St|a\.m|p\.m|e\.g|i\.e|No)\.$""")
    }
}
