package app.lingo.speak.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import app.lingo.core.talk.Pose
import app.lingo.speak.diagnostics.BlackBox
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One person ready to be animated: a sharp portrait, motion fields measured in the laboratory and
 * small patches for what a closed mouth or open eyes hide. Made by tools/lab/avatars/animate.py.
 */
class Rig private constructor(val info: Info, val face: Bitmap, val patches: Bitmap, val fields: ByteBuffer) {
    @Serializable
    class State(val name: String, val group: String, val scale: Float, val patch: Int)

    @Serializable
    class Info(
        /** Side of the square around the head in which fields and patches are measured. */
        val frame: Int, val grid: Int, val image: List<Int>, /** image = toImage[0] * frame + (toImage[1], toImage[2]) */ val toImage: List<Float>, val atlas: List<Int>, val rects: Map<String, List<Float>>, val states: List<State>,
        val places: List<List<Int>>, val chin: Float,
    )

    val layer: Map<String, Int> = info.states.withIndex().associate { it.value.name to it.index }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun exists(c: Context, id: String): Boolean = runCatching { c.assets.list("people/$id")!!.contains("rig.bin") }.getOrDefault(false)

        fun load(c: Context, id: String): Rig {
            fun open(n: String) = c.assets.open("people/$id/$n")
            val info = json.decodeFromString<Info>(open("rig.json").bufferedReader().use { it.readText() })
            val raw = open("rig.bin").use { it.readBytes() }
            val head = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            check(String(raw, 0, 4) == "RIG1" && head.getInt(4) == info.states.size && head.getInt(8) == info.grid) { "damaged rig of $id" }
            val fields = ByteBuffer.allocateDirect(raw.size - 12).put(raw, 12, raw.size - 12).apply { position(0) }
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            return Rig(info, open("face.webp").use { BitmapFactory.decodeStream(it, null, options)!! }, open("patches.webp").use { BitmapFactory.decodeStream(it, null, options)!! }, fields)
        }
    }
}

/** Which motions and patches to mix for a pose. Kept apart from OpenGL so it can be read and reasoned about. */
class Mix(private val rig: Rig) {
    val head = FloatArray(HEAD * 2)
    val face = FloatArray(FACE * 2)

    /** atlas x, y, w, h of up to [PATCHES] patches, then their frame rectangles, then weights. */
    val place = FloatArray(PATCHES * 4)
    val rect = FloatArray(PATCHES * 4)
    val weight = FloatArray(PATCHES)
    private var heads = 0
    private var faces = 0
    private var patches = 0

    fun set(p: Pose) {
        heads = 0
        faces = 0
        patches = 0
        head.fill(0f)
        face.fill(0f)
        weight.fill(0f)
        turn(if (p.yaw > 0) "yaw_plus" else "yaw_minus", abs(p.yaw) * 0.62f)
        turn(if (p.pitch > 0) "pitch_plus" else "pitch_minus", abs(p.pitch) * 0.85f)
        turn(if (p.roll > 0) "roll_plus" else "roll_minus", abs(p.roll) * 0.7f)

        val m = p.mouth
        val free = 1 - m.press
        // The widest rig position is a yawn; people talk with much smaller movements.
        val o = (m.open * free * 0.72f).coerceIn(0f, 1f) * 4
        val s = (m.shape * free).coerceIn(-1f, 1f) + 1
        val i = min(3, o.toInt())
        val j = min(1, s.toInt())
        val (u, v) = o - i to s - j
        mouth(i, j, (1 - u) * (1 - v))
        mouth(i, j + 1, (1 - u) * v)
        mouth(i + 1, j, u * (1 - v))
        mouth(i + 1, j + 1, u * v)
        add("press", m.press)
        if (p.smile >= 0) add("smile", p.smile) else add("serious", min(1f, -p.smile / 0.3f))
        if (p.brow >= 0) add("brow_up", p.brow) else add("brow_down", -p.brow)
        val b = p.blink.coerceIn(0f, 1f)
        if (b < 0.5f) add("blink_half", b * 2) else {
            add("blink_half", (1 - b) * 2)
            add("blink", b * 2 - 1)
        }
        val open = 1 - b
        add(if (p.gazeX > 0) "gaze_right" else "gaze_left", abs(p.gazeX) * open)
        add(if (p.gazeY > 0) "gaze_up" else "gaze_down", abs(p.gazeY) * open)
    }

    private fun mouth(open: Int, shape: Int, w: Float) {
        // Closed and neutral is the portrait itself.
        if (open != 0 || shape != 1) add("mouth_${open}_$shape", w)
    }

    private fun turn(name: String, w: Float) {
        val l = rig.layer[name] ?: return
        if (w < 0.002f || heads == HEAD) return
        head[heads * 2] = l.toFloat()
        head[heads++ * 2 + 1] = w * rig.info.states[l].scale
    }

    private fun add(name: String, w: Float) {
        val l = rig.layer[name] ?: return
        val s = rig.info.states[l]
        if (w < 0.004f) return
        if (faces < FACE) {
            face[faces * 2] = l.toFloat()
            face[faces++ * 2 + 1] = w * s.scale
        }
        if (s.patch >= 0 && patches < PATCHES) {
            val at = rig.info.places[s.patch]
            val r = rig.info.rects.getValue(s.group)
            for (k in 0..3) {
                place[patches * 4 + k] = at[k].toFloat()
                rect[patches * 4 + k] = r[k]
            }
            weight[patches++] = w
        }
    }

    companion object {
        const val HEAD = 3
        const val FACE = 12
        const val PATCHES = 7
    }
}

/** Where a person is drawn, in pixels from the top left corner. */
class Cell(val x: Int, val y: Int, val width: Int, val height: Int, /** Rounded corners, in pixels. */ val radius: Float = 0f)

/**
 * Draws everybody on the call at 30 frames per second, the speed of a video call. Motion is added,
 * not faded: first the head is turned, then the face moves inside it, then teeth and eyelids are laid
 * on top.
 */
class AvatarRenderer(/** Null for somebody who has no face yet. */ private val rigs: List<Rig?>, private val cells: (Int, Int) -> List<Cell>, private val next: (Int, Float) -> Pose) : GLSurfaceView.Renderer {
    private var program = 0
    private val textures = IntArray(3 * rigs.size)
    private val mixes = rigs.map { r -> r?.let(::Mix) }
    private var places: List<Cell> = emptyList()
    private var last = 0L
    private var height = 1
    private var time = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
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
            if (rig != null) listOf(rig.face, rig.patches).forEachIndexed { i, b ->
                glActiveTexture(GL_TEXTURE0 + i)
                glBindTexture(GL_TEXTURE_2D, textures[n * 3 + i])
                GLUtils.texImage2D(GL_TEXTURE_2D, 0, b, 0)
                params(GL_TEXTURE_2D)
            }
            if (rig == null) return@forEachIndexed
            glActiveTexture(GL_TEXTURE2)
            glBindTexture(GL_TEXTURE_2D_ARRAY, textures[n * 3 + 2])
            rig.fields.position(0)
            glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RG8_SNORM, rig.info.grid, rig.info.grid, rig.info.states.size, 0, GL_RG, GL_BYTE, rig.fields)
            params(GL_TEXTURE_2D_ARRAY)
        }
        val e = glGetError()
        BlackBox.note("rostos: ${rigs.count { it != null }} em ${glGetString(GL_RENDERER)}${if (e != GL_NO_ERROR) ", erro $e" else ""}")
        last = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        height = h
        places = cells(w, h)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.033f else (now - last) / 1e9f
        if (last != 0L && dt < 0.030f) Thread.sleep(((0.033f - dt) * 1000).toLong().coerceAtLeast(0))
        val step = if (last == 0L) 0.033f else ((System.nanoTime() - last) / 1e9f).coerceAtMost(0.1f)
        last = System.nanoTime()
        time += step
        glClearColor(BEHIND[0], BEHIND[1], BEHIND[2], 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glUseProgram(program)
        for (i in rigs.indices) places.getOrNull(i)?.let { draw(i, it, next(i, step)) }
    }

    private fun draw(n: Int, cell: Cell, pose: Pose) {
        val rig = rigs[n] ?: return
        val mix = mixes[n]!!
        mix.set(pose)
        glViewport(cell.x, height - cell.y - cell.height, cell.width, cell.height)
        for (i in 0..1) {
            glActiveTexture(GL_TEXTURE0 + i)
            glBindTexture(GL_TEXTURE_2D, textures[n * 3 + i])
        }
        glActiveTexture(GL_TEXTURE2)
        glBindTexture(GL_TEXTURE_2D_ARRAY, textures[n * 3 + 2])
        fun at(n: String) = glGetUniformLocation(program, n)
        glUniform1i(at("face"), 0)
        glUniform1i(at("patches"), 1)
        glUniform1i(at("fields"), 2)
        glUniform2f(at("view"), cell.width.toFloat(), cell.height.toFloat())
        glUniform1f(at("radius"), cell.radius)
        glUniform3f(at("behind"), BEHIND[0], BEHIND[1], BEHIND[2])
        glUniform2f(at("image"), rig.info.image[0].toFloat(), rig.info.image[1].toFloat())
        glUniform3f(at("toImage"), rig.info.toImage[0], rig.info.toImage[1], rig.info.toImage[2])
        glUniform2f(at("atlas"), rig.info.atlas[0].toFloat(), rig.info.atlas[1].toFloat())
        glUniform1f(at("frame"), rig.info.frame.toFloat())
        glUniform1f(at("chin"), rig.info.chin)
        glUniform1f(at("breath"), pose.breath)
        glUniform1f(at("time"), (time + n * 7.3f) % 97f)
        glUniform2fv(at("head"), Mix.HEAD, mix.head, 0)
        glUniform2fv(at("moves"), Mix.FACE, mix.face, 0)
        glUniform4fv(at("place"), Mix.PATCHES, mix.place, 0)
        glUniform4fv(at("rect"), Mix.PATCHES, mix.rect, 0)
        glUniform1fv(at("weight"), Mix.PATCHES, mix.weight, 0)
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
            uniform sampler2DArray fields;
            uniform vec2 view, image, atlas;
            uniform vec3 toImage;
            uniform float frame, chin, breath, time, radius;
            uniform vec3 behind;
            uniform vec2 head[${Mix.HEAD}];
            uniform vec2 moves[${Mix.FACE}];
            uniform vec4 place[${Mix.PATCHES}];
            uniform vec4 rect[${Mix.PATCHES}];
            uniform float weight[${Mix.PATCHES}];

            vec2 field(vec2 at, vec2 m) { return texture(fields, vec3(at / frame, m.x)).rg * m.y * (127.0 / 127.0); }

            void main() {
                // The portrait covers the screen like the picture of a video call, head in the upper half.
                // Never closer than a face at arm's length; a tile, being smaller, may come a little closer.
                float k = min(max(view.x / image.x, view.y / image.y), view.x / (image.x * (radius > 0.0 ? 0.44 : 0.5)));
                vec2 shown = view / k;
                vec2 px = vec2((image.x - shown.x) * 0.5, max(0.0, (image.y - shown.y) * 0.35)) + uv * shown;
                vec2 at = (px - toImage.yz) / toImage.x;

                // Shoulders rise and fall a little with the breath.
                float body = smoothstep(chin - 10.0, chin + 130.0, at.y);
                at.y += breath * 1.5 * body;

                vec2 turned = at;
                for (int i = 0; i < ${Mix.HEAD}; i++) if (head[i].y != 0.0) turned += field(at, head[i]);
                vec2 moved = turned;
                for (int i = 0; i < ${Mix.FACE}; i++) if (moves[i].y != 0.0) moved += field(turned, moves[i]);
                vec3 c = texture(face, (moved * toImage.x + toImage.yz) / image).rgb;

                vec4 inside = vec4(0.0);
                for (int i = 0; i < ${Mix.PATCHES}; i++) {
                    if (weight[i] <= 0.0) continue;
                    vec2 q = (turned - rect[i].xy) / rect[i].zw;
                    if (q.x <= 0.0 || q.y <= 0.0 || q.x >= 1.0 || q.y >= 1.0) continue;
                    inside += texture(patches, (place[i].xy + 0.5 + q * (place[i].zw - 1.0)) / atlas) * weight[i];
                }
                c = c * (1.0 - min(inside.a, 1.0)) + inside.rgb;

                // A short portrait does not reach the floor: it ends in the dark.
                if (shown.y > image.y) c = mix(c, behind, smoothstep(image.y - 90.0, image.y - 6.0, px.y));

                // The faint noise of a small camera keeps the picture from looking painted.
                float n = fract(sin(dot(floor(px * 1.5), vec2(12.9898, 78.233)) + time * 43.7) * 43758.5453);
                c += (n - 0.5) * 0.018;
                vec2 corner = max(abs(uv * view - view * 0.5) - view * 0.5 + radius, 0.0);
                color = vec4(mix(c, behind, radius > 0.0 ? smoothstep(radius - 1.0, radius + 1.0, length(corner)) : 0.0), 1.0);
            }"""
    }
}
