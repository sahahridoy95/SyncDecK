package app.syncdeck

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.syncdeck.core.Inject
import app.syncdeck.core.Injector

/** TV only. Does what a remote control does when a paired phone or PC asks. */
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
        else -> false
    }

    override fun tap(x: Float, y: Float): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        val m = resources.displayMetrics
        val p = Path().apply { moveTo(x * m.widthPixels, y * m.heightPixels) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    override fun text(s: String): Boolean {
        val n = focused() ?: return false
        val old = n.text?.toString() ?: ""
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old + s)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    override fun lock(): Boolean = Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
}
