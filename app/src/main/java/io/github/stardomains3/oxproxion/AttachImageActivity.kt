package io.github.stardomains3.oxproxion

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.graphics.toColorInt
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.FileOutputStream

/**
 * Share target ("Attach Image") for a single shared image.
 *
 * Mirrors PresetChooserActivity, but instead of sending text it lets the user pick a preset,
 * then ATTACHES the shared image to the chat composer (never auto-sends it). The actual
 * attachment is performed by ChatFragment using the exact same code path as the gallery
 * picker (attachImageFromUri -> addPendingImage).
 */
class AttachImageActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_autosend)  // Simple black layout
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        // Singular image only -> ACTION_SEND (not ACTION_SEND_MULTIPLE).
        if (intent?.action == Intent.ACTION_SEND) {
            val type = intent.type
            if (type != null && type.startsWith("image/")) {
                val imageUri = extractImageUri(intent)
                if (imageUri != null) {
                    showPresetChooser(imageUri)
                    return
                }
            }
        }
        finish()
    }

    /** Pulls the shared image URI out of EXTRA_STREAM (with ClipData / data fallbacks). */
    private fun extractImageUri(intent: Intent): Uri? {
        val fromStream: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (fromStream != null) return fromStream

        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            return clip.getItemAt(0).uri
        }
        return intent.data
    }

    private fun showPresetChooser(imageUri: Uri) {
        val presetRepository = PresetRepository(this)
        val allPresets = presetRepository.getAll()

        if (allPresets.isEmpty()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("No Presets Available")
                .setMessage("You don't have any presets yet. Create some in the app first.")
                .setPositiveButton("OK") { _, _ -> finish() }
                .setOnDismissListener { finish() }
                .show()
            return
        }

        val titles = allPresets.map { it.title }.toTypedArray()

        // Reuse the same preset chooser layout (list + "Clear Chat" checkbox)
        val dialogView = layoutInflater.inflate(R.layout.dialog_preset_chooser, null)
        val listView = dialogView.findViewById<ListView>(R.id.presetListView)
        val checkBox = dialogView.findViewById<CheckBox>(R.id.clearChatCheckBox)
        val prefsHelper = SharedPreferencesHelper(this)
        checkBox.isChecked = prefsHelper.getClearChatDefault()

        // Persist the checkbox state (sticks even on cancel), same as PresetChooserActivity
        checkBox.setOnCheckedChangeListener { _, isChecked ->
            prefsHelper.saveClearChatDefault(isChecked)
        }

        val adapter = PresetDialogAdapter(this, titles)
        listView.adapter = adapter
        listView.choiceMode = ListView.CHOICE_MODE_SINGLE
        if (titles.isNotEmpty()) {
            listView.setItemChecked(0, true)
        }

        val maxHeight = calculateMaxListHeight(this)
        val listParams = listView.layoutParams
        listParams.height = maxHeight.coerceAtLeast(200)
        listView.layoutParams = listParams

        val titleTextView = TextView(this).apply {
            text = "Attach Image to Preset"
            textSize = 20f
            setTextColor("#C2C2C2".toColorInt())
            gravity = Gravity.CENTER
            setPadding(24, 16, 24, 16)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setCustomTitle(titleTextView)
            .setView(dialogView)
            .setPositiveButton("Attach") { dialogInterface, _ ->
                val selectedPosition = listView.checkedItemPosition
                if (selectedPosition != -1) {
                    val selectedPreset = allPresets[selectedPosition]
                    val clearChat = checkBox.isChecked
                    forwardToMainActivity(imageUri, clearChat, selectedPreset)
                }
                dialogInterface.dismiss()
            }
            .setNegativeButton("Cancel") { dialogInterface, _ ->
                dialogInterface.dismiss()
                finish()
            }
            .setOnDismissListener {
                finish()
            }
            .show()

        // Ensure dialog window uses full available space (same as PresetChooserActivity)
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun forwardToMainActivity(imageUri: Uri, clearChat: Boolean, preset: Preset) {
        // Copy the shared image into our own cache and hand over a FileProvider URI, so the
        // chat screen can still read/preview it after this activity finishes (the sender's
        // temporary URI grant is tied to this activity's lifetime).
        val forwardUri = copySharedImageToCache(imageUri) ?: imageUri

        val mainIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("shared_image", forwardUri.toString())
            putExtra("clear_chat", clearChat)
            putExtra("apply_preset", true)
            putExtra("preset_id", preset.id)
            putExtra("attach_image", true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            flags = flags or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        startActivity(mainIntent)
        finish()
    }

    /** Copies the shared image into app cache; returns a stable FileProvider URI. */
    private fun copySharedImageToCache(source: Uri): Uri? {
        return try {
            val mime = contentResolver.getType(source) ?: "image/jpeg"
            val ext = when (mime.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val outFile = File(cacheDir, "shared_image_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(source)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            } ?: return null

            FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun calculateMaxListHeight(context: Context): Int {
        val wm = context.getSystemService(WindowManager::class.java)
        val screenHeight = wm.maximumWindowMetrics.bounds.height()
        val density = context.resources.displayMetrics.density
        val estimatedStatusBar = 48 * density
        val usableHeight = (screenHeight - estimatedStatusBar.toInt()).coerceAtLeast(0)
        return (usableHeight * 0.8f).toInt()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        finish()
    }
}
