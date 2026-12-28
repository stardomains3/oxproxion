package io.github.stardomains3.oxproxion

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText

class VoiceSettingsFragment : Fragment(R.layout.fragment_settings_voice) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }

        val prefs = SharedPreferencesHelper(requireContext())
        val onDeviceSttInfoButton = view.findViewById<View>(R.id.onDeviceSttInfoButton)
        val offDeviceSttInfoButton = view.findViewById<View>(R.id.offDeviceSttInfoButton)
        val voiceModelEdit = view.findViewById<TextInputEditText>(R.id.voiceInputModelEdit)
        val voiceProviderToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.voiceInputProviderToggle)
        val watermarkSttSwitch = view.findViewById<MaterialSwitch>(R.id.watermarkSttSwitch)
        val watermarkSttRow = view.findViewById<View>(R.id.watermarkSttRow)
        val pushToTalkRow = view.findViewById<View>(R.id.pushToTalkRow)
        val pushToTalkSwitch = view.findViewById<MaterialSwitch>(R.id.pushToTalkSwitch)
        val selectedSttText = view.findViewById<TextView>(R.id.selectedOnDeviceSttText)
        val setOnDeviceSttButton = view.findViewById<MaterialButton>(R.id.setOnDeviceSttButton)

        val assistantTransModeToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.assistantTransModeToggle)
        val assistantTransOffDeviceButton =
            view.findViewById<MaterialButton>(R.id.assistantTransOffDeviceButton)
        val assistantTransInfoButton = view.findViewById<View>(R.id.assistantTransInfoButton)

        // ---- Load current state ----
        voiceModelEdit.setText(prefs.getVoiceInputModel())
        watermarkSttSwitch.isChecked = prefs.getWatermarkSttEnabled()
        pushToTalkSwitch.isChecked = prefs.getPushToTalkEnabled()

        fun updateOnDeviceSttLabel() {
            val savedLabel = prefs.getOnDeviceSttLabel()
            selectedSttText.text = if (!savedLabel.isNullOrBlank()) {
                savedLabel
            } else {
                "System Default (Ask every time)"
            }
        }
        updateOnDeviceSttLabel()

        setOnDeviceSttButton.setOnClickListener {
            showSttPickerDialog(prefs) { updateOnDeviceSttLabel() }
        }

        when (prefs.getVoiceInputProvider()) {
            "cloud" -> voiceProviderToggle.check(R.id.providerCloudButton)
            "off"   -> voiceProviderToggle.check(R.id.providerOffButton)
            else    -> voiceProviderToggle.check(R.id.providerLanButton)
        }

        if (prefs.getAssistantTranscriptionOnDevice()) {
            assistantTransModeToggle.check(R.id.assistantTransOnDeviceButton)
        } else {
            assistantTransModeToggle.check(R.id.assistantTransOffDeviceButton)
        }

        // ---- Visibility & Off-Device Availability logic ----
        fun updateVoiceSettingsVisibility() {
            val hasTranscription = when (prefs.getVoiceInputProvider()) {
                "cloud", "lan" -> prefs.getVoiceInputModel().isNotBlank()
                else           -> false
            }

            pushToTalkRow.visibility = if (hasTranscription) View.VISIBLE else View.GONE
            if (!hasTranscription && prefs.getPushToTalkEnabled()) {
                pushToTalkSwitch.isChecked = false
                prefs.savePushToTalkEnabled(false)
            }

            watermarkSttRow.visibility = if (hasTranscription) View.VISIBLE else View.GONE
            if (!hasTranscription && prefs.getWatermarkSttEnabled()) {
                watermarkSttSwitch.isChecked = false
                prefs.saveWatermarkSttEnabled(false)
            }

            assistantTransOffDeviceButton.isEnabled = hasTranscription
            assistantTransOffDeviceButton.alpha = if (hasTranscription) 1.0f else 0.5f
            if (!hasTranscription && !prefs.getAssistantTranscriptionOnDevice()) {
                assistantTransModeToggle.check(R.id.assistantTransOnDeviceButton)
                prefs.saveAssistantTranscriptionOnDevice(true)
            }
        }
        updateVoiceSettingsVisibility()

        // ---- Listeners ----
        voiceModelEdit.doAfterTextChanged { text ->
            prefs.setVoiceInputModel(text?.toString() ?: "")
            updateVoiceSettingsVisibility()
        }

        voiceProviderToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val provider = when (checkedId) {
                    R.id.providerCloudButton -> "cloud"
                    R.id.providerOffButton   -> "off"
                    else                     -> "lan"
                }
                prefs.setVoiceInputProvider(provider)
                updateVoiceSettingsVisibility()
            }
        }

        watermarkSttSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveWatermarkSttEnabled(isChecked)
        }

        pushToTalkSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.savePushToTalkEnabled(isChecked)
        }

        assistantTransModeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                prefs.saveAssistantTranscriptionOnDevice(checkedId == R.id.assistantTransOnDeviceButton)
            }
        }


        onDeviceSttInfoButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("On-Device STT")
                .setMessage(
                    "On the main chat screen, tap the microphone icon to transcribe using your device's " +
                            "built-in speech recognition service.\n\n" +
                            "This uses the Speech Recognizer app selected below."
                )
                .setPositiveButton("Got it", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
                .show()
        }

        offDeviceSttInfoButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Off-Device STT")
                .setMessage(
                    "On the main chat screen, long-press the microphone icon to transcribe using your " +
                            "configured STT model (LAN or Cloud).\n\n" +
                            "Requires a valid STT Model ID to be entered below.\n\n" +
                            "• LAN: Sends audio to a model running on your local network.\n" +
                            "• Cloud: Sends audio to a hosted cloud STT provider.\n" +
                            "• Off: Disables off-device transcription; long-press will do nothing."
                )
                .setPositiveButton("Got it", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
                .show()
        }


        assistantTransInfoButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Digital Assistant Transcription")
                .setMessage(
                    "This is a rare, optional use case. If you set this app as your system's " +
                            "Digital Assistant and create a \"Transcription\" preset (without a " +
                            "\"Digital Assistant\" preset), invoking the assistant opens a quick " +
                            "transcription overlay.\n\n" +
                            "• Off-Device: Records audio and transcribes using your configured LAN or Cloud STT model.\n" +
                            "• On-Device: Launches the Speech Recognizer selected under On-Device STT above, " +
                            "then shows the result in the same editable dialog."
                )
                .setPositiveButton("Got it", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
                .show()
        }

        // ---- Style switches ----
        listOf(R.id.watermarkSttSwitch, R.id.pushToTalkSwitch).forEach { id ->
            view.findViewById<MaterialSwitch>(id)?.styleSwitch()
        }
    }

    private fun showSttPickerDialog(
        prefs: SharedPreferencesHelper,
        onSelectionChanged: () -> Unit
    ) {
        val pm = requireContext().packageManager
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

        // Deduplicate by packageName in case an app exposes multiple aliases
        val options = mutableListOf<Pair<String?, String>>()
        options.add(null to "Default")

        resolveInfos
            .distinctBy { it.activityInfo.packageName }
            .forEach { info ->
                val pkg = info.activityInfo.packageName
                val appLabel = info.activityInfo.applicationInfo.loadLabel(pm).toString()
                options.add(pkg to appLabel)
            }

        if (options.size <= 1) {
            Toast.makeText(
                requireContext(),
                "No speech recognition apps found on this device",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val currentPkg = prefs.getOnDeviceSttPackage()
        val checkedIndex = options.indexOfFirst { it.first == currentPkg }.coerceAtLeast(0)
        val labels = options.map { it.second }.toTypedArray()

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Select On-Device STT")
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val [pkg, label] = options[which]
                prefs.saveOnDeviceStt(pkg, if (pkg == null) null else label)
                onSelectionChanged()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
            }
        dialog.show()
    }
}
