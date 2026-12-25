package app.lingo.core.voice

import app.lingo.core.talk.Spoken

/** Who can turn a line into sound on this phone. All of them work without a network. */
enum class Engine(val title: String) {
    /** Reads a list of words with their sounds; a voice for each accent of the islands and of America. */
    PIPER("Piper"),

    /** Reads letters and sounds like a recording of ten seconds. */
    POCKET("Pocket TTS"),

    /** Reads letters, 80 ms at a time: the first sound is there before the sentence is finished. */
    PHONON("Phonon"),

    /** The experiment of the options: large, slow on most phones, and only when somebody asked for it. */
    QWEN("Qwen3-TTS"),
}

/** What a line is said for. It decides who may say it and how long one may wait, never what is said. */
enum class Purpose(val title: String) {
    CALL("ligação"), GROUP("ligação em grupo"), LESSON("aula"), REVIEW("revisão"), WORD("palavra"), PREVIEW("prévia")
}

/**
 * One thing to be said, with everything that changes how it sounds. The learner's own voice never comes this way: hearing
 * oneself is playing a recording, see Booth.playMine.
 *
 * @param person who says it, by id
 * @param text what the screen shows, and what is kept, copied and read aloud by the phone
 * @param said what the voice reads when that is not the same: "whatcha wanna do?" under "What do you want to do?"
 * @param pace 1 is how people talk to each other; the learner's own speed and "slowly" are in here, and nowhere else
 * @param intent how it is meant; a voice that cannot show it says it plainly
 * @param reading which reading of the same words this is. The same number gives the same sound again, as somebody who asked to
 * hear it again expects; another number may be said a little differently, as people do
 * @param owner the profile it is said to, so that nothing of one learner is played to another
 * @param pauses somebody else is going to say "mm-hmm" in one of its pauses, so they are left as long as the voice makes them
 */
data class Line(
    val person: String, val text: String, val said: String = text, val pace: Float = 1f, val intent: Intent = Intent.PLAIN, val purpose: Purpose = Purpose.CALL, val reading: Int = 0, val owner: Long = 0, val pauses: Boolean = false,
) {
    init {
        require(pace in 0.4f..1.6f) { "nobody speaks at $pace" }
    }
}

/** What a voice of an engine can do. Only what was tried with that very voice is listed. */
class Ability(
    val engine: Engine,
    /** Name and revision of the network and of the voice: another one is another sound. */
    val version: String,
    /** Says "didja" as people do. The voices that read letters make something else of it, and get the full words. */
    val melts: Boolean = false,
    /** The paces it can take by itself; the player has to do the rest. */
    val paces: ClosedFloatingPointRange<Float> = 1f..1f,
    /** The first sound comes while the rest is still being made. */
    val streams: Boolean = false,
    /** What it can show besides [Intent.PLAIN], confirmed by people who listened. */
    val intents: Set<Intent> = emptySet(),
    /** At this pace and slower the pauses in it are as long as the voice makes them, which is another sound. Zero: never. */
    val rests: Float = 0f,
    /** At this pace and slower it pauses between two ideas, see Phrasing. Zero: never, because it loses a word or itself by that. */
    val breathes: Float = 0f,
    /** The app cuts its pauses short, as it always did: only where a line asks for them, or at the pace of [rests], they stay whole. */
    val shortens: Boolean = false,
) {
    /** Whether the pauses of [line] stay as the voice makes them: that is another sound. */
    fun wholePauses(line: Line): Boolean = shortens && (line.pauses || line.pace <= rests)

    /** How much of [pace] is left for the player, which stretches what is ready: 1 is nothing. */
    fun left(pace: Float): Float = pace / pace.coerceIn(paces)
}

/** Who made a piece of sound, for whoever keeps the time. @param cold a network had to be opened for it first; @param kept it was made for an earlier line */
data class Origin(val engine: Engine, val cold: Boolean = false, val kept: Boolean = false)

/** A piece of sound, in order. @param says the sounds of the whole line, on its first piece, for the lips; null on those that follow */
class Chunk(val pcm: FloatArray, val rate: Int, /** What the player still has to do about the pace: 1 is nothing. */ val stretch: Float = 1f, /** Null when nobody said it. */ val by: Origin? = null, val says: Spoken? = null) {
    /** How long it is heard, in milliseconds. */
    val ms: Double get() = pcm.size * 1000.0 / (rate * stretch)

    fun from(o: Origin) = Chunk(pcm, rate, stretch, o, says)
    fun saying(s: Spoken) = Chunk(pcm, rate, stretch, by, s)
}

/** How saying a line came to its end. */
sealed interface Ending {
    data object Whole : Ending

    /** Somebody interrupted, hung up or left: that is no failure and never calls for another voice. */
    data object Stopped : Ending

    /** @param heard whether a part of it was already given away: then it is not said again by somebody else */
    data class Failed(val why: String, val heard: Boolean) : Ending
}

/** What became of a line: who was asked, who said it, and how long it took. No text in here, so it may be written down. */
class Said(val asked: Engine, val spoke: Engine, val because: Reason?, val version: String, val kept: Boolean, val ending: Ending, val firstMs: Long, val wholeMs: Long, val seconds: Float, /** In which mood, when this voice has one of its own for it. */ val mood: Intent? = null) {
    /** Time for each second of sound; meaningless for what was only kept. */
    val ratio: Float get() = if (seconds > 0) wholeMs / 1000f / seconds else 0f

    override fun toString() = "voz: pedida $asked, falou $spoke${because?.let { " ($it)" } ?: ""}, ${if (kept) "guardada" else "nova"}, começou em $firstMs ms, ${"%.1f".format(java.util.Locale.ROOT, seconds)} s em $wholeMs ms, $ending${mood?.let { ", $it" } ?: ""}"
}

/** Why somebody else spoke than the learner had chosen. Said in the options, in words that help. */
enum class Reason(val text: String) {
    OFF("Está desligada."), NOT_INSTALLED("Falta baixar o pacote."), DAMAGED("Um arquivo do pacote está com defeito. Baixe de novo."), SMALL_PHONE("Este celular não tem memória para ela."),
    NO_ROOM("Há pouca memória livre agora."), TOO_SLOW("Neste celular ela é lenta demais para uma ligação."), UNTESTED("Compare as vozes primeiro: o teste mede se este celular dá conta."),
    NO_VOICE("Esta pessoa não tem essa voz."), NOT_HERE("Nesta parte do app fala a voz padrão."), RESTING("Falhou há pouco e está descansando."),
}
