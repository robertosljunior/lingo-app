package app.lingo.speak.talk

import app.lingo.core.floor.Act
import app.lingo.core.floor.Breaths
import app.lingo.core.floor.Clauses
import app.lingo.core.floor.Murmur
import app.lingo.core.people.People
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
import kotlinx.coroutines.async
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

    /** "Mm-hmm", while somebody else is speaking. */
    internal val aside = Speaker()

    /** What is heard from [aside] is said with closed lips. */
    @Volatile internal var hums = false

    fun mouth(): Mouth {
        val a = voice.mouth()
        val b = laughter.mouth().let { b -> if (hums) b else aside.mouth().let { c -> if (c.open > b.open) c else b } }
        return if (b.open > a.open) b else a
    }

    internal fun close() {
        voice.close()
        laughter.close()
        aside.close()
    }
}

/** Turns a cue into sound and gives it away piece by piece, until a piece is refused. */
fun interface Voicing {
    /** @param natural as people say it when they talk, "whatcha wanna do?"; @param pace 1 is how people talk to each other */
    suspend fun say(cue: Cue, natural: Boolean, pace: Float, onChunk: (Chunk) -> Boolean)
}

/** A short sound at [Quietly.RATE] samples a second. @param says its words, as they are written */
class Small(val pcm: FloatArray, val says: String = "") {
    /** "Mm-hmm": nobody opens the mouth for it. */
    val hums: Boolean get() = says.startsWith("Mm") || says.startsWith("Hm")
}

/** The short sounds by name, or null when one is not there. */
fun interface Quietly {
    suspend fun sound(name: String): Small?

    companion object {
        const val RATE = 24_000
    }
}

/** What became of the signs that somebody who listens was going to give. For the technical record: numbers, and no words. */
class Signs {
    internal val planned = AtomicInteger()
    internal val placed = AtomicInteger()
    internal val heard = AtomicInteger()
    override fun toString() = "$planned sinais previstos, $placed numa pausa, $heard com som"
}

/**
 * Plays what one or several people say. Each line becomes sound while the one before it is heard, so
 * nobody waits for the voices; people cut into each other, laugh together and never talk over themselves.
 */
class Stage(people: List<Person>, private val voices: Voicing, private val sounds: Sounds, private val ambience: Ambience, /** The short sounds of whoever listens, by name. */ private val quiet: Quietly = Quietly { null }) {
    val seats: List<Seat> = Random.nextInt().let { session -> people.map { Seat(it, session) } }
    private val speakingNow = MutableStateFlow<Set<String>>(emptySet())

    /** Who is being heard at this moment. */
    val speaking: StateFlow<Set<String>> = speakingNow

    /** When everybody's lines were asked for, heard and over, seat by seat. */
    val clock = CallClock(seats.map { it.voice })

    /** How far [person] is with the line they are saying now, by what was really heard; null when they are not saying any. */
    fun progress(person: String): Progress? = seats.indexOfFirst { it.person.id == person }.takeIf { it >= 0 }?.let(clock::progress)

    val signs = Signs()

    /** Told when somebody who listens begins to make a sound, and with null when there was time to read it. */
    @Volatile var murmured: (Person, String?) -> Unit = { _, _ -> }

    /** They look at each other when they speak to each other: only on a call that somebody wants like that. */
    @Volatile var lively = false

    /** Set for the very first words: people greet before they talk. */
    @Volatile var greeting = false

    fun mood(m: Mood) = seats.forEach { it.actor.turn(m) }
    fun nod() = seats.random().actor.nod()
    fun hush() = seats.forEach { it.close() }

    private class Take(val cue: Cue, /** Null for what is no line. */ val time: CallClock.Entry?) {
        val parts = Channel<Chunk>(Channel.UNLIMITED)

        /** Where this line breathes, when somebody waits for that: known when the sound is made, long before it is heard. */
        val breaths = cue.murmur?.let { Breaths(Clauses.letters(cue.text)) }
        @Volatile var complete = false

        fun add(c: Chunk): Boolean {
            time?.made(c)
            breaths?.add(c)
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
            // A nod, or a cheer when somebody has finished: over in a moment, and nobody waits for it.
            if (c.text.isEmpty() && !c.laugh || c.clip != null) {
                runs.onEach { it.close() }.map { it.job }.joinAll()
                if (cut()) break
                laughs += launch { aside(seat, c.clip?.let { quiet.sound(it) }, 1f, cut) }
                delay(AFTER_A_SIGN)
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
        val murmurs = ArrayList<Job>()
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
                var said = 0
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
                        // Somebody touched the screen while the player was being opened: there was nothing to close then, and now there is.
                        if (cut()) return@each false
                        seat.actor.turn(if (greeting) Mood.GREETING else Mood.SPEAKING)
                        speakingNow.update { it + seat.person.id }
                        seats.filter { it !== seat && it.person.id !in speakingNow.value }.forEach { it.actor.turn(Mood.LISTENING) }
                    }
                    if (!started) {
                        started = true
                        // The face means it when the words are heard, not when they were written.
                        seat.actor.feel(t.cue.intent)
                        if (lively) spokenTo(t.cue, seat)?.let { at -> spot(at).let { (x, y) -> spot(seat).let { (a, b) -> seat.actor.glance((x - a) * ASIDE, (b - y) * ASIDE) } } }
                        onLine(t.cue)
                        t.cue.murmur?.let { m -> murmurs += launch { murmur(m, t.breaths!!, seat, t.time?.number ?: -1, cut) } }
                    }
                    t.time?.give(chunk)
                    // The one who gives way gets quieter with every word.
                    val pcm = if (t.cue.act == Act.YIELD) chunk.pcm.fading(said, chunk.rate) else chunk.pcm
                    said += chunk.pcm.size
                    if (!withContext(Dispatchers.IO) { seat.voice.write(pcm, chunk.says) }) return@each false
                }
                true
            }
            if (open && !cut()) seat.voice.finish() else seat.voice.close()
            whole = !cut()
        } finally {
            silences.cancel()
            murmurs.forEach { it.cancel() }
            clock.closed(at, whole)
            speakingNow.update { it - seat.person.id }
            seat.actor.feel(Intent.PLAIN)
            if (open) seat.actor.turn(Mood.LISTENING)
        }
    }

    /**
     * Somebody who listens does what the plan allows them in a pause of what [speaker] is saying, if the sound has a pause there and there
     * is still time to meet it. Otherwise they nod: a sound in the wrong place is worse than none.
     */
    private suspend fun murmur(m: Murmur, breaths: Breaths, speaker: Seat, line: Int, cut: () -> Boolean) = coroutineScope {
        val who = seats.firstOrNull { it.person.id == m.who.id } ?: return@coroutineScope
        signs.planned.incrementAndGet()
        // Read before it is wanted: one that comes late would lie over the next words.
        val sound = async { m.clip?.let { quiet.sound(it) } }
        while (!cut()) {
            val p = progress(speaker.person.id)
            // Nothing of it has reached the loudspeaker yet, or the line before is still being heard.
            if (p == null || p.line < line) {
                delay(LOOK / 2)
                continue
            }
            if (p.line > line) break
            val b = breaths.behind(m.after, p.whole)
            if (b == null && !p.whole) {
                delay(LOOK)
                continue
            }
            // Their own player needs a moment as well: they begin so much earlier.
            val wait = if (b == null) 0 else b.from + INTO_THE_PAUSE - p.heard - p.delay
            if (b != null && wait > LOOK) {
                delay((wait - LOOK / 2).coerceAtMost(LOOK * 4))
                continue
            }
            val fits = b != null && wait > -b.lasts / 3 && m.lasts <= b.lasts + m.covers && who.person.id !in speakingNow.value
            if (fits) signs.placed.incrementAndGet()
            aside(who, if (fits && sound.isCompleted) sound.await() else null, SOFTLY, cut)
            break
        }
        sound.cancel()
    }

    /** A short sound of [seat], under whatever is being said, and a nod with it. */
    private suspend fun aside(seat: Seat, sound: Small?, gain: Float, cut: () -> Boolean) {
        seat.actor.nod()
        if (sound == null || cut()) return
        val pcm = sound.pcm
        seat.hums = sound.hums
        signs.heard.incrementAndGet()
        val soft = FloatArray(pcm.size) { i -> pcm[i] * gain * minOf(1f, i / FADE, (pcm.size - 1 - i) / FADE) }
        var over = false
        try {
            withContext(Dispatchers.IO) {
                seat.aside.open(Quietly.RATE)
                if (!cut()) seat.aside.write(soft)
            }
            if (cut()) return
            if (sound.says.isNotEmpty()) murmured(seat.person, sound.says)
            if (cut()) seat.aside.close() else seat.aside.finish()
            over = true
            if (!cut()) delay(TO_READ)
        } finally {
            // When the turn of the learner begins the microphone hears nobody but the learner.
            if (!over) seat.aside.close()
            murmured(seat.person, null)
        }
    }

    /** Whom a line is said to, when it is said to somebody on the screen: "Let me finish, Ana", "Beto, go ahead". */
    private fun spokenTo(c: Cue, from: Seat): Seat? = seats.filter { it !== from }.firstOrNull { s -> People.names(from.person.id, s.person.id).let { n -> c.text.startsWith("$n,") || c.text.contains(", $n") } }

    /** Where somebody sits in the picture of a group: two side by side, the third below the first. */
    private fun spot(s: Seat): Pair<Int, Int> = seats.indexOf(s).let { it % 2 to it / 2 }

    /** Down to a third of the voice within a second, evenly, however the voice cuts its sound into pieces. @param from samples before this piece */
    private fun FloatArray.fading(from: Int, rate: Int) = FloatArray(size) { this[it] * (0.85f - 0.55f * minOf(1f, (from + it).toFloat() / rate)) }

    private suspend fun laugh(seat: Seat, cut: () -> Boolean) {
        val l = LAUGHS[seat.person.id] ?: return
        val pcm = withContext(Dispatchers.IO) { runCatching { sounds.book.takes[l.kind]?.let { sounds.take(l.kind, (l.first + Random.nextInt(2)) % it) } }.getOrNull() } ?: return
        if (cut()) return
        val before = if (seat.person.id in speakingNow.value) Mood.SPEAKING else Mood.LISTENING
        seat.actor.turn(Mood.LAUGHING)
        try {
            val sound = FloatArray(pcm.size) { pcm[it] / 32768f * LAUGH_GAIN }
            withContext(Dispatchers.IO) { seat.laughter.open((Sounds.RATE * l.pitch).toInt()) }
            if (!cut()) withContext(Dispatchers.IO) { seat.laughter.write(sound) }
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

        /** A murmur begins so far into the pause, and is 9 dB softer than who speaks. */
        private const val INTO_THE_PAUSE = 40
        private const val SOFTLY = 0.355f
        private const val FADE = 0.012f * Quietly.RATE
        private const val AFTER_A_SIGN = 260L

        /** So long the words of a sign stay after its sound, in milliseconds. */
        private const val TO_READ = 700L

        /** How far the eyes go to look at a neighbour. */
        private const val ASIDE = 0.7f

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
