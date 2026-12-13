import re
import shutil

D = 'proj/app/src/main/java/com/example/wordguard/'
shutil.copy('repo/Learn.kt', D + 'Learn.kt')


def edit(name, pattern, fn):
    p = D + name
    s = open(p, encoding='utf-8').read()
    s2, n = re.subn(pattern, fn, s, count=1)
    assert n == 1, 'patch2 failed: ' + name + ' :: ' + pattern
    open(p, 'w', encoding='utf-8').write(s2)


MARK = r'''
    private var markView: android.widget.TextView? = null

    private fun grab(done: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { done(null); return }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                        var bmp: Bitmap? = null
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                            bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            r.hardwareBuffer.close()
                        } catch (_: Throwable) {}
                        done(bmp)
                    }

                    override fun onFailure(code: Int) { done(null) }
                })
        } catch (_: Throwable) { done(null) }
    }

    private fun markUpdate() {
        val pkg = rootInActiveWindow?.packageName?.toString() ?: return
        val pm = getSystemService(PowerManager::class.java)
        val on = pm != null && pm.isInteractive && quizView == null && pkg != packageName &&
            visionApps.any { pkg.contains(it) }
        if (on && markView == null) addMark()
        if (!on && markView != null) removeMark()
    }

    private fun addMark() {
        val b = android.widget.TextView(this)
        b.text = "🚩"
        b.textSize = 20f
        b.gravity = Gravity.CENTER
        b.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#88000000"))
        }
        b.setOnClickListener { markNow() }
        val lp = WindowManager.LayoutParams(
            dp(46), dp(46),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.LEFT or Gravity.TOP
        lp.x = dp(4)
        lp.y = (resources.displayMetrics.heightPixels * 0.30f).toInt()
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(b, lp)
            markView = b
        } catch (_: Throwable) {}
    }

    private fun removeMark() {
        val v = markView ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) {}
        markView = null
    }

    private fun markNow() {
        if (visionBusy) return
        visionBusy = true
        val v = markView
        v?.visibility = View.INVISIBLE
        visionHandler.postDelayed({
            grab { bmp ->
                v?.visibility = View.VISIBLE
                if (bmp == null) {
                    visionBusy = false
                    return@grab
                }
                Thread {
                    val p = try { Vision.measure(this@GuardService, bmp) } catch (_: Throwable) { null }
                    visionHandler.post { markDone(p) }
                }.start()
            }
        }, 120)
    }

    private fun markDone(p: FloatArray?) {
        visionBusy = false
        if (p == null) {
            Toast.makeText(this, "تعذر القياس", Toast.LENGTH_SHORT).show()
            return
        }
        val weak = p[0] < 0.12f && p[1] < 0.18f
        if (!weak) Learn.add(this, true, p[0], p[1], p[2])
        Memory.remember(this, rootInActiveWindow, resources.displayMetrics.heightPixels)
        val nums = String.format(java.util.Locale.US, "E %.2f | C %.2f | S %.2f", p[0], p[1], p[2])
        val head = if (weak) "النموذج ما شاف شي واضح، حُفظ العنوان فقط: " else "تم التعليم: "
        Toast.makeText(this, head + nums, Toast.LENGTH_LONG).show()
        lastAction = SystemClock.elapsedRealtime()
        Vision.halt(this)
        visionHandler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 120)
    }

'''

# GuardService: تحديث الزر مع كل دورة فحص
edit('GuardService.kt', r'\n\s+visionScan\(\)\n', lambda m: '\n                      markUpdate()' + m.group(0))
# GuardService: دوال التعليم
edit('GuardService.kt', r'override fun onInterrupt\(\) \{\}', lambda m: MARK + '    ' + m.group(0))

# MainActivity: بطاقة الأمثلة
edit('MainActivity.kt', r'private lateinit var activate: Button',
     lambda m: 'private lateinit var learnLine: TextView\n              ' + m.group(0))

CARD = '''root.addView(visionLine, lp(6))

                  learnLine = label("", 13f, "#CFE3D8")
                  learnLine.gravity = Gravity.CENTER
                  root.addView(learnLine, lp(16))
                  root.addView(button("آخر منع كان خطأ (علّمه كآمن)", false) {
                      val r = Learn.markLastSafe(this)
                      Toast.makeText(this, r ?: "ما في منع محفوظ", Toast.LENGTH_LONG).show()
                      refresh()
                  }, lp(8))
                  root.addView(button("مسح الأمثلة المحفوظة", false) {
                      Learn.clear(this)
                      refresh()
                  }, lp(8))
'''
edit('MainActivity.kt', r'root\.addView\(visionLine, lp\(6\)\)\n', lambda m: CARD)
edit('MainActivity.kt', r'private fun refresh\(\) \{\n',
     lambda m: m.group(0) + '                  learnLine.text = Learn.summary(this)\n')
