package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible

class OnDeviceTransactivity : AppCompatActivity() {

    private lateinit var etTranscription: EditText
    private lateinit var btnAction: Button
    private lateinit var btnQuit: Button
    private lateinit var btnCopy: Button
    private var cardView: View? = null

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            finish()
            return@registerForActivityResult
        }

        val transcribedText = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (transcribedText != null) {
            cardView?.isVisible = true
            etTranscription.setText(transcribedText)
            etTranscription.setSelection(transcribedText.length)
            etTranscription.requestFocus()

            btnCopy.isVisible = true
            btnAction.text = "Try Again"
            btnAction.isVisible = true
            btnQuit.isVisible = true
        } else {
            showRetryState("Could not understand audio.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_transcription)

        etTranscription = findViewById(R.id.et_transcription)
        btnAction = findViewById(R.id.btn_action)
        btnQuit = findViewById(R.id.btn_quit)
        btnCopy = findViewById(R.id.btn_copy)

        // FrameLayout -> MaterialCardView -> LinearLayout -> etTranscription
        cardView = (etTranscription.parent?.parent as? View)

        // Hide the card while the 3rd-party STT GUI is displayed over the transparent background
        cardView?.visibility = View.INVISIBLE
        btnAction.visibility = View.GONE
        btnQuit.visibility = View.GONE
        btnCopy.visibility = View.GONE
        etTranscription.setText("")

        btnQuit.setOnClickListener {
            finish()
        }

        btnCopy.setOnClickListener {
            copyToClipboard(etTranscription.text.toString())
            finish()
        }

        btnAction.setOnClickListener {
            cardView?.visibility = View.INVISIBLE
            btnCopy.visibility = View.GONE
            btnQuit.visibility = View.GONE
            btnAction.visibility = View.GONE
            startSpeechRecognition()
        }

        // Launch the on-device STT GUI automatically
        if (savedInstanceState == null) {
            window.decorView.post {
                startSpeechRecognition()
            }
        }
    }

    private fun startSpeechRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now...")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        val prefs = SharedPreferencesHelper(this)
        val savedPkg = prefs.getOnDeviceSttPackage()

        if (!savedPkg.isNullOrBlank()) {
            val targetedIntent = Intent(intent).setPackage(savedPkg)
            if (targetedIntent.resolveActivity(packageManager) != null) {
                try {
                    speechLauncher.launch(targetedIntent)
                    return
                } catch (_: Exception) {
                    // Fall through to default launcher below
                }
            } else {
                // Saved app was likely uninstalled; clear it so we don't keep failing
                prefs.saveOnDeviceStt(null, null)
            }
        }

        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Speech recognition not supported", Toast.LENGTH_SHORT).show()
            cardView?.visibility = View.VISIBLE
            showRetryState("Speech recognition not supported.")
        }
    }

    private fun showRetryState(message: String) {
        cardView?.isVisible = true
        etTranscription.setText(message)
        btnCopy.isVisible = false
        btnAction.text = "Try Again"
        btnAction.isVisible = true
        btnAction.isEnabled = true
        btnQuit.isVisible = true
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Transcribed Text", text)
        clipboard.setPrimaryClip(clip)
    }
}
