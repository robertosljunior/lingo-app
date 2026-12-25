package app.lingo.speak.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import app.lingo.core.talk.FaceMix
import app.lingo.core.talk.Limits
import app.lingo.core.talk.Pose
import app.lingo.speak.diagnostics.BlackBox
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One person ready to be animated: a sharp portrait, motion fields measured in the laboratory and
 * small patches for what a closed mouth or open eyes hide. Made by tools/lab/avatars/animate.py, and
 * from the second version on also by settle.py: there the person is cut out, and the wall behind them
 * is a picture of its own that does not move.
 */
class Rig private constructor(val info: Info, val face: Bitmap, /** Null in the first version, where the portrait has its wall. */ val wall: Bitmap?, val patches: Bitmap, val fields: ByteBuffer) {
    @Serializable
    class State(val name: String, val group: String, val scale: Float, val patch: Int)

    @Serializable
    class Info(
        /** Side of the square around the head in which fields and patches are measured. */
        val frame: Int, val grid: Int, val image: List<Int>, /** image = toImage[0] * frame + (toImage[1], toImage[2]) */ val toImage: List<Float>, val atlas: List<Int>, val rects: Map<String, List<Float>>, val states: List<State>,
        val places: List<List<Int>>, val chin: Float, val version: Int = 1, /** Where a movement does not hold on this face. */ val limits: Limits = Limits(),
    ) {
        /** Where the chin is in the portrait, from 0 at the top to 1. */
        val chinInImage: Float get() = (chin * toImage[0] + toImage[2]) / image[1]
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun exists(c: Context, id: String): Boolean = runCatching { c.assets.list("people/$id")!!.contains("rig.bin") }.getOrDefault(false)

        fun info(c: Context, id: String): Info = json.decodeFromString<Info>(c.assets.open("people/$id/rig.json").bufferedReader().use { it.readText() })

        fun load(c: Context, id: String): Rig {
            fun open(n: String) = c.assets.open("people/$id/$n")
            val info = info(c, id)
            val raw = open("rig.bin").use { it.readBytes() }
            val head = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            check(String(raw, 0, 4) == "RIG1" && head.getInt(4) == info.states.size && head.getInt(8) == info.grid && raw.size == 12 + info.states.size * info.grid * info.grid * 2) { "damaged rig of $id" }
            val fields = ByteBuffer.allocateDirect(raw.size - 12).put(raw, 12, raw.size - 12).apply { position(0) }
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            fun picture(n: String): Bitmap = checkNotNull(open(n).use { BitmapFactory.decodeStream(it, null, options) }) { "damaged $n of $id" }
            return Rig(info, picture("face.webp"), if (info.version > 1) picture("wall.webp") else null, picture("patches.webp"), fields)
        }
    }
}

/** A [FaceMix] in the numbers that the shader takes: layers with their scale, and where each picture lies. */
private class Mix(private val rig: Rig) {
    private val mix = FaceMix(rig.info.states.map { it.name }, rig.info.limits) { rig.info.states[it].patch >= 0 }
    val head = FloatArray(FaceMix.TURNS * 2)
    val face = FloatArray(FaceMix.MOVES * 2)

    /** Atlas x, y, w, h of the pictures, their rectangles in the frame, then layer, scale and weight of each. */
    val place = FloatArray(FaceMix.PICTURES * 4)
    val rect = FloatArray(FaceMix.PICTURES * 4)
    val seen = FloatArray(FaceMix.PICTURES * 3)

    fun set(p: Pose) {
        mix.set(p)
        fun fill(from: FaceMix.Share, to: FloatArray) {
            to.fill(0f)
            for (k in 0 until from.count) {
                to[k * 2] = from.state[k].toFloat()
                to[k * 2 + 1] = from.weight[k] * rig.info.states[from.state[k]].scale
            }
        }
        fill(mix.turns, head)
        fill(mix.moves, face)
        seen.fill(0f)
        for (k in 0 until mix.pictures.count) {
            val s = rig.info.states[mix.pictures.state[k]]
            val at = rig.info.places[s.patch]
            val r = rig.info.rects.getValue(s.group)
            for (i in 0..3) {
                place[k * 4 + i] = at[i].toFloat()
                rect[k * 4 + i] = r[i]
            }
            seen[k * 3] = mix.pictures.state[k].toFloat()
            seen[k * 3 + 1] = s.scale
            seen[k * 3 + 2] = mix.pictures.weight[k]
        }
    }
}

/** Where a person is drawn, in pixels from the top left corner. */
class Cell(val x: Int, val y: Int, val width: Int, val height: Int, /** Rounded corners, in pixels. */ val radius: Float = 0f)

/**
 * Draws everybody on the call. Motion is added, not faded: first the head is turned, then the face
 * moves inside it, then teeth and eyelids are laid on top, where the lips and lids are at that moment.
 * [FaceView] asks for a picture thirty times a second, the speed of a video call.
 *
 * @param next the pose of a person after so many seconds; @param shown told after each picture
 * @param broken told once when this phone cannot draw faces, and then nothing more is drawn: the call goes on with photos
 */
class AvatarRenderer(
    /** Null for somebody who has no face yet. */ private val rigs: List<Rig?>, private val cells: (Int, Int) -> List<Cell>, private val next: (Int, Float) -> Pose,
    private val shown: (Long) -> Unit = {}, private val broken: (Throwable) -> Unit = {},
) : GLSurfaceView.Renderer {
    private var program = 0
    private val textures = IntArray(KINDS * rigs.size)
    private val mixes = rigs.map { r -> r?.let(::Mix) }
    private val names = HashMap<String, Int>()
    private var places: List<Cell> = emptyList()
    private var last = 0L
    private var height = 1
    private var time = 0f
    private var dead = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = guarded {
        names.clear()
        program = link(VERTEX, FRAGMENT)
        glGenTextures(textures.size, textures, 0)
        fun params(target: Int) {
            glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        }
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        rigs.forEachIndexed { n, rig ->
            if (rig == null) return@forEachIndexed
            // A person of the first version covers their wall completely: what lies behind is never seen.
            listOf(rig.face, rig.patches, rig.wall).forEachIndexed { i, b ->
                glActiveTexture(GL_TEXTURE0 + i)
                glBindTexture(GL_TEXTURE_2D, textures[n * KINDS + i])
                if (b != null) GLUtils.texImage2D(GL_TEXTURE_2D, 0, b, 0) else glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(4))
                params(GL_TEXTURE_2D)
            }
            glActiveTexture(GL_TEXTURE3)
            glBindTexture(GL_TEXTURE_2D_ARRAY, textures[n * KINDS + 3])
            rig.fields.position(0)
            glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RG8_SNORM, rig.info.grid, rig.info.grid, rig.info.states.size, 0, GL_RG, GL_BYTE, rig.fields)
            params(GL_TEXTURE_2D_ARRAY)
        }
        val e = glGetError()
        BlackBox.note("rostos: ${rigs.count { it != null }} em ${glGetString(GL_RENDERER)}${if (e != GL_NO_ERROR) ", erro $e" else ""}")
        check(e == GL_NO_ERROR) { "graphics error $e" }
        last = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        height = h
        places = cells(w, h)
    }

    override fun onDrawFrame(gl: GL10?) = guarded {
        val now = System.nanoTime()
        // Whoever comes back to the call finds the people where they were, and not a second further on.
        val step = if (last == 0L) 0.033f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
        last = now
        time += step
        glClearColor(BEHIND[0], BEHIND[1], BEHIND[2], 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glUseProgram(program)
        for (i in rigs.indices) places.getOrNull(i)?.let { draw(i, it, next(i, step)) }
        shown(now)
    }

    /** An error in here would take the whole app down in the middle of a sentence. */
    private inline fun guarded(work: () -> Unit) {
        if (dead) return
        try {
            work()
        } catch (e: RuntimeException) {
            dead = true
            BlackBox.note("rostos parados: ${e.message?.take(160)}")
            broken(e)
        }
    }

    private fun draw(n: Int, cell: Cell, pose: Pose) {
        val rig = rigs[n] ?: return
        val mix = mixes[n]!!
        mix.set(pose)
        glViewport(cell.x, height - cell.y - cell.height, cell.width, cell.height)
        for (i in 0..2) {
            glActiveTexture(GL_TEXTURE0 + i)
            glBindTexture(GL_TEXTURE_2D, textures[n * KINDS + i])
        }
        glActiveTexture(GL_TEXTURE3)
        glBindTexture(GL_TEXTURE_2D_ARRAY, textures[n * KINDS + 3])
        fun at(n: String) = names.getOrPut(n) { glGetUniformLocation(program, n) }
        glUniform1i(at("face"), 0)
        glUniform1i(at("patches"), 1)
        glUniform1i(at("wall"), 2)
        glUniform1i(at("fields"), 3)
        glUniform2f(at("view"), cell.width.toFloat(), cell.height.toFloat())
        glUniform1f(at("radius"), cell.radius)
        glUniform3f(at("behind"), BEHIND[0], BEHIND[1], BEHIND[2])
        val (w, h) = rig.info.image.map { it.toFloat() }
        val f = Framing.of(cell.width.toFloat(), cell.height.toFloat(), w, h, cell.radius > 0, rig.info.chinInImage)
        glUniform3f(at("framing"), f.scale, f.left, f.top)
        glUniform2f(at("image"), w, h)
        glUniform3f(at("toImage"), rig.info.toImage[0], rig.info.toImage[1], rig.info.toImage[2])
        glUniform2f(at("atlas"), rig.info.atlas[0].toFloat(), rig.info.atlas[1].toFloat())
        glUniform1f(at("frame"), rig.info.frame.toFloat())
        glUniform1f(at("chin"), rig.info.chin)
        glUniform1f(at("breath"), if (rig.info.limits.still) 0f else pose.breath)
        glUniform1f(at("time"), (time + n * 7.3f) % 97f)
        glUniform2fv(at("head"), FaceMix.TURNS, mix.head, 0)
        glUniform2fv(at("moves"), FaceMix.MOVES, mix.face, 0)
        glUniform4fv(at("place"), FaceMix.PICTURES, mix.place, 0)
        glUniform4fv(at("rect"), FaceMix.PICTURES, mix.rect, 0)
        glUniform3fv(at("seen"), FaceMix.PICTURES, mix.seen, 0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    private fun link(v: String, f: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = glCreateShader(type)
            glShaderSource(s, src)
            glCompileShader(s)
            val ok = IntArray(1)
            glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: ${glGetShaderInfoLog(s)}" }
            return s
        }
        val p = glCreateProgram()
        glAttachShader(p, shader(GL_VERTEX_SHADER, v))
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, f))
        glLinkProgram(p)
        val ok = IntArray(1)
        glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "program: ${glGetProgramInfoLog(p)}" }
        return p
    }

    companion object {
        /** The colour of the room between the faces, the same as the call screen. */
        val BEHIND = floatArrayOf(0.027f, 0.043f, 0.118f)

        /** Textures for each person: face, patches, wall, fields. */
        private const val KINDS = 4

        private const val VERTEX = """#version 300 es
            out vec2 uv;
            void main() {
                vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
                uv = vec2(p.x + 1.0, 1.0 - p.y) * 0.5;
                gl_Position = vec4(p, 0.0, 1.0);
            }"""

        private val FRAGMENT = """#version 300 es
            precision highp float;
            precision highp sampler2DArray;
            in vec2 uv;
            out vec4 color;
            uniform sampler2D face;
            uniform sampler2D patches;
            uniform sampler2D wall;
            uniform sampler2DArray fields;
            uniform vec2 view, image, atlas;
            uniform vec3 toImage, framing;
            uniform float frame, chin, breath, time, radius;
            uniform vec3 behind;
            uniform vec2 head[${FaceMix.TURNS}];
            uniform vec2 moves[${FaceMix.MOVES}];
            uniform vec4 place[${FaceMix.PICTURES}];
            uniform vec4 rect[${FaceMix.PICTURES}];
            uniform vec3 seen[${FaceMix.PICTURES}];

            vec2 field(vec2 at, vec2 m) { return texture(fields, vec3(at / frame, m.x)).rg * m.y; }

            void main() {
                // How the portrait covers its place is worked out in Framing, for the photo as well.
                vec2 px = framing.yz + uv * view / framing.x;
                vec2 at = (px - toImage.yz) / toImage.x;

                // Shoulders rise and fall a little with the breath.
                float body = smoothstep(chin - 10.0, chin + 130.0, at.y);
                at.y += breath * 1.5 * body;

                vec2 turned = at;
                for (int i = 0; i < ${FaceMix.TURNS}; i++) if (head[i].y != 0.0) turned += field(at, head[i]);
                vec2 sway = vec2(0.0);
                for (int i = 0; i < ${FaceMix.MOVES}; i++) if (moves[i].y != 0.0) sway += field(turned, moves[i]);
                vec4 person = texture(face, ((turned + sway) * toImage.x + toImage.yz) / image);

                vec4 inside = vec4(0.0);
                for (int i = 0; i < ${FaceMix.PICTURES}; i++) {
                    if (seen[i].z <= 0.0) continue;
                    // A picture shows its own state. On the way to another one it goes along, or lips and teeth are seen twice.
                    vec2 q = (turned + sway - field(turned, seen[i].xy) - rect[i].xy) / rect[i].zw;
                    if (q.x <= 0.0 || q.y <= 0.0 || q.x >= 1.0 || q.y >= 1.0) continue;
                    // Half a point inside the edge, or the neighbour in the atlas would shine through.
                    inside += texture(patches, (place[i].xy + 0.5 + q * (place[i].zw - 1.0)) / atlas) * seen[i].z;
                }
                float covered = min(inside.a, 1.0);
                vec3 c = person.rgb * (1.0 - covered) + inside.rgb + texture(wall, px / image).rgb * (1.0 - max(person.a, covered));

                // A short portrait does not reach the floor: it ends in the dark.
                if (view.y / framing.x > image.y) c = mix(c, behind, smoothstep(image.y - 90.0, image.y - 6.0, px.y));

                // The faint noise of a small camera keeps the picture from looking painted.
                float n = fract(sin(dot(floor(px * 1.5), vec2(12.9898, 78.233)) + time * 43.7) * 43758.5453);
                c += (n - 0.5) * 0.018;
                vec2 corner = max(abs(uv * view - view * 0.5) - view * 0.5 + radius, 0.0);
                color = vec4(mix(c, behind, radius > 0.0 ? smoothstep(radius - 1.0, radius + 1.0, length(corner)) : 0.0), 1.0);
            }"""
    }
}
