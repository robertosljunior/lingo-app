package app.lingo.core.talk

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Which motions and which pictures of a face make a pose. Every state of a face has a motion, which may be taken in part, and
 * some have a picture of what the portrait does not show: teeth, or closed lids.
 *
 * Motions are added in proportion. Pictures are not faded over each other in the same proportion: half of one mouth over half
 * of another has two rows of teeth. One takes over from the other in the middle of the way, and both are drawn where the lips
 * are at that moment, see the shader in Avatar.kt. tools/lab/avatars/film.py does the same on a computer, to look at it.
 *
 * @param states the names of the states, in the order of the layers of the rig
 * @param pictured whether the state with this number has a picture
 */
class FaceMix(states: List<String>, private val pictured: (Int) -> Boolean) {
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

    fun set(p: Pose) {
        turns.count = 0
        moves.count = 0
        pictures.count = 0

        var (yaw, pitch, roll) = Triple(p.yaw * 0.62f, p.pitch * 0.85f, p.roll * 0.7f)
        // Each turn was measured by itself. All of them at once and to the end would pull the glasses out of shape.
        val far = sqrt(yaw * yaw + pitch * pitch + roll * roll)
        if (far > FARTHEST) (FARTHEST / far).let { yaw *= it; pitch *= it; roll *= it }
        turn(if (yaw > 0) "yaw_plus" else "yaw_minus", abs(yaw))
        turn(if (pitch > 0) "pitch_plus" else "pitch_minus", abs(pitch))
        turn(if (roll > 0) "roll_plus" else "roll_minus", abs(roll))

        val m = p.mouth
        val free = 1 - m.press
        // The widest state of a rig is a yawn; people talk with much smaller movements.
        val o = (m.open * free * 0.72f).coerceIn(0f, 1f) * 4
        // Closed lips are closed: nobody shows the teeth of an "ee" without opening the mouth.
        val s = 1 + (m.shape * free).coerceIn(-1f, 1f) * min(1f, o / 0.5f)
        val i = min(3, o.toInt())
        val j = min(1, s.toInt())
        val (u, v) = o - i to s - j
        val (a, b) = quick(u) to quick(v)
        mouth(i, j, (1 - u) * (1 - v), (1 - a) * (1 - b))
        mouth(i, j + 1, (1 - u) * v, (1 - a) * b)
        mouth(i + 1, j, u * (1 - v), a * (1 - b))
        mouth(i + 1, j + 1, u * v, a * b)
        add("press", m.press, quick(m.press))
        if (p.smile >= 0) add("smile", p.smile) else add("serious", min(1f, -p.smile / 0.3f))
        if (p.brow >= 0) add("brow_up", p.brow) else add("brow_down", -p.brow)
        val shut = p.blink.coerceIn(0f, 1f)
        if (shut < 0.5f) add("blink_half", shut * 2, quick(shut * 2)) else {
            add("blink_half", (1 - shut) * 2, 1 - quick(shut * 2 - 1))
            add("blink", shut * 2 - 1, quick(shut * 2 - 1))
        }
        // Under a closed lid the eye has come back to the middle.
        add(if (p.gazeX > 0) "gaze_right" else "gaze_left", abs(p.gazeX) * (1 - shut))
        add(if (p.gazeY > 0) "gaze_up" else "gaze_down", abs(p.gazeY) * (1 - shut))
    }

    private fun mouth(open: Int, shape: Int, w: Float, seen: Float) {
        // Closed and neutral is the portrait itself.
        if (open != 0 || shape != 1) add("mouth_${open}_$shape", w, seen)
    }

    private fun turn(name: String, w: Float) {
        if (w >= 0.002f) at[name]?.let { turns.add(it, w) }
    }

    private fun add(name: String, w: Float, seen: Float = w) {
        val s = at[name] ?: return
        if (w >= LEAST) moves.add(s, w)
        if (seen >= LEAST && pictured(s)) pictures.add(s, seen)
    }

    companion object {
        const val TURNS = 3
        const val MOVES = 12
        const val PICTURES = 7
        private const val LEAST = 0.004f
        private const val FARTHEST = 0.75f

        /** From one picture to the next between a third and two thirds of the way. */
        internal fun quick(t: Float): Float = ((t - 1 / 3f) * 3).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    }
}
