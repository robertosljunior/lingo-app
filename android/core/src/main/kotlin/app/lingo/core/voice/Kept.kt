package app.lingo.core.voice

import app.lingo.core.speech.Phrasing

/** Sound that was made already, half as large as it is played. */
class Clip(val pcm: ShortArray, val rate: Int, val stretch: Float) {
    val bytes: Int get() = pcm.size * 2
    val seconds: Float get() = pcm.size / rate.toFloat()

    /** @param stretch what is left for the player at the pace that is asked for now: the same sound serves "slowly" too */
    fun chunk(stretch: Float = this.stretch) = Chunk(FloatArray(pcm.size) { pcm[it] / 32768f }, rate, stretch)

    companion object {
        fun of(parts: List<Chunk>): Clip? {
            val first = parts.firstOrNull() ?: return null
            // One line has one voice: two rates in it would be two engines, and that is never kept.
            if (parts.any { it.rate != first.rate || it.stretch != first.stretch }) return null
            val out = ShortArray(parts.sumOf { it.pcm.size })
            var at = 0
            for (p in parts) for (v in p.pcm) out[at++] = (v.coerceIn(-1f, 1f) * 32767).toInt().toShort()
            return Clip(out, first.rate, first.stretch)
        }
    }
}

/**
 * Lines that were said in this session, for who wants to hear one again. What makes two sounds different is in the name of
 * each: the engine and its revision, the person, the words that were read, how they were meant, the pace that is inside the
 * sound, whether its pauses are whole, which reading it was, and whose it is. Nothing is ever written to the disk.
 *
 * @param most bytes, all lines together: ten minutes of talk would otherwise be sixty megabytes
 */
class Kept(private val most: Int = 12 shl 20) {
    data class Name(val engine: Engine, val version: String, val person: String, val said: String, val intent: Intent, val pace: Int, val rests: Boolean, val reading: Int, val owner: Long)

    private val lines = LinkedHashMap<Name, Clip>(32, 0.75f, true)

    var bytes = 0
        private set
    var hits = 0
        private set
    var misses = 0
        private set
    val size: Int @Synchronized get() = lines.size

    @Synchronized
    fun find(n: Name): Clip? = lines[n].also { if (it == null) misses++ else hits++ }

    /** Whether it is there, for who only wants to know and does not count. */
    @Synchronized
    fun has(n: Name): Boolean = n in lines

    @Synchronized
    fun keep(n: Name, c: Clip) {
        // A line as long as a third of everything would push out all the others.
        if (c.bytes > most / 3) return
        lines.put(n, c)?.let { bytes -= it.bytes }
        bytes += c.bytes
        val old = lines.entries.iterator()
        while (bytes > most && old.hasNext()) old.next().let { e -> if (e.key != n) { bytes -= e.value.bytes; old.remove() } }
    }

    /** Another learner, another engine or another revision: what was made for the old one is not played again. */
    @Synchronized
    fun forget(which: (Name) -> Boolean = { true }) {
        val all = lines.entries.iterator()
        while (all.hasNext()) all.next().let { e -> if (which(e.key)) { bytes -= e.value.bytes; all.remove() } }
    }

    companion object {
        /** The name of what [ability] would make of [line]. Only the pace that is inside the sound counts: the rest is done by the player. */
        fun name(line: Line, ability: Ability) = Name(ability.engine, ability.version, line.person, said(line, ability), line.intent.takeIf { it in ability.intents } ?: Intent.PLAIN, Math.round(line.pace.coerceIn(ability.paces) * 100), line.pace <= ability.rests, line.reading, line.owner)

        /** What this voice is given to read: melted words only if it can say them, and slowly with a pause between two ideas if it gains by that. */
        fun said(line: Line, ability: Ability): String = (if (ability.melts) line.said else line.text).let { if (line.pace <= ability.breathes) Phrasing.paused(it) else it }
    }
}
