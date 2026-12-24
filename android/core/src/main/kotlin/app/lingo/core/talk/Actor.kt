package app.lingo.core.talk

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** What the person on the screen is doing. */
enum class Mood { IDLE, LISTENING, THINKING, SPEAKING, GREETING, LAUGHING }

/** One instant of a face. Head angles are -1..1 of the rig's range; everything else 0..1 unless noted. */
data class Pose(
    val yaw: Float = 0f, val pitch: Float = 0f, val roll: Float = 0f,
    /** -0.3 serious .. 1 broad smile. */
    val smile: Float = 0f,
    /** -1 frown .. 1 raised. */
    val brow: Float = 0f,
    val blink: Float = 0f,
    val gazeX: Float = 0f, val gazeY: Float = 0f,
    val mouth: Mouth = Mouth.CLOSED,
    /** -1..1, shoulders rising and falling. */
    val breath: Float = 0f,
)

/**
 * Gives a rig the small involuntary movements that make a face look alive: people blink every few
 * seconds and at the end of sentences, look away to think, nod while listening, and their head
 * never rests completely. Deterministic for a given seed, so it can be tested.
 */
class Actor(seed: Int) {
    private val r = Random(seed)
    private val phase = FloatArray(8) { r.nextFloat() * 6.28f }
    private val tempo = 0.85f + r.nextFloat() * 0.3f

    private var time = 0f
    private var mood = Mood.IDLE
    private var moodSince = 0f
    private var nextBlink = 1.5f
    private var blinkAt = -10f
    private var nextGlance = 3f
    private var gazeTo = 0f to 0f
    private var nextNod = 2.5f
    private var nodAt = -10f
    private var nodSize = 0f
    private var beat = 0f
    private var energy = 0f
    private var squint = 0f

    private var yaw = 0f
    private var pitch = 0f
    private var roll = 0f
    private var smile = 0.2f
    private var brow = 0f
    private var gx = 0f
    private var gy = 0f

    fun turn(to: Mood) {
        if (to == mood) return
        if (mood == Mood.SPEAKING) nextBlink = min(nextBlink, time + 0.15f)
        if (to == Mood.THINKING) {
            gazeTo = (if (r.nextBoolean()) 0.75f else -0.75f) to 0.55f
            nextGlance = time + 1.4f + r.nextFloat()
        } else {
            gazeTo = 0f to 0f
        }
        mood = to
        moodSince = time
    }

    /** A clear "yes, I'm following". */
    fun nod() {
        nodAt = time
        nodSize = 0.8f
    }

    /** Advances by [dt] seconds while [mouth] is being shown. */
    fun step(dt: Float, mouth: Mouth): Pose {
        time += dt
        val t = time * tempo
        val laughing = mood == Mood.LAUGHING
        val talking = mood == Mood.SPEAKING || mood == Mood.GREETING || laughing

        // Stressed syllables pull the head and brows a little.
        energy += (mouth.open - energy) * min(1f, dt * 9)
        beat += (max(0f, mouth.open - 0.55f) - beat) * min(1f, dt * 6)

        if (time >= nextBlink) {
            blinkAt = time
            // Now and then people blink twice.
            nextBlink = time + if (r.nextFloat() < 0.14f) 0.34f else (if (mood == Mood.THINKING) 1.6f else 2.4f) + r.nextFloat() * 3.4f
        }
        val b = time - blinkAt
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
            nextGlance = time + if (gazeTo.first * gazeTo.first > 0.02f) 0.5f + r.nextFloat() * 0.9f else 1.2f + r.nextFloat() * 2.6f
        }
        // Eyes jump; the head follows slowly.
        gx += (gazeTo.first - gx) * min(1f, dt * 22)
        gy += (gazeTo.second - gy) * min(1f, dt * 22)

        if (mood == Mood.LISTENING && time >= nextNod) {
            nodAt = time
            nodSize = 0.3f + r.nextFloat() * 0.35f
            nextNod = time + 2.2f + r.nextFloat() * 4f
        }
        val nodAge = time - nodAt
        val nod = if (nodAge < 1.1f) (sin(nodAge * 2 * PI * 1.8).toFloat() * exp(-nodAge * 2.4f)) * nodSize else 0f

        fun drift(i: Int, hz: Float) = sin(t * hz * 2 * PI.toFloat() + phase[i])
        val liveliness = if (talking) 1f else if (mood == Mood.THINKING) 0.7f else 0.55f
        val yawTo = (0.26f * drift(0, 0.11f) + 0.14f * drift(1, 0.29f)) * liveliness + gazeTo.first * 0.2f
        val pitchTo = (0.18f * drift(2, 0.13f) + 0.1f * drift(3, 0.37f)) * liveliness - gazeTo.second * 0.14f + beat * 0.55f + if (laughing) -0.22f + 0.16f * sin((time - moodSince) * 4.2f * 2 * PI.toFloat()) else 0f
        val rollTo = (0.22f * drift(4, 0.09f) + 0.1f * drift(5, 0.23f)) * liveliness + if (mood == Mood.LISTENING) 0.14f * drift(6, 0.05f) else 0f
        val k = min(1f, dt * 5f)
        yaw += (yawTo - yaw) * k
        pitch += (pitchTo - pitch) * k
        roll += (rollTo - roll) * k

        val smileTo = when (mood) {
            Mood.GREETING -> 0.75f
            Mood.LISTENING -> 0.36f + 0.12f * drift(7, 0.07f)
            Mood.THINKING -> 0.08f
            Mood.SPEAKING -> 0.24f + 0.1f * drift(7, 0.1f)
            Mood.IDLE -> 0.26f
            Mood.LAUGHING -> 1f
        }
        // A smile and a wide open mouth compete for the same muscles.
        smile += (smileTo * (1 - (if (laughing) 0.15f else 0.45f) * mouth.open) - smile) * min(1f, dt * if (laughing) 8f else 3f)
        // Real laughter closes the eyes a little; a smile with open eyes looks posed.
        squint += ((if (laughing) 0.42f else 0f) - squint) * min(1f, dt * 6f)
        val browTo = when (mood) {
            Mood.THINKING -> 0.3f
            Mood.GREETING -> 0.45f
            Mood.LAUGHING -> 0.35f
            else -> 0.06f * drift(6, 0.17f)
        } + beat * 1.1f
        brow += (browTo.coerceIn(-1f, 1f) - brow) * min(1f, dt * 7f)

        return Pose(
            yaw = yaw.coerceIn(-1f, 1f), pitch = (pitch + nod).coerceIn(-1f, 1f), roll = roll.coerceIn(-1f, 1f), smile = smile.coerceIn(-0.3f, 1f), brow = brow.coerceIn(-1f, 1f),
            blink = max(max(blink, squint), if (abs(gy) > 0.5f && gy < 0) 0.2f else 0f), gazeX = gx.coerceIn(-1f, 1f), gazeY = gy.coerceIn(-1f, 1f), mouth = mouth, breath = sin(t * 0.26f * 2 * PI.toFloat() + phase[1]),
        )
    }
}
