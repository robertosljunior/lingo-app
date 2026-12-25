package app.lingo.core.talk

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/**
 * How far one face may go, where a movement does not hold on it; 1 is as far as anybody's. Found by looking at all twenty of them in
 * motion (P0-06), and kept with their pictures, in rig.json.
 */
@Serializable
class Limits(
    /** Turns of the head. */ val turn: Float = 1f,
    /** How wide the mouth opens. */ val open: Float = 1f,
    /** How round, and how broad it gets. */ val round: Float = 1f, val wide: Float = 1f,
    val smile: Float = 1f, val gaze: Float = 1f,
    /** The picture with half closed lids is of use: the two eyes are equally closed in it. Without it they close in one go. */ val half: Boolean = true,
    /** Nothing moves at all: a photo is better than a face that tears. */ val still: Boolean = false,
)

/**
 * Which motions and which pictures of a face make a pose. Every state of a face has a motion, which may be taken in part, and
 * some have a picture of what the portrait does not show: teeth, or closed lids.
 *
 * Motions are added in proportion. Pictures are hardly ever faded over each other, for half of one mouth over half of another has two
 * rows of teeth: each is shown where the lips are at that moment, see the shader in Avatar.kt, and gives way to the next in a narrow
 * place. A mouth that is squeezed a little looks better than one that is stretched, so the wider one comes in early.
 * tools/lab/avatars/film.py does the same on a computer, to look at it.
 *
 * @param states the names of the states, in the order of the layers of the rig
 * @param pictured whether the state with this number has a picture
 */
class FaceMix(states: List<String>, private val limits: Limits = Limits(), private val pictured: (Int) -> Boolean) {
    /** Numbers of states and how much of each. What is beyond [count] is left over from another pose. */
    class Share(val size: Int) {
        val state = IntArray(size)
        val weight = FloatArray(size)
        var count = 0
            internal set

        internal fun add(s: Int, w: Float) {
            if (count == size) return
            state[count] = s
            weight[count++] = w
        }
    }

    private val at = states.withIndex().associate { it.value to it.index }

    /** Turns of the whole head. */
    val turns = Share(TURNS)

    /** Motions inside the face, after the head was turned. */
    val moves = Share(MOVES)

    /** Pictures on top; each of them is also in [moves]. */
    val pictures = Share(PICTURES)

    /** How broad the mouth is that is seen. Whoever hesitates between two shapes does not get other teeth with every picture. */
    private var column = 1

    fun set(p: Pose) {
        turns.count = 0
        moves.count = 0
        pictures.count = 0
        if (limits.still) return

        var (yaw, pitch, roll) = Triple(p.yaw * 0.62f * limits.turn, p.pitch * 0.85f * limits.turn, p.roll * 0.7f * limits.turn)
        // Each turn was measured by itself. All of them at once and to the end would pull the glasses out of shape.
        val far = sqrt(yaw * yaw + pitch * pitch + roll * roll)
        if (far > FARTHEST) (FARTHEST / far).let { yaw *= it; pitch *= it; roll *= it }
        turn(if (yaw > 0) "yaw_plus" else "yaw_minus", abs(yaw))
        turn(if (pitch > 0) "pitch_plus" else "pitch_minus", abs(pitch))
        turn(if (roll > 0) "roll_plus" else "roll_minus", abs(roll))

        val m = p.mouth
        val free = 1 - m.press
        // The widest state of a rig is a yawn; people talk with much smaller movements, and smaller ones yet with the lips drawn apart.
        val o = min((m.open * free * 0.72f * limits.open).coerceIn(0f, 1f) * 4, 2.88f - 0.45f * (m.shape * free * limits.wide).coerceIn(0f, 1f))
        // Closed lips are closed: nobody shows the teeth of an "ee" without opening the mouth. And one that is wide open is not round.
        val s = 1 + (m.shape * free * if (m.shape < 0) limits.round * (1 - eased((o - 1.7f) / 0.5f)) else limits.wide).coerceIn(-1f, 1f) * min(1f, o / 0.5f)
        val i = min(3, o.toInt())
        val j = min(1, s.toInt())
        val (u, v) = o - i to s - j
        mouth(i, j, (1 - u) * (1 - v))
        mouth(i, j + 1, (1 - u) * v)
        mouth(i + 1, j, u * (1 - v))
        mouth(i + 1, j + 1, u * v)
        // Lips that meet hide what is between them: all pictures of a mouth together are never more than one, or it would shine.
        val shut = eased((m.press - 0.35f) / 0.4f)
        add("press", m.press, shut)
        if (abs(s - column) >= STAYS) column = s.roundToInt()
        // Lips that part show it at once: the closed ones of the portrait, pulled apart, would look swollen.
        var left = (1 - shut) * eased((o - 0.04f) / 0.3f)
        for (r in 1..4) {
            val next = if (r == 4) 0f else eased((o - NEXT[r - 1][column]) / FADE + 0.5f)
            see("mouth_${r}_$column", left * (1 - next))
            left *= next
        }
        if (p.smile >= 0) add("smile", p.smile * limits.smile) else add("serious", min(1f, -p.smile / 0.3f))
        if (p.brow >= 0) add("brow_up", p.brow) else add("brow_down", -p.brow)
        val lids = p.blink.coerceIn(0f, 1f)
        if (!limits.half) {
            if (lids >= 0.5f) add("blink", 1f)
        } else if (lids < 0.5f) add("blink_half", lids * 2, between(lids * 2)) else {
            add("blink_half", (1 - lids) * 2, 1 - between(lids * 2 - 1))
            add("blink", lids * 2 - 1, between(lids * 2 - 1))
        }
        // Under a closed lid the eye has come back to the middle.
        add(if (p.gazeX > 0) "gaze_right" else "gaze_left", abs(p.gazeX) * (1 - lids) * limits.gaze)
        add(if (p.gazeY > 0) "gaze_up" else "gaze_down", abs(p.gazeY) * (1 - lids) * limits.gaze)
    }

    private fun mouth(open: Int, shape: Int, w: Float) {
        // Closed and neutral is the portrait itself.
        if (open != 0 || shape != 1) add("mouth_${open}_$shape", w, 0f)
    }

    private fun turn(name: String, w: Float) {
        if (w >= 0.002f) at[name]?.let { turns.add(it, w) }
    }

    private fun add(name: String, w: Float, seen: Float = w) {
        val s = at[name] ?: return
        if (w >= LEAST) moves.add(s, w)
        see(name, seen)
    }

    private fun see(name: String, seen: Float) {
        val s = at[name] ?: return
        if (seen >= LEAST && pictured(s)) pictures.add(s, seen)
    }

    companion object {
        const val TURNS = 3
        const val MOVES = 12
        const val PICTURES = 7
        private const val LEAST = 0.004f
        private const val FARTHEST = 0.75f

        /**
         * So far open, in steps of the rig, a mouth gets the picture of the next step, for a round, a neutral and a broad one; and the way
         * from one to the other. Chosen by looking at both pictures of all twenty people at every opening (P0-06).
         */
        private val NEXT = arrayOf(floatArrayOf(1.45f, 1.2f, 1.55f), floatArrayOf(2.5f, 2.5f, 2.6f), floatArrayOf(3.5f, 3.5f, 3.5f))
        private const val FADE = 0.2f

        /** So far from its own shape a picture still does. */
        private const val STAYS = 0.68f

        private fun eased(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

        /** From one picture to the next in the middle fifth of the way: an eye that is open and closed at once looks dead. */
        private fun between(t: Float): Float = eased((t - 0.5f) / FADE + 0.5f)
    }
}
