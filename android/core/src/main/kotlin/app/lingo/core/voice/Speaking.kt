package app.lingo.core.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What has to be known at the moment of a line. It is asked every time: memory, files and options change during a call. */
interface VoiceFacts {
    /** The learner has turned the experiment on. */
    fun wanted(owner: Long): Boolean

    /** What stands in the way of the experiment here and now, in this order: files, phone, memory, speed, rest. */
    fun obstacle(line: Line): Reason?

    /** What the voice of [person] can do with [engine]; null when there is none that passed. */
    fun ability(engine: Engine, person: String): Ability?

    /** Who speaks for this person when nothing else was asked for. */
    fun usual(person: String): Engine
}

/** Makes the sound of a line. Throws when it cannot. */
fun interface Maker {
    /**
     * @param said what to read, see [Kept.said]
     * @param wanted false as soon as nobody waits for this any more: looked at as often as possible, between two pieces and before the first
     * @param onChunk takes the sound piece by piece, and returns false to stop
     */
    suspend fun make(line: Line, said: String, ability: Ability, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean)
}

/** Who speaks a line, and why it is not who was asked for. */
class Choice(val ability: Ability, val asked: Engine, val because: Reason?) {
    val engine: Engine get() = ability.engine
}

/**
 * The one place where it is decided who speaks. The wish of the learner first, then the files, the phone, the voice of this
 * person, and what the line is for: if any of them says no, the usual voice speaks and the reason is kept.
 */
class Router(private val facts: VoiceFacts) {
    fun choose(line: Line): Choice {
        val usual = checkNotNull(facts.ability(facts.usual(line.person), line.person)) { "${line.person} has no voice" }
        if (!facts.wanted(line.owner)) return Choice(usual, usual.engine, null)
        val reason = facts.obstacle(line)
        val ability = facts.ability(Engine.QWEN, line.person)
        return if (reason != null) Choice(usual, Engine.QWEN, reason) else if (ability == null) Choice(usual, Engine.QWEN, Reason.NO_VOICE) else Choice(ability, Engine.QWEN, null)
    }
}

/**
 * Says lines with whoever the [router] names, keeps what was said, and helps out once with the usual voice when the
 * experiment fails before anybody has heard anything. After the first sound nobody begins again: half a sentence twice, in
 * two voices, is worse than half a sentence.
 *
 * @param patience how long the experiment may take to its first sound, in milliseconds
 * @param failed told about every failure of the experiment, which has a guard of its own
 */
class Speaking(
    private val router: Router, private val usual: (String) -> Ability, private val makers: Map<Engine, Maker>, private val kept: Kept,
    private val patience: Long = 6000, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val failed: (Reason) -> Unit = {}, private val note: (Said) -> Unit = {},
) {
    private val turned = HashMap<String, Reason>()

    /** A new call, lesson or switch: whoever had to help out may be asked again. */
    @Synchronized
    fun begin() = turned.clear()

    /** Within one call a person keeps the voice they have: after a failure they stay with the usual one. */
    @Synchronized
    private fun choice(line: Line): Choice {
        val c = router.choose(line)
        val why = turned[line.person] ?: return c
        return if (c.engine == Engine.QWEN) Choice(usual(line.person), Engine.QWEN, why) else c
    }

    /** What would be done with the pace and the melted words, for who has to prepare the player or the screen. */
    fun choose(line: Line): Choice = choice(line)

    /** Whether this line can be heard at once. */
    fun ready(line: Line): Boolean = kept.has(Kept.name(line, choice(line).ability))

    suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Said {
        val c = choice(line)
        val began = clock()
        val name = Kept.name(line, c.ability)
        kept.find(name)?.let { clip ->
            val went = onChunk(clip.chunk())
            return Said(c.asked, c.engine, c.because, c.ability.version, true, if (went) Ending.Whole else Ending.Stopped, clock() - began, clock() - began, clip.seconds).also(note)
        }
        val first = attempt(line, c, name, began, onChunk)
        val end = first.ending
        if (end !is Ending.Failed || c.engine != Engine.QWEN) return first.also(note)
        failed(if (end.why == LATE) Reason.TOO_SLOW else Reason.RESTING)
        synchronized(this) { turned[line.person] = if (end.why == LATE) Reason.TOO_SLOW else Reason.RESTING }
        note(first)
        if (end.heard) return first
        // Nothing was heard yet: the usual voice says it, once.
        val help = Choice(usual(line.person), Engine.QWEN, if (end.why == LATE) Reason.TOO_SLOW else Reason.RESTING)
        val again = Kept.name(line, help.ability)
        kept.find(again)?.let { clip ->
            val went = onChunk(clip.chunk())
            return Said(Engine.QWEN, help.engine, help.because, help.ability.version, true, if (went) Ending.Whole else Ending.Stopped, clock() - began, clock() - began, clip.seconds).also(note)
        }
        return attempt(line, help, again, began, onChunk).also(note)
    }

    private suspend fun attempt(line: Line, c: Choice, name: Kept.Name, began: Long, onChunk: (Chunk) -> Boolean): Said {
        val parts = ArrayList<Chunk>()
        var first = -1L
        var stopped = false
        var late = false
        var broken: String? = null
        // Set by the clock of the patience, read by the engine between two pieces.
        val sounded = CompletableDeferred<Unit>()
        fun wanted() = !stopped && !late && broken == null
        val ending = try {
            coroutineScope {
                val watch: Job? = if (c.engine == Engine.QWEN) launch {
                    delay(patience)
                    if (!sounded.isCompleted) late = true
                } else null
                try {
                    checkNotNull(makers[c.engine]) { "nobody makes ${c.engine}" }.make(line, Kept.said(line, c.ability), c.ability, ::wanted) { chunk ->
                        when {
                            !wanted() -> false
                            chunk.pcm.isEmpty() -> true
                            // What is no number would be a bang in the ears.
                            chunk.pcm.any { !it.isFinite() } -> false.also { broken = "sound that is no number" }
                            else -> {
                                if (first < 0) {
                                    first = clock() - began
                                    sounded.complete(Unit)
                                }
                                parts += chunk
                                onChunk(chunk).also { if (!it) stopped = true }
                            }
                        }
                    }
                } finally {
                    watch?.cancel()
                }
            }
            val silent = parts.isNotEmpty() && parts.all { p -> p.pcm.all { kotlin.math.abs(it) < SILENCE } }
            when {
                stopped -> Ending.Stopped
                broken != null -> Ending.Failed(broken!!, parts.isNotEmpty())
                late && parts.isEmpty() -> Ending.Failed(LATE, false)
                // Something was to be said, and nothing came: the learner would wait for it for ever.
                parts.isEmpty() && line.text.any(Char::isLetterOrDigit) -> Ending.Failed("no sound", false)
                silent -> Ending.Failed("only silence", false)
                else -> Ending.Whole
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // An OutOfMemoryError of the experiment is a failure like any other: the call goes on with the usual voice.
            if (c.engine != Engine.QWEN) throw e
            Ending.Failed(e.javaClass.simpleName + (e.message?.let { ": ${it.take(80)}" } ?: ""), parts.isNotEmpty())
        }
        val clip = Clip.of(parts)
        if (ending == Ending.Whole && clip != null) kept.keep(name, clip)
        return Said(c.asked, c.engine, c.because, c.ability.version, false, ending, first.coerceAtLeast(0), clock() - began, clip?.seconds ?: 0f)
    }

    private companion object {
        const val LATE = "no sound in time"

        /** Under this nobody hears anything, about -70 dB. */
        const val SILENCE = 0.0003f
    }
}
