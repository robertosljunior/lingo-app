package app.lingo.core.floor

import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Gist
import app.lingo.core.talk.Talk
import app.lingo.core.voice.Intent
import kotlin.random.Random

/**
 * Something a scene lets people talk about, with what may be said of it. All of it was written for this very thing: nobody here
 * invents a consequence, and what is not written is asked or left alone.
 */
class Matter(
    val id: String,
    /** As it follows "if we": "start with one store". */
    val what: String,
    /** They approve and add something. */
    val builds: List<String> = emptyList(),
    /** They have a doubt and say which. */
    val doubts: List<String> = emptyList(),
    /** What whoever proposed it says to a doubt that has no answer of its own in [replies]. */
    val answers: List<String> = emptyList(),
    val replies: Map<String, String> = emptyMap(),
    /** For when it is off: what else? */
    val instead: List<String> = emptyList(),
    val asks: List<Question> = emptyList(),
    /** What was decided, in one sentence. */
    val sums: List<String> = emptyList(),
    /** The story cannot do without it: what whoever proposed it says when the learner says no. */
    val pleas: List<String> = emptyList(),
    /** How the learner is reminded of it in another call. */
    val before: List<String> = emptyList(),
)

/** A question for the learner that settles something. How its answers are written: [Choice]; how whatever somebody says to it is understood: [Reading]. */
class Question(/** Empty when it settles nothing. */ val matter: String, /** "store" */ val about: String, val text: String, choices: List<Pair<List<String>, String>>, /** The words of the plan, "have a surprise party". */ plan: String = "") {
    private val plans = Gist.content(SpokenText.words("$matter $plan").joinToString(" ") { it.lowercase() }).filter { it in THINGS }.toSet()
    private val all = choices.map { Choice(it.first, it.second) }
    private val asked = text.substringBeforeLast('?').split(Regex("(?<=[.!?])\\s+")).last()
    private val offers = all.filter { !it.other && it.places(asked).isNotEmpty() }

    /** What it puts on the table by itself: "is the lake good for you?" */
    private val offered = offers.singleOrNull()

    /** It can be answered with a yes or a no. "One or two?" cannot. */
    val yesOrNo = !open.containsMatchIn(asked) && offers.size < 2

    /** It asks for the yes or the no to the plan itself, and not for a store or a day. */
    private val decides = all.any { it.anyNo && it.yes == false }

    /** What [heard] settles; empty when it is about something else, and the learner is not pressed to say it in other words. */
    fun read(heard: String): List<Claim> = if (matter.isEmpty()) emptyList() else answer(reading(heard)).let { (c, yes) -> claims(c, yes) }

    /** Only what was named, "the big one". A yes may have been meant for something else, when they had not heard the question. */
    fun named(heard: String): List<Claim> = reading(heard).let { r -> r.named?.takeIf { !r.refuses }?.let { claims(it, it.yes) } }.orEmpty()

    /** They want another one, and have not said which. */
    fun other(heard: String): String? = answer(reading(heard)).first?.takeIf { it.other }?.value

    /** What stands for "another one", where somebody may want one. */
    val any: String? get() = all.firstOrNull { it.other }?.value

    /** "Not on Friday", "another day": [value] is not wanted any more, and nobody has said what comes instead. */
    fun drops(heard: String, value: String): Boolean = reading(heard).let { r -> r.named?.other == true || r.named == null && r.against.any { it.value == value } }

    /** The last word was a yes or a no, and came after whatever was named: "I start on Friday, so I have to say no." */
    fun lastWord(heard: String): Boolean? = reading(heard).lastWord

    /** The yes or the no, where it takes one of them in any words; null for everything else. */
    fun yes(heard: String): Boolean? = answer(reading(heard)).first?.let { if (it.anyYes) true else if (it.anyNo) false else null }

    /** [heard] without the answers that were named and not chosen. In "the mountains are cheaper than the beach" nobody has spoken up for the beach, and nobody cheers for it. */
    fun meant(heard: String): String = reading(heard).meant
    private fun reading(heard: String) = Reading(heard, all, plans)

    /** One of [these] is a possible answer here, and was said. */
    fun awaits(heard: String, these: Set<String>): Boolean = all.any { it.isSaid(heard, these) }

    /** The answer it comes to, if it is one of them, and the yes or no to the plan, if there was one. */
    private fun answer(r: Reading): Pair<Choice?, Boolean?> {
        if (!r.refuses) r.named?.let { return it to it.yes }
        val no = all.firstOrNull { it.anyNo } ?: all.firstOrNull { it.other }.takeIf { !r.refuses }
        // "It's very expensive" is no answer to "do we go ahead?" yet, and one to "is that realistic?".
        val says = r.says ?: r.looks?.takeIf { it || !decides }
        return when {
            !yesOrNo -> null to r.plan
            r.refuses || says == false || says == null && offered in r.against -> no.let { it to if (it == null) false else it.yes }
            says == true -> (all.firstOrNull { it.anyYes } ?: offered).let { it to (it?.yes ?: true) }
            else -> null to null
        }
    }

    private fun claims(c: Choice?, yes: Boolean?): List<Claim> = if (c?.other == true) emptyList() else listOfNotNull(yes?.let { Decides(matter, it) }, c?.let { Settles(matter, about, it.value) })

    private companion object {
        val open = Regex("\\b(which|what|when|where|who|how|why)\\b", RegexOption.IGNORE_CASE)

        /** Plans that somebody may turn down by their name. */
        val THINGS = setOf("party", "pet", "pizza", "film", "trip")
    }
}

/** A short sound of somebody, ready to be played: "mm-hmm", a little laugh. */
data class Sound(val who: String, val act: Act, val name: String, /** Milliseconds. */ val lasts: Int)

/**
 * What the others would like to do. It proposes and never decides: that is for the [Floor]. The same seed and the same call give the
 * same wishes.
 */
class Repartee(
    private val people: List<Person>, private val learner: String, matters: List<Matter> = emptyList(), private val sounds: List<Sound> = emptyList(), private val random: Random = Random.Default,
    private val tempers: (String) -> Temper = Temper::of,
) {
    private val matters = matters.associateBy { it.id }
    private val used = HashSet<String>()

    /** Each line as it was written, by what was made of it; and the doubt that nobody has answered yet. */
    private val written = HashMap<String, String>()
    private var doubt: String? = null

    /** What somebody might say or do now that [last] has finished, the dearest wish first. @param fresh whether they are still talking about the last idea */
    fun wishes(floor: Floor, last: String, fresh: Boolean = true): List<Wish> {
        val idea = floor.ideas.current.takeIf { fresh }
        val out = ArrayList<Wish>()
        val m = idea?.let { matters[it.id] }
        if (m != null) people.filter { it.id != last }.sortedByDescending { tempers(it.id).eager + random.nextFloat() * 0.3f }.forEach { out += about(m, idea, it, floor) }
        if (m != null) question(m, idea)?.let { q -> out += Wish(last.takeIf { it != LEARNER } ?: people.first().id, Act.INVITE, LEARNER, fill(q, idea, last), m.id, idea.yes, Intent.CURIOUS, 0.4f) }
        return out + signs(last)
    }

    private fun about(m: Matter, idea: Idea, p: Person, floor: Floor): List<Wish> {
        val t = tempers(p.id)
        fun wish(act: Act, lines: List<String>, intent: Intent, strength: Float) = lines.filter { it !in used }.shuffled(random).take(2).map { line -> Wish(p.id, act, idea.by, fill(line, idea, p.id).also { written[it] = line }, m.id, idea.yes, intent, strength) }
        if (!idea.yes) return if (idea.replaced) emptyList() else wish(Act.ASK, m.instead, Intent.CURIOUS, 0.5f)
        // What is decided is summed up, by whoever likes to come to the point, and not talked to pieces.
        if (idea.stands == Idea.Stands.AGREED) return if (t.detail < 0.6f || people.size < 3) wish(Act.SUM, m.sums, Intent.PLEASED, 0.4f) else emptyList()
        // Whoever had the idea does not praise it. They answer a doubt, with what fits that very doubt.
        if (p.id == idea.by) return doubt?.let { d -> wish(Act.ANSWER, m.replies[d]?.let(::listOf) ?: m.answers, Intent.PLAIN, 0.4f) }.orEmpty()
        val good = wish(Act.BUILD, m.builds, Intent.PLEASED, 0.3f + 0.4f * t.warm)
        val bad = wish(Act.OBJECT, m.doubts, Intent.SERIOUS, 0.3f + 0.3f * t.doubting)
        val doubts = random.nextFloat() < t.doubting * if (floor.mode == Mode.CASUAL) 0.8f else 1.1f
        return if (doubts) bad + good else good + bad
    }

    private fun question(m: Matter, idea: Idea): String? = (if (idea.yes) m.asks.filter { idea.details[it.about] == null }.map { it.text } else if (idea.replaced) emptyList() else m.instead).filter { it !in used }.randomOrNull(random)

    /** Nods, "mm-hmm" and laughs: warm people first, and whoever has just spoken, who does it twice as often as the others (P3-14). */
    fun signs(last: String, before: String? = null): List<Wish> {
        val others = people.filter { it.id != last }.sortedByDescending { tempers(it.id).warm + random.nextFloat() * 0.5f + if (it.id == before) 0.4f else 0f }
        return others.flatMap { p ->
            val own = sounds.filter { it.who == p.id }.shuffled(random).map { Wish(p.id, it.act, last, clip = it.name, lasts = it.lasts, strength = 0.3f + 0.4f * tempers(p.id).merry) }
            // Without a sound of one's own there is still a nod.
            own + Wish(p.id, Act.LISTEN, last, strength = 0.2f)
        }
    }

    /** The story cannot do without it: no other way was written, so a no does not call it off. */
    fun needs(matter: String): Boolean = matters[matter]?.pleas?.isNotEmpty() == true

    private val pleaded = HashSet<String>()

    /** The learner has said no to something the story cannot do without: whoever had the idea asks once more, and only once. */
    fun plea(floor: Floor, matter: String): Cue? {
        val idea = floor.ideas[matter]?.takeIf { it.yes } ?: return null
        val line = matters[matter]?.pleas?.randomOrNull(random)?.takeIf { pleaded.add(matter) } ?: return null
        val who = people.firstOrNull { it.id == idea.by } ?: people.first()
        return Cue(who, fill(line, idea, who.id), act = Act.ANSWER, intent = Intent.WELCOME)
    }

    /** What [who] might say about [matter] now, the written line last. */
    fun reactions(floor: Floor, matter: String, who: String, written: String): List<Wish> {
        val idea = floor.ideas[matter] ?: return emptyList()
        val p = people.first { it.id == who }
        // The scene has a place for it: how many have spoken before does not matter, what is true does.
        return (about(matters.getValue(matter), idea, p, floor) + Wish(who, Act.BUILD, idea.by, written, matter, yes = true, Intent.PLEASED, 0.4f)).map { it.copy(written = true) }
    }

    /** What whoever had the idea says to the doubt that was just heard. */
    fun answers(floor: Floor, matter: String): List<Wish> {
        val idea = floor.ideas[matter] ?: return emptyList()
        val p = people.firstOrNull { it.id == idea.by } ?: return emptyList()
        return if (doubt == null) emptyList() else about(matters.getValue(matter), idea, p, floor).filter { it.act == Act.ANSWER }.map { it.copy(written = true) }
    }

    /** The question behind the words of an invitation. */
    fun questionOf(matter: String, text: String): Question? = matters[matter]?.asks?.firstOrNull { it.text.replace("{name}", learner) == text }

    /** Somebody who speaks up easily, and how likely that is. */
    fun eager(who: String): Boolean = random.nextFloat() < tempers(who).eager * 0.6f

    /** The words of a move that the [Floor] has made, in the way of whoever says them. */
    fun words(m: Move, mode: Mode, question: String = ""): String {
        if (m.wish.text.isNotEmpty()) {
            if (m.act == Act.OBJECT) doubt = written[m.wish.text] else if (m.act == Act.ANSWER) doubt = null
            written[m.wish.text]?.let(used::add)
            return m.wish.text
        }
        val to = m.wish.to?.let { if (it == LEARNER) learner else People.names(m.who, it) }.orEmpty()
        val meeting = mode != Mode.CASUAL
        val lines = when (m.act) {
            Act.HOLD -> if (meeting) finishMeeting else finish
            Act.HAND_OVER -> if (meeting) overMeeting else over
            Act.GIVE_TIME -> time
            Act.CHECK -> check
            Act.SUPPORT -> support
            Act.NEXT -> if (m.why == Why.SKIPPED) skipped else next
            Act.CLARIFY -> clarify
            Act.PRESS -> press
            Act.INVITE -> invite
            else -> return ""
        }
        // Nobody says somebody's name twice in one breath.
        val line = pick(lines).let { if (question.contains(learner) && "{question}" in it) it.replace(", {name}", "") else it }
        return line.replace("{to}", to).replace("{name}", learner).replace("{question}", question)
    }

    private fun pick(lines: List<String>): String = (lines.filter { it !in used }.ifEmpty { lines.also { used.removeAll(it.toSet()) } }).random(random).also { used += it }

    /** @param by who says it: a daughter says "Dad" */
    private fun fill(text: String, idea: Idea, by: String): String = holes.replace(text) { h ->
        val k = h.groupValues[1]
        when {
            k == "name" -> learner
            k == "by" -> if (idea.by == LEARNER) learner else People.names(by, idea.by)
            '.' in k -> Clauses.fitting(text, h.range.first, idea.details[k.substringAfter('.').substringBefore('/')]?.value ?: k.substringAfter('/', "it"))
            else -> h.value
        }
    }

    private companion object {
        val holes = Regex("\\{([^\\}]+)\\}")
        val finish = listOf("Let me finish this thought, {to}, then it's your turn.", "One second, {to}. I'm almost there.", "Wait, {to}, I'm nearly done.", "Hold that thought, {to}.", "{to}, let me just say this.")
        val finishMeeting = listOf("Let me finish this thought, {to}, then it's your turn.", "Let me just finish this point, {to}.", "One moment, {to}. I'm nearly done.")
        val over = listOf("{to}, go ahead.", "Okay, {to}, your turn.", "Sorry, {to}. What did you want to say?", "That's it. {to}?", "Now you, {to}.")
        val overMeeting = listOf("{to}, go ahead.", "That was my point. {to}?", "Thank you for waiting, {to}. Go ahead.")
        val time = listOf("Take your time, {name}. It's not an easy one.", "No hurry, {name}. We can wait.", "Think about it, {name}. There's no rush.")
        val check = listOf("Sorry, {name}, I want to be sure I got that. Could you say it once more?", "I didn't quite catch that, {name}. One more time?")
        val support = listOf("That's okay, {name}. We're all here to help.", "Oh, {name}. Take all the time you need.", "It's fine, {name}. Say it any way you like.")
        val next = listOf("Okay, next item.", "Good. Next one.", "All right, let's move on.")
        val skipped = listOf("No problem, we can come back to that. Next one.", "Okay, let's leave that for later.", "That's fine, {name}. We'll come back to it.")
        val clarify = listOf("I see. And in one sentence, {name}? {question}", "Okay. So what does that mean for us, {name}? {question}", "Help me here, {name}. {question}")
        val press = listOf("I'm still not following, {name}. Be direct. {question}", "Let me stop you there, {name}. I need a clear answer. {question}", "I hear you, {name}, but that's not an answer yet. {question}")
        val invite = listOf("What do you think, {name}?", "And you, {name}? What would you do?", "{name}, help us here. What do you say?", "How do you see it, {name}?")
    }
}

/** What the learner's words are, for the [Floor]. Only words: how they sounded, and how the learner feels, is nobody's guess. */
object Understood {
    private val time = Regex("\\b((give me|i need|just|wait) (just )?(a|one|some|a little) (moment|minute|second|sec|bit|time|more time)|more time|let me think|(need|have) to think|hold on|hang on|one (moment|second)|i'm (still )?thinking)\\b")
    private val help = Regex("^((can|could) (you|somebody|someone) )?(please )?help( me)?( please)?$|\\b(give me a (hint|clue)|a hint( please)?$|(what|how) (can|should|could|do) i (say|answer))\\b")
    private const val ON = "go on(?! (?:on )?(?:a|an|the|my|our|holiday|holidays|vacation|foot|\\w+day)\\b)"
    private val skip = Regex("\\b((can|could) we (skip|move on|$ON|leave (it|that)|come back)|let's (skip|move on|$ON|leave (it|that)|come back)|skip (it|this|that)|next (one|question|item|topic)( please)?$|i('d| would) rather not (say|answer|talk)|i pass)\\b|^(pass|skip|next)( please)?$")
    private val out = Regex("\\b((can|could) we (stop|be nicer)|(please )?stop (this|it|pushing)( now| please)?$|(this is|that's|it's) too (much|hard|stressful)|(go )?back to normal|not so hard)\\b")

    /** Words of somebody who goes around the question. Whatever else is said may be a good answer in words that nobody has thought of: that is no reason to press. */
    private val evasive = Regex(
        "\\b(depends?|many things|a lot of (things|reasons|questions)|lots of things|other things|complicated|not (that |so )?(easy|simple)|(hard|difficult) to (say|decide|choose|tell)|i don't know|no idea|not sure|maybe|perhaps|" +
            "we('ll| will) see|(think|talk) about (it|this|that)|(both|two) sides|on the one hand|it's possible|could be|who knows|good question|there are (many|some|other|different)|(big|difficult|hard) question)\\b",
    )

    /**
     * @param certainty how sure the ear was of the words, 0 to 1
     * @param question what was asked last, when it settles something
     * @param answers what sounds like a wish is what was asked about, see [app.lingo.core.talk.GroupTalk.awaits]
     */
    fun of(heard: String, certainty: Double, question: Question?, lost: Boolean = false, again: Boolean = false, people: List<Person> = emptyList(), clear: Double = CLEAR, answers: Boolean = false): Reply {
        val words = SpokenText.words(heard).map { it.lowercase() }
        val text = words.joinToString(" ")
        // Whoever says goodbye is held by nobody.
        val leaves = Talk.leaving(heard)
        val said = if (leaves) emptyList() else question?.read(heard).orEmpty()
        // "Let me think. The beach." That is an answer, and so is "it's too much" where somebody has asked for it.
        val answered = answers || said.isNotEmpty()
        val wants = when {
            words.isEmpty() -> Reply.Wants.NOTHING
            !answered && out.containsMatchIn(text) -> Reply.Wants.OUT
            again -> Reply.Wants.AGAIN
            !answered && time.containsMatchIn(text) && words.size <= 10 -> Reply.Wants.TIME
            said.isEmpty() && (lost || help.containsMatchIn(text)) -> Reply.Wants.HELP
            !answered && skip.containsMatchIn(text) && words.size <= 9 -> Reply.Wants.SKIP
            else -> Reply.Wants.NOTHING
        }
        val claims = said.takeIf { wants == Reply.Wants.NOTHING }.orEmpty()
        val asks = if (Gist.of(heard).asks == true || heard.trim().endsWith("?")) people.firstOrNull { p -> p.name.lowercase() in words }?.id ?: people.firstOrNull()?.id else null
        return Reply(
            wants, theirs = words.isNotEmpty(), sure = certainty >= clear,
            // Whoever asks something back is not going around the question.
            about = if (question == null || leaves) null else if (claims.isNotEmpty()) true else if (asks != null || words.size < 4 || !evasive.containsMatchIn(text)) null else false,
            claims, asks, leaves = leaves,
        )
    }

    private const val CLEAR = 0.55
}
