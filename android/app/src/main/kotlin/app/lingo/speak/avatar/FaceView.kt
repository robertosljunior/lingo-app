package app.lingo.speak.avatar

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.Choreographer
import android.view.View
import app.lingo.core.talk.Beat
import app.lingo.core.talk.Evenness
import app.lingo.core.talk.Pose
import app.lingo.speak.diagnostics.BlackBox
import java.util.Locale

/**
 * The faces of a call on the screen. Pictures are asked for in time with the screen, thirty a second, whatever its rate; the
 * drawing thread never sleeps while it holds the picture, and nothing is drawn while nobody can see it.
 *
 * @param alive told on the main thread: true when a picture has been drawn and the photo in front of it may go, false when the
 * app went to the back and the photo has to wait there for its return
 * @param broken told on the main thread when this phone cannot draw faces
 * @param even counts how evenly the pictures come
 */
class FaceView(context: Context, rigs: List<Rig?>, cells: (Int, Int) -> List<Cell>, next: (Int, Float) -> Pose, private val alive: (Boolean) -> Unit, private val even: Evenness = Evenness(), private val broken: () -> Unit) : GLSurfaceView(context), Choreographer.FrameCallback {
    private val beat = Beat()
    private var running = false
    @Volatile private var greeted = false

    init {
        setEGLContextClientVersion(3)
        setRenderer(AvatarRenderer(rigs, cells, next, shown = ::seen, broken = { post(broken) }))
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    private fun seen(nanos: Long) {
        even.shown(nanos)
        if (greeted) return
        greeted = true
        post { alive(true) }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        if (beat.due(frameTimeNanos)) requestRender()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun run(on: Boolean) {
        if (on == running) return
        running = on
        if (on) Choreographer.getInstance().postFrameCallback(this) else {
            Choreographer.getInstance().removeFrameCallback(this)
            even.rest()
            greeted = false
            alive(false)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        run(windowVisibility == View.VISIBLE)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        run(isAttachedToWindow && visibility == View.VISIBLE)
    }

    override fun onDetachedFromWindow() {
        run(false)
        if (even.pictures > 30) BlackBox.note(String.format(Locale.ROOT, "rostos: %d quadros, metade em até %d ms, 95%% em até %d ms, %.1f%% passaram de 50 ms", even.pictures, even.within(0.5f), even.within(0.95f), even.later(50) * 100))
        super.onDetachedFromWindow()
    }
}
