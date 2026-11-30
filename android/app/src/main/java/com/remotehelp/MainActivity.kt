package com.remotehelp

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var lang: Button
    private lateinit var getHelp: Button
    private lateinit var codeBox: LinearLayout
    private lateinit var codeLabel: TextView
    private lateinit var code: TextView
    private lateinit var waitRow: View
    private lateinit var waitText: TextView
    private lateinit var cancel: Button
    private lateinit var hostMsg: TextView
    private var waiting = false // connected to the server, waiting for the helper

    private val askCapture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode != RESULT_OK || data == null) return@registerForActivityResult deny() // cancelled Android's prompt
        Signaling.send(JSONObject().put("t", "allow"))
        startForegroundService(Intent(this, HostService::class.java).putExtra("data", data))
        showSharing()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(R.layout.activity_main)
        lang = findViewById(R.id.lang)
        getHelp = findViewById(R.id.getHelp)
        codeBox = findViewById(R.id.codeBox)
        codeLabel = findViewById(R.id.codeLabel)
        code = findViewById(R.id.code)
        waitRow = findViewById(R.id.waitRow)
        waitText = findViewById(R.id.waitText)
        cancel = findViewById(R.id.cancel)
        hostMsg = findViewById(R.id.hostMsg)

        // Language switch. AppCompat saves the choice and restarts the screen in that language.
        lang.setOnClickListener {
            val toHindi = resources.configuration.locales[0].language != "hi"
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(if (toHindi) "hi" else "en"))
        }

        getHelp.setOnClickListener { startHosting() }
        cancel.setOnClickListener {
            HostService.instance?.stop() ?: run { Signaling.close(); showIdle() }
        }

        val codeError = findViewById<View>(R.id.codeError)
        val codeInput = findViewById<EditText>(R.id.codeInput)
        val connect = {
            val c = codeInput.text.toString()
            codeError.visibility = if (c.length == 6) View.GONE else View.VISIBLE
            if (c.length == 6) {
                startActivity(Intent(this, ViewerActivity::class.java).putExtra("code", c))
            }
        }
        findViewById<Button>(R.id.giveHelp).setOnClickListener { connect() }
        codeInput.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_GO) { connect(); true } else false }

        HostService.onEnded = { showIdle(R.string.session_ended) }
        if (HostService.instance != null) showSharing() else showIdle()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    override fun onDestroy() {
        if (waiting) Signaling.close(this)
        HostService.onEnded = null
        super.onDestroy()
    }

    private fun startHosting() {
        if (ControlService.instance == null) return showSetupGuide()
        showWaiting(null)
        Signaling.listener = l@{ m ->
            if (isDestroyed) return@l
            when (m.optString("t")) {
                "code" -> showWaiting(m.getString("code"))
                "request" -> MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.allow_title)
                    .setMessage(getString(R.string.allow_msg, m.optString("name")))
                    .setCancelable(false)
                    .setPositiveButton(R.string.allow) { _, _ -> askCapture.launch(captureIntent()) }
                    .setNegativeButton(R.string.deny) { _, _ -> deny() }
                    .show()
                "expired" -> showIdle(R.string.expired)
                "bye" -> showIdle(R.string.helper_left)
                "error" -> showIdle(R.string.no_internet)
            }
        }
        Signaling.open(JSONObject().put("t", "host"), this)
    }

    // Android 14+ defaults the prompt to "Share one app"; ask for the whole screen so the parent just taps Start.
    private fun captureIntent(): Intent {
        val pm = getSystemService(MediaProjectionManager::class.java)
        return if (Build.VERSION.SDK_INT >= 34) pm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else pm.createScreenCaptureIntent()
    }

    private fun deny() {
        Signaling.send(JSONObject().put("t", "deny"))
        Signaling.close()
        showIdle(R.string.declined)
    }

    // --- three simple screen states for the "Get help" card ---

    private fun showIdle(msg: Int? = null) {
        waiting = false
        getHelp.visibility = View.VISIBLE
        codeBox.visibility = View.GONE
        hostMsg.visibility = if (msg == null) View.GONE else View.VISIBLE
        msg?.let { hostMsg.setText(it) }
        setLangEnabled(true)
    }

    private fun showWaiting(c: String?) {
        waiting = true
        getHelp.visibility = View.GONE
        hostMsg.visibility = View.GONE
        codeBox.visibility = View.VISIBLE
        codeLabel.setText(R.string.tell_code)
        code.visibility = View.VISIBLE
        code.text = c?.chunked(3)?.joinToString(" ") ?: "··· ···"
        waitRow.visibility = View.VISIBLE
        waitText.setText(if (c == null) R.string.connecting else R.string.waiting_helper)
        cancel.setText(R.string.cancel)
        setLangEnabled(false)
    }

    private fun showSharing() {
        waiting = false
        getHelp.visibility = View.GONE
        hostMsg.visibility = View.GONE
        codeBox.visibility = View.VISIBLE
        codeLabel.setText(R.string.sharing_now)
        code.visibility = View.GONE
        waitRow.visibility = View.GONE
        cancel.setText(R.string.stop_sharing)
        setLangEnabled(false)
    }

    // Switching language restarts the screen, so only allow it when nothing is in progress.
    private fun setLangEnabled(on: Boolean) { lang.isEnabled = on }

    private fun showSetupGuide() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.setup_title)
            .setMessage(R.string.setup_msg)
            .setPositiveButton(R.string.open_settings) { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton(R.string.app_info) { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .show()
    }
}
