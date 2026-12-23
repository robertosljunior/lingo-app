package app.lingo.core.talk

import app.lingo.core.people.Person
import app.lingo.core.scenario.Scenario
import app.lingo.core.speech.SpokenText
import kotlin.random.Random

/** What the partner says next and whether the call is over. */
data class Reply(val text: String, val ends: Boolean = false, /** Say it slowly: the learner asked for help. */ val slow: Boolean = false)

/**
 * A call without a language model. The situation brings six lines written to work whatever the
 * learner answers; this class adds what makes them feel like a talk: reactions to what was said,
 * help when somebody is lost, answers to personal questions and a push when answers get too short.
 */
class GuidedTalk(private val scenario: Scenario, private val learnerName: String, private val random: Random = Random.Default) {
    private val lines = scenario.situation.lines
    private val person: Person = scenario.person
    private var next = 1
    private var pushes = 0
    private var last = scenario.opener
    private val usedReactions = HashSet<String>()

    /** Share of the scene already played, 0..1. */
    val progress: Float get() = next / (lines.size + 1f)

    fun answer(heard: String): Reply {
        val words = SpokenText.words(heard).map { it.lowercase() }
        val text = words.joinToString(" ")
        if (words.isEmpty()) return Reply(pick(notHeard) + " " + question(last), slow = true)

        if (bye.containsMatchIn(text) && words.size <= 7 && next >= 3) return finish()
        when {
            slowDown.containsMatchIn(text) -> return Reply("Of course. $last", slow = true)
            lost.containsMatchIn(text) -> return Reply("No problem. " + simpler(), slow = true)
        }
        meaning.find(text)?.let { m ->
            val w = m.groupValues[1]
            person.localWords.firstOrNull { it.word.contains(w, true) }?.let { return Reply("Ah, that's a word we use here. You'll see it in your notes after the call. " + question(last)) }
            return Reply("Good question! I'll put \"$w\" in your notes. " + question(last))
        }
        personal(text)?.let { return Reply("$it " + if (random.nextBoolean()) "How about you?" else question(last)) }

        // A very short answer to an open question gets a friendly push, twice per call at most.
        if (words.size <= 2 && pushes < 2 && !yesNo.containsMatchIn(last) && next > 1) {
            pushes++
            return Reply(pick(more))
        }
        if (next >= lines.size) return finish()
        val line = lines[next++]
        val lead = reaction(text, words, asked = heard.trim().endsWith("?") || asksSomething.containsMatchIn(text))
        last = line
        return Reply(if (startsWithReaction.containsMatchIn(line)) line else "$lead $line".trim())
    }

    private fun finish(): Reply = Reply(pick(goodbyes).replace("{name}", learnerName), ends = true)

    private fun reaction(text: String, words: List<String>, asked: Boolean): String = when {
        asked -> pick(answers)
        sad.containsMatchIn(text) -> pick(sorry)
        happy.containsMatchIn(text) -> pick(great)
        words.first() in setOf("no", "nope", "not", "never") -> pick(noted)
        words.size >= 14 -> pick(impressed)
        else -> pick(neutral)
    }

    /** Simple questions about the partner have real answers. */
    private fun personal(text: String): String? = when {
        Regex("\\bhow old are you\\b").containsMatchIn(text) -> "I'm ${SpokenText.number(person.age.toLong()).joinToString("-")}. Don't tell anyone!"
        Regex("\\bwhere (are|do) you (from|live)\\b|\\bwhere you (from|live)\\b").containsMatchIn(text) -> "I live in ${english(person.city)}."
        Regex("\\bwhat('s| is) your name\\b|\\bwho are you\\b").containsMatchIn(text) -> "I'm ${person.name}."
        Regex("\\bhow are you\\b(?!.*\\b(going|getting)\\b)").containsMatchIn(text) && text.split(' ').size <= 9 -> "I'm very well, thank you."
        Regex("\\bare you (a )?(real|robot|human|ai|an ai|a robot|a person)\\b").containsMatchIn(text) -> "I'm a character in the Lingo app, but I love talking to you."
        else -> null
    }

    private fun simpler(): String {
        val q = question(last)
        val words = SpokenText.words(q)
        return if (words.size <= 9) q else pick(easy)
    }

    /** The question inside a line, which is what has to be repeated. */
    private fun question(line: String): String = Regex("[^.!?]*\\?").findAll(line).lastOrNull()?.value?.trim() ?: line

    private fun pick(options: List<String>): String {
        val fresh = options.filter { it !in usedReactions }.ifEmpty { options.also { usedReactions.removeAll(it.toSet()) } }
        return fresh.random(random).also { usedReactions += it }
    }

    companion object {
        fun english(city: String) = when (city) {
            "Londres" -> "London"
            "Edimburgo" -> "Edinburgh"
            "Cidade do Cabo" -> "Cape Town"
            "Joanesburgo" -> "Johannesburg"
            else -> city
        }

        /** What people say while they think; also hides the time the models need. */
        val fillers = listOf("Mm-hm.", "Right.", "I see.", "Okay.", "Hmm, let me think.")

        private val notHeard = listOf("Sorry, I didn't catch that.", "Hmm, I couldn't hear you.", "Oh, the line is bad. Say it again?")
        private val more = listOf("Tell me a bit more!", "Oh? Go on, I'm listening.", "And why is that?", "Interesting. Can you give me an example?")
        private val answers = listOf("Good question! Let me see. I think so, yes.", "Hmm, that depends. Let's find out together.", "Good question. I'd say yes, but don't quote me on that.")
        private val sorry = listOf("Oh, I'm sorry to hear that.", "Oh no. That sounds hard.", "I understand. That's not easy.")
        private val great = listOf("Oh, that's wonderful!", "Ha, I love that!", "That sounds great!", "Brilliant!")
        private val noted = listOf("All right, fair enough.", "Okay, no problem.", "I see, that's fine.")
        private val impressed = listOf("Wow, thanks for telling me all that.", "You explained that really well.", "Now I understand much better.")
        private val neutral = listOf("I see.", "Okay, good.", "Right, got it.", "Nice.", "Ah, interesting.", "All right.")
        private val easy = listOf("Just tell me what you think, in a few words.", "Let me ask in another way: what do you want?", "Take your time. What would you like to say?")
        private val goodbyes = listOf(
            "It was lovely talking to you, {name}. See you soon!", "Well, {name}, that was fun. Take care and call me again!", "Thank you, {name}. You did really well. Bye for now!",
        )
        private val bye = Regex("\\b(bye|goodbye|see you|have to go|need to go|got to go|gotta go)\\b")
        private val slowDown = Regex("\\b(repeat|again please|say (it|that) again|slower|slowly|slow down|one more time|pardon)\\b")
        private val lost = Regex("\\b(don't|do not|didn't|not) (understand|get it|know what)\\b|^(help|help me|i'm lost|what|sorry|excuse me)$")
        private val meaning = Regex("\\bwhat (?:does|is|means?) (?:the word )?(\\w+) mean|^what (?:does )?means? (\\w+)")
        private val yesNo = Regex("(?i)(^|[.!?] )(do|does|did|is|are|was|were|can|could|will|would|should|have|has)\\b[^.?!]*\\?\\s*$")
        private val asksSomething = Regex("^(what|where|when|why|how|who|which|can|could|do|does|did|is|are|would|will|may)\\b")
        private val sad = Regex("\\b(sad|bad|terrible|awful|sick|ill|died|death|lost|problem|hurt|pain|worried|afraid|angry|hate|difficult|horrible|tired|broken)\\b")
        private val happy = Regex("\\b(love|loved|great|good|happy|amazing|beautiful|fun|funny|excited|best|wonderful|nice|won|enjoy|enjoyed|delicious|cool)\\b")
        private val startsWithReaction = Regex("^(oh|ah|wow|great|good|lovely|nice|okay|right|i see|all right|of course|hmm|haha|ha|perfect|excellent|brilliant|thank|sorry|i'm sorry|no way|really|interesting|well)\\b", RegexOption.IGNORE_CASE)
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

/** Follows the three things to do in a scene by what the learner says. A hint of progress, not a grade. */
class GoalTracker(private val goals: List<String>) {
    private val done = BooleanArray(goals.size)
    private val keys = goals.map { g -> SpokenText.words(g).map { it.lowercase() }.filter { it.length > 3 && it !in stop }.map(::stem).toSet() }

    val achieved: List<Boolean> get() = done.toList()

    fun hear(text: String, turn: Int) {
        val words = SpokenText.words(text).map { it.lowercase() }
        if (words.size < 3) return
        val stems = words.map(::stem).toSet()
        val asks = text.trim().endsWith("?") || words.first() in askWords
        for (i in goals.indices) {
            if (done[i]) continue
            val wantsQuestion = goals[i].startsWith("Ask", true)
            val overlap = keys[i].count { it in stems }
            done[i] = when {
                wantsQuestion -> asks && (overlap > 0 || words.size >= 5 && turn >= 2)
                overlap > 0 -> true
                // Free descriptions rarely repeat the words of the goal: a full answer at the right moment counts.
                else -> !asks && words.size >= 7 && turn >= i + 1
            }
            if (done[i]) return
        }
    }

    private fun stem(w: String) = w.removeSuffix("ing").removeSuffix("ed").removeSuffix("es").removeSuffix("s").take(6)

    private companion object {
        val askWords = setOf("what", "where", "when", "why", "how", "who", "which", "can", "could", "do", "does", "did", "is", "are", "would", "will", "may")
        val stop = setOf("your", "that", "what", "with", "them", "they", "this", "have", "about", "tell", "explain", "describe", "something", "someone", "where", "when", "their", "from", "want", "give")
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
