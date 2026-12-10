package com.screenbridge.app.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.stream.StreamEngine
import org.json.JSONObject

/**
 * Performs the touches, navigation and typing sent from the browser.
 *
 * Android does not let normal apps inject touches system-wide. An AccessibilityService that the
 * user enables in Settings can: dispatchGesture() for taps/swipes/drags (API 24+, with live
 * "continued strokes" since API 26), performGlobalAction() for Back/Home/Recents, and – since
 * Android 13 – an accessibility InputMethod that types into the focused text field like a keyboard.
 *
 * Coordinates arrive normalised (0..1) relative to the streamed picture, which covers the whole
 * display, so they map directly onto the current screen size.
 */
class RemoteControlService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())

    // --- live gesture state (main thread only)
    private var stroke: GestureDescription.StrokeDescription? = null
    private var lastPoint: PointF? = null
    private var lastSegmentAt = 0L
    private var inFlight = false
    private val queued = ArrayList<PointF>()
    private var pendingUp: PointF? = null
    private var awakeView: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Belt and braces: also declared in XML. Enables the accessibility input method.
            val info: AccessibilityServiceInfo? = serviceInfo
            if (info != null && (info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR) == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
                setServiceInfo(info)
            }
        }
        instance = this
        AppState.remoteControlConnected.value = true
        StreamEngine.active?.onInputAvailabilityChanged(true)
        if (AppState.stream.value.status == ServerStatus.RUNNING && Prefs.keepAwake) setKeepAwake(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (instance === this) instance = null
        AppState.remoteControlConnected.value = false
        StreamEngine.active?.onInputAvailabilityChanged(false)
        removeAwakeView()
    }

    /** Thread-safe entry point used by the stream engine. */
    fun handle(msg: JSONObject) {
        main.post {
            try {
                process(msg)
            } catch (_: Exception) {
                // A malformed message must never crash the service.
            }
        }
    }

    private fun process(msg: JSONObject) {
        when (msg.optString("t")) {
            "down" -> liveDown(point(msg))
            "move" -> liveMove(point(msg))
            "up" -> liveUp(point(msg))
            "gesture" -> oneShotGesture(msg)
            "scroll" -> scroll(msg)
            "text" -> typeText(msg.optString("s"))
            "key" -> key(msg.optString("k"))
            "nav" -> nav(msg.optString("a"))
        }
    }

    // ------------------------------------------------------------------ coordinates

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            return b.width() to b.height()
        }
        @Suppress("DEPRECATION")
        val m = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
        return m.widthPixels to m.heightPixels
    }

    private fun point(msg: JSONObject): PointF {
        val (w, h) = screenSize()
        val x = msg.optDouble("x", 0.5).coerceIn(0.0, 1.0)
        val y = msg.optDouble("y", 0.5).coerceIn(0.0, 1.0)
        return PointF((x * (w - 1)).toFloat(), (y * (h - 1)).toFloat())
    }

    // ------------------------------------------------------------------ live touch
    // The finger stays "down" between gestures thanks to continued strokes (willContinue=true),
    // so long-press, drag-and-drop and slow scrolling behave like a real finger.

    private fun liveDown(p: PointF) {
        resetLive()
        val path = Path().apply { moveTo(p.x, p.y) }
        val s = try {
            GestureDescription.StrokeDescription(path, 0, 1, true)
        } catch (_: Exception) {
            return
        }
        stroke = s
        lastPoint = p
        lastSegmentAt = SystemClock.uptimeMillis()
        dispatch(s)
    }

    private fun liveMove(p: PointF) {
        if (stroke == null) return
        queued += p
        if (queued.size > 64) queued.removeAt(0)
        pump()
    }

    private fun liveUp(p: PointF) {
        if (stroke == null) return
        pendingUp = p
        pump()
    }

    private fun pump() {
        val current = stroke ?: return
        val start = lastPoint ?: return
        if (inFlight) return
        if (queued.isEmpty() && pendingUp == null) return
        val up = pendingUp
        val path = Path().apply {
            moveTo(start.x, start.y)
            queued.forEach { lineTo(it.x, it.y) }
            up?.let { lineTo(it.x, it.y) }
        }
        val end = up ?: queued.last()
        val now = SystemClock.uptimeMillis()
        val duration = (now - lastSegmentAt).coerceIn(8, 80)
        val willContinue = up == null
        val next = try {
            current.continueStroke(path, 0, duration, willContinue)
        } catch (_: Exception) {
            resetLive(); return
        }
        queued.clear()
        lastPoint = end
        lastSegmentAt = now
        if (willContinue) {
            stroke = next
        } else {
            stroke = null
            pendingUp = null
        }
        dispatch(next)
    }

    private fun dispatch(s: GestureDescription.StrokeDescription) {
        inFlight = true
        val gesture = GestureDescription.Builder().addStroke(s).build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                inFlight = false
                pump()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                inFlight = false
                resetLive()
            }
        }, main)
        if (!ok) {
            inFlight = false
            resetLive()
        }
    }

    private fun resetLive() {
        stroke = null
        lastPoint = null
        queued.clear()
        pendingUp = null
    }

    // ------------------------------------------------------------------ compatible / one-shot

    /** Whole gesture sent after the finger lifts: {"t":"gesture","pts":[[x,y,ms],...]} */
    private fun oneShotGesture(msg: JSONObject) {
        val pts = msg.optJSONArray("pts") ?: return
        if (pts.length() == 0) return
        val (w, h) = screenSize()
        val path = Path()
        var t0 = 0L
        var t1 = 0L
        for (i in 0 until pts.length()) {
            val a = pts.optJSONArray(i) ?: continue
            val x = (a.optDouble(0).coerceIn(0.0, 1.0) * (w - 1)).toFloat()
            val y = (a.optDouble(1).coerceIn(0.0, 1.0) * (h - 1)).toFloat()
            val t = a.optLong(2)
            if (i == 0) { path.moveTo(x, y); t0 = t } else path.lineTo(x, y)
            t1 = t
        }
        val duration = (t1 - t0).coerceIn(40, 10_000)
        resetLive()
        try {
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                    .build(),
                null, null,
            )
        } catch (_: Exception) {
        }
    }

    /** Mouse wheel / trackpad scroll → a short swipe. */
    private fun scroll(msg: JSONObject) {
        val p = point(msg)
        val (_, h) = screenSize()
        val dy = msg.optDouble("dy", 0.0).coerceIn(-1.0, 1.0) * h
        val dx = msg.optDouble("dx", 0.0).coerceIn(-1.0, 1.0) * h
        val (w, _) = screenSize()
        val endX = (p.x - dx).toFloat().coerceIn(0f, (w - 1).toFloat())
        val endY = (p.y - dy).toFloat().coerceIn(0f, (h - 1).toFloat())
        val path = Path().apply { moveTo(p.x, p.y); lineTo(endX, endY) }
        try {
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 180))
                    .build(),
                null, null,
            )
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ keyboard

    private fun typeText(text: String) {
        if (text.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ic = inputMethod?.currentInputConnection
            if (ic != null) {
                ic.commitText(text, 1, null)
                return
            }
        }
        editFocusedNode { current, start, end ->
            (current.substring(0, start) + text + current.substring(end)) to (start + text.length)
        }
    }

    private fun key(name: String) {
        if (name == "Escape") { performGlobalAction(GLOBAL_ACTION_BACK); return }
        val code = when (name) {
            "Backspace" -> KeyEvent.KEYCODE_DEL
            "Delete" -> KeyEvent.KEYCODE_FORWARD_DEL
            "Enter" -> KeyEvent.KEYCODE_ENTER
            "Tab" -> KeyEvent.KEYCODE_TAB
            "ArrowLeft" -> KeyEvent.KEYCODE_DPAD_LEFT
            "ArrowRight" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "ArrowUp" -> KeyEvent.KEYCODE_DPAD_UP
            "ArrowDown" -> KeyEvent.KEYCODE_DPAD_DOWN
            "PageDown" -> { pageSwipe(true); return }
            "PageUp" -> { pageSwipe(false); return }
            "Home" -> KeyEvent.KEYCODE_MOVE_HOME
            "End" -> KeyEvent.KEYCODE_MOVE_END
            else -> return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val im = inputMethod
            val ic = im?.currentInputConnection
            if (ic != null) {
                if (code == KeyEvent.KEYCODE_ENTER) {
                    val ei = im.currentInputEditorInfo
                    val action = (ei?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
                    val multiLine = ((ei?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                    val noEnterAction = ((ei?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
                    if (!multiLine && !noEnterAction && action != EditorInfo.IME_ACTION_NONE &&
                        action != EditorInfo.IME_ACTION_UNSPECIFIED
                    ) {
                        ic.performEditorAction(action)
                        return
                    }
                }
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                return
            }
        }
        // Fallback for Android < 13 or when no input connection is available.
        when (code) {
            KeyEvent.KEYCODE_DEL -> editFocusedNode { current, start, end ->
                if (start != end) (current.substring(0, start) + current.substring(end)) to start
                else if (start > 0) (current.substring(0, start - 1) + current.substring(end)) to (start - 1)
                else null
            }
            KeyEvent.KEYCODE_ENTER -> {
                val node = focusedEditable() ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }
        }
    }

    private fun focusedEditable(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    /** Edits the focused field through accessibility actions (works without the input method API). */
    private fun editFocusedNode(edit: (current: String, start: Int, end: Int) -> Pair<String, Int>?) {
        val node = focusedEditable() ?: return
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) "" else node.text?.toString() ?: ""
        var start = node.textSelectionStart
        var end = node.textSelectionEnd
        if (start < 0 || start > current.length) start = current.length
        if (end < start || end > current.length) end = start
        val (newText, cursor) = edit(current, start, end) ?: return
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
    }

    // ------------------------------------------------------------------ navigation

    private fun nav(action: String) {
        when (action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            "screenshot" -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            "pagedown", "pageup" -> pageSwipe(action == "pagedown")
            "volup", "voldown" -> {
                val am = getSystemService(AudioManager::class.java)
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (action == "volup") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI,
                )
            }
        }
    }

    /**
     * One full-page swipe, like PgDn/PgUp: a quick flick through the middle of the screen.
     * In TikTok, Reels and Shorts that moves exactly one video.
     */
    private fun pageSwipe(down: Boolean) {
        val (w, h) = screenSize()
        val x = w * 0.5f
        val from = if (down) h * 0.78f else h * 0.22f
        val to = if (down) h * 0.22f else h * 0.78f
        resetLive()
        try {
            val path = Path().apply { moveTo(x, from); lineTo(x, to) }
            dispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 140)).build(),
                null, null,
            )
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ stop, hotspot off, lock

    /**
     * Called after streaming has stopped at the iPad's request. Android has no public API for
     * apps to switch the hotspot off, so this opens the hotspot screen and taps its switch, the
     * same way you would. Then it goes Home and locks the phone.
     */
    fun powerDown(turnOffHotspot: Boolean, lock: Boolean) {
        main.post {
            setKeepAwake(false)
            if (turnOffHotspot) {
                switchHotspotOff { finish(lock) }
            } else {
                finish(lock)
            }
        }
    }

    private fun finish(lock: Boolean) {
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (lock) main.postDelayed({ performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }, 400)
    }

    private fun switchHotspotOff(done: () -> Unit) {
        val opened = listOf(
            Intent("android.settings.TETHER_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
        ).any { i ->
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                true
            } catch (_: Exception) {
                false
            }
        }
        if (!opened) { done(); return }
        var tries = 0
        val attempt = object : Runnable {
            override fun run() {
                val result = rootInActiveWindow?.let { toggleHotspotIn(it) } ?: HOTSPOT_NOT_FOUND
                when {
                    result == HOTSPOT_SWITCHED_OFF -> main.postDelayed({ done() }, 900)
                    result == HOTSPOT_ALREADY_OFF -> done()
                    ++tries < 16 -> main.postDelayed(this, 250)  // screen still loading
                    else -> done()
                }
            }
        }
        main.postDelayed(attempt, 600)
    }

    /** Finds the on/off switch in the row labelled "…Hotspot…" (works in English and German). */
    private fun toggleHotspotIn(root: AccessibilityNodeInfo): Int {
        val labels = root.findAccessibilityNodeInfosByText("hotspot")
        for (label in labels) {
            var row: AccessibilityNodeInfo? = label
            for (level in 0..2) {
                val r = row ?: break
                val sw = findCheckable(r, 0)
                if (sw != null) {
                    if (!sw.isChecked) return HOTSPOT_ALREADY_OFF
                    var target: AccessibilityNodeInfo? = sw
                    while (target != null && !target.isClickable) target = target.parent
                    (target ?: sw).performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return HOTSPOT_SWITCHED_OFF
                }
                row = r.parent
            }
        }
        return HOTSPOT_NOT_FOUND
    }

    private fun findCheckable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (node.isCheckable) return node
        if (depth > 4) return null
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            findCheckable(c, depth + 1)?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------------ keep screen awake

    /**
     * While streaming, a 1×1 invisible accessibility overlay with FLAG_KEEP_SCREEN_ON keeps the
     * phone's display on (a dark screen would stream a black picture).
     */
    fun setKeepAwake(on: Boolean) {
        main.post {
            if (on) addAwakeView() else removeAwakeView()
        }
    }

    private fun addAwakeView() {
        if (awakeView != null) return
        val wm = getSystemService(WindowManager::class.java)
        val v = View(this)
        val lp = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            wm.addView(v, lp)
            awakeView = v
        } catch (_: Exception) {
        }
    }

    private fun removeAwakeView() {
        val v = awakeView ?: return
        awakeView = null
        try {
            getSystemService(WindowManager::class.java).removeView(v)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val HOTSPOT_NOT_FOUND = 0
        private const val HOTSPOT_SWITCHED_OFF = 1
        private const val HOTSPOT_ALREADY_OFF = 2

        @Volatile var instance: RemoteControlService? = null
            private set

        /** True if the user switched the service on in Accessibility settings (it may still be binding). */
        fun isEnabledInSettings(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val me = ComponentName(context, RemoteControlService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
