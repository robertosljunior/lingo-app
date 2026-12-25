package app.lingo.core.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What has to be known at the moment of a line. It is asked every time: memory, files and options change during a call. */
interface VoiceFacts {
    /** What this learner asked for instead of the usual voices, the favourite first. */
    fun wanted(owner: Long): List<Engine>

    /** What stands in the way of [engine] here and now, in this order: files, phone, memory, speed, rest, the part of the app. */
    fun obstacle(engine: Engine, line: Line): Reason?

    /** What the voice of [person] can do with [engine]; null when this person has none there. */
    fun ability(engine: Engine, person: String): Ability?

    /** Who speaks for this person when nothing else was asked for, and when nothing else works. */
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

/** Who speaks a line, and why it is not who was asked for. @param passed everybody who was wished for more, and what was in the way */
class Choice(val ability: Ability, val asked: Engine, val because: Reason?, val passed: Map<Engine, Reason> = emptyMap()) {
    val engine: Engine get() = ability.engine
}

/**
 * The one place where it is decided who speaks. The wish of the learner first, then the files, the phone, the voice of this
 * person, and what the line is for: if any of them says no, the next wish is looked at, and at the end the usual voice speaks. Why
 * it was not the favourite is kept.
 */
class Router(private val facts: VoiceFacts) {
    /** @param tired engines that failed for this person in this call, and why */
    fun choose(line: Line, tired: Map<Engine, Reason> = emptyMap()): Choice {
        val usual = facts.usual(line.person)
        val wishes = facts.wanted(line.owner).filter { it != usual }
        val passed = LinkedHashMap<Engine, Reason>()
        for (e in wishes) {
            val reason = tired[e] ?: facts.obstacle(e, line)
            val ability = if (reason == null) facts.ability(e, line.person) else null
            if (ability != null) return Choice(ability, wishes.first(), passed.values.firstOrNull(), passed)
            passed[e] = reason ?: Reason.NO_VOICE
        }
        return Choice(checkNotNull(facts.ability(usual, line.person)) { "${line.person} has no voice" }, wishes.firstOrNull() ?: usual, passed.values.firstOrNull(), passed)
    }
}

/**
 * Says lines with whoever the [router] names, keeps what was said, and helps out with the next voice when one fails before anybody
 * has heard anything. After the first sound nobody begins again: half a sentence twice, in two voices, is worse than half a sentence.
 *
 * @param usual who speaks for a person when everything else fails
 * @param patience how long a voice that somebody asked for may take to its first sound, in milliseconds
 * @param failed told about every failure of such a voice; each has a guard of its own
 * @param cold whether this kind of voice has to be opened before it can speak
 */
class Speaking(
    private val router: Router, private val usual: (String) -> Engine, private val makers: Map<Engine, Maker>, private val kept: Kept,
    private val patience: (Engine) -> Long = { 6000 }, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val failed: (Engine, Reason) -> Unit = { _, _ -> }, private val note: (Said) -> Unit = {},
    private val cold: (Engine) -> Boolean = { false },
) {
    private val tired = HashMap<String, Map<Engine, Reason>>()

    /**
     * A new call, lesson or switch: whoever failed may be asked again. Who speaks for whom is settled here for all of it, by one line
     * of everybody: a voice that had no room at the beginning does not come in later, when some other app has been closed.
     */
    @Synchronized
    fun begin(lines: List<Line> = emptyList()) {
        tired.clear()
        for (l in lines) router.choose(l).passed.let { if (it.isNotEmpty()) tired[l.person] = tired[l.person].orEmpty() + it }
    }

    /** For the rest of this call nobody of [people] speaks with [engine], because of [why]. */
    @Synchronized
    fun tire(people: List<String>, engine: Engine, why: Reason) {
        for (p in people) tired[p] = tired[p].orEmpty() + (engine to why)
    }

    /** Within one call a person keeps the voice they have: after a failure they stay with the one that helped out. */
    fun choose(line: Line): Choice = router.choose(line, synchronized(this) { tired[line.person].orEmpty() })

    /** Whether this line can be heard at once. */
    fun ready(line: Line): Boolean = kept.has(Kept.name(line, choose(line).ability))

    suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Said {
        val began = clock()
        while (true) {
            val c = choose(line)
            val name = Kept.name(line, c.ability)
            kept.find(name)?.let { clip ->
                val went = onChunk(clip.chunk(c.ability.left(line.pace)).from(Origin(c.engine, kept = true)))
                return Said(c.asked, c.engine, c.because, c.ability.version, true, if (went) Ending.Whole else Ending.Stopped, clock() - began, clock() - began, clip.seconds, c.mood(line)).also(note)
            }
            val last = c.engine == usual(line.person)
            val said = attempt(line, c, name, began, last, onChunk).also(note)
            val end = said.ending as? Ending.Failed ?: return said
            if (last) return said
            val why = if (end.why == LATE) Reason.TOO_SLOW else Reason.RESTING
            failed(c.engine, why)
            synchronized(this) { tired[line.person] = tired[line.person].orEmpty() + (c.engine to why) }
            if (end.heard) return said
            // Nothing was heard yet: the next one says it. Each is asked once, and the usual voice is the last.
        }
    }

    private suspend fun attempt(line: Line, c: Choice, name: Kept.Name, began: Long, last: Boolean, onChunk: (Chunk) -> Boolean): Said {
        val parts = ArrayList<Chunk>()
        val by = Origin(c.engine, cold = cold(c.engine))
        var first = -1L
        var stopped = false
        var late = false
        var broken: String? = null
        // Set by the clock of the patience, read by the engine between two pieces.
        val sounded = CompletableDeferred<Unit>()
        // Whoever interrupts or hangs up cancels who asked for this line, also while its first pieces are kept back and nobody is offered any.
        val asked = currentCoroutineContext()[Job]
        fun wanted() = asked?.isActive != false && !stopped && !late && broken == null
        val ending = try {
            coroutineScope {
                val watch: Job? = if (!last) launch {
                    delay(patience(c.engine))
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
                                onChunk(chunk.from(by)).also { if (!it) stopped = true }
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
            // Also when there is no memory left for it: the call goes on with another voice. Behind the usual one there is nobody.
            if (last) throw e
            Ending.Failed(e.javaClass.simpleName + (e.message?.let { ": ${it.take(80)}" } ?: ""), parts.isNotEmpty())
        }
        val clip = Clip.of(parts)
        if (ending == Ending.Whole && clip != null) kept.keep(name, clip)
        return Said(c.asked, c.engine, c.because, c.ability.version, false, ending, first.coerceAtLeast(0), clock() - began, clip?.seconds ?: 0f, c.mood(line))
    }

    private fun Choice.mood(line: Line) = line.intent.takeIf { it in ability.intents }

    private companion object {
        const val LATE = "no sound in time"

        /** Under this nobody hears anything, about -70 dB. */
        const val SILENCE = 0.0003f
    }
}
