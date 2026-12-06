package app.libremotereceiver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.libremotetvservice.protocol.KeyCodes
import app.libremotetvservice.protocol.ProtoMessage
import app.libremotetvservice.protocol.TvRemoteServer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Accessibility-backed input injector for AOSP projectors and TV boxes without Google's Android TV Remote Service.
 * Uses Android 13+ GLOBAL_ACTION_DPAD_* with spatial focus fallback for older Android versions and custom launchers.
 */
class RemoteAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val fieldIdCounter = AtomicInteger(1)
    private var currentFieldId: Int = 1
    private var currentPackage: String? = null
    private var holdRunnable: Runnable? = null

    private var windowManager: WindowManager? = null
    private var cursorView: CursorOverlayView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorX = 640f
    private var cursorY = 360f
    private var cursorVisible = false
    private val hideCursorRunnable = Runnable { hideCursorInternal() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WindowManager::class.java)
        val dm = resources.displayMetrics
        cursorX = dm.widthPixels / 2f
        cursorY = dm.heightPixels / 2f
        publishCurrentImeState()
    }

    override fun onDestroy() {
        stopRepeat()
        main.removeCallbacks(hideCursorRunnable)
        removeCursorOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        stopRepeat()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) currentPackage = pkg
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> publishCurrentImeState()
        }
    }

    fun getCurrentImeSnapshot(): TvRemoteServer.ImeSnapshot {
        val focused = findEditableFocus()
        return if (focused != null) {
            val text = focused.text?.toString().orEmpty()
            val selStart = focused.textSelectionStart.takeIf { it >= 0 } ?: text.length
            val selEnd = focused.textSelectionEnd.takeIf { it >= 0 } ?: text.length
            TvRemoteServer.ImeSnapshot(
                fieldId = currentFieldId,
                inputType = focused.inputType.takeIf { it != 0 } ?: InputType.TYPE_CLASS_TEXT,
                imeOptions = 0x00000006, // IME_ACTION_DONE
                hint = focused.hintText?.toString(),
                label = null,
                packageName = focused.packageName?.toString() ?: currentPackage,
                text = text,
                selectionStart = selStart,
                selectionEnd = selEnd,
            )
        } else {
            TvRemoteServer.ImeSnapshot(
                fieldId = 0,
                inputType = 0,
                imeOptions = 0,
                hint = null,
                label = null,
                packageName = currentPackage,
                text = "",
                selectionStart = 0,
                selectionEnd = 0,
            )
        }
    }

    private fun publishCurrentImeState() {
        val focused = findEditableFocus()
        if (focused != null) {
            currentFieldId = fieldIdCounter.incrementAndGet()
        }
        TvRemoteFallbackService.current?.notifyImeChanged(getCurrentImeSnapshot())
    }

    fun handleKeyInject(keyCode: Int, direction: Int) {
        main.post {
            when (direction) {
                3 -> { // KEY_PRESS
                    stopRepeat()
                    executeKey(keyCode)
                }
                1 -> { // KEY_DOWN
                    stopRepeat()
                    if (keyCode == KeyCodes.HOME) {
                        val recentsHold = Runnable { performGlobalAction(GLOBAL_ACTION_RECENTS) }
                        holdRunnable = recentsHold
                        main.postDelayed(recentsHold, 550L)
                    } else {
                        executeKey(keyCode)
                        if (keyCode in REPEATABLE_KEYS) {
                            val repeater = object : Runnable {
                                override fun run() {
                                    if (holdRunnable === this) {
                                        executeKey(keyCode)
                                        main.postDelayed(this, 110L)
                                    }
                                }
                            }
                            holdRunnable = repeater
                            main.postDelayed(repeater, 400L)
                        }
                    }
                }
                2 -> { // KEY_UP
                    val hadPendingHome = keyCode == KeyCodes.HOME && holdRunnable != null
                    stopRepeat()
                    if (hadPendingHome) {
                        // Home was released before long-press threshold
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    }
                }
            }
        }
    }

    private fun stopRepeat() {
        holdRunnable?.let { main.removeCallbacks(it) }
        holdRunnable = null
    }

    private fun executeKey(keyCode: Int) {
        val audio = getSystemService(AudioManager::class.java)
        when (keyCode) {
            KeyCodes.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyCodes.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyCodes.ALL_APPS -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    if (!performGlobalAction(GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS)) {
                        performGlobalAction(GLOBAL_ACTION_RECENTS)
                    }
                } else {
                    performGlobalAction(GLOBAL_ACTION_RECENTS)
                }
            }
            KeyCodes.DPAD_UP -> performDpad(ACTION_DPAD_UP, ViewDirection.UP)
            KeyCodes.DPAD_DOWN -> performDpad(ACTION_DPAD_DOWN, ViewDirection.DOWN)
            KeyCodes.DPAD_LEFT -> performDpad(ACTION_DPAD_LEFT, ViewDirection.LEFT)
            KeyCodes.DPAD_RIGHT -> performDpad(ACTION_DPAD_RIGHT, ViewDirection.RIGHT)
            KeyCodes.DPAD_CENTER, KeyCodes.ENTER -> performCenterOrEnter()
            KeyCodes.DEL -> deleteLastCharacter()
            KeyCodes.VOLUME_UP -> VolumeControl.adjust(this, VolumeControl.DIR_RAISE)
            KeyCodes.VOLUME_DOWN -> VolumeControl.adjust(this, VolumeControl.DIR_LOWER)
            KeyCodes.VOLUME_MUTE -> VolumeControl.adjust(this, VolumeControl.DIR_TOGGLE_MUTE)
            KeyCodes.MEDIA_PLAY_PAUSE,
            KeyCodes.MEDIA_NEXT,
            KeyCodes.MEDIA_PREVIOUS,
            KeyCodes.MEDIA_REWIND,
            KeyCodes.MEDIA_FAST_FORWARD -> {
                audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
            KeyCodes.SETTINGS -> {
                runCatching {
                    startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            KeyCodes.POWER -> {
                if (Build.VERSION.SDK_INT >= 28) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                }
            }
        }
    }

    private fun performDpad(globalDpadAction: Int, dir: ViewDirection) {
        if (Build.VERSION.SDK_INT >= 33 && performGlobalAction(globalDpadAction)) {
            return
        }
        // Fallback: move accessibility/input focus spatially or scroll when global DPAD action isn't handled
        moveSpatialFocus(dir)
    }

    private fun performCenterOrEnter() {
        val editable = findEditableFocus()
        if (editable != null && Build.VERSION.SDK_INT >= 30) {
            if (editable.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && performGlobalAction(ACTION_DPAD_CENTER)) {
            return
        }
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        focused?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun handleImeBatchEdit(fieldId: Int, edits: List<ProtoMessage>) {
        main.post {
            val node = findEditableFocus() ?: return@post
            var currentText = node.text?.toString().orEmpty()
            var selStart = node.textSelectionStart.coerceIn(0, currentText.length)
            var selEnd = node.textSelectionEnd.coerceIn(0, currentText.length)
            var submitAction = false

            if (fieldId == 0) {
                // Blind mode: replace.end is number of chars to delete from end, replace.text is appended
                for (edit in edits) {
                    if (edit.has(2)) {
                        val rep = edit.message(2) ?: continue
                        val delCount = rep.int(2).coerceIn(0, currentText.length)
                        val inserted = rep.string(3).orEmpty()
                        currentText = currentText.dropLast(delCount) + inserted
                        selStart = currentText.length
                        selEnd = currentText.length
                    } else if (edit.has(5)) {
                        submitAction = true
                    }
                }
            } else {
                for (edit in edits) {
                    when {
                        edit.has(1) -> {
                            val sel = edit.message(1) ?: continue
                            selStart = sel.int(2).coerceIn(0, currentText.length)
                            selEnd = sel.int(3).coerceIn(0, currentText.length)
                        }
                        edit.has(2) -> {
                            val rep = edit.message(2) ?: continue
                            val start = rep.int(1).coerceIn(0, currentText.length)
                            val end = rep.int(2).coerceIn(start, currentText.length)
                            val inserted = rep.string(3).orEmpty()
                            currentText = currentText.substring(0, start) + inserted + currentText.substring(end)
                            val cursor = start + inserted.length
                            selStart = cursor
                            selEnd = cursor
                        }
                        edit.has(5) -> {
                            submitAction = true
                        }
                    }
                }
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, currentText)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, selStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, selEnd)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)

            TvRemoteFallbackService.current?.notifyImeTextChanged(currentText, selStart, selEnd, fromPhone = true)

            if (submitAction && Build.VERSION.SDK_INT >= 30) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
    }

    private fun deleteLastCharacter() {
        val node = findEditableFocus() ?: return
        val text = node.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val updated = text.dropLast(1)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        TvRemoteFallbackService.current?.notifyImeTextChanged(updated, updated.length, updated.length, fromPhone = true)
    }

    private fun findEditableFocus(): AccessibilityNodeInfo? {
        val roots = ArrayList<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots += it }
        runCatching {
            windows.forEach { win -> win.root?.let { roots += it } }
        }
        for (root in roots) {
            val inputFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (inputFocus != null && inputFocus.isEditable) return inputFocus
        }
        for (root in roots) {
            val accFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (accFocus != null && accFocus.isEditable) return accFocus
        }
        for (root in roots) {
            findFirstEditable(root)?.let { return it }
        }
        return null
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFirstEditable(child)?.let { return it }
        }
        return null
    }

    private enum class ViewDirection { UP, DOWN, LEFT, RIGHT }

    private fun moveSpatialFocus(dir: ViewDirection) {
        val root = rootInActiveWindow ?: return
        val focusables = ArrayList<AccessibilityNodeInfo>()
        collectFocusables(root, focusables)
        if (focusables.isEmpty()) return

        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        if (current == null) {
            focusables.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            return
        }

        val curRect = Rect().also { current.getBoundsInScreen(it) }
        val curCx = curRect.centerX()
        val curCy = curRect.centerY()

        var best: AccessibilityNodeInfo? = null
        var bestScore = Long.MAX_VALUE
        val candRect = Rect()

        for (node in focusables) {
            if (node == current) continue
            node.getBoundsInScreen(candRect)
            val dx = candRect.centerX() - curCx
            val dy = candRect.centerY() - curCy
            val inDir = when (dir) {
                ViewDirection.UP -> dy < -8
                ViewDirection.DOWN -> dy > 8
                ViewDirection.LEFT -> dx < -8
                ViewDirection.RIGHT -> dx > 8
            }
            if (!inDir) continue
            val primary = when (dir) {
                ViewDirection.UP, ViewDirection.DOWN -> kotlin.math.abs(dy).toLong()
                ViewDirection.LEFT, ViewDirection.RIGHT -> kotlin.math.abs(dx).toLong()
            }
            val secondary = when (dir) {
                ViewDirection.UP, ViewDirection.DOWN -> kotlin.math.abs(dx).toLong()
                ViewDirection.LEFT, ViewDirection.RIGHT -> kotlin.math.abs(dy).toLong()
            }
            val score = primary + secondary * 3L
            if (score < bestScore) {
                bestScore = score
                best = node
            }
        }
        best?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    private fun collectFocusables(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (node.isVisibleToUser && (node.isFocusable || node.isClickable)) {
            out += node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectFocusables(child, out)
        }
    }

    fun handleMouseEvent(action: Int, dx: Int, dy: Int) {
        main.post {
            when (action) {
                MOUSE_MOVE -> {
                    val (w, h) = screenSize()
                    cursorX = (cursorX + dx).coerceIn(0f, (w - 1).toFloat())
                    cursorY = (cursorY + dy).coerceIn(0f, (h - 1).toFloat())
                    showOrMoveCursor()
                }
                MOUSE_CLICK -> {
                    showOrMoveCursor()
                    dispatchTap(cursorX, cursorY, durationMs = 80L, longClick = false)
                }
                MOUSE_LONG_CLICK -> {
                    showOrMoveCursor()
                    dispatchTap(cursorX, cursorY, durationMs = 650L, longClick = true)
                }
                MOUSE_SCROLL -> {
                    showOrMoveCursor()
                    dispatchScroll(cursorX, cursorY, dx.toFloat(), dy.toFloat())
                }
                MOUSE_HIDE -> hideCursorInternal()
            }
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(320)
        val h = dm.heightPixels.coerceAtLeast(240)
        return w to h
    }

    private fun showOrMoveCursor() {
        val wm = windowManager ?: return
        main.removeCallbacks(hideCursorRunnable)
        main.postDelayed(hideCursorRunnable, CURSOR_AUTO_HIDE_MS)

        if (cursorView == null) {
            val view = CursorOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = cursorX.toInt()
                y = cursorY.toInt()
            }
            val added = runCatching { wm.addView(view, params) }.isSuccess
            if (added) {
                cursorView = view
                cursorParams = params
                cursorVisible = true
            }
            return
        }

        val params = cursorParams ?: return
        val view = cursorView ?: return
        params.x = cursorX.toInt()
        params.y = cursorY.toInt()
        if (!cursorVisible) {
            view.visibility = View.VISIBLE
            cursorVisible = true
        }
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun hideCursorInternal() {
        main.removeCallbacks(hideCursorRunnable)
        cursorView?.visibility = View.GONE
        cursorVisible = false
    }

    private fun removeCursorOverlay() {
        val view = cursorView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        cursorView = null
        cursorParams = null
        cursorVisible = false
    }

    private fun dispatchTap(x: Float, y: Float, durationMs: Long, longClick: Boolean) {
        val (w, h) = screenSize()
        val tx = x.coerceIn(1f, (w - 2).toFloat())
        val ty = y.coerceIn(1f, (h - 2).toFloat())
        val path = Path().apply {
            moveTo(tx, ty)
            lineTo(tx + 0.25f, ty + 0.25f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w(TAG, "Gesture tap cancelled at ($tx, $ty), falling back to node click")
                    performAccessibilityClickAt(tx.toInt(), ty.toInt(), longClick)
                }
            },
            main,
        )
        if (!accepted) {
            Log.w(TAG, "Gesture tap rejected at ($tx, $ty), falling back to node click")
            performAccessibilityClickAt(tx.toInt(), ty.toInt(), longClick)
        }
    }

    private fun performAccessibilityClickAt(x: Int, y: Int, longClick: Boolean) {
        val action = if (longClick) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        val roots = ArrayList<AccessibilityNodeInfo>()
        runCatching {
            windows.sortedByDescending { it.layer }.forEach { win -> win.root?.let { roots += it } }
        }
        if (roots.isEmpty()) rootInActiveWindow?.let { roots += it }

        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        val rect = Rect()
        for (root in roots) {
            findSmallestClickableAt(root, x, y, longClick, rect) { node, area ->
                if (area < bestArea) {
                    bestArea = area
                    best = node
                }
            }
        }
        best?.performAction(action)
    }

    private fun findSmallestClickableAt(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        longClick: Boolean,
        scratch: Rect,
        onCandidate: (AccessibilityNodeInfo, Long) -> Unit,
    ) {
        if (!node.isVisibleToUser) return
        node.getBoundsInScreen(scratch)
        if (!scratch.contains(x, y)) return
        val canAct = if (longClick) node.isLongClickable else node.isClickable
        if (canAct && node.isEnabled) {
            val area = scratch.width().toLong().coerceAtLeast(1) * scratch.height().toLong().coerceAtLeast(1)
            onCandidate(node, area)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findSmallestClickableAt(child, x, y, longClick, scratch, onCandidate)
        }
    }

    private fun dispatchScroll(x: Float, y: Float, dx: Float, dy: Float) {
        val (w, h) = screenSize()
        val endX = (x + dx).coerceIn(2f, (w - 2).toFloat())
        val endY = (y + dy).coerceIn(2f, (h - 2).toFloat())
        if (kotlin.math.hypot((endX - x).toDouble(), (endY - y).toDouble()) < 2.0) return
        val path = Path().apply {
            moveTo(x, y)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 160L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private class CursorOverlayView(context: Context) : View(context) {
        private val dp = resources.displayMetrics.density
        private val sizeW = (24f * dp).toInt()
        private val sizeH = (30f * dp).toInt()
        private val arrow = Path().apply {
            moveTo(1f * dp, 1f * dp)
            lineTo(1f * dp, 24f * dp)
            lineTo(6.5f * dp, 18.5f * dp)
            lineTo(11.5f * dp, 28f * dp)
            lineTo(14.5f * dp, 26.5f * dp)
            lineTo(9.5f * dp, 17f * dp)
            lineTo(17.5f * dp, 17f * dp)
            close()
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * dp
            strokeJoin = Paint.Join.ROUND
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizeW, sizeH)
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(arrow, strokePaint)
            canvas.drawPath(arrow, fillPaint)
        }
    }

    companion object {
        private const val TAG = "LibremoteA11y"
        private const val MOUSE_MOVE = 1
        private const val MOUSE_CLICK = 2
        private const val MOUSE_LONG_CLICK = 3
        private const val MOUSE_SCROLL = 4
        private const val MOUSE_HIDE = 5
        private const val CURSOR_AUTO_HIDE_MS = 10_000L

        // Android 13 (API 33) AccessibilityService.GLOBAL_ACTION_DPAD_* constants
        private const val ACTION_DPAD_UP = 16
        private const val ACTION_DPAD_DOWN = 17
        private const val ACTION_DPAD_LEFT = 18
        private const val ACTION_DPAD_RIGHT = 19
        private const val ACTION_DPAD_CENTER = 20

        private val REPEATABLE_KEYS = setOf(
            KeyCodes.DPAD_UP,
            KeyCodes.DPAD_DOWN,
            KeyCodes.DPAD_LEFT,
            KeyCodes.DPAD_RIGHT,
            KeyCodes.VOLUME_UP,
            KeyCodes.VOLUME_DOWN,
        )

        @Volatile
        var instance: RemoteAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            val expected = ComponentName(context, RemoteAccessibilityService::class.java).flattenToString()
            val shortName = "${context.packageName}/.${RemoteAccessibilityService::class.java.simpleName}"
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
        }
    }
}
