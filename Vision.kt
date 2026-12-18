package com.example.wordguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale

object Vision {
    // ===== أرقام الضبط =====
    private const val DEBUG = true          // غيّرها إلى false لإخفاء الأرقام
    private const val NOW_STRONG = 0.50f
    private const val PEND_STRONG = 0.30f
    private const val SOFT_MIN = 0.30f
    private const val SKIN_MIN = 0.12f
    private const val SKIN_HIGH = 0.30f
    private const val NOW_SOFT_SKIN = 0.55f
    private const val NOW_SOFT_ALONE = 0.70f
    private const val PEND_SOFT_ALONE = 0.55f
    private const val FACE_MIN = 0.35f      // وجه امرأة
    private const val SHEER_SKIN = 0.25f    // وجه + جلد كثير: يحتاج تأكيد
    private const val SHEER_HIGH = 0.40f    // وجه + جلد كثير جداً: طلوع فوري
    private const val CONFIRM_MS = 3000L
    // =======================

    private const val S = 640
    private const val K = 256
    private const val SKIN_CLASS = 2

    private var ip: Interpreter? = null
    private var big: Interpreter? = null
    private var bigFailed = false
    private var sk: Interpreter? = null
    private var skFailed = false
    private var out: Array<Array<FloatArray>>? = null
    private var skOut: Array<Array<Array<FloatArray>>>? = null
    private var pendingAt = 0L
    private var focusReq: AudioFocusRequest? = null
    private var lastToast: Toast? = null

    private val names = arrayOf(
        "FEMALE_GENITALIA_COVERED", "FACE_FEMALE", "BUTTOCKS_EXPOSED", "FEMALE_BREAST_EXPOSED",
        "FEMALE_GENITALIA_EXPOSED", "MALE_BREAST_EXPOSED", "ANUS_EXPOSED", "FEET_EXPOSED", "BELLY_COVERED",
        "FEET_COVERED", "ARMPITS_COVERED", "ARMPITS_EXPOSED", "FACE_MALE", "BELLY_EXPOSED",
        "MALE_GENITALIA_EXPOSED", "ANUS_COVERED", "FEMALE_BREAST_COVERED", "BUTTOCKS_COVERED"
    )
    private val strong = intArrayOf(2, 3, 4, 6, 14)
    private val soft = intArrayOf(0, 15, 16, 17)

    private val sq: Bitmap = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
    private val cv = Canvas(sq)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val px = IntArray(S * S)
    private val bb: ByteBuffer = ByteBuffer.allocateDirect(S * S * 3 * 4).order(ByteOrder.nativeOrder())

    private val skSq: Bitmap = Bitmap.createBitmap(K, K, Bitmap.Config.ARGB_8888)
    private val skCv = Canvas(skSq)
    private val skPx = IntArray(K * K)
    private val skIn: ByteBuffer = ByteBuffer.allocateDirect(K * K * 3 * 4).order(ByteOrder.nativeOrder())

    private var bs = 0f
    private var bsC = 0
    private var bf = 0f
    private var bfC = 0
    private var bface = 0f

    private fun loadModel(ctx: Context, file: String, threads: Int): Interpreter {
        val fd = ctx.assets.openFd(file)
        val map = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        val opts = Interpreter.Options()
        opts.setNumThreads(threads)
        return Interpreter(map, opts)
    }

    private fun load(ctx: Context): Interpreter {
        val cur = ip
        if (cur != null) return cur
        val made = loadModel(ctx, "nudenet.tflite", 4)
        ip = made
        return made
    }

    private fun loadBig(ctx: Context): Interpreter? {
        if (bigFailed) return null
        val cur = big
        if (cur != null) return cur
        return try {
            val m = loadModel(ctx, "nudenet_m.tflite", 4)
            big = m
            m
        } catch (t: Throwable) {
            bigFailed = true
            null
        }
    }

    private fun toast(ctx: Context, s: String) {
        Handler(Looper.getMainLooper()).post {
            lastToast?.cancel()
            val t = Toast.makeText(ctx, s, Toast.LENGTH_SHORT)
            lastToast = t
            t.show()
        }
    }

    private fun fmt(i: Int, v: Float): String = names[i] + " " + String.format(Locale.US, "%.2f", v)

    private fun pauseKeys(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
        } catch (_: Throwable) {
        }
    }

    private fun stopMedia(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setOnAudioFocusChangeListener { }
                .build()
            focusReq = req
            am.requestAudioFocus(req)
        } catch (_: Throwable) {
        }
        pauseKeys(ctx)
        val h = Handler(Looper.getMainLooper())
        h.postDelayed({ pauseKeys(ctx) }, 1200)
        h.postDelayed({
            try {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val r = focusReq
                if (r != null) am.abandonAudioFocusRequest(r)
            } catch (_: Throwable) {
            }
        }, 4000)
    }

    private fun skinRatio(ctx: Context, src: Bitmap, r: Rect): Float {
        if (skFailed) return -1f
        try {
            val m: Interpreter = sk ?: loadModel(ctx, "skin.tflite", 2).also { sk = it }
            skCv.drawBitmap(src, r, Rect(0, 0, K, K), paint)
            skSq.getPixels(skPx, 0, K, 0, 0, K, K)
            skIn.clear()
            for (p in skPx) {
                skIn.putFloat(((p shr 16) and 255) / 127.5f - 1f)
                skIn.putFloat(((p shr 8) and 255) / 127.5f - 1f)
                skIn.putFloat((p and 255) / 127.5f - 1f)
            }
            skIn.rewind()
            val sh: IntArray = m.getOutputTensor(0).shape()
            if (sh.size != 4) {
                skFailed = true
                return -1f
            }
            val cur = skOut
            val o: Array<Array<Array<FloatArray>>> =
                if (cur != null && cur[0].size == sh[1] && cur[0][0].size == sh[2] && cur[0][0][0].size == sh[3]) cur
                else Array(1) { Array(sh[1]) { Array(sh[2]) { FloatArray(sh[3]) } } }.also { skOut = it }
            m.run(skIn, o)
            var cnt = 0
            for (y in 0 until sh[1]) {
                for (x in 0 until sh[2]) {
                    val v = o[0][y][x]
                    var best = 0
                    for (c in 1 until sh[3]) {
                        if (v[c] > v[best]) best = c
                    }
                    if (best == SKIN_CLASS) cnt++
                }
            }
            return cnt.toFloat() / (sh[1] * sh[2])
        } catch (t: Throwable) {
            skFailed = true
            return -1f
        }
    }

    // يفحص بالنموذج الصغير، وإذا شك يعيد الفحص بالنموذج الكبير ويأخذ الأعلى
    private fun detect(ctx: Context, src: Bitmap, r: Rect) {
        scan(load(ctx), src, r)
        if (bface < FACE_MIN && bs < 0.12f && bf < 0.18f) return
        val b = loadBig(ctx) ?: return
        val s1 = bs
        val sc1 = bsC
        val f1 = bf
        val fc1 = bfC
        val fa1 = bface
        scan(b, src, r)
        if (s1 > bs) { bs = s1; bsC = sc1 }
        if (f1 > bf) { bf = f1; bfC = fc1 }
        if (fa1 > bface) bface = fa1
    }

    @Synchronized
    fun isUnsafe(ctx: Context, src: Bitmap): Boolean {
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

        val fl = Learn.floor(ctx, SOFT_MIN)
        var level = 0
        var why = ""
        var dE = 0f
        var dC = 0f
        var dF = 0f
        var dS = -2f
        for (r in tiles) {
            detect(ctx, src, r)
            if (bs > dE) dE = bs
            if (bf > dC) dC = bf
            if (bface > dF) dF = bface
            var lv = 0
            var w2 = ""
            if (bs >= NOW_STRONG) { lv = 2; w2 = fmt(bsC, bs) }
            else if (bs >= PEND_STRONG) { lv = 1; w2 = fmt(bsC, bs) }
            val faceOn = bface >= FACE_MIN
            if (bf >= fl || faceOn) {
                val skin = skinRatio(ctx, src, r)
                if (skin > dS) dS = skin
                if (bf >= SOFT_MIN) {
                    var l2 = 0
                    if (skin >= 0f) {
                        if (skin >= SKIN_HIGH) l2 = 2
                        else if (skin >= SKIN_MIN) l2 = if (bf >= NOW_SOFT_SKIN) 2 else 1
                    } else {
                        l2 = if (bf >= NOW_SOFT_ALONE) 2 else if (bf >= PEND_SOFT_ALONE) 1 else 0
                    }
                    if (l2 > lv) {
                        lv = l2
                        w2 = fmt(bfC, bf) + " skin " + String.format(Locale.US, "%.2f", skin)
                    }
                }
                if (faceOn && skin >= SHEER_SKIN) {
                    val l3 = if (skin >= SHEER_HIGH) 2 else 1
                    if (l3 > lv) {
                        lv = l3
                        w2 = "SHEER face " + String.format(Locale.US, "%.2f", bface) +
                            " skin " + String.format(Locale.US, "%.2f", skin)
                    }
                }
            }
            if (lv > level) { level = lv; why = w2 }
        }

        val verdict = Learn.judge(ctx, dE, dC, dS)
        if (verdict == 1 && level < 2) { level = 2; why = "LEARNED" }
        else if (verdict == -1 && dE < PEND_STRONG) level = 0

        if (DEBUG && (dE >= 0.20f || dC >= 0.25f || dF >= FACE_MIN)) {
            val sTxt = if (dS < -1.5f) "-" else if (dS < 0f) "n/a" else String.format(Locale.US, "%.2f", dS)
            toast(ctx, String.format(Locale.US, "EXP %.2f | COV %.2f | FACE %.2f | SKIN %s", dE, dC, dF, sTxt))
        }

        val now = SystemClock.elapsedRealtime()
        if (level == 0) return false
        if (level == 2 || now - pendingAt < CONFIRM_MS) {
            pendingAt = 0L
            Learn.setLast(ctx, dE, dC, dS)
            toast(ctx, "STOP: " + why)
            stopMedia(ctx)
            try { Thread.sleep(500) } catch (_: Throwable) {}
            return true
        }
        pendingAt = now
        return false
    }

    @Synchronized
    fun measure(ctx: Context, src: Bitmap): FloatArray {
        val w = src.width
        val h = src.height
        val parts = ArrayList<Rect>()
        if (h > w + w / 4) {
            parts.add(Rect(0, (h - w) / 2, w, (h - w) / 2 + w))
            parts.add(Rect(0, 0, w, w))
            parts.add(Rect(0, h - w, w, h))
        } else {
            parts.add(Rect(0, 0, w, h))
        }
        var e = 0f
        var c = 0f
        var s = -1f
        for (r in parts) {
            detect(ctx, src, r)
            if (bs > e) e = bs
            if (bf > c) c = bf
            val sk2 = skinRatio(ctx, src, r)
            if (sk2 > s) s = sk2
        }
        return floatArrayOf(e, c, s)
    }

    private fun scan(m: Interpreter, src: Bitmap, r: Rect) {
        bs = 0f; bsC = 0; bf = 0f; bfC = 0; bface = 0f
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
            if (nc > 1) {
                val fv: Float = if (cf) o[0][5][i] else o[0][i][5]
                if (fv > bface) bface = fv
            }
            for (c in strong) {
                if (c < nc) {
                    val v: Float = if (cf) o[0][4 + c][i] else o[0][i][4 + c]
                    if (v > bs) { bs = v; bsC = c }
                }
            }
            for (c in soft) {
                if (c < nc) {
                    val v: Float = if (cf) o[0][4 + c][i] else o[0][i][4 + c]
                    if (v > bf) { bf = v; bfC = c }
                }
            }
        }
    }
}
