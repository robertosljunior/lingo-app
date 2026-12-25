package app.lingo.speak.speech

import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.talk.Names
import app.lingo.core.voice.Ability
import app.lingo.core.voice.Choice
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.HeadStart
import app.lingo.core.voice.Kept
import app.lingo.core.voice.Line
import app.lingo.core.voice.Maker
import app.lingo.core.voice.Reason
import app.lingo.core.voice.Router
import app.lingo.core.voice.Said
import app.lingo.core.voice.Speaking
import app.lingo.core.voice.Timbre
import app.lingo.core.voice.VoiceFacts
import app.lingo.speak.diagnostics.BlackBox
import java.util.concurrent.ConcurrentHashMap

/** A kind of voice with files, memory and limits of its own, for whoever wants to try it. */
interface Studio : Maker {
    /** Whether it takes memory at this moment. */
    val awake: Boolean

    /** What it can do for [person]; null when this person has no voice there. */
    fun ability(person: String): Ability?

    /** What stands in the way of it here and now, apart from what the desk knows by itself. */
    fun obstacle(line: Line): Reason?

    suspend fun wake()
    suspend fun free()

    /** Told when it has left holes three times in a row. */
    fun late() {}
}

/**
 * Who speaks on this phone: what a learner asked for in the options, what was downloaded, and what this phone turned out to be
 * able to do. Calls, lessons, reviews and words all come here, and nowhere else.
 *
 * @param wishes the kinds of voices a profile asked for, the favourite first
 * @param installed whether the files of a kind are whole and here
 * @param others kinds of voices that bring everything they need with them
 * @param spell how the words of a learner's name are written for a voice that reads letters
 */
class VoiceDesk(
    private val voices: Slot<Voices>, private val phonons: Slot<Phonons>, private val wishes: (owner: Long) -> List<Engine>, private val installed: (Engine) -> Boolean, private val others: Map<Engine, Studio> = emptyMap(), private val kept: Kept = Kept(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val spell: (name: String) -> Map<String, String> = { emptyMap() },
) {
    /** Failures of each kind since the app was opened, and how many lines in a row took longer to make than to hear. */
    private val falls = ConcurrentHashMap<Engine, Int>()
    private val late = ConcurrentHashMap<Engine, Int>()

    /** Time for each second of sound, the last lines of each kind; and what of that was known when this call began. */
    private val ratios = ConcurrentHashMap<Engine, List<Float>>()
    @Volatile private var known: Map<Engine, Float> = emptyMap()

    /** What a kind of voice usually takes on this phone: one slow line, such as the first one, says nothing. */
    private fun usually(e: Engine): Float? = ratios[e]?.takeIf { it.size >= MOST_LATE }?.sorted()?.let { it[it.size / 2] }

    /**
     * Whether anything is won by leaving a voice that is too slow for the [usual] one. What earlier calls have shown decides, and
     * not this one: nobody changes their voice twice while somebody listens. Pocket took three to six times as long as Phonon on
     * every machine of the lab (V05-07).
     */
    private fun helps(usual: Engine, slow: Engine): Boolean {
        val a = known[usual]
        val b = known[slow]
        return if (a != null && b != null) a < b else usual != Engine.POCKET
    }

    private val facts = object : VoiceFacts {
        override fun wanted(owner: Long) = wishes(owner)

        override fun obstacle(engine: Engine, line: Line): Reason? = when {
            !installed(engine) -> Reason.NOT_INSTALLED
            (falls[engine] ?: 0) >= MOST_FALLS -> Reason.RESTING
            (late[engine] ?: 0) >= MOST_LATE && helps(usual(line.person), engine) -> Reason.TOO_SLOW
            else -> others[engine]?.obstacle(line)
        }

        override fun ability(engine: Engine, person: String): Ability? = when (engine) {
            Engine.PIPER, Engine.POCKET -> Voices.ability(person)
            // It reads "didja" and "gonna" as people say them, and has a pace of its own.
            Engine.PHONON -> Timbre.CAST[person]?.let { Ability(Engine.PHONON, "phonon-31m-4f0cda7c-${it.voice}", melts = true, paces = it.paces, streams = true) }
            else -> others[engine]?.ability(person)
        }

        override fun usual(person: String): Engine = Voices.ability(person).engine
    }

    private val list = Maker { line, said, ability, wanted, onChunk -> voices.use { it.speak(person(line), if (ability.engine == Engine.POCKET) Names.written(said, written) else said, line.pace, wanted, onChunk) } }
    private val phonon = Maker { line, said, _, wanted, onChunk -> phonons.use { it.speak(Timbre.CAST.getValue(line.person), Names.written(said, written), line.pace, line.reading, wanted, onChunk) } }

    private val makers = mapOf(Engine.PIPER to list, Engine.POCKET to list, Engine.PHONON to phonon) + others.mapValues { (_, m) -> Maker { line, said, ability, wanted, onChunk -> m.make(line, Names.written(said, written), ability, wanted, onChunk) } }
    private val speaking = Speaking(
        Router(facts), facts::usual, makers, kept, clock = clock,
        failed = { engine, why ->
            if (why != Reason.TOO_SLOW) falls.merge(engine, 1, Int::plus) else {
                late[engine] = MOST_LATE
                others[engine]?.late()
            }
            BlackBox.note("a voz ${engine.title} falhou: $why")
        },
        note = { said ->
            // Whoever needs longer to make a sentence than it takes to hear it will leave holes in the next ones.
            if (!said.kept && said.seconds > 1 && said.ending == Ending.Whole) {
                if (late.compute(said.spoke) { _, n -> if (said.ratio > 0.95f) (n ?: 0) + 1 else 0 } == MOST_LATE) others[said.spoke]?.late()
                ratios.compute(said.spoke) { _, r -> (r.orEmpty() + said.ratio).takeLast(5) }
            }
            BlackBox.note(said.toString())
        },
    )

    /** How the learner's own name is written for the voices that read letters; those that read a list learn it by themselves. */
    @Volatile private var written: Map<String, String> = emptyMap()

    private fun person(line: Line): Person = People.all.first { it.id == line.person }

    /** On a phone that makes sound more slowly than it is heard, the first pieces wait for the next ones, see [HeadStart]. */
    suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Said {
        val who = choose(line).ability
        val ratio = (if (who.streams) usually(who.engine) else null) ?: return speaking.say(line, onChunk)
        val start = HeadStart(ratio, HeadStart.seconds(line.text, line.pace), onChunk)
        return speaking.say(line, start::take).also { start.rest(); if (start.needed > 0 && !it.kept) BlackBox.note("a voz esperou por %.1f s de som antes de começar".format(java.util.Locale.ROOT, start.needed)) }
    }

    /**
     * For whoever compares: this kind of voice and no other. It throws when it cannot, and nobody helps out in secret. One that may not
     * keep up with itself is heard when it has finished: what is compared is the sound, and the time is told in numbers.
     */
    suspend fun preview(engine: Engine, line: Line, onChunk: (Chunk) -> Boolean): Said {
        val only = object : VoiceFacts by facts {
            override fun wanted(owner: Long) = emptyList<Engine>()
            override fun usual(person: String) = engine
        }
        val whole = ArrayList<Chunk>()
        val said = Speaking(Router(only), only::usual, makers, kept, clock = clock, note = { BlackBox.note("prévia, $it") }).say(line) { if (engine in others) whole.add(it) else onChunk(it) }
        for (c in whole) if (!onChunk(c)) break
        return said
    }

    /** Lets go of a kind of voice before [then] takes its files away. */
    suspend fun forget(engine: Engine, then: () -> Unit) {
        if (engine == Engine.PHONON) phonons.free() else others[engine]?.free()
        kept.forget { it.engine == engine }
        then()
        changed()
    }
    fun choose(line: Line): Choice = speaking.choose(line)
    fun ready(line: Line): Boolean = speaking.ready(line)

    /**
     * Wakes what these lines need before the first of them is said, and lets go of the rest. A voice that cannot be opened is no
     * reason to stop: its turn passes to the next one when it has to speak.
     */
    suspend fun prepare(lines: List<Line>, name: String) {
        speaking.begin()
        written = spell(name)
        known = Engine.entries.mapNotNull { e -> usually(e)?.let { e to it } }.toMap()
        val by = lines.groupBy { choose(it).engine }
        val listed = by[Engine.PIPER].orEmpty() + by[Engine.POCKET].orEmpty()
        if (listed.isEmpty()) voices.free() else voices.use { v ->
            v.learn(name)
            v.prepare(listed.map(::person))
        }
        val streamed = by[Engine.PHONON].orEmpty()
        if (streamed.isEmpty()) phonons.free() else runCatching { phonons.use { p -> streamed.forEach { p.prepare(Timbre.CAST.getValue(it.person), it.pace) } } }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else BlackBox.note("vozes novas não abriram", it) }
        for ((e, studio) in others) if (by[e].isNullOrEmpty()) studio.free() else runCatching { studio.wake() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else BlackBox.note("${e.title} não abriu", it) }
    }

    val awake: Boolean get() = voices.loaded || phonons.loaded || others.values.any { it.awake }

    suspend fun free() {
        voices.free()
        phonons.free()
        others.values.forEach { it.free() }
    }

    /** Another choice in the options, or files that came or went: nothing that was made before is played again, and everybody may try anew. */
    fun changed() {
        kept.forget()
        falls.clear()
        late.clear()
        ratios.clear()
        known = emptyMap()
        speaking.begin()
    }

    private companion object {
        const val MOST_FALLS = 3
        const val MOST_LATE = 3
    }
}
