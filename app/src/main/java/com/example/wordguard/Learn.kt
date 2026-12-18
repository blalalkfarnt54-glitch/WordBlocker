package com.example.wordguard

import android.content.Context
import java.util.Locale
import kotlin.math.abs

object Learn {
    private const val KEY = "ex"
    private const val MAX = 80
    private const val RADIUS = 0.30f

    class Ex(val bad: Boolean, val e: Float, val c: Float, val s: Float)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("p", 0)

    private fun load(ctx: Context): MutableList<Ex> {
        val raw = sp(ctx).getString(KEY, "") ?: ""
        val l = ArrayList<Ex>()
        for (line in raw.split("\n")) {
            val p = line.split(",")
            if (p.size != 4) continue
            val e = p[1].toFloatOrNull() ?: continue
            val c = p[2].toFloatOrNull() ?: continue
            val s = p[3].toFloatOrNull() ?: continue
            l.add(Ex(p[0] == "1", e, c, s))
        }
        return l
    }

    private fun save(ctx: Context, l: List<Ex>) {
        val sb = StringBuilder()
        for (x in l) {
            sb.append(if (x.bad) "1" else "0").append(',')
                .append(x.e).append(',').append(x.c).append(',').append(x.s).append('\n')
        }
        sp(ctx).edit().putString(KEY, sb.toString()).apply()
    }

    fun add(ctx: Context, bad: Boolean, e: Float, c: Float, s: Float) {
        val l = load(ctx)
        l.add(Ex(bad, e, c, s))
        while (l.size > MAX) l.removeAt(0)
        save(ctx, l)
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().putString(KEY, "").putLong("l_t", 0L).apply()
    }

    fun floor(ctx: Context, def: Float): Float {
        var f = def
        for (x in load(ctx)) {
            if (x.bad && x.c - 0.10f < f) f = x.c - 0.10f
        }
        return maxOf(f, 0.10f)
    }

    private fun dist(x: Ex, e: Float, c: Float, s: Float): Float {
        var d = abs(x.e - e) + abs(x.c - c)
        if (x.s >= 0f && s >= 0f) d += 1.5f * abs(x.s - s)
        return d
    }

    // 1 = أقرب مثال "خطر"، -1 = أقرب مثال "آمن"، 0 = لا شيء قريب
    fun judge(ctx: Context, e: Float, c: Float, s: Float): Int {
        if (e < 0.12f && c < 0.18f) return 0
        val l = load(ctx)
        if (l.isEmpty()) return 0
        var best = 99f
        var bad = false
        for (x in l) {
            val d = dist(x, e, c, s)
            if (d < best) {
                best = d
                bad = x.bad
            }
        }
        if (best > RADIUS) return 0
        return if (bad) 1 else -1
    }

    fun setLast(ctx: Context, e: Float, c: Float, s: Float) {
        sp(ctx).edit().putFloat("l_e", e).putFloat("l_c", c).putFloat("l_s", s)
            .putLong("l_t", System.currentTimeMillis()).apply()
    }

    fun markLastSafe(ctx: Context): String? {
        val s = sp(ctx)
        if (s.getLong("l_t", 0L) == 0L) return null
        val e = s.getFloat("l_e", 0f)
        val c = s.getFloat("l_c", 0f)
        val k = s.getFloat("l_s", -1f)
        add(ctx, false, e, c, k)
        s.edit().putLong("l_t", 0L).apply()
        return "تم حفظه كآمن: " + String.format(Locale.US, "E %.2f | C %.2f | S %.2f", e, c, k)
    }

    fun summary(ctx: Context): String {
        val l = load(ctx)
        val bad = l.count { it.bad }
        var t = "أمثلة محفوظة: " + bad + " خطر • " + (l.size - bad) + " آمن"
        val s = sp(ctx)
        if (s.getLong("l_t", 0L) != 0L) {
            t += "\nآخر منع: " + String.format(
                Locale.US, "E %.2f • C %.2f • S %.2f",
                s.getFloat("l_e", 0f), s.getFloat("l_c", 0f), s.getFloat("l_s", -1f)
            )
        }
        return t
    }
}
