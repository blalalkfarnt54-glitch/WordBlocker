import os
import re
import urllib.request

# ---- تنزيل النموذج الكبير ----
URL = 'https://huggingface.co/enaser/blurguard-models/resolve/main/nudenet_640m_640_fp16.tflite'
DST = 'proj/app/src/main/assets/nudenet_m.tflite'
req = urllib.request.Request(URL, headers={'User-Agent': 'Mozilla/5.0'})
with urllib.request.urlopen(req, timeout=300) as resp, open(DST, 'wb') as f:
    f.write(resp.read())
assert os.path.getsize(DST) > 10000000, 'big model download failed'

# ---- القفل الزمني + كلمات الوصف ----
LOCK = r'''
    // ===== القفل الزمني =====
    // الوقت المسموح (24 ساعة): من 15 إلى 17 يعني من 3 العصر إلى 5 المغرب
    private val allowFrom = 15
    private val allowTo = 17
    // التطبيقات المقفولة خارج الوقت. لإضافة تيليجرام زد "telegram" إلى القائمة
    private val lockedApps = listOf("instagram", "musically", "tiktok", "ss.android.ugc")
    private val lockedSites = listOf("instagram.com", "tiktok.com")
    private val browserApps = listOf("chrome", "firefox", "emmx", "sbrowser", "opera", "browser")
    // كلمات الوصف والهاشتاقات التي توقف الفيديو
    private val captionWords = listOf(
        "swimsuit", "bikini", "lingerie", "see through", "see-through", "sexy", "twerk",
        "مايوه", "بكيني", "ملابس داخلية", "لبس شفاف", "ملابس شفافة", "سكسي", "رقص مثير"
    )
    private var lastLock = 0L
    private var lastCap = 0L

    private fun inAllowedTime(): Boolean {
        val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return hr >= allowFrom && hr < allowTo
    }

    private fun lockCollect(n: AccessibilityNodeInfo?, sb: StringBuilder, maxTop: Int, d: Int) {
        if (n == null || d > 25 || sb.length > 3000) return
        val t = n.text?.toString()
        if (!t.isNullOrBlank() && t.length <= 300) {
            val r = android.graphics.Rect()
            n.getBoundsInScreen(r)
            if (r.top <= maxTop) sb.append(t).append(' ')
        }
        for (i in 0 until n.childCount) lockCollect(n.getChild(i), sb, maxTop, d + 1)
    }

    private fun lockHalt() {
        try {
            val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE))
        } catch (_: Throwable) {}
    }

    private fun lockCheck() {
        if (quizView != null) return
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg == packageName) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLock < 1500) return

        var blocked = false
        if (!inAllowedTime()) {
            if (lockedApps.any { pkg.contains(it) }) {
                blocked = true
            } else if (browserApps.any { pkg.contains(it) }) {
                val sb = StringBuilder()
                lockCollect(root, sb, (resources.displayMetrics.heightPixels * 0.22f).toInt(), 0)
                val t = sb.toString().lowercase()
                if (lockedSites.any { t.contains(it) }) blocked = true
            }
        }
        if (blocked) {
            lastLock = now
            lockHalt()
            performGlobalAction(GLOBAL_ACTION_HOME)
            Toast.makeText(this, "مقفول الآن. يفتح من " + allowFrom + " إلى " + allowTo, Toast.LENGTH_LONG).show()
            return
        }

        if (visionApps.any { pkg.contains(it) } && now - lastCap > 1000) {
            lastCap = now
            val sb = StringBuilder()
            lockCollect(root, sb, Int.MAX_VALUE, 0)
            val t = sb.toString().lowercase()
            val hit = captionWords.firstOrNull { t.contains(it) }
            if (hit != null) {
                lastLock = now
                lockHalt()
                Stats.record(this)
                visionHandler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 120)
                Toast.makeText(this, "كلمة ممنوعة في الوصف: " + hit, Toast.LENGTH_SHORT).show()
            }
        }
    }

'''

D = 'proj/app/src/main/java/com/example/wordguard/'
p = D + 'GuardService.kt'
s = open(p, encoding='utf-8').read()
s, n = re.subn(r'override fun onInterrupt\(\) \{\}', lambda m: LOCK + '    ' + m.group(0), s, count=1)
assert n == 1, 'patch4 failed: anchor1'
s, n = re.subn(r'\n(\s+)visionScan\(\)\n', lambda m: '\n' + m.group(1) + 'lockCheck()' + m.group(0), s, count=1)
assert n == 1, 'patch4 failed: anchor2'
open(p, 'w', encoding='utf-8').write(s)
