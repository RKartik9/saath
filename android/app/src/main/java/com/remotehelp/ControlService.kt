package com.remotehelp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import org.json.JSONObject

/** Turns helper input into real taps/swipes/keys. Only acts while HostService is sharing. */
class ControlService : AccessibilityService() {
    companion object { @Volatile var instance: ControlService? = null }

    private var banner: View? = null

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun handle(m: JSONObject) {
        if (HostService.instance == null) return
        when (m.optString("t")) {
            "swipe" -> {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
                fun px(k: String, size: Int) = (m.optDouble(k, 0.0).coerceIn(0.0, 1.0) * (size - 1)).toFloat()
                val x1 = px("x1", dm.widthPixels); val y1 = px("y1", dm.heightPixels)
                if (onBanner(y1)) return // the helper can't stop the session for the parent
                val path = Path().apply { moveTo(x1, y1); lineTo(px("x2", dm.widthPixels), px("y2", dm.heightPixels)) }
                val ms = m.optLong("ms", 50).coerceIn(1, 3000)
                dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)
            }
            "key" -> performGlobalAction(
                when (m.optString("k")) {
                    "back" -> GLOBAL_ACTION_BACK
                    "home" -> GLOBAL_ACTION_HOME
                    "recents" -> GLOBAL_ACTION_RECENTS
                    else -> return
                }
            )
            "text" -> {
                val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
                val cur = if (n.isShowingHintText) "" else n.text ?: ""
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "$cur${m.optString("s")}")
                }
                n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
        }
    }

    private fun onBanner(y: Float): Boolean {
        val b = banner ?: return false
        val loc = IntArray(2).also { b.getLocationOnScreen(it) }
        return y >= loc[1] && y <= loc[1] + b.height
    }

    /** Red "tap to stop" bar on top of everything. An accessibility overlay needs no extra permission. */
    fun showBanner(show: Boolean) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        banner?.let { wm.removeView(it); banner = null }
        if (!show) return
        banner = TextView(this).apply {
            text = localized().getString(R.string.banner)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(211, 47, 47))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(16, 24, 16, 24)
            setOnClickListener { HostService.instance?.stop() }
        }
        wm.addView(banner, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM })
    }
}
