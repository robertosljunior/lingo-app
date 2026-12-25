package app.lingo.speak.ui

import android.content.Context
import android.graphics.Color
import android.opengl.GLES20
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.people.People
import app.lingo.core.talk.FaceMix
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.Pose
import app.lingo.speak.avatar.AvatarRenderer
import app.lingo.speak.avatar.Cell
import app.lingo.speak.avatar.Framing
import app.lingo.speak.avatar.Photo
import app.lingo.speak.avatar.Rig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** A graphics chip that understands nothing. */
@Implements(GLES20::class)
class NoShaders {
    companion object {
        @JvmStatic
        @Implementation
        fun glGetShaderiv(shader: Int, name: Int, answer: IntArray, at: Int) {
            answer[at] = 0
        }
    }
}

/** Every face of the app as the call uses it: whole files, nothing cut off, and a photo that stands exactly where the face will be. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FacesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // Four of the people have no portrait yet; the others are twenty.
    private val ids = context.assets.list("people")!!.map { it.substringBefore('/') }.distinct().sorted()

    @Test
    fun everybodyIsCutOutAndHasAWall() {
        assertEquals(20, ids.size)
        assertTrue(People.all.map { it.id }.containsAll(ids))
        for (id in ids) {
            val r = Rig.load(context, id)
            assertEquals(id, 2, r.info.version)
            assertTrue("$id is cut out", r.face.hasAlpha())
            assertEquals("$id: the wall is as large as the portrait", r.face.width to r.face.height, r.wall!!.width to r.wall!!.height)
            assertEquals(r.info.image, listOf(r.face.width, r.face.height))
            assertEquals(31 * 128 * 128 * 2, r.fields.capacity())
            // The middle of the face is whole, and above the head there is only wall.
            val (s, tx, ty) = r.info.toImage
            assertEquals("$id", 255, Color.alpha(r.face.getPixel((256 * s + tx).toInt(), (300 * s + ty).toInt())))
            assertEquals("$id", 0, Color.alpha(r.face.getPixel(4, 4)))
            // Every pose finds its motions and pictures.
            val mix = FaceMix(r.info.states.map { it.name }, r.info.limits) { r.info.states[it].patch >= 0 }
            mix.set(Pose(yaw = 1f, pitch = -1f, roll = 1f, smile = 0.5f, brow = 1f, blink = 0.8f, gazeX = -1f, gazeY = 1f, mouth = Mouth(0.6f, 0.5f, 0.2f)))
            assertEquals(id, 3, mix.turns.count)
            assertTrue(id, mix.moves.count >= 8 && mix.pictures.count >= 2)
        }
    }

    /**
     * P0-06. Whose widest mouth has a double lip or teeth in the wrong place never gets there, and lids that do not match are never half closed.
     * Priya's widest mouth is a good one, but on the way to it a dark patch comes out from under her upper lip.
     */
    @Test
    fun everyFaceStaysWhereItLooksRight() {
        fun mix(id: String, p: Pose): Pair<FaceMix, List<String>> {
            val r = Rig.load(context, id)
            val names = r.info.states.map { it.name }
            return FaceMix(names, r.info.limits) { r.info.states[it].patch >= 0 }.apply { set(p) } to names
        }
        fun seen(id: String, p: Pose): List<String> = mix(id, p).let { (m, names) -> List(m.pictures.count) { names[m.pictures.state[it]] } }
        val open = Pose(mouth = Mouth(1f, 0f, 0f))
        val wide = ids.filter { id -> seen(id, open).any { it.startsWith("mouth_3") } }
        assertEquals(ids - setOf("amina", "aoife", "arjun", "camila", "dorothy", "lily", "olivia", "priya", "tom"), wide)
        // The upper lip of these four does not hold when the picture before that one is pulled much farther than it was made for.
        for (id in listOf("camila", "dorothy", "priya", "tom")) mix(id, open).let { (m, names) ->
            val pulled = (0 until m.moves.count).filter { names[m.moves.state[it]].startsWith("mouth_3") }.sumOf { m.moves.weight[it].toDouble() }
            assertTrue("$id is pulled by $pulled", pulled in 0.1..0.2)
        }
        val half = ids.filter { "blink_half" in seen(it, Pose(blink = 0.4f)) }
        assertEquals(ids - setOf("arjun", "elena", "priya", "rohan"), half)
        for (id in ids) assertEquals("$id closes both eyes", listOf("blink"), seen(id, Pose(blink = 1f)))
    }

    @Test
    fun aPhotoHasItsWallBack() {
        for (id in ids) for (small in listOf(true, false)) {
            val p = Photo.load(context, id, small)
            assertNotNull(id, p)
            assertFalse("nothing shines through", p!!.hasAlpha())
            assertEquals(255, Color.alpha(p.getPixel(2, 2)))
            assertEquals(if (small) 360 else 720, p.width)
        }
        assertNull(Photo.load(context, "nobody", true))
    }

    /** Eyes and mouth of all twenty stay in their place, on small and large phones, alone and in groups. */
    @Test
    fun nobodyLosesAnEyeOrTheMouth() {
        // Points of the screen: width, height, density.
        var lowest = 0f
        val phones = listOf(Triple(320, 640, 2f), Triple(360, 780, 3f), Triple(412, 915, 2.6f), Triple(480, 1040, 2.6f), Triple(800, 1280, 2f))
        for (id in ids) {
            val i = Rig.load(context, id).info
            val (s, tx, ty) = i.toImage
            val eyes = i.rects.getValue("eyes")
            val mouth = i.rects.getValue("mouth")
            for ((w, h, d) in phones) for (people in 1..3) {
                val faces = h * if (people == 1) FACE else 0.4f
                for (c in share(people, (w * d).toInt(), (faces * d).toInt(), (8 * d).toInt(), 22 * d)) {
                    val f = Framing.of(c.width.toFloat(), c.height.toFloat(), i.image[0].toFloat(), i.image[1].toFloat(), people > 1, i.chinInImage)
                    fun x(v: Float) = (v * s + tx - f.left) * f.scale
                    fun y(v: Float) = (v * s + ty - f.top) * f.scale
                    // The rectangles are larger than what they hold: 1.28 times the eyes, 1.9 times the lips.
                    val at = "$id, $people on $w x $h"
                    assertTrue("$at: eyes from ${x(eyes[0] + eyes[2] * 0.11f)} to ${x(eyes[0] + eyes[2] * 0.89f)} of ${c.width}", x(eyes[0] + eyes[2] * 0.11f) > 0 && x(eyes[0] + eyes[2] * 0.89f) < c.width)
                    assertTrue("$at: eyes at ${y(eyes[1])}", y(eyes[1]) > 0)
                    val chin = y(i.chin)
                    val lips = y(mouth[1] + mouth[3] * 0.76f)
                    // Alone, the picture begins to fade a fifth above its end; in a tile the name stands in the lower corner.
                    if (people == 1) lowest = maxOf(lowest, lips / c.height)
                    assertTrue("$at: lips down to $lips of ${c.height}", lips < c.height * 0.93f)
                    assertTrue("$at: chin at $chin of ${c.height}", chin < c.height)
                }
            }
        }
        println("alone, the lips reach down to ${lowest * 100}% of the picture")
    }

    /** The graphics chip refuses the shader: the call is told once and shows photos, and nothing falls. */
    @Test
    @Config(sdk = [35], shadows = [NoShaders::class])
    fun aPhoneThatCannotDrawFacesIsNoReasonToHangUp() {
        val told = ArrayList<Throwable>()
        var acted = 0
        var drawn = 0
        val r = AvatarRenderer(listOf(Rig.load(context, "grace"), null), { w, h -> List(2) { Cell(0, h / 2 * it, w, h / 2) } }, { _, _ -> acted++; Pose() }, shown = { drawn++ }, broken = { told += it })
        r.onSurfaceCreated(null, null)
        r.onSurfaceChanged(null, 540, 960)
        repeat(3) { r.onDrawFrame(null) }
        r.onSurfaceCreated(null, null)
        assertEquals("told once", 1, told.size)
        assertEquals(0, acted + drawn)
    }

    /** The numbers of the shader, worked out by hand for a tall phone, a tile and a short portrait. */
    @Test
    fun thePhotoStandsWhereTheFaceWillBe() {
        Framing.of(1080f, 2400f, 720f, 960f, false, 0.6f).let { f -> assertEquals(2.5f, f.scale, 1e-4f); assertEquals(144f, f.left, 1e-3f); assertEquals(0f, f.top, 0f); assertFalse(f.short) }
        Framing.of(528f, 960f, 720f, 960f, true, 0.6f).let { f -> assertEquals(1f, f.scale, 1e-4f); assertEquals(96f, f.left, 1e-3f) }
        Framing.of(1080f, 2400f, 720f, 712f, false, 0.6f).let { f -> assertEquals(3f, f.scale, 1e-4f); assertTrue("ends above the floor", f.short) }
        Framing.of(1600f, 1500f, 720f, 960f, false, 0.6f).let { f -> assertEquals("a wide place cuts more below than above", (960 - 1500 / f.scale) * 0.35f, f.top, 1e-3f) }
        Framing.of(784f, 504f, 720f, 960f, true, 0.7f).let { f -> assertEquals("as far down as the chin needs it", 0.75f * 960, f.top + 504 / f.scale, 1e-2f) }
        // Half the picture, the same place on the screen.
        val (a, b) = Framing.of(1080f, 2000f, 720f, 960f, true, 0.6f) to Framing.of(1080f, 2000f, 360f, 480f, true, 0.6f)
        assertEquals(a.scale * 720, b.scale * 360, 0.01f)
        assertEquals(a.left * a.scale, b.left * b.scale, 0.01f)
    }
}
