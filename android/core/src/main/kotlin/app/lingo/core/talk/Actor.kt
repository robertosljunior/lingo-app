package app.lingo.core.talk

import app.lingo.core.voice.Intent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** What the person on the screen is doing. */
enum class Mood { IDLE, LISTENING, THINKING, SPEAKING, GREETING, LAUGHING }

/** One instant of a face. Head angles are -1..1 of the rig's range; everything else 0..1 unless noted. */
data class Pose(
    /** To the left of the picture when positive. */
    val yaw: Float = 0f, /** Down when positive. */ val pitch: Float = 0f, val roll: Float = 0f,
    /** -0.3 serious .. 1 broad smile. */
    val smile: Float = 0f,
    /** -1 frown .. 1 raised. */
    val brow: Float = 0f,
    val blink: Float = 0f,
    /** To the right of the picture when positive. */
    val gazeX: Float = 0f, /** Up when positive. */ val gazeY: Float = 0f,
    val mouth: Mouth = Mouth.CLOSED,
    /** -1..1, shoulders rising and falling. */
    val breath: Float = 0f,
)

/** Follows where it is told to go without ever jumping, and in the same way at any number of pictures a second. */
internal class Spring(private val quick: Float, var at: Float = 0f) {
    private var speed = 0f

    fun to(target: Float, dt: Float): Float {
        val d = at - target
        val c = speed + quick * d
        val e = exp(-quick * dt)
        at = target + (d + c * dt) * e
        speed = (speed - quick * c * dt) * e
        return at
    }
}

/**
 * Gives a rig the small involuntary movements that make a face look alive: people blink every few seconds and often at the end
 * of a sentence, look away to think, nod while listening, and their head never rests completely. Deterministic for a given
 * seed and session, so it can be tested; no two people begin with the same movement at the same moment.
 *
 * What happens in the call is told from any thread, and takes effect with the next picture. Only [step] touches the face.
 */
class Actor(seed: Int, session: Int = 0) {
    private val r = Random(seed * 31 + session)
    private val phase = FloatArray(8) { r.nextFloat() * 6.28f }
    private val tempo = 0.85f + r.nextFloat() * 0.3f

    /** Everybody blinks at a rate and a speed of their own. */
    private val often = 0.8f + r.nextFloat() * 0.5f
    private val lid = 0.88f + r.nextFloat() * 0.3f

    private class Told(val mood: Mood? = null, val nod: Boolean = false, val feel: Intent? = null, val glance: Pair<Float, Float>? = null)

    private val told = java.util.concurrent.ConcurrentLinkedQueue<Told>()

    private var time = 0f
    private var mood = Mood.IDLE

    /** What others do has to be noticed first: a change of mood that has not come through yet, and when it will. */
    private var coming: Pair<Float, Mood>? = null
    private var feel = Intent.PLAIN
    private var nextBlink = 0.4f + r.nextFloat() * 3.6f
    private var blinkAt = -10f
    private var nextGlance = 1.5f + r.nextFloat() * 3.5f
    private var gazeTo = 0f to 0f
    private var nextNod = 1.6f + r.nextFloat() * 4f
    private var nodAt = -10f
    private var nodSize = 0f
    private var beat = 0f

    private val yaw = Spring(7f)
    private val pitch = Spring(10f)
    private val roll = Spring(7f)
    private val gx = Spring(40f)
    private val gy = Spring(40f)
    private val smile = Spring(7f, 0.2f)
    private val brow = Spring(12f)
    private val squint = Spring(12f)
    private val merry = Spring(10f)
    private var open = 0f
    private var shape = 0f
    private var press = 0f

    fun turn(to: Mood) {
        told += Told(mood = to)
    }

    /** A clear "yes, I'm following". */
    fun nod() {
        told += Told(nod = true)
    }

    /** Looks for a moment at somebody else on the screen, as one does who asks them to wait or gives them the floor. @param y up when positive */
    fun glance(x: Float, y: Float) {
        told += Told(glance = x to y)
    }

    /** How the next lines are meant; the face shows a little of it. */
    fun feel(i: Intent) {
        told += Told(feel = i)
    }

    private fun hear(t: Told) {
        t.feel?.let { feel = it }
        if (t.nod && time - nodAt > NOD) {
            nodAt = time
            nodSize = 0.62f
        }
        t.glance?.let {
            gazeTo = it
            nextGlance = time + 0.9f + r.nextFloat() * 0.6f
        }
        val to = t.mood ?: return
        // What people do themselves begins and ends at once. To what others do everybody reacts in a time of their own: three who hear
        // the same question do not look up as one.
        if (to in OWN || mood in OWN) become(to) else coming = time + 0.05f + r.nextFloat() * 0.4f to to
    }

    private fun become(to: Mood) {
        coming = null
        if (to == mood) return
        // Whoever has finished a sentence often blinks, but not everybody, and not all at the same moment.
        if (mood == Mood.SPEAKING && r.nextFloat() < 0.6f) nextBlink = min(nextBlink, time + 0.08f + r.nextFloat() * 0.6f)
        if (to == Mood.THINKING) {
            gazeTo = (if (r.nextBoolean()) 0.75f else -0.75f) to 0.55f
            nextGlance = time + 1.4f + r.nextFloat()
        } else {
            gazeTo = 0f to 0f
            nextGlance = max(nextGlance, time + 0.6f + r.nextFloat())
        }
        if (to == Mood.LISTENING) nextNod = max(nextNod, time + 0.9f + r.nextFloat() * 2f)
        mood = to
    }

    /** Advances by [dt] seconds while [mouth] is being shown. */
    fun step(dt: Float, mouth: Mouth): Pose {
        while (true) hear(told.poll() ?: break)
        time += dt
        coming?.let { (at, to) -> if (time >= at) become(to) }
        val t = time * tempo
        val laughing = mood == Mood.LAUGHING
        val talking = mood == Mood.SPEAKING || mood == Mood.GREETING || laughing
        val look = LOOKS.getValue(if (talking || mood == Mood.LISTENING) feel else Intent.PLAIN)

        // Jaw and lips have a weight: when the sound is cut off they need a moment to close, and no sound opens them in one picture.
        fun near(a: Float, b: Float, most: Float) = a + (b - a).coerceIn(-most, most)
        open = near(open, mouth.open, dt * 16)
        shape = near(shape, mouth.shape, dt * 14)
        press = near(press, mouth.press, dt * 22)

        // Stressed syllables pull the head and brows a little.
        beat += (max(0f, open - 0.55f) - beat) * (1 - exp(-dt * 6))

        if (time >= nextBlink) {
            blinkAt = time
            // Now and then people blink twice.
            nextBlink = time + if (r.nextFloat() < 0.14f) 0.36f else ((if (mood == Mood.THINKING) 1.6f else 2.4f) + r.nextFloat() * 3.4f) * often
        }
        val b = (time - blinkAt) / lid
        val blink = when {
            b < 0.07f -> b / 0.07f
            b < 0.11f -> 1f
            b < 0.26f -> 1 - (b - 0.11f) / 0.15f
            else -> 0f
        }.let { it * it * (3 - 2 * it) }

        if (time >= nextGlance) {
            val away = when (mood) {
                Mood.THINKING -> 0.75f
                Mood.SPEAKING -> 0.3f
                else -> 0.12f
            }
            gazeTo = if (r.nextFloat() < away) (r.nextFloat() * 1.5f - 0.75f) to (r.nextFloat() * 0.9f - 0.25f) else (r.nextFloat() * 0.12f - 0.06f) to (r.nextFloat() * 0.1f - 0.05f)
            val far = gazeTo.first * gazeTo.first > 0.02f
            nextGlance = time + if (far) 0.5f + r.nextFloat() * 0.9f else 1.2f + r.nextFloat() * 2.6f
            // A long way for the eyes is often taken behind closed lids.
            if (abs(gazeTo.first - gx.at) > 0.5f && r.nextFloat() < 0.35f) nextBlink = min(nextBlink, time)
        }
        // Eyes jump; the head follows slowly, to the same side.
        gx.to(gazeTo.first, dt)
        gy.to(gazeTo.second, dt)

        // One nod at a time: a second one in the middle of the first would be a jolt.
        if (mood == Mood.LISTENING && time >= nextNod && time - nodAt > NOD) {
            nodAt = time
            nodSize = 0.24f + r.nextFloat() * 0.28f
            nextNod = time + 2.2f + r.nextFloat() * 4f
        }
        // Down and up again, then once more and smaller; it begins and ends at rest.
        val nodAge = (time - nodAt) / NOD * 2
        val nod = if (nodAge < 2) (1 - cos(nodAge * 2 * PI.toFloat())) * 0.5f * nodSize * (if (nodAge < 1) 1f else 0.4f) else 0f

        fun drift(i: Int, hz: Float) = sin(t * hz * 2 * PI.toFloat() + phase[i])
        val liveliness = (if (talking) 1f else if (mood == Mood.THINKING) 0.7f else 0.55f) * look.lively
        yaw.to((0.26f * drift(0, 0.11f) + 0.14f * drift(1, 0.29f)) * liveliness - gazeTo.first * 0.2f, dt)
        pitch.to((0.18f * drift(2, 0.13f) + 0.1f * drift(3, 0.37f)) * liveliness - gazeTo.second * 0.14f + beat * 0.75f * look.lively + look.pitch - if (laughing) 0.2f else 0f, dt)
        roll.to((0.22f * drift(4, 0.09f) + 0.1f * drift(5, 0.23f)) * liveliness + (if (mood == Mood.LISTENING) 0.14f * drift(6, 0.05f) else 0f) + look.tilt * if (phase[4] > 3.14f) 1 else -1, dt)
        // Laughter shakes the head, more and more, and leaves it gently. Nobody nods meanwhile.
        merry.to(if (laughing) 1f else 0f, dt)
        val shaking = merry.at * 0.09f * sin(time * 4.2f * 2 * PI.toFloat())

        val smileTo = when (mood) {
            Mood.GREETING -> 0.75f
            Mood.LISTENING -> 0.36f + 0.12f * drift(7, 0.07f)
            Mood.THINKING -> 0.08f
            Mood.SPEAKING -> 0.24f + 0.1f * drift(7, 0.1f)
            Mood.IDLE -> 0.26f
            Mood.LAUGHING -> 1f
        } + if (laughing) 0f else look.smile
        // A smile and a wide open mouth compete for the same muscles.
        smile.to(smileTo * (1 - (if (laughing) 0.15f else 0.45f) * open), dt)
        // Real laughter narrows the eyes a little; half closed they would look sleepy.
        squint.to(if (laughing) 0.2f else 0f, dt)
        brow.to(((when (mood) {
            Mood.THINKING -> 0.3f
            Mood.GREETING -> 0.45f
            Mood.LAUGHING -> 0.35f
            else -> 0.06f * drift(6, 0.17f)
        }) + look.brow + beat * 1.1f).coerceIn(-1f, 1f), dt)

        return Pose(
            yaw = yaw.at.coerceIn(-1f, 1f), pitch = (pitch.at + nod * (1 - merry.at) + shaking).coerceIn(-1f, 1f), roll = roll.at.coerceIn(-1f, 1f), smile = smile.at.coerceIn(-0.3f, 1f), brow = brow.at.coerceIn(-1f, 1f),
            blink = max(blink, squint.at).coerceIn(0f, 1f), gazeX = gx.at.coerceIn(-1f, 1f), gazeY = gy.at.coerceIn(-1f, 1f), mouth = Mouth(open, shape, press), breath = sin(t * 0.26f * 2 * PI.toFloat() + phase[1]),
        )
    }

    /** What an intent adds to a face. Small on purpose: a person who shows too much looks like a mask. */
    private class Look(val smile: Float = 0f, val brow: Float = 0f, val pitch: Float = 0f, val tilt: Float = 0f, val lively: Float = 1f)

    private companion object {
        /** Seconds a nod takes, both parts of it. */
        const val NOD = 1.1f

        /** What somebody does, and does not only feel about what others do. */
        val OWN = setOf(Mood.SPEAKING, Mood.GREETING, Mood.LAUGHING)

        val LOOKS = mapOf(
            Intent.PLAIN to Look(), Intent.WELCOME to Look(smile = 0.26f, brow = 0.14f), Intent.CURIOUS to Look(smile = 0.05f, brow = 0.26f, tilt = 0.24f),
            Intent.SURPRISED to Look(smile = 0.04f, brow = 0.55f, pitch = -0.14f), Intent.SUPPORT to Look(smile = 0.1f, brow = 0.1f, tilt = 0.18f, lively = 0.8f), Intent.PLEASED to Look(smile = 0.3f, brow = 0.05f),
            Intent.GLAD to Look(smile = 0.36f, brow = 0.16f, lively = 1.2f),
            Intent.SERIOUS to Look(smile = -0.32f, brow = -0.14f, lively = 0.85f), Intent.CLEAR to Look(brow = 0.08f, lively = 1.1f), Intent.TELLING to Look(smile = 0.05f, brow = 0.05f, lively = 1.2f),
        )
    }
}
