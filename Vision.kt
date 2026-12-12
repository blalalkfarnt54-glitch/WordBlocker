package com.example.wordguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

object Vision {
    private const val S = 640
    private var ip: Interpreter? = null
    private var out: Array<Array<FloatArray>>? = null
    private val strong = intArrayOf(2, 3, 4, 6, 14)
    private val soft = intArrayOf(0, 15, 16, 17)
    private val sq: Bitmap = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
    private val cv = Canvas(sq)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val px = IntArray(S * S)
    private val bb: ByteBuffer = ByteBuffer.allocateDirect(S * S * 3 * 4).order(ByteOrder.nativeOrder())

    private fun load(ctx: Context): Interpreter {
        val cur = ip
        if (cur != null) return cur
        val fd = ctx.assets.openFd("nudenet.tflite")
        val map = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        val opts = Interpreter.Options()
        opts.setNumThreads(4)
        val made = Interpreter(map, opts)
        ip = made
        return made
    }

    @Synchronized
    fun isUnsafe(ctx: Context, src: Bitmap): Boolean {
        val m = load(ctx)
        val sp = ctx.getSharedPreferences("p", 0)
        val ts = sp.getFloat("t_strong", 0.25f)
        val tf = sp.getFloat("t_soft", 0.35f)
        val w = src.width
        val h = src.height
        val tiles = ArrayList<Rect>()
        if (h > w + w / 4) {
            tiles.add(Rect(0, 0, w, w))
            tiles.add(Rect(0, (h - w) / 2, w, (h - w) / 2 + w))
            tiles.add(Rect(0, h - w, w, h))
        } else {
            tiles.add(Rect(0, 0, w, h))
        }
        for (r in tiles) {
            if (check(m, src, r, ts, tf)) return true
        }
        return false
    }

    private fun check(m: Interpreter, src: Bitmap, r: Rect, ts: Float, tf: Float): Boolean {
        val sc = minOf(S.toFloat() / r.width(), S.toFloat() / r.height())
        val dw = (r.width() * sc).toInt()
        val dh = (r.height() * sc).toInt()
        val x = (S - dw) / 2
        val y = (S - dh) / 2
        cv.drawColor(Color.rgb(114, 114, 114))
        cv.drawBitmap(src, r, Rect(x, y, x + dw, y + dh), paint)
        sq.getPixels(px, 0, S, 0, 0, S, S)
        bb.clear()
        for (p in px) {
            bb.putFloat(((p shr 16) and 255) / 255f)
            bb.putFloat(((p shr 8) and 255) / 255f)
            bb.putFloat((p and 255) / 255f)
        }
        bb.rewind()
        val sh: IntArray = m.getOutputTensor(0).shape()
        val cur = out
        val o: Array<Array<FloatArray>> =
            if (cur != null && cur[0].size == sh[1] && cur[0][0].size == sh[2]) cur
            else Array(1) { Array(sh[1]) { FloatArray(sh[2]) } }.also { out = it }
        m.run(bb, o)
        val cf = sh[1] < sh[2]
        val nc = (if (cf) sh[1] else sh[2]) - 4
        val n = if (cf) sh[2] else sh[1]
        for (i in 0 until n) {
            for (c in strong) {
                if (c < nc) {
                    val v: Float = if (cf) o[0][4 + c][i] else o[0][i][4 + c]
                    if (v >= ts) return true
                }
            }
            for (c in soft) {
                if (c < nc) {
                    val v: Float = if (cf) o[0][4 + c][i] else o[0][i][4 + c]
                    if (v >= tf) return true
                }
            }
        }
        return false
    }
}
