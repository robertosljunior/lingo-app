package app.lingo.speak.talk

import app.lingo.core.people.Person
import app.lingo.core.scenario.Join
import app.lingo.core.talk.Actor
import app.lingo.core.talk.CallClock
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.Progress
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Intent
import app.lingo.core.voice.pace
import app.lingo.speak.audio.Ambience
import app.lingo.speak.audio.Sounds
import app.lingo.speak.audio.Speaker
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Nothing is left in here and nothing will come. A closed channel does not call itself empty. */
@OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
internal val Channel<*>.spent: Boolean get() = isClosedForReceive || isEmpty

/** One person on the screen: a face that acts, a voice, and a laugh that may come on top of it. @param session another one for each call, or everybody would begin every call with the same blink */
class Seat(val person: Person, session: Int = 0) {
    val actor = Actor(person.id.hashCode(), session)
    internal val voice = Speaker()
    internal val laughter = Speaker()

    fun mouth(): Mouth {
        val a = voice.mouth()
        val b = laughter.mouth()
        return if (b.open > a.open) b else a
    }

    internal fun close() {
        voice.close()
        laughter.close()
    }
}

/** Turns a cue into sound and gives it away piece by piece, until a piece is refused. */
fun interface Voicing {
    /** @param natural as people say it when they talk, "whatcha wanna do?"; @param pace 1 is how people talk to each other */
    suspend fun say(cue: Cue, natural: Boolean, pace: Float, onChunk: (Chunk) -> Boolean)
}

/**
 * Plays what one or several people say. Each line becomes sound while the one before it is heard, so
 * nobody waits for the voices; people cut into each other, laugh together and never talk over themselves.
 */
class Stage(people: List<Person>, private val voices: Voicing, private val sounds: Sounds, private val ambience: Ambience) {
    val seats: List<Seat> = Random.nextInt().let { session -> people.map { Seat(it, session) } }
    private val speakingNow = MutableStateFlow<Set<String>>(emptySet())

    /** Who is being heard at this moment. */
    val speaking: StateFlow<Set<String>> = speakingNow

    /** When everybody's lines were asked for, heard and over, seat by seat. */
    val clock = CallClock(seats.map { it.voice })

    /** How far [person] is with the line they are saying now, by what was really heard; null when they are not saying any. */
    fun progress(person: String): Progress? = seats.indexOfFirst { it.person.id == person }.takeIf { it >= 0 }?.let(clock::progress)

    /** Set for the very first words: people greet before they talk. */
    @Volatile var greeting = false

    fun mood(m: Mood) = seats.forEach { it.actor.turn(m) }
    fun nod() = seats.random().actor.nod()
    fun hush() = seats.forEach { it.close() }

    private class Take(val cue: Cue, /** Null for what is no line. */ val time: CallClock.Entry?) {
        val parts = Channel<Chunk>(Channel.UNLIMITED)
        @Volatile var complete = false

        fun add(c: Chunk): Boolean {
            time?.made(c)
            return parts.trySend(c).isSuccess
        }

        /** Nothing else of it will come. */
        fun close() {
            time?.whole()
            complete = true
            parts.close()
        }
    }

    /** Lines of one person that follow each other are played as a single breath. */
    private class Run(val seat: Seat) {
        private val takes = Channel<Take>(Channel.UNLIMITED)
        private val sent = AtomicInteger()
        private val begun = AtomicInteger()
        @Volatile private var now: Take? = null
        @Volatile var closed = false
        lateinit var job: Job

        fun add(t: Take) {
            sent.incrementAndGet()
            takes.trySend(t)
        }

        suspend fun each(play: suspend (Take) -> Boolean) {
            for (t in takes) {
                now = t
                begun.incrementAndGet()
                if (!play(t)) return
            }
        }

        fun close() {
            closed = true
            takes.close()
        }

        /** The last sound of the run was handed over: from here on what is left to hear is known. */
        val ending: Boolean get() = closed && begun.get() == sent.get() && now?.let { it.complete && it.parts.spent } == true
    }

    /**
     * Performs [cues] until the last one is heard or [cut] says so; [onLine] is called when a line starts.
     *
     * @param pace how fast people talk to this learner; the voices do as much of it as they can by themselves
     * @param natural the voices melt what people melt, "whatcha wanna do?", while the captions show every word
     */
    suspend fun perform(cues: Flow<Cue>, pace: Float, cut: () -> Boolean, natural: Boolean = false, onLine: (Cue) -> Unit) = coroutineScope {
        val takes = Channel<Take>(Channel.UNLIMITED)
        val maker = launch {
            val written = Channel<Take>(Channel.UNLIMITED)
            launch {
                cues.collect { c -> written.send(Take(c, seats.indexOfFirst { it.person.id == c.who?.id }.takeIf { it >= 0 && c.text.isNotEmpty() }?.let(clock::ask))) }
                written.close()
            }
            for (t in written) {
                val c = t.cue
                if (takes.trySend(t).isFailure) break
                t.time?.begin()
                try {
                    if (c.who != null && c.text.isNotEmpty()) voices.say(c, natural, pace * c.intent.pace) { chunk -> !cut() && t.add(chunk) }
                } finally {
                    // Also when somebody interrupts while the voice is being made: whoever plays this line waits for its end.
                    t.close()
                }
                if (cut()) break
            }
            takes.close()
        }
        // Whoever interrupts while the next sentence is still being written does not have to wait for it.
        val guard = launch {
            while (!cut()) delay(40)
            maker.cancel()
            takes.close()
        }
        val runs = ArrayList<Run>()
        val laughs = ArrayList<Job>()
        var last: Run? = null
        var all = 0
        for (t in takes) {
            if (cut()) break
            val c = t.cue
            val seat = seats.firstOrNull { it.person.id == c.who?.id }
            if (seat == null) {
                c.sound?.let { ambience.play(it) }
                continue
            }
            val same = last
            if (c.join == Join.AFTER && !c.laugh && same != null && same.seat === seat && !same.closed && same.job.isActive) {
                same.add(t)
                continue
            }
            when (c.join) {
                Join.AFTER -> runs.onEach { it.close() }.map { it.job }.joinAll()
                Join.OVER -> last?.let { r ->
                    r.close()
                    while (r.job.isActive && !cut() && !(r.ending && r.seat.voice.left() < OVERLAP)) delay(25)
                }
                Join.WITH -> delay(30L + Random.nextLong(130))
            }
            if (cut()) break
            if (c.laugh) {
                laughs += launch { laugh(seat, cut) }
                all = if (c.join == Join.WITH) all + 1 else 1
                if (c.text.isEmpty()) {
                    // A shared laugh gets its moment before the talk goes on.
                    if (all == seats.size) delay(500)
                    continue
                }
                delay(420)
            }
            // Nobody talks over themselves.
            runs.filter { it.seat === seat }.onEach { it.close() }.map { it.job }.joinAll()
            if (cut()) break
            val run = Run(seat)
            run.add(t)
            run.job = launch { play(run, cut, onLine) }
            runs.removeAll { !it.job.isActive }
            runs += run
            last = run
        }
        runs.onEach { it.close() }.map { it.job }.joinAll()
        if (cut()) hush()
        laughs.joinAll()
        guard.cancel()
        maker.cancel()
        clock.settle()
    }

    private suspend fun CoroutineScope.play(run: Run, cut: () -> Boolean, onLine: (Cue) -> Unit) {
        val seat = run.seat
        val at = seats.indexOf(seat)
        var open = false
        var whole = false
        var before: Chunk? = null
        // Between two lines of one person there may be seconds, while the next one is thought of: nobody is speaking then.
        val silences = launch {
            var quiet = 0
            while (true) {
                delay(LOOK)
                if (!open) continue
                clock.look(at)
                quiet = if (seat.voice.left() <= 0f) quiet + 1 else 0
                val silent = quiet * LOOK >= SILENT
                if (silent == (seat.person.id in speakingNow.value)) {
                    speakingNow.update { if (silent) it - seat.person.id else it + seat.person.id }
                    seat.actor.turn(if (silent) Mood.THINKING else Mood.SPEAKING)
                }
            }
        }
        try {
            run.each { t ->
                var started = false
                for (chunk in t.parts) {
                    if (cut()) return@each false
                    // Another voice had to help out in the middle of a turn: what is on its way is heard first, then the player starts anew.
                    val b = before
                    if (open && b != null && (b.rate != chunk.rate || b.stretch != chunk.stretch)) {
                        seat.voice.finish()
                        clock.closed(at, whole = !cut())
                        if (cut()) return@each false
                        withContext(Dispatchers.IO) { seat.voice.open(chunk.rate, chunk.stretch) }
                    }
                    before = chunk
                    if (!open) {
                        withContext(Dispatchers.IO) { seat.voice.open(chunk.rate, chunk.stretch) }
                        open = true
                        seat.actor.turn(if (greeting) Mood.GREETING else Mood.SPEAKING)
                        speakingNow.update { it + seat.person.id }
                        seats.filter { it !== seat && it.person.id !in speakingNow.value }.forEach { it.actor.turn(Mood.LISTENING) }
                    }
                    if (!started) {
                        started = true
                        // The face means it when the words are heard, not when they were written.
                        seat.actor.feel(t.cue.intent)
                        onLine(t.cue)
                    }
                    t.time?.give(chunk)
                    if (!withContext(Dispatchers.IO) { seat.voice.write(chunk.pcm, chunk.says) }) return@each false
                }
                true
            }
            if (open && !cut()) seat.voice.finish() else seat.voice.close()
            whole = !cut()
        } finally {
            silences.cancel()
            clock.closed(at, whole)
            speakingNow.update { it - seat.person.id }
            seat.actor.feel(Intent.PLAIN)
            if (open) seat.actor.turn(Mood.LISTENING)
        }
    }

    private suspend fun laugh(seat: Seat, cut: () -> Boolean) {
        val l = LAUGHS[seat.person.id] ?: return
        val pcm = withContext(Dispatchers.IO) { runCatching { sounds.book.takes[l.kind]?.let { sounds.take(l.kind, (l.first + Random.nextInt(2)) % it) } }.getOrNull() } ?: return
        if (cut()) return
        val before = if (seat.person.id in speakingNow.value) Mood.SPEAKING else Mood.LISTENING
        seat.actor.turn(Mood.LAUGHING)
        try {
            val sound = FloatArray(pcm.size) { pcm[it] / 32768f * LAUGH_GAIN }
            withContext(Dispatchers.IO) { seat.laughter.open((Sounds.RATE * l.pitch).toInt()) }
            withContext(Dispatchers.IO) { seat.laughter.write(sound) }
            if (cut()) seat.laughter.close() else seat.laughter.finish()
        } finally {
            seat.actor.turn(before)
        }
    }

    /** Everybody laughs in their own way: two takes per person, tuned to their voice. */
    private class Laugh(val kind: String, val first: Int, val pitch: Float = 1f)

    companion object {
        /** Seconds of two people talking at once when somebody cuts in. */
        private const val OVERLAP = 0.42f
        private const val LAUGH_GAIN = 0.8f

        /** How often it is looked whether somebody is still heard, and after how much silence they are not, in milliseconds. */
        private const val LOOK = 60L
        private const val SILENT = 240L

        /** Sounds that only exist inside games and scenes, read before the scene starts. */
        val SCENE_SOUNDS = listOf("pop", "dig", "hurt", "levelup", "beep", "coin", "win", "zip", "chime")

        private val LAUGHS = mapOf(
            "grace" to Laugh("laugh_woman", 0), "olivia" to Laugh("laugh_woman", 2), "aoife" to Laugh("laugh_woman", 4), "priya" to Laugh("laugh_woman", 1, 0.96f), "lindiwe" to Laugh("laugh_woman", 3, 0.94f),
            "mei" to Laugh("laugh_woman", 5, 1.06f), "sofia" to Laugh("laugh_woman", 0, 1.05f), "leila" to Laugh("laugh_woman", 2, 0.92f), "elena" to Laugh("laugh_woman", 4, 0.9f), "amina" to Laugh("laugh_woman", 1, 1.05f),
            "dorothy" to Laugh("laugh_woman", 3, 0.87f), "marcus" to Laugh("laugh_man", 0), "tom" to Laugh("laugh_man", 2),
            "zoe" to Laugh("laugh_child", 0), "noah" to Laugh("laugh_child", 2, 0.95f), "lily" to Laugh("laugh_child", 4), "rohan" to Laugh("laugh_child", 1, 0.93f), "camila" to Laugh("laugh_child", 3, 1.05f),
        )
    }
}
