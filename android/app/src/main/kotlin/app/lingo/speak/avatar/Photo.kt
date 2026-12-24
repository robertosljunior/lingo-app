package app.lingo.speak.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min

/** The portraits as photos: somebody who was cut out comes back in front of their wall. */
object Photo {
    /** @param small half the size, for lists; null when this person has no face yet */
    fun load(c: Context, id: String, small: Boolean): Bitmap? = runCatching {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inSampleSize = if (small) 2 else 1 }
        fun read(n: String) = c.assets.open("people/$id/$n").use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
        val face = read("face.webp")
        if (!face.hasAlpha()) return face
        val whole = read("wall.webp").copy(Bitmap.Config.ARGB_8888, true)
        Canvas(whole).drawBitmap(face, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        face.recycle()
        whole.setHasAlpha(false)
        whole
    }.getOrNull()
}

/**
 * How a portrait covers its place on the screen: like the picture of a video call, head in the upper half, and never closer than a
 * face at arm's length; a tile, being smaller, may come a little closer. In a wide place the picture is moved up until the chin
 * is seen. The photo and the moving face both stand like this, so that nothing jumps when one becomes the other.
 *
 * @param scale points of the screen for each of the picture; @param left and @param top what is cut off, in points of the picture
 * @param short the picture ends above the floor, and fades into the dark there
 */
class Framing(val scale: Float, val left: Float, val top: Float, val short: Boolean) {
    companion object {
        /** @param chin where the chin is, from 0 at the top of the picture to 1 */
        fun of(width: Float, height: Float, imageWidth: Float, imageHeight: Float, tile: Boolean, chin: Float): Framing {
            val k = min(max(width / imageWidth, height / imageHeight), width / (imageWidth * if (tile) 0.44f else 0.5f))
            val hidden = max(0f, imageHeight - height / k)
            return Framing(k, (imageWidth - width / k) / 2, max(hidden * 0.35f, min(hidden, (chin + 0.05f) * imageHeight - height / k)), height / k > imageHeight)
        }
    }
}
