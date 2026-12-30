package app.syncdeck

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.syncdeck.core.Inject
import app.syncdeck.core.Injector

/** Phone and TV. Does what a remote or a finger does when a paired phone or PC asks. */
class TvAccessService : AccessibilityService(), Injector {
    override fun onServiceConnected() { Inject.impl = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { if (Inject.impl === this) Inject.impl = null; return super.onUnbind(intent) }
    override fun onDestroy() { if (Inject.impl === this) Inject.impl = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun focused(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
    }

    private fun clickUp(n: AccessibilityNodeInfo?): Boolean {
        var x = n
        var i = 0
        while (x != null && i < 6) {
            if (x.isClickable && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            x = x.parent
            i++
        }
        return false
    }

    private fun move(dir: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        val cur = focused()
        val target = (cur ?: root).focusSearch(dir) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    override fun key(k: String): Boolean = when (k) {
        "up" -> move(View.FOCUS_UP)
        "down" -> move(View.FOCUS_DOWN)
        "left" -> move(View.FOCUS_LEFT)
        "right" -> move(View.FOCUS_RIGHT)
        "enter", "space" -> clickUp(focused())
        "back", "esc" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents", "tab" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "backspace" -> erase()
        else -> false
    }

    override fun tap(x: Float, y: Float): Boolean =
        if (Build.VERSION.SDK_INT >= 24) stroke(x, y, x, y, 60) else nodeAt(x, y, AccessibilityNodeInfo.ACTION_CLICK)

    override fun longPress(x: Float, y: Float): Boolean =
        if (Build.VERSION.SDK_INT >= 24) stroke(x, y, x, y, 700) else nodeAt(x, y, AccessibilityNodeInfo.ACTION_LONG_CLICK)

    override fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        if (Build.VERSION.SDK_INT >= 24) return stroke(x1, y1, x2, y2, ms)
        // Android 5.1 and 6 cannot replay a finger, so scroll the list under it instead
        val forward = if (Math.abs(y2 - y1) >= Math.abs(x2 - x1)) y2 < y1 else x2 < x1
        return nodeAt(x1, y1, if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    /** Real screen size in pixels, including the navigation bar, to match the shared picture. */
    @Suppress("DEPRECATION")
    private fun screen(): DisplayMetrics = DisplayMetrics().also {
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(it)
    }

    @androidx.annotation.RequiresApi(24)
    private fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val m = screen()
        fun px(v: Float, size: Int) = (v * size).coerceIn(0f, size - 1f)
        val p = Path().apply {
            moveTo(px(x1, m.widthPixels), px(y1, m.heightPixels))
            if (x1 != x2 || y1 != y2) lineTo(px(x2, m.widthPixels), px(y2, m.heightPixels))
        }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms.coerceIn(40L, 3000L))).build()
        return dispatchGesture(g, null, null)
    }

    /** Old Android: find the deepest thing under the point that accepts [action]. */
    private fun nodeAt(x: Float, y: Float, action: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        val m = screen()
        val px = (x * m.widthPixels).toInt()
        val py = (y * m.heightPixels).toInt()
        fun walk(n: AccessibilityNodeInfo, depth: Int): Boolean {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (!r.contains(px, py) || depth > 40) return false
            for (i in n.childCount - 1 downTo 0) {
                val c = n.getChild(i) ?: continue
                if (walk(c, depth + 1)) return true
            }
            return n.performAction(action)
        }
        return walk(root, 0)
    }

    private fun erase(): Boolean {
        val n = focused() ?: return false
        val old = typed(n)
        return old.isNotEmpty() && setText(n, old.dropLast(1))
    }

    private fun typed(n: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) "" else n.text?.toString() ?: ""

    private fun setText(n: AccessibilityNodeInfo, s: String): Boolean {
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    override fun text(s: String): Boolean {
        val n = focused() ?: return false
        return setText(n, typed(n) + s)
    }

    override fun lock(): Boolean = Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
}
