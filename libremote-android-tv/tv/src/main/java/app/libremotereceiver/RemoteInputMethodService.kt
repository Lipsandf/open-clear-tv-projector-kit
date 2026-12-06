package app.libremotereceiver

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import app.libremotetvservice.protocol.KeyCodes
import app.libremotetvservice.protocol.ProtoMessage
import app.libremotetvservice.protocol.TvRemoteServer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight bridge InputMethodService for AOSP TVs/projectors without Google's Android TV Remote Service.
 * Routes phone keyboard typing into ANY focused app (including YouTube TV, Play Store, WebViews, etc.)
 * via native InputConnection, just like Google's bridge IME.
 */
class RemoteInputMethodService : InputMethodService() {

    private val main = Handler(Looper.getMainLooper())
    private val fieldIdCounter = AtomicInteger(1)
    private var currentFieldId: Int = 1
    private var currentEditorInfo: EditorInfo? = null
    private var inputActive: Boolean = false

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#E6141820"))
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val status = TextView(this).apply {
            text = getString(R.string.ime_bar_status)
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val switchBtn = TextView(this).apply {
            text = getString(R.string.ime_bar_switch)
            background = getDrawable(R.drawable.bg_button)
            setTextColor(Color.parseColor("#0B1120"))
            textSize = 13f
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
        }
        bar.addView(status)
        bar.addView(switchBtn)
        return bar
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        currentEditorInfo = attribute
        inputActive = attribute != null && attribute.inputType != InputType.TYPE_NULL
        if (currentInputConnection != null) {
            currentFieldId = fieldIdCounter.incrementAndGet()
        }
        TvRemoteFallbackService.current?.notifyImeChanged(getCurrentSnapshot())
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentEditorInfo = info
        inputActive = info != null && info.inputType != InputType.TYPE_NULL
        TvRemoteFallbackService.current?.notifyImeChanged(getCurrentSnapshot())
    }

    override fun onFinishInput() {
        super.onFinishInput()
        inputActive = false
        currentEditorInfo = null
        TvRemoteFallbackService.current?.notifyImeChanged(getCurrentSnapshot())
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!inputActive) return
        val extracted = currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)
        val text = extracted?.text?.toString().orEmpty()
        val sStart = newSelStart.coerceIn(0, text.length)
        val sEnd = newSelEnd.coerceIn(0, text.length)
        TvRemoteFallbackService.current?.notifyImeTextChanged(text, sStart, sEnd, fromPhone = false)
    }

    fun hasActiveInput(): Boolean = currentInputConnection != null

    fun getCurrentSnapshot(): TvRemoteServer.ImeSnapshot {
        val info = currentEditorInfo
        val ic = currentInputConnection
        if (info == null || ic == null) {
            return TvRemoteServer.ImeSnapshot(0, 0, 0, null, null, info?.packageName, "", 0, 0)
        }
        val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
        val text = extracted?.text?.toString().orEmpty()
        val selStart = (extracted?.selectionStart ?: info.initialSelStart).coerceIn(0, text.length)
        val selEnd = (extracted?.selectionEnd ?: info.initialSelEnd).coerceIn(0, text.length)
        return TvRemoteServer.ImeSnapshot(
            fieldId = if (inputActive) currentFieldId else 0,
            inputType = info.inputType,
            imeOptions = info.imeOptions,
            hint = info.hintText?.toString(),
            label = info.label?.toString(),
            packageName = info.packageName,
            text = text,
            selectionStart = selStart,
            selectionEnd = selEnd,
        )
    }

    fun applyKeyCode(keyCode: Int): Boolean {
        val ic = currentInputConnection ?: return false
        return when (keyCode) {
            KeyCodes.DEL -> {
                ic.deleteSurroundingText(1, 0)
                notifyAfterEdit()
                true
            }
            KeyCodes.ENTER -> {
                performSubmitAction(ic)
                true
            }
            else -> false
        }
    }

    fun applyBatchEdit(fieldId: Int, edits: List<ProtoMessage>): Boolean {
        if (currentInputConnection == null) return false
        main.post {
            val activeIc = currentInputConnection ?: return@post
            activeIc.beginBatchEdit()
            try {
                if (fieldId == 0) {
                    // Blind mode: replace.end is delete count from cursor, replace.text is appended text
                    for (edit in edits) {
                        if (edit.has(2)) {
                            val rep = edit.message(2) ?: continue
                            val delCount = rep.int(2).coerceAtLeast(0)
                            val inserted = rep.string(3).orEmpty()
                            if (delCount > 0) activeIc.deleteSurroundingText(delCount, 0)
                            if (inserted.isNotEmpty()) activeIc.commitText(inserted, 1)
                        } else if (edit.has(5)) {
                            val action = edit.message(5)?.int(1) ?: EditorInfo.IME_ACTION_DONE
                            if (!activeIc.performEditorAction(action)) {
                                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                            }
                        }
                    }
                } else {
                    for (edit in edits) {
                        when {
                            edit.has(1) -> {
                                val sel = edit.message(1) ?: continue
                                activeIc.setSelection(sel.int(2), sel.int(3))
                            }
                            edit.has(2) -> {
                                val rep = edit.message(2) ?: continue
                                val start = rep.int(1).coerceAtLeast(0)
                                val end = rep.int(2).coerceAtLeast(start)
                                val inserted = rep.string(3).orEmpty()
                                activeIc.setComposingRegion(start, end)
                                activeIc.commitText(inserted, 1)
                            }
                            edit.has(5) -> {
                                val action = edit.message(5)?.int(1) ?: EditorInfo.IME_ACTION_DONE
                                if (!activeIc.performEditorAction(action)) {
                                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                                }
                            }
                        }
                    }
                }
            } finally {
                activeIc.endBatchEdit()
            }
            notifyAfterEdit()
        }
        return true
    }

    private fun performSubmitAction(ic: android.view.inputmethod.InputConnection) {
        val info = currentEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnter && action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS) {
            if (ic.performEditorAction(action)) return
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    private fun notifyAfterEdit() {
        val extracted = runCatching { currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
        val text = extracted.text?.toString().orEmpty()
        val sStart = extracted.selectionStart.coerceIn(0, text.length)
        val sEnd = extracted.selectionEnd.coerceIn(0, text.length)
        TvRemoteFallbackService.current?.notifyImeTextChanged(text, sStart, sEnd, fromPhone = true)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        @Volatile
        var instance: RemoteInputMethodService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_INPUT_METHODS)
                ?: return false
            val expected = ComponentName(context, RemoteInputMethodService::class.java).flattenToShortString()
            val full = ComponentName(context, RemoteInputMethodService::class.java).flattenToString()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) || it.equals(full, ignoreCase = true) }
        }

        fun isDefault(context: Context): Boolean {
            val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?: return false
            val expected = ComponentName(context, RemoteInputMethodService::class.java).flattenToShortString()
            val full = ComponentName(context, RemoteInputMethodService::class.java).flattenToString()
            return current.equals(expected, ignoreCase = true) || current.equals(full, ignoreCase = true)
        }
    }
}
