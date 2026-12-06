package app.libremotereceiver

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView

/**
 * Shows the 6-character pairing code on the TV/projector when a phone initiates pairing over port 6467.
 */
class PairingPromptActivity : Activity() {

    private var sessionId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pairing_prompt)
        active = this
        applyIntent(intent)
        findViewById<View>(R.id.pairPromptCancel).setOnClickListener {
            TvRemoteFallbackService.current?.cancelPairing(sessionId)
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    private fun applyIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }
        sessionId = intent.getIntExtra(EXTRA_SESSION_ID, -1)
        val clientName = intent.getStringExtra(EXTRA_CLIENT_NAME).orEmpty().ifBlank { "Libremote" }
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        if (code.isBlank()) {
            finish()
            return
        }
        val spaced = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code
        findViewById<TextView>(R.id.pairPromptTitle).text = getString(R.string.pair_prompt_title)
        findViewById<TextView>(R.id.pairPromptSubtitle).text = getString(R.string.pair_prompt_subtitle, clientName)
        findViewById<TextView>(R.id.pairPromptCode).text = spaced
    }

    companion object {
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_CLIENT_NAME = "client_name"
        private const val EXTRA_CODE = "code"

        @Volatile
        private var active: PairingPromptActivity? = null

        fun show(context: Context, sessionId: Int, clientName: String, code: String) {
            val intent = Intent(context, PairingPromptActivity::class.java).apply {
                putExtra(EXTRA_SESSION_ID, sessionId)
                putExtra(EXTRA_CLIENT_NAME, clientName)
                putExtra(EXTRA_CODE, code)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            runCatching { context.startActivity(intent) }
        }

        fun dismiss(sessionId: Int) {
            val act = active ?: return
            if (sessionId < 0 || act.sessionId == sessionId) {
                act.runOnUiThread { act.finish() }
            }
        }
    }
}
