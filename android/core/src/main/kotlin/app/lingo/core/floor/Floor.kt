package app.lingo.core.floor

import app.lingo.core.voice.Intent

/** How people treat each other on a call. */
enum class Mode(val title: String) {
    CASUAL("casual"), MEETING("reunião"), PRESSURE("reunião sob pressão");

    companion object {
        /** Nobody is hard on a child, and on a grown-up only when they asked for it. */
        fun of(wanted: Mode, child: Boolean, agreed: Boolean): Mode = if (child) CASUAL else if (wanted == PRESSURE && !agreed) MEETING else wanted
    }
}

/** What somebody does when there is a chance to do something. */
enum class Act(
    /** It adds something to the talk. The others leave the floor and the facts where they are. */
    val says: Boolean = false,
    /** Heard under somebody else's words, or right after them, and over in a moment. */
    val sign: Boolean = false,
) {
    /** To do nothing is as good an answer as any other. */
    WAIT,

    /** "Mm-hmm": go on, I am listening. It agrees to nothing. */
    LISTEN(sign = true), LAUGH(sign = true), CHEER(sign = true),

    /** Approves and adds something of one's own: praise alone says nothing. */
    BUILD(says = true),

    /** Has a doubt, and says which. */
    OBJECT(says = true), ASK(says = true), ANSWER(says = true),

    /** Sums up what was decided. */
    SUM(says = true),

    /** Whoever was cut asks for a moment, whoever cut steps back, and then gets the floor that was promised. */
    HOLD, YIELD, HAND_OVER,

    /** All that is for the learner. */
    INVITE, SUPPORT, GIVE_TIME, AGAIN, CHECK, NEXT,

    /** "And in one sentence?" comes before [PRESS], which comes once at most. */
    CLARIFY, PRESS,
}

/** Something somebody would like to do. Whether they may is for the [Floor] to say. */
data class Wish(
    val who: String, val act: Act, val to: String? = null, val text: String = "", val idea: String? = null,
    /** The side of the idea it takes for granted. "We can compare costs" is about a plan that holds. */
    val yes: Boolean = true,
    val intent: Intent = Intent.PLAIN,
    /** 0 is hardly to be noticed, 1 is as much as anybody shows. */
    val strength: Float = 0.5f,
    /** A short sound of this person instead of words, and how long it lasts, in milliseconds. */
    val clip: String? = null, val lasts: Int = 0,
    /** The scene cannot go on without it. */
    val written: Boolean = false,
)

/** Why something is done, or is not. Goes into tests and counters, never on the screen. */
enum class Why {
    GAP, FINISHED, PROMISED, ASKED, WRITTEN, CLASH, HELP, QUIET, SKIPPED, AROUND, UNCLEAR, TURN_OF_THE_LEARNER,
    OFF, LEARNER_SPEAKS, COVERS, NOT_SURE_WHERE, NOT_FINISHED, TOO_SOON, ENOUGH, USED, AGAINST_THE_FACTS, NOT_ASKED, PHONE_WORKS, THINKING, NOT_THE_LEARNER, NOTHING_TO_SAY, STOPPED,
}

/**
 * What may be done, by whom, and until when. It is read again just before it is played, see [Floor.still]: what was right a second
 * ago may be wrong now.
 */
data class Move(val wish: Wish, val why: Why, val generation: Int, val turn: Int, val from: Long, val until: Long) {
    val act: Act get() = wish.act
    val who: String get() = wish.who
}

/** What happens on a call. Times are milliseconds on one clock that never goes back. */
sealed interface Event {
    val at: Long
}

/** What a line leaves behind, as far as its words say so. Nothing about the voice of anybody. */
enum class Tone { PLAIN, FUNNY, GLAD, HARD }

/**
 * Somebody begins to speak.
 * @param claims what it says about an idea, once it was heard
 * @param asks whom the line asks something
 * @param says it adds something; "let me finish" and "mm-hmm" do not
 */
data class Began(override val at: Long, val who: String, val text: String = "", val claims: List<Claim> = emptyList(), val asks: String? = null, val tone: Tone = Tone.PLAIN, val says: Boolean = true) : Event

/**
 * A pause inside what somebody is saying.
 * @param quiet how long it is
 * @param sure the pause was found in the words as well as in the sound
 * @param danger a no, a number, a name or the word that is being learned comes right after it
 */
data class Gap(override val at: Long, val quiet: Int, val sure: Boolean, val danger: Boolean) : Event

/** Somebody wants to speak, and does not wait to be asked. */
data class WantsIn(override val at: Long, val wish: Wish) : Event

/** @param clear the last word was heard; otherwise it may only have been a breath */
data class Ended(override val at: Long, val clear: Boolean = true) : Event

/** The learner touched the screen or began to speak: whatever is heard stops. */
data class LearnerTakes(override val at: Long) : Event

/** What the learner said, or did not say, as far as the app is sure of it. */
data class LearnerAnswered(override val at: Long, val reply: Reply) : Event

/** Nobody says anything. @param because of the phone, which is still working, or of the learner, who is thinking @param patience how long this learner is given */
data class Quiet(override val at: Long, val lasts: Long, val because: Because, val patience: Long) : Event {
    enum class Because { LEARNER, PHONE }
}

/** The talk goes on to something else; [item] is a name for it. */
data class Topic(override val at: Long, val item: String) : Event

data class Stopped(override val at: Long, val why: What) : Event {
    enum class What { PAUSE, ROUTE, SWITCHED_OFF, COMFORT, PROFILE, END }
}

/** What the words of the learner were. Nothing about how they sounded, and nothing about how the learner feels. */
data class Reply(
    val wants: Wants = Wants.NOTHING,
    /** False when the microphone heard the loudspeaker, a cough or a chair. */
    val theirs: Boolean = true,
    /** Heard well enough to go by it. */
    val sure: Boolean = true,
    /** It answers what was asked; null when nobody can tell. */
    val about: Boolean? = null,
    val claims: List<Claim> = emptyList(),
    /** Whom the learner asked something. */
    val asks: String? = null,
    /** What they told, by their words. A sentence that did not come out well is [Tone.HARD] as well: nobody laughs at that. */
    val tone: Tone = Tone.PLAIN,
    /** They say goodbye. */
    val leaves: Boolean = false,
) {
    enum class Wants { NOTHING, TIME, AGAIN, HELP, SKIP, OUT }
}

/** What this learner has switched on. All of it is off until somebody turns it on. */
data class Can(
    val signs: Boolean = true,
    /** Signs may be heard. Without it people only nod. */
    val sounds: Boolean = true,
    /** Two people of the call may be heard at the same time for a moment. */
    val overlap: Boolean = true,
)

/** Numbers to be tried in the laboratory and frozen before the exam. */
data class Limits(
    val signsInATurn: Int = 1,
    /** Between two signs, whoever gives them, in milliseconds. */
    val betweenSigns: Long = 8000,
    /** How many different sounds come before the same one may be heard again, and how many lines before two may begin alike. */
    val freshSounds: Int = 5, val freshOpenings: Int = 5,
    val shortestSign: Int = 150, val longestSign: Int = 560,
    /** How much of the next words a quiet sign may lie under: one word, and never one that matters, see [Gap.danger]. */
    val mayCover: Int = 250,
    /** After so many lines of the others with something to say, it is the learner's turn. */
    val invitesAfter: Int = 2,
    /** How long a permission holds. */
    val holds: Long = 200, val holdsWords: Long = 1500,
    val loudest: Float = 0.8f,
    /** Answers beside the question, before somebody asks for a straight one. */
    val aroundBefore: Int = 2,
)

/**
 * The right to speak on a group call. Everything that people of the app want to say comes by here, from a written scene, from the
 * language model or by themselves, and one of them gets it, or nobody. It knows nothing of sound or screens and has no clock and no
 * chance of its own, so the same call always takes the same way.
 *
 * What goes first: stop, the learner, what protects them, a promise, whoever was asked, what the scene needs, and last a sign.
 */
class Floor(private val people: List<String>, wanted: Mode, private val child: Boolean = false, agreed: Boolean = false, private var can: Can = Can(), val limits: Limits = Limits(), /** What was proposed and decided on this call. */ val ideas: Ledger = Ledger()) {
    var mode: Mode = Mode.of(wanted, child, agreed)
        private set

    /** Goes up whenever something makes all that was planned worthless. */
    var generation = 0
        private set
    var turn = 0
        private set

    /** Who is speaking. */
    var holder: String? = null
        private set

    /** "Let me finish this thought, then it's your turn." */
    class Promise(val by: String, val to: String, val wish: Wish, val item: String)

    var promise: Promise? = null
        private set

    private var item = ""
    private var asked: String? = null
    private var tone = Tone.PLAIN
    private var finished = false
    private var signs = 0
    private var signAt = Long.MIN_VALUE / 2
    private val sounds = ArrayDeque<String>()
    private val said = HashSet<String>()
    private val openings = ArrayDeque<String>()
    private var inARow = 0
    private var speaker: String? = null
    private var clashed = false
    private var around = 0
    private val helped = HashSet<String>()
    private val pressed = HashSet<String>()
    private val checked = HashSet<String>()

    /** What was left open because the learner wanted to go on; they may come back to it. */
    val pending: Set<String> get() = left
    private val left = LinkedHashSet<String>()

    /** @param wishes what the others would like to do now, the dearest first */
    fun on(e: Event, wishes: List<Wish> = emptyList()): List<Move> = when (e) {
        is Began -> began(e)
        is Gap -> listOf(gap(e, wishes))
        is WantsIn -> wantsIn(e)
        is Ended -> ended(e, wishes)
        is LearnerTakes -> {
            void()
            holder = LEARNER
            asked = null
            finished = false
            quiet(Why.LEARNER_SPEAKS, e.at)
        }
        is LearnerAnswered -> answered(e, wishes)
        is Quiet -> silent(e)
        is Topic -> topic(e)
        is Stopped -> stopped(e)
    }

    /** Whether [m] may still be played. */
    fun still(m: Move, now: Long): Boolean = m.generation == generation && now <= m.until && holder != LEARNER

    private fun began(e: Began): List<Move> {
        if (e.who != holder || finished) {
            turn++
            signs = 0
            clashed = false
            // Somebody who goes on after their own full stop is still one person with one thing to say.
            if (e.says && e.who != speaker) inARow++
        }
        speaker = e.who
        holder = e.who
        finished = false
        asked = e.asks
        tone = e.tone
        note(e.text)
        ideas.says(turn, e.who, e.claims)
        return emptyList()
    }

    /** The line that is being said was heard to its end. */
    fun heard() = ideas.heard(turn)

    private fun gap(e: Gap, wishes: List<Wish>): Move {
        val now = holder
        val no = when {
            !can.signs -> Why.OFF
            // While the learner speaks the others only show that they listen.
            now == null || now == LEARNER -> Why.LEARNER_SPEAKS
            !e.sure -> Why.NOT_SURE_WHERE
            e.danger -> Why.COVERS
            signs >= limits.signsInATurn -> Why.ENOUGH
            e.at - signAt < limits.betweenSigns -> Why.TOO_SOON
            else -> null
        }
        if (no != null) return wait(no, e.at)
        // Before the end nobody knows whether it is a joke, or good news.
        val fit = wishes.filter { it.act == Act.LISTEN && it.who != now && it.who in people }
        val w = fit.firstOrNull { it.clip !in sounds } ?: return wait(if (fit.isEmpty()) Why.NOTHING_TO_SAY else Why.USED, e.at)
        val room = e.quiet + if (can.overlap) limits.mayCover else 0
        return sign(w, Why.GAP, e.at, heard = w.clip != null && w.lasts in limits.shortestSign..minOf(limits.longestSign, room))
    }

    /** A sign, or a nod when it may not or cannot be heard. */
    private fun sign(w: Wish, why: Why, at: Long, heard: Boolean): Move {
        signs++
        signAt = at
        val sound = heard && can.sounds
        if (sound) {
            sounds.addLast(w.clip!!)
            while (sounds.size > limits.freshSounds) sounds.removeFirst()
        }
        return Move(if (sound) w.copy(strength = minOf(w.strength, limits.loudest)) else w.copy(clip = null, text = "", lasts = 0), why, generation, turn, at, at + limits.holds)
    }

    private fun wantsIn(e: WantsIn): List<Move> {
        val w = e.wish
        val now = holder
        val no = fits(w)
        return when {
            no != null -> quiet(no, e.at)
            // Whoever comes when the other has finished cuts nobody, and nobody has to ask for a moment.
            now == null || finished -> listOf(speak(w, Why.FINISHED, e.at))
            now == LEARNER -> quiet(Why.LEARNER_SPEAKS, e.at)
            w.who == now -> quiet(Why.NOT_ASKED, e.at)
            // One dispute at a time, and one in a turn: nobody argues about who may argue.
            clashed || promise != null -> quiet(Why.ENOUGH, e.at)
            else -> {
                clashed = true
                promise = Promise(now, w.who, w, item)
                if (!can.overlap) quiet(Why.NOT_FINISHED, e.at)
                else listOf(Move(Wish(w.who, Act.YIELD, now), Why.CLASH, generation, turn, e.at, e.at + limits.holds), Move(Wish(now, Act.HOLD, w.who, intent = Intent.SERIOUS, strength = 0.4f), Why.CLASH, generation, turn, e.at, e.at + limits.holdsWords))
            }
        }
    }

    private fun ended(e: Ended, wishes: List<Wish>): List<Move> {
        val last = holder
        if (!e.clear || last == null) return quiet(Why.NOT_FINISHED, e.at)
        // The learner has finished when it is known what they said, see [LearnerAnswered], and not when they breathe.
        if (last == LEARNER) return quiet(Why.LEARNER_SPEAKS, e.at)
        finished = true
        heard()
        return next(last, wishes, e.at)
    }

    /** Nobody speaks: who is next? */
    private fun next(last: String, wishes: List<Wish>, at: Long): List<Move> {
        // The learner has asked somebody: that comes even before a promise, which waits for one turn more.
        if (last == LEARNER && asked != null) wishes.firstOrNull { it.who == asked && it.act.says && fits(it) == null }?.let { return listOf(speak(it, Why.ASKED, at)) }
        keepPromise(last, at)?.let { return it }
        // A question for the learner is answered by the learner; a question for somebody by that person.
        if (asked == LEARNER) return listOf(signAfter(last, wishes, at) ?: wait(Why.TURN_OF_THE_LEARNER, at))
        val told = asked?.let { a -> wishes.filter { it.who == a } } ?: wishes
        val fit = told.filter { it.act.says && it.who != last }
        // What the scene needs goes before what somebody feels like saying.
        val w = (fit.filter { it.written } + fit.filter { !it.written }).firstOrNull { fits(it) == null }
        if (w != null && (w.written || inARow < limits.invitesAfter)) return listOf(speak(w, if (asked != null) Why.ASKED else if (w.written) Why.WRITTEN else Why.FINISHED, at))
        if (inARow >= limits.invitesAfter) return listOf(invite(last, wishes, at))
        signAfter(last, wishes, at)?.let { return listOf(it) }
        return quiet(fit.firstNotNullOfOrNull(::fits) ?: if (asked != null) Why.NOT_ASKED else Why.NOTHING_TO_SAY, at)
    }

    private fun keepPromise(last: String, at: Long): List<Move>? {
        val p = promise?.takeIf { it.item == item && it.to in people } ?: return null
        promise = null
        // They have had their say in the meantime.
        if (last == p.to) return null
        // What they wanted to say may have been answered meanwhile, or the plan is off: then the floor is free again.
        if (fits(p.wish) != null) return null
        val out = ArrayList<Move>()
        if (p.by in people) out += Move(Wish(p.by, Act.HAND_OVER, p.to), Why.PROMISED, generation, turn, at, at + limits.holdsWords)
        return out + speak(p.wish, Why.PROMISED, at)
    }

    /** A laugh or a cheer after the last word, never at the learner's cost. */
    private fun signAfter(last: String, wishes: List<Wish>, at: Long): Move? {
        if (!can.signs || signs >= limits.signsInATurn || at - signAt < limits.betweenSigns) return null
        fun suits(a: Act) = when (a) {
            Act.LAUGH -> tone == Tone.FUNNY && last != LEARNER
            Act.CHEER -> tone == Tone.GLAD
            else -> false
        }
        val w = wishes.firstOrNull { suits(it.act) && it.who != last && it.who in people && it.clip !in sounds } ?: return null
        return sign(w, Why.FINISHED, at, heard = w.clip != null)
    }

    private fun invite(last: String, wishes: List<Wish>, at: Long): Move {
        inARow = 0
        asked = LEARNER
        val w = wishes.firstOrNull { it.act == Act.INVITE && fits(it) == null } ?: Wish(people.firstOrNull { it != last } ?: last, Act.INVITE, LEARNER, idea = ideas.current?.id)
        return Move(w, Why.TURN_OF_THE_LEARNER, generation, turn, at, at + limits.holdsWords)
    }

    /** Why it may not be said, or null when it may. */
    private fun fits(w: Wish): Why? = when {
        w.who !in people -> Why.NOT_ASKED
        !w.written && w.text.isNotEmpty() && (w.text in said || opening(w.text) in openings) -> Why.USED
        // Something about a plan that nobody has made, or that is off, or closed.
        w.idea != null && ideas[w.idea].let { it == null || it.yes != w.yes || it.stands == Idea.Stands.CLOSED } -> Why.AGAINST_THE_FACTS
        else -> null
    }

    /** What was said is not said again, and nobody begins the way somebody has just begun: "Good idea!" "Good idea, Tom." */
    private fun note(text: String) {
        if (text.isEmpty()) return
        said += text
        openings.addLast(opening(text))
        while (openings.size > limits.freshOpenings) openings.removeFirst()
    }

    private fun opening(text: String): String = text.lowercase().takeWhile { it.isLetter() || it == ' ' || it == '\'' }.trim()

    private fun speak(w: Wish, why: Why, at: Long): Move {
        return Move(w.copy(strength = minOf(w.strength, limits.loudest)), why, generation, turn, at, at + limits.holdsWords)
    }

    private fun answered(e: LearnerAnswered, wishes: List<Wish>): List<Move> {
        val r = e.reply
        if (!r.theirs) {
            holder = null
            return quiet(Why.NOT_THE_LEARNER, e.at)
        }
        turn++
        signs = 0
        clashed = false
        holder = null
        finished = false
        tone = r.tone
        inARow = 0
        speaker = LEARNER
        asked = r.asks
        val kind = people.first()
        fun help(act: Act, why: Why) = listOf(Move(Wish(kind, act, LEARNER, intent = Intent.SUPPORT, strength = 0.4f), why, generation, turn, e.at, e.at + limits.holdsWords))
        when (r.wants) {
            Reply.Wants.OUT -> {
                leavePressure()
                return help(Act.SUPPORT, Why.HELP)
            }
            // Whoever asks for help, for time or to hear it again gets it before anything else happens, and nothing is held against them.
            Reply.Wants.TIME -> return help(Act.GIVE_TIME, Why.HELP).also { around = 0 }
            Reply.Wants.AGAIN -> return help(Act.AGAIN, Why.HELP).also { around = 0 }
            Reply.Wants.HELP -> return help(Act.SUPPORT, Why.HELP).also { around = 0 }
            Reply.Wants.SKIP -> {
                left += item
                around = 0
                return listOf(Move(Wish(kind, Act.NEXT, LEARNER), Why.SKIPPED, generation, turn, e.at, e.at + limits.holdsWords))
            }
            Reply.Wants.NOTHING -> Unit
        }
        // Asked for once more, and only once: whoever is never heard well has to get on as well.
        if (!r.sure && checked.add(item)) return help(Act.CHECK, Why.UNCLEAR)
        r.claims.forEach { ideas.take(it, LEARNER, turn) }
        if (r.tone == Tone.HARD) return help(Act.SUPPORT, Why.HELP)
        // What was not heard well is never held against anybody.
        if (r.about == false && r.sure) {
            around++
            if (mode == Mode.PRESSURE) {
                if (around < limits.aroundBefore) return listOf(Move(Wish(kind, Act.CLARIFY, LEARNER, intent = Intent.CURIOUS, strength = 0.3f), Why.AROUND, generation, turn, e.at, e.at + limits.holdsWords))
                if (pressed.add(item)) return listOf(Move(Wish(kind, Act.PRESS, LEARNER, intent = Intent.SERIOUS, strength = 0.5f), Why.AROUND, generation, turn, e.at, e.at + limits.holdsWords))
            }
        } else if (r.about == true) {
            around = 0
            left -= item
        }
        finished = true
        return next(LEARNER, wishes, e.at)
    }

    private fun silent(e: Quiet): List<Move> = when {
        // A slow phone, a slow voice or a slow ear is never the learner's fault.
        e.because == Quiet.Because.PHONE -> quiet(Why.PHONE_WORKS, e.at)
        e.lasts < e.patience -> quiet(Why.THINKING, e.at)
        helped.add(item) -> listOf(Move(Wish(people.first(), Act.GIVE_TIME, LEARNER, intent = Intent.SUPPORT, strength = 0.3f), Why.QUIET, generation, turn, e.at, e.at + limits.holdsWords))
        else -> quiet(Why.THINKING, e.at)
    }

    private fun topic(e: Topic): List<Move> {
        if (e.item == item) return emptyList()
        item = e.item
        promise = null
        around = 0
        return emptyList()
    }

    private fun stopped(e: Stopped): List<Move> {
        void()
        holder = null
        finished = false
        when (e.why) {
            Stopped.What.PAUSE, Stopped.What.ROUTE -> Unit
            Stopped.What.COMFORT -> leavePressure()
            Stopped.What.SWITCHED_OFF -> {
                can = Can(signs = false, sounds = false, overlap = false)
                promise = null
            }
            Stopped.What.PROFILE, Stopped.What.END -> promise = null
        }
        return quiet(Why.STOPPED, e.at)
    }

    private fun leavePressure() {
        if (mode == Mode.PRESSURE) mode = Mode.MEETING
        void()
        around = 0
    }

    private fun void() {
        generation++
        ideas.cut()
    }

    private fun wait(why: Why, at: Long) = Move(Wish(holder ?: people.first(), Act.WAIT), why, generation, turn, at, at)
    private fun quiet(why: Why, at: Long) = listOf(wait(why, at))
}
