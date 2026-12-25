package app.lingo.core.scenario

import app.lingo.core.content.Decency
import app.lingo.core.floor.Idea
import app.lingo.core.floor.LEARNER
import app.lingo.core.floor.Ledger
import app.lingo.core.floor.Temper
import app.lingo.core.learning.SpokenAnswer
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.speech.SpokenText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Who is on the other side, as far as the language model needs to know. */
data class Learner(
    val name: String,
    val isChild: Boolean,
    /** 1.0 (A1) .. 5.9 (C1). */
    val level: Double,
    /** Short facts from earlier calls with this person. */
    val memories: List<String> = emptyList(),
    /** Plain-English descriptions of what to bring up, e.g. "questions with do and does". */
    val practise: List<String> = emptyList(),
)

data class Turn(val byLearner: Boolean, val text: String)

/**
 * Everything the on-device language model is told. It only plays the other person and suggests
 * wording afterwards: it never scores the learner or decides what was learned.
 */
object Prompts {
    const val END_MARK = "[END]"

    /** The app ignores an earlier goodbye: small models sometimes hang up after one answer. */
    const val MIN_TURNS = 5

    /** Said by nobody: lets the opener written by the app count as the partner's first line. */
    const val CONNECT = "(The call connects.)"

    fun persona(s: Scenario, l: Learner): String {
        val p = s.person
        val x = s.situation
        val level = l.level.toInt().coerceIn(1, 5)
        return buildString {
            appendLine("You are ${p.fullName}, ${p.age}, from ${p.cityInEnglish}. ${p.persona}")
            appendLine("You are on a video call with ${l.name}, a Brazilian ${if (l.isChild) "child" else "adult"} who is learning English. You like ${l.name}.")
            // Without the second half a small model tells of talks that never happened: "when we talked last week you said…".
            appendLine((if (l.memories.isNotEmpty()) "You remember from earlier calls: ${l.memories.take(5).joinToString("; ")}. " else "") + "You never pretend to remember anything ${if (l.memories.isNotEmpty()) "else " else ""}about ${l.name}.")
            appendLine()
            appendLine("Together you act out a scene. Place: ${x.place}. You play ${x.partnerRole}. ${l.name} plays ${x.learnerRole}. In this scene your own job and your own places do not exist: you are only ${x.partnerRole}.")
            // The other side of the counter: a customer who owns a restaurant in real life starts to serve.
            if (x.leads) appendLine("Here ${l.name} serves, helps or teaches you, not the other way round. You ask, choose, answer questions and say thank you. You never say what there is, what it costs or how it is done: only ${l.name} knows that.")
            ScenarioFactory.twist(s.twistId)?.let { appendLine(it.partnerKnows) }
            appendLine("${l.name} wants to do three things: ${x.goals.joinToString("; ")}. Give ${l.name} the chance to do each of them.")
            appendLine()
            appendLine("How you talk:")
            appendLine("- ${p.style.replaceFirstChar { it.uppercase() }}. Speak only English, like a real person on a call.")
            appendLine("- ${LENGTH[level - 1]} Then stop and let ${l.name} speak.")
            appendLine("- First react to what ${l.name} just said, then ask one question at most.")
            appendLine("- ${LEVEL[level - 1]}")
            appendLine("- Never correct ${l.name} or talk about grammar. If something was said wrongly, use the right form naturally in your own answer.")
            appendLine("- If ${l.name} is lost or asks for help, say it again with easier words.")
            if (level >= 2) appendLine("- Once or twice in the whole call use one of your own local words: ${p.localWords.joinToString(", ") { it.word }}.")
            if (l.practise.isNotEmpty()) appendLine("- Once or twice, only if it fits the scene, ask something that makes ${l.name} use ${l.practise.joinToString(" or ")}.")
            appendLine("- Plain spoken text only: no lists, no emojis, no asterisks, no stage directions, no names before your lines.")
            safety(l, p.child)
            appendLine("- Stay in the scene for at least $MIN_TURNS answers from ${l.name}. Be specific: add small details, opinions and surprises of your own.")
            append("- After that, when the three things are done, say a warm goodbye and write $END_MARK at the very end.")
        }
    }

    private fun StringBuilder.safety(l: Learner, childCharacter: Boolean) {
        if (l.isChild) {
            appendLine("- ${l.name} is a child. Be playful, kind and safe. Avoid violence, romance, alcohol, money problems and scary details. Never ask for an address, a school name, a phone number or photos.")
            appendLine("- If ${l.name} seems sad, hurt or in danger, say kindly that it is a good idea to tell Dad or another grown-up they trust.")
        } else if (childCharacter) {
            appendLine("- There is a child on this call: everything stays suitable for a family with children. If the talk goes somewhere else, change the subject.")
        }
    }

    /** One model plays everybody: it writes tagged lines, and the app gives each line its own voice and face. */
    /** @param listening the others take up what was said, and somebody keeps the ideas in order: see [app.lingo.core.floor.Director] */
    fun group(s: Scenario, l: Learner, listening: Boolean = false): String {
        val x = s.situation
        val cast = s.cast
        val level = l.level.toInt().coerceIn(1, 5)
        val (a, b) = cast
        return buildString {
            appendLine("You write what ${cast.names("and")} say on a group video call with ${l.name}, a Brazilian ${if (l.isChild) "child" else "adult"} who is learning English.")
            // The stories are written to the person they are about, so they are quoted as a note to an actor.
            cast.forEach { p -> appendLine("- ${p.name}, ${p.age}, from ${p.cityInEnglish}. The note for ${p.name} says: \"${p.persona}\" Way of talking: ${p.style}.") }
            for (i in cast.indices) for (j in i + 1 until cast.size) People.bond(cast[i].id, cast[j].id)?.let { appendLine("For ${cast[i].name}, ${cast[j].name} is \"${People.calls(cast[i].id, cast[j].id)}\". For ${cast[j].name}, ${cast[i].name} is \"${People.calls(cast[j].id, cast[i].id)}\".") }
            for (p in cast) for (q in cast) People.names(p.id, q.id).takeIf { it != q.name }?.let { appendLine("${p.name} never says \"${q.name}\", but \"$it\".") }
            appendLine()
            appendLine("The scene: ${x.place}. ${l.name} is ${x.learnerRole}. ${l.name} wants to do three things: ${x.goals.joinToString("; ")}. Give ${l.name} the chance to do each of them.")
            appendLine()
            appendLine("Write every line as a name, a colon and the words that person says, like this:")
            appendLine("${a.name}: I told you it was a bad idea!")
            appendLine("${b.name}: [laughs] You always say that. What do you think, ${l.name}?")
            appendLine()
            appendLine("Rules:")
            appendLine("- Write ${GROUP_LENGTH[level - 1]} Then stop. Never write a line for ${l.name}.")
            appendLine("- The first line always reacts to what ${l.name} really said, with a detail from it. Then everybody speaks: they also talk to each other and about each other, they joke, disagree and interrupt. They are always kind.")
            if (listening) appendLine("- They listen to each other: each line takes up something that was just said, and whoever disagrees says why in the same line. Nobody makes the same point twice. ${Temper.told(cast)}".trim())
            appendLine("- The last line is one question for ${l.name}, and the scene moves forward every time.")
            appendLine("- After each line of ${l.name} there may be a note in brackets with what happens next. Play it in your own words, so that it fits what was said. Never read the note aloud.")
            appendLine("- ${LEVEL[level - 1]}")
            appendLine("- Never correct ${l.name} or talk about grammar. If something was said wrongly, somebody uses the right form naturally.")
            appendLine("- If ${l.name} is lost or asks for help, somebody says it again with easier words.")
            if (l.practise.isNotEmpty()) appendLine("- Once or twice, only if it fits, somebody asks something that makes ${l.name} use ${l.practise.joinToString(" or ")}.")
            appendLine("- Plain spoken English only: no emojis, no asterisks, no descriptions of what people do. Only [laughs] is allowed.")
            safety(l, cast.any { it.child })
        }.trimEnd()
    }

    /** What the learner said, with a note about what happens next. The written scene is the skeleton; the model gives it flesh. */
    fun heard(l: Learner, text: String, note: String): String = "${l.name}: $text\n\n($note)"

    fun moment(l: Learner, next: List<Pair<String, String>>): String =
        if (next.isEmpty()) "React to what ${l.name} said, talk about it to each other for a moment, and end with a question for ${l.name}."
        else "React to what ${l.name} said. Then, in your own words: " + next.joinToString(" ") { (who, line) -> "$who: \"$line\"" }

    /** What holds among them, for a model that would otherwise forget it or turn it around. Empty as long as nobody has proposed anything. */
    fun standing(l: Learner, ideas: Ledger, cast: List<Person>): String = ideas.all.filter { it.stands != Idea.Stands.CLOSED }.takeLast(2).joinToString(" ") { i ->
        val settled = i.details.values.joinToString(", ") { it.value }.let { if (it.isEmpty()) "" else " ($it)" }
        when {
            !i.yes -> "Nobody wants to ${i.what} any more, so nobody talks as if they did."
            i.stands == Idea.Stands.AGREED -> "It is decided: ${i.what}$settled. Nobody asks about that again."
            else -> "${if (i.by == LEARNER) l.name else cast.firstOrNull { it.id == i.by }?.name ?: "Somebody"} would like to ${i.what}$settled, and it is not decided yet."
        }
    }

    fun again(l: Learner) = "${l.name} did not understand. One person says the last thing again with easier words, in one or two short sentences, and asks the same question again. Nothing new happens."

    /** Asked only for a warm goodbye, the real model stepped out of the scene in 8 of 72 calls: "Bye! Keep practicing your English." (P3-03) */
    fun farewell(l: Learner) = "It is time to finish. React to what ${l.name} said, then everybody says goodbye to ${l.name} the way these people end a call, with a word about what was said here. Nobody talks about learning. No more questions."

    /** The same for a talk between two. */
    fun easier(l: Learner) = "(${l.name} did not understand. Say your last idea again with easier words, in one or two short sentences, and ask the same question again. Nothing new.)"

    /** Whether the person on the screen exists is never left to a model: the app answers that by itself, honestly. */
    val areYouReal = Regex("\\bare (you|they) (all )?(a )?(real|robots?|human|humans|ai|an ai|people|a person|a computer)\\b", RegexOption.IGNORE_CASE)
    const val CHARACTER = "I'm a character in the Lingo app, not a real person. But I love talking to you!"

    /** Nudge added by the app when the scene has gone on long enough. */
    fun wrapUp(l: Learner) = "(It is time to finish. Answer ${l.name} and say goodbye in a friendly way, then write $END_MARK.)"

    private val LENGTH = listOf(
        "Say one or two very short sentences, at most 14 words in total.",
        "Say one or two short sentences, at most 20 words in total.",
        "Say two short sentences, at most 30 words in total.",
        "Say two or three sentences, at most 40 words in total.",
        "Say two or three natural sentences, at most 50 words in total.",
    )
    private val GROUP_LENGTH = listOf(
        "three or four very short lines, at most 9 words each.",
        "three or four short lines, at most 12 words each.",
        "three or four lines, at most 14 words each.",
        "three to five lines, at most 17 words each.",
        "three to five natural lines, at most 20 words each.",
    )
    private val LEVEL = listOf(
        "Use only very common words and the present tense. Speak as you would to a complete beginner.",
        "Use common words and simple tenses. Avoid idioms.",
        "Use everyday English with contractions. You may use a common phrasal verb.",
        "Use natural, varied English, and ask for reasons and examples.",
        "Speak exactly as you would with a native friend, with idioms and humour, and challenge ideas politely.",
    )

    // -- a scene from the learner's own words ---------------------------------------------------

    @Serializable
    data class SceneDraft(
        @SerialName("title_pt") val title: String,
        @SerialName("mission_pt") val mission: String,
        val place: String,
        @SerialName("learner_role") val learnerRole: String,
        @SerialName("partner_role") val partnerRole: String,
        val goals: List<String>,
        val words: List<String>,
        @SerialName("first_line") val firstLine: String,
        /** For each goal, sentences that would reach it: without them nobody could tell that "a coffee, please" orders one. */
        val ways: List<List<String>> = emptyList(),
    ) {
        /** Whatever the model invented is shown and said, so all of it has to be fit for this learner. Nobody asks a child for an address, not even to bring a pizza. */
        fun fits(child: Boolean): Boolean = (listOf(title, mission, place, learnerRole, partnerRole, firstLine) + goals + words + ways.flatten()).all { Decency.fits(it, child) } &&
            !(child && (listOf(firstLine) + goals + goals.map { "Tell me: $it" }).any(Decency::pries))

        /** The same scene without the question that a child is not asked: "Hello, Pizza House! What is your address?" goes on with something harmless. */
        fun forChild(): SceneDraft {
            if (!Decency.pries(firstLine)) return this
            val left = firstLine.split(Regex("(?<=[.!?])\\s+")).filterNot(Decency::pries).joinToString(" ").trim()
            return copy(firstLine = if ('?' in left) left else "$left What can I do for you?".trim())
        }
    }

    val SCENE_SCHEMA = """
        {"type":"object","properties":{"title_pt":{"type":"string","maxLength":40},"mission_pt":{"type":"string","maxLength":110},
        "place":{"type":"string","maxLength":60},"learner_role":{"type":"string","maxLength":80},"partner_role":{"type":"string","maxLength":80},
        "goals":{"type":"array","items":{"type":"string","maxLength":80},"minItems":3,"maxItems":3},
        "words":{"type":"array","items":{"type":"string","maxLength":24},"minItems":5,"maxItems":5},"first_line":{"type":"string","maxLength":140},
        "ways":{"type":"array","items":{"type":"array","items":{"type":"string","maxLength":80},"minItems":2,"maxItems":2},"minItems":3,"maxItems":3}},
        "required":["title_pt","mission_pt","place","learner_role","partner_role","goals","words","first_line","ways"]}
    """.trimIndent().replace("\n", "")

    fun scene(wish: String, l: Learner): String = """
        Create a role-play for a Brazilian ${if (l.isChild) "child" else "adult"} learning English (level ${cefr(l.level)}). They wrote: "${wish.replace('"', '\'').take(300)}"
        Reply with JSON only.
        title_pt: short title, written in Brazilian Portuguese. mission_pt: what they must achieve, written in Brazilian Portuguese, starting with a verb.
        place, learner_role, partner_role: short, in English; the roles start with "a", "an", "the" or "your" and belong to two different people. The learner plays the person who wrote the wish and wants something; the partner is the other one.
        Example for the wish "devolver um sapato que ficou apertado": {"title_pt":"Sapato apertado","mission_pt":"Trocar o sapato por um número maior.","place":"a shoe shop","learner_role":"a customer whose new shoes are too small","partner_role":"the shop assistant","goals":["Explain the problem with the shoes","Ask for a bigger size","Ask if you can get your money back"],"words":["receipt","size","tight","exchange","refund"],"first_line":"Hi there! Is everything all right with those shoes?","ways":[["These shoes are too small for me.","They hurt my feet."],["Do you have a bigger size?","Can I try them in size nine?"],["Can I get my money back?","I would like a refund, please."]]}
        goals: three things for the learner to do while talking, in English, each starting with a verb. words: five useful English words.
        ways: for each goal, in the same order, two different short sentences that the learner could say to do it, complete, without names or gaps like [name].
        first_line: what the partner says first to the learner, in natural spoken English, ending with a question. In the example the shop assistant speaks to the customer, never the other way round.${if (l.isChild) " Keep it playful and safe for a child." else ""}
    """.trimIndent()

    private val portuguese = "de da dos das o os um uma para com que em na e ao aos seu sua por se não sobre como pelo pela meu minha".split(' ').toSet()
    private val english = "the of and to with for an your in on is are at from about how you their his her this that my".split(' ').toSet()

    /** The small model forgets at times in which language the learner reads. */
    internal fun inEnglish(text: String): Boolean = SpokenText.words(text).map { it.lowercase() }.let { w -> w.count { it in english } > w.count { it in portuguese } }

    /** "My name is [Your Name]" is nothing that somebody says. */
    private val gap = Regex("[\\[\\]{}<>_]|(?<![A-Za-z'])X(?![A-Za-z'])")

    /** The learner is the one who teaches, helps or serves: the other person is asked nothing that a customer is asked. */
    private val leading = Regex("\\b(teach\\w*|explain\\w*|helping|waiter|waitress|seller|shop assistant|salesperson|doctor|nurse|guide|receptionist|interviewer|support|barista|clerk|agent|host)\\b", RegexOption.IGNORE_CASE)
    private val called = Regex("^(?:hello|hi|hey|good morning|good afternoon|good evening|welcome|dear|excuse me)[,!]? (?:there[,!]? )?(\\w+)|\\byou(?: are|'re) (?:the|a|an) (?:\\w+ )?(\\w+)", RegexOption.IGNORE_CASE)

    /** "Hello, Grandma!", says the grandmother; "I see you are a dragon", says the dragon. Then the model has mixed up who speaks. */
    internal fun speaksToThemself(d: SceneDraft): Boolean {
        fun roots(role: String) = SpokenText.words(role.substringBefore(" who ").substringBefore(" that ").substringBefore(" with ")).map { it.lowercase() }.filter { it.length >= 4 }.map { it.take(6) }
        val mine = roots(d.partnerRole).takeLast(2) - roots(d.learnerRole).toSet()
        return called.findAll(d.firstLine).flatMap { it.groupValues.drop(1) }.any { w -> w.isNotEmpty() && mine.any { w.lowercase().startsWith(it) } }
    }

    /** @param wish what the learner had written: it says what the scene is about when the model said it in the wrong language */
    fun situation(d: SceneDraft, level: Double, id: String, wish: String = ""): Situation = Situation(
        id = id, domain = Domain.CUSTOM, title = d.title.trim(), place = d.place.trim(), learnerRole = d.learnerRole.trim(), partnerRole = d.partnerRole.trim(),
        level = level.toInt().coerceIn(1, 5), audience = Audience.ALL, mission = d.mission.trim().takeIf { wish.isBlank() || !inEnglish(it) } ?: wish.trim().replaceFirstChar(Char::uppercase), goals = d.goals.map { it.trim() }, words = d.words.map { it.trim() },
        ways = d.ways.takeIf { it.size == d.goals.size }.orEmpty().map { w -> w.map { it.trim() }.filter { it.isNotEmpty() && !gap.containsMatchIn(it) } },
        leads = leading.containsMatchIn(d.learnerRole),
        lines = listOf(if (speaksToThemself(d)) "Hello! It's so good to see you. So, tell me, what are we doing today?" else d.firstLine.trim(), "I see. Can you tell me a bit more about that?", "And why is that important to you?", "What would you like to happen next?", "Is there anything else I should know?", "Great. It was really nice talking to you. How do you feel about it now?"),
    )

    // -- after the call ---------------------------------------------------------------------------

    @Serializable
    data class CallReview(
        @SerialName("praise_pt") val praise: String = "",
        @SerialName("better_ways") val betterWays: List<BetterWay> = emptyList(),
        val memories: List<String> = emptyList(),
    ) {
        /**
         * Only what can be shown to be true. A small model likes to correct sentences that nobody said: a better way needs
         * a sentence of the learner behind it, which is then quoted as it was, and has to be a different one.
         */
        fun grounded(said: List<String>, child: Boolean = false): CallReview = copy(
            memories = memories.filter { Memories.said(it, said) && (!child || Decency.mayBeKept(it)) },
            betterWays = betterWays.mapNotNull { b ->
                val real = said.maxByOrNull { SpokenAnswer.compare(it, b.said).matched }?.takeIf { SpokenAnswer.compare(it, b.said).matched >= 0.7 } ?: return@mapNotNull null
                b.copy(said = real).takeIf { SpokenText.words(real).map(String::lowercase) != SpokenText.words(b.natural).map(String::lowercase) && b.natural.isNotBlank() }
            }.distinctBy { it.said },
        )
    }

    /** What people remember about somebody has to come from what that person said, and from nowhere else. */
    internal object Memories {
        private val empty = (
            "has have had is are was were be been likes like loves love wants want called named name calls does did do goes go went plays play works work lives live learning learns studies enjoys enjoy " +
                "the and with for from about his her their its that this very really also often every some who which when where not into than then too will can could would there they she him them " +
                "one lot new old good many much more most big small favourite favorite"
            ).split(' ').toSet()

        /** At least half of the words that say something, and one of them at the very least, were spoken by the learner. */
        fun said(fact: String, said: List<String>): Boolean {
            fun root(w: String) = w.lowercase().removeSuffix("'s").removeSuffix("s").take(5)
            val telling = SpokenText.words(fact).map { it.lowercase() }.filter { it.length >= 3 && it !in empty }.map(::root)
            val spoken = said.flatMap { SpokenText.words(it) }.map(::root).toSet()
            return telling.isNotEmpty() && telling.count { it in spoken } * 2 >= telling.size
        }
    }

    @Serializable
    data class BetterWay(val said: String, val natural: String, @SerialName("why_pt") val why: String)

    val REVIEW_SCHEMA = """
        {"type":"object","properties":{"praise_pt":{"type":"string","maxLength":160},
        "better_ways":{"type":"array","maxItems":3,"items":{"type":"object","properties":{"said":{"type":"string","maxLength":160},"natural":{"type":"string","maxLength":160},"why_pt":{"type":"string","maxLength":140}},"required":["said","natural","why_pt"]}},
        "memories":{"type":"array","maxItems":3,"items":{"type":"string","maxLength":80}}},"required":["praise_pt","better_ways","memories"]}
    """.trimIndent().replace("\n", "")

    fun review(turns: List<Turn>, l: Learner, partner: String): String = buildString {
        appendLine("${l.name}, a Brazilian learner of English (level ${cefr(l.level)}), talked with $partner:")
        turns.takeLast(24).forEach { appendLine((if (it.byLearner) l.name else partner) + ": " + it.text) }
        appendLine()
        appendLine("Reply with JSON only.")
        appendLine("praise_pt: one specific, true compliment about what ${l.name} said, in Brazilian Portuguese.")
        appendLine("better_ways: up to three sentences ${l.name} really said that a native speaker would say differently. said: the exact sentence. natural: how a native would say it, same meaning. why_pt: the reason in simple Brazilian Portuguese, at most 15 words. Skip sentences that were already natural.")
        append("memories: up to three short facts about ${l.name}'s life worth remembering, in English, starting with a verb, like \"has a dog called Max\". Only facts ${l.name} said. ${if (l.isChild) "Never a place, a school, a full name or a number. " else ""}Empty list if there are none.")
    }

    // -- a hint when the learner is stuck -----------------------------------------------------------

    fun hint(s: Scenario, turns: List<Turn>, l: Learner): String = """
        ${l.name} (level ${cefr(l.level)}) is playing ${s.situation.learnerRole}. The other person just said: "${turns.lastOrNull { !it.byLearner }?.text ?: s.opener}"
        Write two different short answers ${l.name} could say next, in simple natural English, at most 12 words each. One per line, nothing else.
    """.trimIndent()

    fun cefr(level: Double): String = listOf("A1", "A2", "B1", "B2", "C1")[level.toInt().coerceIn(1, 5) - 1]

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Small models sometimes wrap JSON in prose or code fences. */
    fun <T> decode(raw: String, serializer: kotlinx.serialization.KSerializer<T>): T? {
        val a = raw.indexOf('{')
        val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return runCatching { json.decodeFromString(serializer, raw.substring(a, b + 1)) }.getOrNull()
    }

    /** Removes what must never be spoken aloud and tells whether the scene ended. */
    fun clean(raw: String): Pair<String, Boolean> {
        val ended = raw.contains(END_MARK) || Regex("""\[\s*END\s*]?\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(raw)
        val text = raw.replace(Regex("""\[\s*END\s*]?""", RegexOption.IGNORE_CASE), "")
            // "[Caio looks at his calendar.]" was written once in twenty turns by the real model, and the voice would have read it aloud.
            .replace(Regex("""\[[^\]\n]{1,120}]"""), "")
            .replace("**", "")
            // "*smiles*" is a stage direction, "*really*" in the middle of a sentence is emphasis.
            .replace(Regex("""(?<![\w,] )\*[^*\n]{1,60}\*|\*[^*\n]* [^*\n]{1,60}\*|\([^)\n]{1,60}\)"""), "")
            .replace(Regex("""[*_#`~]"""), "")
            .replace(Regex("""[\p{So}\p{Sk}‍️\x{1F000}-\x{1FAFF}]"""), "")
            .replace(Regex("""\s+"""), " ").trim().trim('"').trim()
        return text to ended
    }
}
