package app.lingo.core.talk

import app.lingo.core.floor.Act
import app.lingo.core.floor.Agreement
import app.lingo.core.floor.Claim
import app.lingo.core.floor.Clauses
import app.lingo.core.floor.Closes
import app.lingo.core.floor.Decides
import app.lingo.core.floor.LEARNER
import app.lingo.core.floor.Ledger
import app.lingo.core.floor.Murmur
import app.lingo.core.floor.Proposes
import app.lingo.core.floor.Question
import app.lingo.core.floor.Reading
import app.lingo.core.floor.Settles
import app.lingo.core.floor.Tone
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.Join
import app.lingo.core.scenario.Mark
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.ScriptLine
import app.lingo.core.scenario.WordNote
import app.lingo.core.speech.SpokenText
import app.lingo.core.voice.Intent
import kotlin.random.Random

/** One thing that happens on a call: somebody speaks, laughs, or a sound is heard ([who] is null). */
data class Cue(
    val who: Person?, val text: String, val join: Join = Join.AFTER, val laugh: Boolean = false, val sound: String? = null, /** How it is meant, see [app.lingo.core.voice.Direction]. */ val intent: Intent = Intent.PLAIN,
    /** What the line does in the talk, what it says about an idea, whom it asks and what the answer settles: for the [app.lingo.core.floor.Director]. */
    val act: Act? = null, val claims: List<Claim> = emptyList(), val asks: String? = null, val question: Question? = null, val tone: Tone = Tone.PLAIN, val strength: Float = 0.5f,
    /** The idea this line takes up: what is written is one way to do it. */
    val react: String? = null,
    /** A short sound of this person instead of words. */
    val clip: String? = null,
    /** What somebody else may do in a pause of this line. */
    val murmur: Murmur? = null,
)

/**
 * A group call without a language model. The scene brings the jokes and the quarrels; this class
 * makes them a talk: somebody always reacts to what the learner said, helps when they are lost, and
 * the others go on by themselves when they are silent.
 */
class GroupTalk(
    private val scene: GroupScene, private val cast: List<Person>, private val learner: String, private val random: Random = Random.Default, meaning: Meaning,
    /** What was proposed and decided. @see directed */
    private val ideas: Ledger = Ledger(),
    /** Somebody else hears the lines and the answers, and keeps [ideas]: see [app.lingo.core.floor.Director]. */
    private var directed: Boolean = false,
) {
    /** From now on it keeps them by itself. */
    fun alone() {
        directed = false
    }

    class Answer(val cues: List<Cue>, val ends: Boolean = false, /** Said slowly: the learner asked for it. */ val slow: Boolean = false, /** The word that was explained. */ val note: WordNote? = null)

    private val chosen = scene.choices.mapValues { it.value.random(random) }
    private val used = HashSet<String>()
    private val facts = Answers(scene.facts, meaning)
    private var at = 0
    private var pushes = 0
    private var question = ""
    private var asker: Person = cast.first()

    /** Whom the learner has just called by name: that person answers, as people do. */
    private var called: Person? = null

    /** What was asked last, when the answer settles something that is remembered. */
    var settles: Question? = null
        private set
    private val matters = scene.matters.associateBy { it.id }

    /** What the answer before that settled. Whoever was misunderstood says so when they hear it: "No, I said Saturday." */
    private var before: Question? = null
    private var beforeAt = 0

    fun open(): List<Cue> = beat()

    /** Something from another call that somebody has asked about, and nobody has answered yet. */
    private var recalled: Agreement.Settled? = null

    /** What was decided about these in another call is not asked for as if nobody had said it: "Still on Friday, Ana?" */
    private val remembered = HashSet<String>()
    private var confirming: Question? = null

    /** "Is that still right for you?" settles nothing by itself: what follows from the answer is seen to in [after]. */
    private val still = Question("", "", "Is that still right for you, $learner?", emptyList())
    private var askedTwice = false
    val recalling: Boolean get() = recalled != null

    /** They have decided something here before: is it still so? Where the scene could only propose it once more, they begin as on the first day. */
    fun again(a: Agreement): List<Cue> {
        val i = a.ideas.firstOrNull { behind(it.id) != null } ?: return open()
        ideas.recall(a.copy(ideas = listOf(i)))
        val sum = if (!i.yes) "We decided not to ${i.what}." else matters[i.id]?.before?.randomOrNull(random)?.let { fill(it, cast, cast.first()) } ?: "We decided to ${i.what}."
        recalled = i
        remembered += i.id
        asker = cast.first()
        question = still.text
        val hello = againLines.random(random).replace("{name}", learner)
        return listOf(Cue(asker, "$hello $sum", asks = null), Cue(cast.last(), question, asks = LEARNER, question = still))
    }

    private fun after(i: Agreement.Settled, heard: String): Answer {
        val asks = matters[i.id]?.asks.orEmpty()
        val named = asks.flatMap { it.named(heard) }.filterIsInstance<Settles>()
        val gone = asks.filter { q -> i.details[q.about]?.let { q.drops(heard, it) } == true }
        val r = Reading(heard, emptyList())
        // "The big one downtown", "not on Friday": one thing about it is another now, and the rest still holds.
        if (named.any { i.details[it.about] != it.value } || gone.isNotEmpty()) {
            if (!i.yes) ideas.take(Proposes(i.id, i.what), i.by, at).also { settle(Decides(i.id, true)) }
            named.forEach { settle(it) }
            gone.filter { q -> named.none { it.about == q.about } }.forEach { ideas.reopen(i.id, it.about) }
            stillHolds(i)
            // Where nobody asks for it any more, it is asked for now: "Where would you like to go, Caio?"
            gone.firstOrNull { q -> named.none { it.about == q.about } && scene.beats.drop(at).none { b -> b.lines.any { l -> l.marks.any { it.kind == Mark.Kind.ASKS && it.matter == i.id && it.about == q.about } } } }?.let { q ->
                settles = q
                return Answer(say(moved) + once(q))
            }
            return Answer(say(moved) + beat())
        }
        // Of an old no "yes" says that it holds, and "let's do it" that it does not.
        val holds = if (named.isNotEmpty()) asks.none { q -> q.named(heard).isNotEmpty() && q.lastWord(heard) == false } else if (r.unsure || r.refuses && i.yes || r.plan == true && !i.yes && r.speaksUp) false else r.says ?: r.looks
        if (holds == null && !changing.containsMatchIn(heard) && !askedTwice) {
            askedTwice = true
            return Answer(listOf(repeated("Let me ask you again. ")))
        }
        if (holds != false && !(holds == null && changing.containsMatchIn(heard))) {
            stillHolds(i)
            return Answer(say(holding) + beat())
        }
        // Whoever is not sure any more goes through it once more: that costs nothing, and an old yes is no yes.
        recalled = null
        ideas.forget(i.id)
        remembered.clear()
        at = 0
        return Answer(listOf(Cue(cast.last(), "Okay, then let's look at it again.")) + beat())
    }

    /** What they had decided holds, also when nobody says anything to it. */
    private fun stillHolds(i: Agreement.Settled) {
        recalled = null
        at = behind(i.id)!!
    }

    /** The moment after the one in which it is proposed: they go on from there. Null when there would be too little left to talk about. */
    private fun behind(id: String): Int? = (scene.beats.indexOfFirst { b -> b.lines.any { l -> l.marks.any { it.kind == Mark.Kind.PROPOSES && it.matter == id } } } + 1).takeIf { it in 1..scene.beats.size - 3 }

    /** [said] is the next written moment, or most of it: whoever kept a record of a call can tell from it how far the scene had come. */
    fun isNext(said: String): Boolean = pieces(recalled?.let { behind(it.id) } ?: at).let { p -> p.isNotEmpty() && plain(said).let { t -> p.count { it in t } * 2 > p.size } }

    /** [said] is still the moment before: somebody had cut in, and they said the rest of it. */
    fun isStill(said: String): Boolean = !isNext(said) && plain(said).let { t -> if (recalled != null) plain(question) in t else pieces(at - 1).any { it in t } }

    /** What of the [i]th moment is the same in every call, and long enough to be known by. */
    private fun pieces(i: Int): List<String> = scene.beats.getOrNull(i)?.lines.orEmpty().filter { l -> l.who in 'A'..'C' && l.marks.none { it.kind == Mark.Kind.REACTS } && holds(l) }
        .flatMap { it.text.split(between) }.map(::plain).filter { p -> p.count { it == ' ' } >= 3 }

    private fun plain(text: String) = SpokenText.words(text).joinToString(" ") { it.lowercase() }

    /** The next written moment, for a language model to play in its own words; empty when the scene is over. */
    fun moment(): List<Cue> = if (at < scene.beats.size) beat() else emptyList()

    /** What the learner has decided with these words, when nobody else keeps it. */
    fun hears(heard: String) {
        if (!directed) settles?.read(heard)?.forEach { settle(it) }
    }

    /** The learner's last word on something, whoever else counts the turns. */
    private fun settle(c: Claim) = ideas.take(c, LEARNER, maxOf(at, ideas[c.idea]?.turn ?: 0))

    /** The learner would rather go on: nobody says anything about it. */
    fun goOn(): Answer {
        recalled?.let(::stillHolds)
        return if (at >= scene.beats.size) finish(emptyList()) else Answer(beat())
    }

    /** The learner said goodbye, and not in the first minute by mistake. */
    fun leaving(heard: String): Boolean = at >= minOf(3, scene.beats.size) && Talk.leaving(heard)

    /** "What do you need from us?" "I need more time." "Is that too much?" "It's too much." Such words are the answer here, and no wish for a pause or for the end of it. */
    fun awaits(heard: String): Boolean = settles?.awaits(heard, WISHES) == true || scene.beats.getOrNull(at - 1)?.echoes.orEmpty().any { it.waitsFor(heard, if ("when" in SpokenText.words(question).map(String::lowercase)) WISHES + "wait" else WISHES) }

    /** The learner is lost or wants to hear it again: the scene waits for them. */
    fun lost(heard: String): Boolean = heard.lowercase().let { h -> SpokenText.words(h).joinToString(" ").let { Talk.lost.containsMatchIn(it) || Talk.asksAgain(it, scene.situation.leads, sure = scene.situation.leads) } }

    /** Hands the floor to the learner when nobody else did. */
    fun invite(not: Person?): Cue = Cue(cast.filter { it != not }.random(random), invitations.random(random).replace("{name}", learner))

    fun answer(heard: String): Answer {
        val words = SpokenText.words(heard).map { it.lowercase() }
        val text = words.joinToString(" ")
        called = cast.firstOrNull { p -> words.any { it == p.name.lowercase() } }
        hears(heard)
        if (words.isEmpty()) return Answer(say(notHeard) + repeated(), slow = true)
        recalled?.let { a -> if (!lost(heard) && !Talk.leaving(heard)) return after(a, heard) }
        confirming?.takeIf { q -> q.named(heard).isEmpty() && (ideas[q.matter]?.details?.get(q.about)?.let { q.drops(heard, it.value) } == true || Reading(heard, emptyList()).let { it.says == false || it.looks == false || it.unsure || it.refuses }) }?.let { q ->
            confirming = null
            ideas.reopen(q.matter, q.about)
            return Answer(listOf(once(q, "Okay. ")))
        }
        // "I'd like something else": then what? Only once: after that it is something else, and they go on.
        settles?.let { q ->
            val any = q.other(heard)
            if (any != null && asksBack.add(q)) return Answer(listOf(once(q)))
            if (any != null || q in asksBack && ideas[q.matter]?.details?.get(q.about) == null) q.any?.let { settle(Settles(q.matter, q.about, it)) }
        }
        corrected(heard)?.let { return it }
        if (leaving(heard)) return finish(emptyList())
        val parts = Gist.sentences(heard)
        val echoes = scene.beats.getOrNull(at - 1)?.echoes.orEmpty().filter { holds(it.line) }
        fun answers(t: String) = echoes.firstOrNull { it.fits(t) } ?: echoes.firstOrNull { it.fits(t, waiting = true) }
        val last = settles
        // "Let's launch in May" is a yes, whatever words were expected.
        val echo = last?.yes(heard)?.let { answers(if (it) "yes" else "no") } ?: answers(last?.meant(heard) ?: heard)
        // Word for word a question of the scene: "What did you say?" is what one asks here, not a wish to hear it again.
        val expected = facts.expected(heard, at) ?: parts.firstNotNullOfOrNull { facts.expected(it, at) }
        if (expected == null) when {
            Talk.asksAgain(text, scene.situation.leads, sure = echo != null) -> return Answer(listOf(repeated("Of course. ")), slow = true)
            Talk.lost.containsMatchIn(text) -> return Answer(say(lostOnes) + repeated(), slow = true)
            echo == null && helpless.containsMatchIn(text) -> return Answer(say(helping) + repeated(), slow = true)
        }
        val word = Talk.wordAsked(text).takeIf { expected == null }
        scene.words.firstOrNull { word != null && Talk.explains(it.word, word) }?.let { n ->
            // Friends help: whoever did not ask explains, and the question comes back.
            val helper = cast.filter { it != asker }.random(random)
            return Answer(listOf(Cue(helper, "${n.word.replaceFirstChar { it.uppercase() }}? It means ${n.simple}."), repeated()), slow = true, note = n)
        }
        if (expected == null && Talk.unclear.containsMatchIn(text) || word != null && word.sure && SpokenText.words(question).any { Talk.sameWord(it, word.word) }) {
            return Answer(say(lostOnes) + repeated(), slow = true)
        }
        // A question about the scene has its answer; other words may still wake a line written for this moment.
        val asking = parts.filter { it.endsWith("?") || Gist.of(it).asks == true }
        val fact = (expected ?: asking.firstNotNullOfOrNull { facts.find(it, at) } ?: if (asking.isNotEmpty() && parts.size in 2..3) facts.find(heard, at) else null)?.let(ScriptLine::parse)
        // "And then?" is no question for anybody to think about: whoever tells the story goes on.
        val teller = if (directed && fact == null && echo == null && wantsMore.containsMatchIn(text)) scene.beats.getOrNull(at)?.lines?.firstOrNull { it.who in 'A'..'C' && it.marks.isEmpty() }?.let { cast.getOrNull(it.who - 'A') } else null
        if (teller == null && fact == null && echo == null && words.size <= 2 && pushes < 2 && Talk.open.containsMatchIn(question) && words.none { it in Talk.numbers }) {
            pushes++
            // They wait for more of it: nobody begins with something else now. "Tell us why." "Money." "And why is that?" is one why too many.
            return Answer(say(if (question.contains("why", ignoreCase = true)) more.filter { !it.contains("why", ignoreCase = true) } else more).let { it.dropLast(1) + it.last().copy(asks = LEARNER, question = settles) })
        }
        val reaction = if (teller != null) listOf(Cue(teller, pick(goingOn))) else if (fact != null) perform(fact) else if (echo != null) perform(echo.line) else say(
            when {
                Talk.andYou.containsMatchIn(text) -> aboutUs
                Talk.offer.containsMatchIn(text) || Talk.proposal.containsMatchIn(text) -> accepted
                words.size <= 6 && unsure.containsMatchIn(text) -> neither
                // "From Friday." is written down, and nobody finds it interesting.
                last?.read(heard)?.any { it is Settles } == true -> taken
                Gist.of(heard).asks == null -> if (heard.trim().endsWith("?")) accepted else neutral
                heard.trim().endsWith("?") || Gist.of(heard).asks == true -> asked
                Talk.feeling(heard) == false -> sorry
                Talk.feeling(heard) == true -> glad
                words.first() in setOf("no", "nope", "not", "never") -> noted
                words.size >= 14 -> impressed
                aboutThem.containsMatchIn(question) -> personal
                else -> neutral
            },
        )
        return if (at >= scene.beats.size) finish(reaction) else Answer(reaction + beat())
    }

    /** For a call that goes on: what was put right then is right now as well. */
    fun putRight(heard: String) {
        corrected(heard)
    }

    /** "No, I said Saturday": they are sorry, put it right, and ask once more what they have just asked. */
    private fun corrected(heard: String): Answer? {
        val q = before?.takeIf { at - beforeAt <= 2 && it !== settles && insists.containsMatchIn(heard) && settles?.read(heard).isNullOrEmpty() } ?: return null
        val said = (q.named(heard).ifEmpty { if (q.yes(heard) != null) q.read(heard) else emptyList() })
        val new = said.firstNotNullOfOrNull { it as? Settles }?.takeIf { s -> ideas[s.idea]?.details?.get(s.about)?.value.let { it != null && it != s.value } } ?: return null
        said.forEach { settle(it) }
        val what = when (q.yes(heard)) {
            true -> "so it's a yes"
            false -> "so it's a no"
            null -> new.value
        }
        return Answer(listOf(repeated("Oh, $what! Sorry, $learner. ")))
    }

    private val asksBack = HashSet<Question>()

    /** Asks what they would like, now that it is not what was on the table; a question that wants a yes or a no would only be the same one again. */
    private fun once(q: Question, before: String = ""): Cue {
        val open = matters[q.matter]?.instead?.randomOrNull(random)?.takeIf { q.yesOrNo }
        val line = (open ?: (before + q.text)).replace("{name}", learner)
        question = question(line)
        return Cue(asker, line, asks = LEARNER, question = q)
    }

    /** The last question once more: the answer settles what it would have settled the first time. */
    private fun repeated(before: String = "") = Cue(asker, before + question, asks = LEARNER, question = settles)

    /** The learner said nothing: first a kind word, then the others go on without making a fuss. */
    fun silence(times: Int): Answer = when {
        times <= 1 -> Answer(say(patient))
        else -> {
            recalled?.let(::stillHolds)
            if (at >= scene.beats.size) finish(emptyList()) else Answer(say(later) + beat())
        }
    }

    private fun finish(before: List<Cue>) = Answer(before + say(goodbyes), ends = true)

    private fun beat(): List<Cue> {
        confirming = null
        // Some lines are only for whoever said yes to a plan, and some for whoever did not.
        val played = scene.beats[at++].lines.filter(::holds).flatMap { l -> perform(l).map { it to calls.containsMatchIn(l.text) } }
        // Each moment is written so that the learner has something to say after it: to the last line that asks, or calls them. "Why should we choose you?" "No pressure at all."
        val said = played.filter { (c, _) -> c.who != null && c.text.isNotEmpty() }
        val theirs = (said.lastOrNull { (c, called) -> called || '?' in c.text } ?: said.lastOrNull { (c, _) -> orders.containsMatchIn(c.text) } ?: said.lastOrNull())?.first
        val out = played.map { (c, _) -> if (c === theirs) c.copy(asks = LEARNER) else c }
        settles?.takeIf { it.matter.isNotEmpty() }?.let {
            before = it
            beforeAt = at - 1
        }
        settles = out.lastOrNull { it.question != null }?.question
        if (!directed) out.forEach { c -> c.claims.forEach { ideas.take(it, c.who!!.id, at) } }
        theirs?.let {
            asker = it.who!!
            question = question(it.text)
        }
        return out
    }

    private fun holds(l: ScriptLine): Boolean = l.marks.all { m ->
        // Whoever has not asked for it hears the scene as it always was.
        if (m.matter == Mark.LIVELY) return@all directed == (m.kind == Mark.Kind.IF)
        val idea = ideas[m.matter]
        when (m.kind) {
            Mark.Kind.IF -> idea != null && idea.yes && (m.about.isEmpty() || idea.details[m.about] != null)
            Mark.Kind.IF_NOT -> idea == null || !idea.yes || m.about.isNotEmpty() && idea.details[m.about] == null
            else -> true
        }
    }

    private fun perform(l: ScriptLine): List<Cue> = perform(l, cast)

    private fun perform(l: ScriptLine, people: List<Person>): List<Cue> = when (l.who) {
        '!' -> listOf(Cue(null, "", Join.WITH, sound = l.text))
        '*' -> people.mapIndexed { i, p -> Cue(p, "", if (i == 0) l.join else Join.WITH, laugh = l.laugh) }
        else -> people.getOrNull(l.who - 'A')?.let { p ->
            fun marked(k: Mark.Kind) = l.marks.firstOrNull { it.kind == k }
            val known = marked(Mark.Kind.ASKS)?.takeIf { it.matter in remembered }?.let { ideas[it.matter]?.details?.get(it.about)?.value }
            val text = if (known != null) "Still $known, $learner?" else fill(l.text, people, p)
            val claims = l.marks.mapNotNull { m ->
                when (m.kind) {
                    Mark.Kind.PROPOSES -> Proposes(m.matter, matters.getValue(m.matter).what)
                    Mark.Kind.TAKES_BACK -> Proposes(m.matter, matters.getValue(m.matter).what, yes = false)
                    Mark.Kind.CLOSES -> Closes(m.matter)
                    else -> null
                }
            }
            val question = marked(Mark.Kind.ASKS)?.let { m -> matters.getValue(m.matter).asks.first { it.about == m.about } }
            if (known != null) confirming = question
            listOf(Cue(p, text, l.join, l.laugh, claims = claims, asks = if (question != null) LEARNER else null, question = question, react = marked(Mark.Kind.REACTS)?.matter, tone = if (marked(Mark.Kind.JOKE) != null) Tone.FUNNY else if (marked(Mark.Kind.GOOD) != null) Tone.GLAD else if (marked(Mark.Kind.HARD) != null) Tone.HARD else Tone.PLAIN))
        }.orEmpty()
    }

    private fun fill(text: String, people: List<Person>, speaker: Person): String = hole.replace(text) { m ->
        val k = m.groupValues[1]
        when {
            k == "name" -> learner
            k.length == 1 && k[0] in 'A'..'C' -> People.names(speaker.id, (people.getOrNull(k[0] - 'A') ?: people.first()).id)
            k.length == 3 && k[1] == '>' -> People.calls(people[k[0] - 'A'].id, people[k[2] - 'A'].id)
            k.length > 2 && k[k.length - 2] == ' ' -> (people.getOrNull(k.last() - 'A') ?: people.first()).female.let { woman ->
                when (val word = k.dropLast(2)) {
                    "she" -> if (woman) "she" else "he"
                    "her" -> if (woman) "her" else "his"
                    "him" -> if (woman) "her" else "him"
                    else -> error("unknown word $word in a scene")
                }
            }
            // "{pilot.store/one store}": what was decided about it, or these words as long as nothing was.
            '.' in k -> Clauses.fitting(text, m.range.first, ideas[k.substringBefore('.')]?.details?.get(k.substringAfter('.').substringBefore('/'))?.value ?: k.substringAfter('/'))
            '/' in k -> Clauses.fitting(text, m.range.first, k.split('/').random(random))
            else -> Clauses.fitting(text, m.range.first, chosen.getValue(k))
        }
    }

    /** Ready-made lines: A is whoever asked the question, B is one of the others. Whoever was called by name speaks first. */
    private fun say(options: List<String>): List<Cue> {
        val o = pick(options)
        val lines = o.split(" | ")
        val others = cast.filter { it != asker }.shuffled(random)
        // The letter of the first line goes to the one who was called.
        val people = called?.let { c -> if (lines.first().startsWith("B")) listOf((cast - c).random(random), c) + cast.filter { it != c } else listOf(c) + (cast - c).shuffled(random) } ?: (listOf(asker) + others)
        return lines.flatMap { perform(ScriptLine.parse(it), people.distinct()) }
    }

    private fun pick(options: List<String>): String = options.filter { it !in used }.ifEmpty { options.also { used.removeAll(it.toSet()) } }.random(random).also { used += it }

    /** The question inside a line, with the few words before it when they are needed to understand it. */
    private fun question(line: String): String = Regex("[^.!?]*\\?(?:\\s*[^.!?]{1,40}[.!?])?$").find(line)?.value?.trim() ?: line

    companion object {
        /** "{name}, your turn." "You choose, {name}!" In "I asked {name}!" somebody else is spoken to. */
        private val calls = Regex("(?:^|[.!?] )\\{name\\}[,!?]|, \\{name\\}[.!?]")

        /** "Tell us a funny story." */
        private val orders = Regex("^(?:tell|show|say|guess|choose|pick|imagine|describe|explain) ", RegexOption.IGNORE_CASE)
        private val helpless = Regex("^(?:sorry |please )?(?:(?:can|could) (?:you|somebody|someone) )?(?:please )?help(?: me)?(?: please)?$")

        /** "I want to change it", "something different now". */
        private val changing = Regex("\\b(?:want to change|like to change|(?:have|has|'ve) changed|another|different|instead|no longer|not any ?more)\\b", RegexOption.IGNORE_CASE)
        private val moved = listOf("A: Oh, that's new. Good to know.", "B: Ah, okay. We can change that.", "A: Okay, then that's different now.")
        private val WISHES = setOf("time", "more time", "more weeks", "too much", "hard", "difficult", "later", "go on")

        // Android wants the closing brace escaped too, unlike Java.
        private val hole = Regex("\\{([^\\}]+)\\}")

        /** What stands between two pieces that are the same in every call: a mark, or a name. */
        private val between = Regex("\\{[^\\}]+\\}|[.!?;:,…—]+")
        private val againLines = listOf("Good to see you again, {name}! Last time we decided something.", "Hey, {name}, we were here before, remember?", "Welcome back, {name}. Before we start, here's what we said last time.")
        private val holding = listOf("A: Good. Then we go on from there.", "B: Perfect. Where were we?", "A: Great, nothing to change then.")
        private val wantsMore = Regex("^(oh |ah |wow |okay |no )*((and |so )?(then|what then|what happened( then| next| after that)?|what did you do( then| next)?)|and|really|no way|seriously|wow|go on|tell (me|us) (more|everything)|i('m| am) listening)( please)?$")
        private val goingOn = listOf("Wait, there's more.", "Listen to this.", "I'm getting there!", "It gets better.")
        private val notHeard = listOf("A: Sorry, {name}, we didn't catch that.", "B: I think we lost you for a second, {name}.", "A: {name}, the sound went away. Say it again?")
        private val lostOnes = listOf("A: No problem, let me say it again.", "B: Me neither, sometimes. Say it again, {A}!")

        /** "I said", or a short "no, Saturday!". */
        private val insists = Regex("\\bi (?:said|meant|mean)\\b|^\\W*(?:no|not|sorry|wait|hey)\\b\\W*(?:\\w+\\W+){0,3}\\w+\\W*$", RegexOption.IGNORE_CASE)
        private val helping = listOf("A: Sure. Let me say it again.", "B: Of course, {name}. Once more.", "A: No problem, {name}. Listen.")
        private val more = listOf("B: Tell us more!", "A: Go on, {name}, we're listening.", "B: And why is that?", "A: Ooh. Why?")
// Nobody here knows the answer, and nobody pretends to.
        private val asked = listOf(
            "A: Ooh, I don't know. {B}? | B: Don't look at me!", "B: Good question. I wanted to ask that too. | A: [laugh] And nobody knows!", "A: Hmm, that depends. Let's find out together.",
            "B: I know! No, wait. I don't know. | A: [laugh] Let's find out.", "B: That's a hard one. | A: Let's come back to it.",
        )
        private val accepted = listOf("A: Yes, good idea!", "B: Sure! | A= Why not?", "A: Okay, let's do that.", "B: I like it. {A}? | A: Me too.")
        private val aboutUs = listOf("A: Me? Oh, the same as always. {B}, your turn! | B: Me? No comment.", "B: Me? I'm still thinking about it.")
        private val sorry = listOf("A: Oh no. I'm sorry, {name}. | B: That sounds hard.", "B: Oh, {name}. We're here, okay?", "A: I understand. That's not easy.")
        private val glad = listOf("B: Ha, I love that!", "A: That's great! | B= Yes!", "B: Yes! Exactly!", "A: Nice one, {name}!", "B: Aww, that's lovely.")
        private val noted = listOf("A: Okay, fair enough.", "B: Really? Okay!", "A: All right, no problem.", "B: [laugh] Honest. I like that.")
        private val impressed = listOf("A: Wow, thank you for telling us all that.", "B: You explained that really well.", "A: Now I get it. {B}, you could learn something. | B: Hey!")

        /** "I don't know yet." "Hmm, interesting." is what a machine says. */
        private val unsure = Regex("^((oh|well|hmm|um|uh|sorry|no|honestly) )*(i (really )?(don't|do not) know|(i have )?no idea|(i'm |i am )?not (really |so )?sure|who knows)\\b")
        private val neither = listOf("A: That's okay. Think about it.", "B: Me neither, {name}.", "B: That makes two of us.", "A: No problem. It's not easy to say.", "A: Fair enough. We can come back to it.")

        /** "What's the longest you've ever waited?" "Eight hours." is no opinion that somebody could share: "I was thinking the same." */
        private val aboutThem = Regex("\\b(you ever|you've|have you|did you|do you (?!think|say|want)|are you|happened to you|your (favourite|country|city|family|home|house|job|holiday|weekend|week))\\b", RegexOption.IGNORE_CASE)
        private val personal = listOf(
            "A: Oh, okay!", "B: I didn't know that about you, {name}.", "A: Ha! I like that.", "B: Really? Okay!", "A: I see. {B}, did you hear that? | B: I did!", "A: That's so you, {name}.", "B: Now I know you a little better.",
        )
        private val neutral = listOf("A: Okay, nice.", "A: Right, got it.", "B: Good answer.", "B: I was thinking the same.", "A: I see. {B}, did you hear that? | B: I did!", "B: Hmm, interesting.", "A: All right!", "B: I agree with {name}. | A: You always agree with {name}.")
        private val taken = listOf("A: Perfect.", "B: Good.", "A: Right, got it.", "A: Okay, nice.", "B: That works.", "A: All right!")
        private val invitations = listOf("What do you think, {name}?", "And you, {name}?", "How about you, {name}?", "What would you do, {name}?", "Do you agree, {name}?")
        private val patient = listOf("B: Take your time, {name}.", "A: No hurry, {name}. What do you think?", "B: {name}, are you still there?", "A: Just a few words, {name}. Anything you like.")
        private val later = listOf("B: You can tell us later. Let's go on!", "A: That's okay, {name}. Think about it. Let's go on.")
        private val goodbyes = listOf(
            "A: That was so much fun, {name}! | B= Bye, {name}! | A~ Bye! See you soon!", "A: We have to go now. Thank you, {name}! | B: Same time next week? | A~ Yes! Bye, {name}! | B= Bye!",
            "B: I don't want to go! | A: [laugh] We'll call again. You were great, {name}! | B~ Bye bye!",
        )
    }
}

/**
 * Reads what a language model writes for several people, such as "Mei: Hi! Noah: [laughs] No way!",
 * and gives each sentence to its owner as soon as it is complete.
 */
class GroupLines(private val cast: List<Person>, learner: String, heard: String = "", private val random: Random = Random.Default) {
    private val sentences = SentenceSplitter()
    private val stop = Regex("(?i)^${Regex.escape(learner)}$")
    private val answer = SpokenText.words(heard).map { it.lowercase() }
    private val said = answer.toSet()
    private var echo = false

    /** What each of them has said in this answer already: small models say goodbye twice with the same words. */
    private val before = HashSet<Pair<String, List<String>>>()

    /** Somebody on the call has the learner's name: those lines are theirs, not words put in the learner's mouth. */
    private val namesake = cast.any { it.name.equals(learner, true) || it.fullName.equals(learner, true) }

    /** A name and a colon count only where a line begins: "Be nice, Noah: it's her turn" is one person talking. "Noah: Noah: Hi" is one name too many. */
    private val tag = Regex("(?:^|\n)\\s*[*_]*(${(cast.map { it.name } + cast.map { it.fullName } + learner).distinct().sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})[*_]*\\s*:[*_]*\\s*(?:\\1[*_]*\\s*:[*_]*\\s*)*", RegexOption.IGNORE_CASE)
    private var who: Person = cast.first()
    private var last: Person? = null
    private var laughs = false

    /**
     * True once the model invented an answer for the learner: what follows is thrown away. Repeating
     * what the learner has just said is harmless, and only that line is skipped.
     */
    var overstepped = false
        private set

    fun add(chunk: String): List<Cue> = sentences.add(chunk.replace("\n", " \n ")).flatMap(::read)
    fun rest(): List<Cue> = sentences.rest()?.let(::read).orEmpty()

    private fun read(sentence: String): List<Cue> {
        val out = ArrayList<Cue>()
        var from = 0
        for (m in tag.findAll(sentence)) {
            cue(sentence.substring(from, m.range.first))?.let { out += it }
            from = m.range.last + 1
            if (!namesake && stop.matches(m.groupValues[1])) {
                val words = SpokenText.words(sentence.substring(from)).map { it.lowercase() }
                echo = words.isNotEmpty() && words.count { it in said } * 10 >= words.size * 6
                if (!echo) overstepped = true
            } else {
                echo = false
                cast.firstOrNull { it.name.equals(m.groupValues[1], true) || it.fullName.equals(m.groupValues[1], true) }?.let { who = it }
            }
        }
        cue(sentence.substring(from))?.let { out += it }
        return out
    }

    private fun cue(raw: String): Cue? {
        if (overstepped || echo) return null
        val laugh = laughter.containsMatchIn(raw)
        val text = Prompts.clean(laughter.replace(raw, " ")).first.trim()
        if (text.none { it.isLetterOrDigit() }) {
            // A laugh alone joins the next words of the same person.
            if (laugh) laughs = true
            return null
        }
        val words = SpokenText.words(text).map { it.lowercase() }
        // "No, that was everything", says the learner, and the model lets somebody else say it too. "See you next week" goes both ways.
        if (words == answer && words.size >= 4 && words.first() !in mutual || !before.add(who.id to words)) return null
        val another = last != null && last != who
        last = who
        return Cue(who, text, if (another && text.count { it == ' ' } < 5 && random.nextFloat() < 0.5f) Join.OVER else Join.AFTER, laugh || laughs).also { laughs = false }
    }

    private companion object {
        val mutual = setOf("see", "bye", "goodbye", "good", "have", "take", "thank", "thanks", "nice", "happy", "same", "talk")
        val laughter = Regex("""[\[(*]+\s*(?:\w+\s+)?(?:laugh|chuckl|giggl|snort)\w*[^\])*]{0,24}[\])*]+""", RegexOption.IGNORE_CASE)
    }
}
