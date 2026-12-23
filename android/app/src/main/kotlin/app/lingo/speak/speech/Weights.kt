package app.lingo.speak.speech

import app.lingo.speak.diagnostics.BlackBox
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * A large file that networks read in place. The system keeps it in memory while there is room and
 * forgets parts of it when there is not. Fetching those one by one, at the moment they are needed,
 * takes many times longer than in large pieces, so somebody has to look before each use.
 */
class Weights(private val file: File) : Closeable {
    private val channel = file.inputStream().channel
    private val pieces: List<MappedByteBuffer> = channel.size().let { size -> List(((size + PIECE - 1) / PIECE).toInt()) { i -> channel.map(FileChannel.MapMode.READ_ONLY, i * PIECE, min(PIECE, size - i * PIECE)) } }

    /** Brings back what is missing. When nothing is, this takes a few milliseconds. */
    @Synchronized
    fun fetch() {
        val began = System.nanoTime()
        var buffer: ByteBuffer? = null
        var missing = 0
        for ((i, p) in pieces.withIndex()) if (!p.isLoaded) {
            val b = buffer ?: ByteBuffer.allocateDirect(PIECE.toInt()).also { buffer = it }
            b.clear()
            b.limit(p.capacity())
            while (b.hasRemaining() && channel.read(b, i * PIECE + b.position()) > 0) Unit
            touch(p)
            missing++
        }
        if (missing > 8) BlackBox.note("${file.name}: $missing de ${pieces.size} partes lidas de novo em ${(System.nanoTime() - began) / 1_000_000} ms")
    }

    /** What was only read is the first thing the system forgets; what was used stays longer. */
    private fun touch(p: MappedByteBuffer) {
        var sum = 0
        for (at in 0 until p.capacity() step PAGE) sum += p.get(at)
        used = sum
    }
    @Volatile private var used = 0

    override fun close() = channel.close()

    private companion object {
        const val PIECE = 4L shl 20
        const val PAGE = 4096
    }
}
