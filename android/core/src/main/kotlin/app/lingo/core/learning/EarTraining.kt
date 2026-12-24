package app.lingo.core.learning

import app.lingo.core.scenario.Noise
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** How a call was listened to: what made it easier, and how often something had to be said again. */
@Serializable
data class Listening(
    val captions: Captions, val noise: Noise, /** Playback speed of the other person. */ val speed: Float,
    /** Things the others said that waited for an answer. */
    val lines: Int,
    /** How many of them the learner asked to hear again, or did not understand. */
    val again: Int = 0,
    /** And how many of those were clear once they came slowly and without the noise. */
    val solved: Int = 0,
) {
    enum class Captions { LIVE, AFTER, OFF }

    fun like(o: Listening) = captions == o.captions && noise == o.noise && abs(speed - o.speed) < 0.02f
}

/**
 * Makes listening a little more like life, one thing at a time: first the speed, then the words on the screen, then the street
 * behind the voice. What was changed last is the first thing to go back when a call was hard to follow.
 */
object EarTraining {
    /** The next small change. Only one of the three is set. */
    class Step(val harder: Boolean, /** Portuguese. */ val text: String, val captions: Listening.Captions? = null, val noise: Noise? = null, val speed: Float? = null)

    private const val NATURAL = 0.97f

    /** @param calls how the last calls were heard, the newest first. @return null when things are fine as they are, or nothing can be told yet */
    fun next(calls: List<Listening>): Step? {
        val now = calls.firstOrNull() ?: return null
        if (now.lines >= 4 && now.again * 10 >= now.lines * 3) return easier(now)
        val same = calls.takeWhile { it.like(now) }.take(3)
        if (same.size < 2 || same.sumOf { it.lines } < 12 || same.sumOf { it.again } * 20 > same.sumOf { it.lines }) return null
        return harder(now)
    }

    private fun harder(l: Listening): Step? = when {
        l.speed < NATURAL -> Step(true, "Você acompanhou tudo com a voz mais devagar. Que tal a velocidade natural na próxima?", speed = 1f)
        l.captions == Listening.Captions.LIVE -> Step(true, "Você acompanhou tudo com a legenda na tela. Na próxima, tente ouvir primeiro: a frase só aparece quando a pessoa termina.", captions = Listening.Captions.AFTER)
        l.noise < Noise.REAL -> Step(true, "Você acompanhou tudo num lugar calmo. Que tal um pouco mais do barulho da rua, como na vida real?", noise = Noise.entries[l.noise.ordinal + 1])
        l.captions == Listening.Captions.AFTER -> Step(true, "Você quase não precisou da legenda. Que tal uma ligação sem ela?", captions = Listening.Captions.OFF)
        l.noise < Noise.HARD -> Step(true, "Nem a rua atrapalhou. Que tal um lugar bem barulhento?", noise = Noise.HARD)
        else -> null
    }

    private fun easier(l: Listening): Step? = when {
        l.noise == Noise.HARD -> Step(false, "$HARD o barulho pode ser menor.", noise = Noise.REAL)
        l.captions == Listening.Captions.OFF -> Step(false, "$HARD a frase pode aparecer escrita quando a pessoa termina.", captions = Listening.Captions.AFTER)
        l.noise == Noise.REAL -> Step(false, "$HARD o lugar pode ser mais calmo.", noise = Noise.SOFT)
        l.captions == Listening.Captions.AFTER -> Step(false, "$HARD a legenda pode aparecer na hora.", captions = Listening.Captions.LIVE)
        l.speed >= NATURAL -> Step(false, "$HARD a voz pode vir um pouco mais devagar.", speed = 0.85f)
        else -> null
    }

    private const val HARD = "Muita coisa precisou ser repetida, e isso acontece. Na próxima,"
}
