package com.example.starremover

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Color
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException

enum class Profile(val label: String, val threads: Int, val idleRatio: Float) {
    HEMAT("Hemat", 2, 1.0f),
    SEIMBANG("Seimbang", 3, 0.3f),
    CEPAT("Cepat", 4, 0f)
}

class StarRemover private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val profile: Profile
) : AutoCloseable {

    private val inName = session.inputNames.first()
    private val inShape = (session.inputInfo.values.first().info as TensorInfo).shape
    private val nchw = inShape.size == 4 && inShape[1] == 3L

    val tile: Int = run {
        val s = if (nchw) inShape[2] else inShape[1]
        if (s > 0) s.toInt() else 256
    }
    // Discard a wider border around each inference tile to avoid edge artifacts.
    // For a 256px model this uses a 64px safe border and a 128px stride.
    private val margin = minOf(64, tile / 4)
    private val stride = tile - 2 * margin

    fun process(
        src: Bitmap,
        starsOnly: Boolean,
        thermalStatus: () -> Int,
        isCancelled: () -> Boolean,
        onStatus: (String) -> Unit,
        onProgress: (Float) -> Unit
    ): Bitmap {
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val plane = tile * tile
        val px = IntArray(plane)
        val inBuf = FloatArray(plane * 3)
        val o = FloatArray(plane * 3)
        val shape = if (nchw) longArrayOf(1, 3, tile.toLong(), tile.toLong())
        else longArrayOf(1, tile.toLong(), tile.toLong(), 3)

        val cols = (w + stride - 1) / stride
        val rows = (h + stride - 1) / stride
        var done = 0
        var cy = 0
        while (cy < h) {
            var cx = 0
            while (cx < w) {
                if (isCancelled()) throw CancellationException("Dibatalkan")
                val t0 = System.nanoTime()
                fetchTile(src, cx - margin, cy - margin, px, w, h)
                for (i in 0 until plane) {
                    val p = px[i]
                    val r = Color.red(p) / 255f
                    val g = Color.green(p) / 255f
                    val b = Color.blue(p) / 255f
                    if (nchw) {
                        inBuf[i] = r; inBuf[plane + i] = g; inBuf[2 * plane + i] = b
                    } else {
                        inBuf[i * 3] = r; inBuf[i * 3 + 1] = g; inBuf[i * 3 + 2] = b
                    }
                }
                var outNchw = nchw
                OnnxTensor.createTensor(env, FloatBuffer.wrap(inBuf), shape).use { input ->
                    session.run(mapOf(inName to input)).use { res ->
                        val ot = res[0] as OnnxTensor
                        val s = ot.info.shape
                        outNchw = s.size == 4 && s[1] == 3L
                        val fb = ot.floatBuffer
                        require(fb.remaining() == o.size) { "Ukuran output model tidak cocok dengan input" }
                        fb.get(o)
                    }
                }
                val cw = minOf(stride, w - cx)
                val ch = minOf(stride, h - cy)
                val core = IntArray(cw * ch)
                for (y in 0 until ch) {
                    for (x in 0 until cw) {
                        val ti = (y + margin) * tile + (x + margin)
                        var r: Float; var g: Float; var b: Float
                        if (outNchw) {
                            r = o[ti]; g = o[plane + ti]; b = o[2 * plane + ti]
                        } else {
                            r = o[ti * 3]; g = o[ti * 3 + 1]; b = o[ti * 3 + 2]
                        }
                        if (starsOnly) {
                            val p = px[ti]
                            r = Color.red(p) / 255f - r
                            g = Color.green(p) / 255f - g
                            b = Color.blue(p) / 255f - b
                        }
                        core[y * cw + x] = Color.rgb(to8(r), to8(g), to8(b))
                    }
                }
                out.setPixels(core, 0, cw, cx, cy, cw, ch)
                done++
                onProgress(done / (cols * rows).toFloat())

                val tileMs = (System.nanoTime() - t0) / 1_000_000
                var pause = (tileMs * profile.idleRatio).toLong()
                val ts = thermalStatus()
                if (ts >= 2) pause = maxOf(pause, tileMs * 2)
                if (pause > 0) sleepChecked(pause, isCancelled)
                while (thermalStatus() >= 3) {
                    onStatus("HP terlalu panas, menunggu dingin...")
                    sleepChecked(5000, isCancelled)
                }
                cx += stride
            }
            cy += stride
        }
        return out
    }

    private fun sleepChecked(ms: Long, isCancelled: () -> Boolean) {
        var left = ms
        while (left > 0) {
            if (isCancelled()) throw CancellationException("Dibatalkan")
            val step = minOf(left, 250L)
            Thread.sleep(step)
            left -= step
        }
    }

    private fun to8(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    private fun fetchTile(src: Bitmap, x0: Int, y0: Int, px: IntArray, w: Int, h: Int) {
        if (x0 >= 0 && y0 >= 0 && x0 + tile <= w && y0 + tile <= h) {
            src.getPixels(px, 0, tile, x0, y0, tile, tile)
        } else {
            for (y in 0 until tile) {
                val sy = reflect(y0 + y, h)
                for (x in 0 until tile) {
                    px[y * tile + x] = src.getPixel(reflect(x0 + x, w), sy)
                }
            }
        }
    }

    private fun reflect(v: Int, n: Int): Int {
        var a = v
        if (a < 0) a = -a
        if (a >= n) a = 2 * (n - 1) - a
        return a.coerceIn(0, n - 1)
    }

    override fun close() {
        session.close()
    }

    companion object {
        fun create(modelPath: String, profile: Profile): StarRemover {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(profile.threads)
                setInterOpNumThreads(1)
                addConfigEntry("session.intra_op.allow_spinning", "0")
                setCPUArenaAllocator(false)
            }
            return StarRemover(env, env.createSession(modelPath, opts), profile)
        }
    }
}