package io.github.stardomains3.oxproxion

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * SSH Tool Settings screen — full multi-profile version.
 *
 * - Supports multiple SSH host entries.
 * - Only verified entries (with pinned host key fingerprint + stored private key) can be
 *   selected with the active radio button.
 * - Private keys and optional passphrases are stored encrypted via SharedPreferencesHelper's
 *   Android Keystore AES-GCM store.
 */
class SshSettingsFragment : Fragment(R.layout.fragment_settings_ssh) {

    // Legacy single-entry smoke-test keys (auto-migrated into profile id "default" once)
    private companion object {
        const val LEGACY_DRAFT_ID = "default"
        const val PREF_SSH_LABEL = "ssh_test_label"
        const val PREF_SSH_HOST = "ssh_test_host"
        const val PREF_SSH_PORT = "ssh_test_port"
        const val PREF_SSH_USERNAME = "ssh_test_username"
        const val PREF_SSH_HOST_KEY_ALG = "ssh_test_host_key_alg"
        const val PREF_SSH_HOST_KEY_FP = "ssh_test_host_key_fp"
        const val PREF_SSH_VERIFIED = "ssh_test_verified"
        const val PREF_SSH_ACTIVE = "ssh_test_active"
    }

    private lateinit var profilesRadioGroup: RadioGroup
    private lateinit var addEntryButton: MaterialButton
    private lateinit var editingTitle: MaterialTextView
    private lateinit var verifiedBadge: MaterialTextView
    private lateinit var labelInput: TextInputEditText
    private lateinit var hostInput: TextInputEditText
    private lateinit var portInput: TextInputEditText
    private lateinit var usernameInput: TextInputEditText
    private lateinit var keyButton: MaterialButton
    private lateinit var keyClearButton: MaterialButton
    private lateinit var keyStatusText: MaterialTextView
    private lateinit var passphraseInput: TextInputEditText
    private lateinit var allowSudoSwitch: MaterialSwitch
    private lateinit var testConnectButton: MaterialButton
    private lateinit var deleteButton: MaterialButton
    private lateinit var fingerprintText: MaterialTextView
    private lateinit var testOutputText: MaterialTextView

    private var editingProfileId: String = LEGACY_DRAFT_ID
    private var suppressRadioCallback = false
    private var suppressSudoSwitchCallback = false

    private val openKeyFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importPrivateKeyFromUri(uri)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        view.findViewById<View>(R.id.sshWarningIcon).setOnClickListener {
            showSecurityWarningDialog()
        }

        profilesRadioGroup = view.findViewById(R.id.sshProfilesRadioGroup)
        addEntryButton = view.findViewById(R.id.sshAddEntryButton)
        editingTitle = view.findViewById(R.id.sshEditingTitle)
        verifiedBadge = view.findViewById(R.id.sshVerifiedBadge)
        labelInput = view.findViewById(R.id.sshLabelInput)
        hostInput = view.findViewById(R.id.sshHostInput)
        portInput = view.findViewById(R.id.sshPortInput)
        usernameInput = view.findViewById(R.id.sshUsernameInput)
        keyButton = view.findViewById(R.id.sshKeyButton)
        keyClearButton = view.findViewById(R.id.sshKeyClearButton)
        keyStatusText = view.findViewById(R.id.sshKeyStatusText)
        passphraseInput = view.findViewById(R.id.sshPassphraseInput)
        allowSudoSwitch = view.findViewById(R.id.sshAllowSudoSwitch)
        allowSudoSwitch.styleSwitch()
        testConnectButton = view.findViewById(R.id.sshTestConnectButton)
        deleteButton = view.findViewById(R.id.sshDeleteButton)
        fingerprintText = view.findViewById(R.id.sshFingerprintText)
        testOutputText = view.findViewById(R.id.sshTestOutputText)

        migrateLegacySmokeTestEntryIfNeeded()
        ensureAtLeastOneProfile()

        val prefs = SharedPreferencesHelper(requireContext())
        val profiles = prefs.getSshProfiles()
        val activeId = prefs.getActiveSshProfileId()
        editingProfileId = profiles.firstOrNull { it.id == activeId }?.id ?: profiles.first().id

        renderProfilesList()
        loadProfileIntoEditor(editingProfileId)

        addEntryButton.setOnClickListener {
            val newProfile = SshProfile(id = UUID.randomUUID().toString())
            prefs.upsertSshProfile(newProfile)
            editingProfileId = newProfile.id
            renderProfilesList()
            loadProfileIntoEditor(editingProfileId)
            testOutputText.visibility = View.GONE
            testOutputText.text = ""
        }

        keyButton.setOnClickListener {
            showImportOrPasteKeyDialog()
        }

        keyClearButton.setOnClickListener {
            if (!prefs.hasSshPrivateKey(editingProfileId)) {
                Toast.makeText(requireContext(), "No private key saved.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear SSH Private Key")
                .setMessage("Remove the saved SSH private key for this host?")
                .setPositiveButton("Clear") { _, _ ->
                    prefs.clearSshPrivateKey(editingProfileId)
                    markProfileUnverified(editingProfileId, clearFingerprint = false)
                    renderProfilesList()
                    refreshEditorStatusOnly()
                    Toast.makeText(requireContext(), "SSH private key cleared.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
                }
                .show()
        }

        allowSudoSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSudoSwitchCallback) return@setOnCheckedChangeListener
            val existing = prefs.getSshProfiles().firstOrNull { it.id == editingProfileId }
                ?: return@setOnCheckedChangeListener
            prefs.upsertSshProfile(existing.copy(allowSudoPasswordPrompt = isChecked))
        }

        testConnectButton.setOnClickListener {
            runConnectAndVerifyTest()
        }

        deleteButton.setOnClickListener {
            confirmDeleteEntry()
        }
    }

    /** One-time migration from the v1 single-entry smoke-test keys. */
    private fun migrateLegacySmokeTestEntryIfNeeded() {
        val prefs = SharedPreferencesHelper(requireContext())
        if (prefs.getSshProfiles().isNotEmpty()) return

        val oldHost = prefs.mainPrefs.getString(PREF_SSH_HOST, "").orEmpty()
        val oldUsername = prefs.mainPrefs.getString(PREF_SSH_USERNAME, "").orEmpty()
        val hasOldKey = prefs.hasSshPrivateKey(LEGACY_DRAFT_ID)
        if (oldHost.isBlank() && oldUsername.isBlank() && !hasOldKey) return

        val migrated = SshProfile(
            id = LEGACY_DRAFT_ID,
            label = prefs.mainPrefs.getString(PREF_SSH_LABEL, "").orEmpty(),
            host = oldHost,
            port = prefs.mainPrefs.getInt(PREF_SSH_PORT, 22).let { if (it in 1..65535) it else 22 },
            username = oldUsername,
            hostKeyAlgorithm = prefs.mainPrefs.getString(PREF_SSH_HOST_KEY_ALG, null),
            hostKeyFingerprint = prefs.mainPrefs.getString(PREF_SSH_HOST_KEY_FP, null),
            verified = prefs.mainPrefs.getBoolean(PREF_SSH_VERIFIED, false)
        )
        prefs.upsertSshProfile(migrated)
        if (migrated.verified && prefs.mainPrefs.getBoolean(PREF_SSH_ACTIVE, false)) {
            prefs.setActiveSshProfileId(migrated.id)
        }
        prefs.mainPrefs.edit {
            remove(PREF_SSH_LABEL)
            remove(PREF_SSH_HOST)
            remove(PREF_SSH_PORT)
            remove(PREF_SSH_USERNAME)
            remove(PREF_SSH_HOST_KEY_ALG)
            remove(PREF_SSH_HOST_KEY_FP)
            remove(PREF_SSH_VERIFIED)
            remove(PREF_SSH_ACTIVE)
        }
    }

    private fun ensureAtLeastOneProfile() {
        val prefs = SharedPreferencesHelper(requireContext())
        if (prefs.getSshProfiles().isEmpty()) {
            val defaultProfile = SshProfile(id = UUID.randomUUID().toString())
            prefs.upsertSshProfile(defaultProfile)
        }
    }

    private fun renderProfilesList() {
        val prefs = SharedPreferencesHelper(requireContext())
        val profiles = prefs.getSshProfiles()
        val activeId = prefs.getActiveSshProfileId()

        suppressRadioCallback = true
        profilesRadioGroup.removeAllViews()

        profiles.forEach { profile ->
            val isUsable = profile.verified &&
                    !profile.hostKeyFingerprint.isNullOrBlank() &&
                    prefs.hasSshPrivateKey(profile.id)

            val radio = MaterialRadioButton(requireContext()).apply {
                id = View.generateViewId()
                tag = profile.id
                isEnabled = isUsable
                val statusSuffix = if (isUsable) " (verified)" else " (unverified)"
                text = profile.displayName() + statusSuffix
                isChecked = isUsable && profile.id == activeId
                // Clicking an item (even if disabled/unverified) lets the user edit it
                setOnClickListener {
                    if (editingProfileId != profile.id) {
                        editingProfileId = profile.id
                        loadProfileIntoEditor(profile.id)
                    }
                    if (isUsable && !suppressRadioCallback) {
                        prefs.setActiveSshProfileId(profile.id)
                        renderProfilesList()
                    }
                }
            }
            profilesRadioGroup.addView(radio)
        }
        suppressRadioCallback = false
    }

    private fun loadProfileIntoEditor(profileId: String) {
        val prefs = SharedPreferencesHelper(requireContext())
        val profile = prefs.getSshProfiles().firstOrNull { it.id == profileId } ?: return

        editingTitle.text = "EDIT: ${profile.displayName().uppercase()}"
        labelInput.setText(profile.label)
        hostInput.setText(profile.host)
        val port = if (profile.port in 1..65535) profile.port else 22
        portInput.setText(port.toString())
        usernameInput.setText(profile.username)
        passphraseInput.setText(prefs.getSshPassphrase(profile.id))
        suppressSudoSwitchCallback = true
        allowSudoSwitch.isChecked = profile.allowSudoPasswordPrompt
        suppressSudoSwitchCallback = false

        refreshEditorStatusOnly()
    }

    private fun refreshEditorStatusOnly() {
        val prefs = SharedPreferencesHelper(requireContext())
        val profile = prefs.getSshProfiles().firstOrNull { it.id == editingProfileId } ?: return

        val hasKey = prefs.hasSshPrivateKey(profile.id)
        keyClearButton.isEnabled = hasKey
        keyButton.text = if (hasKey) "Replace Key" else "Import / Paste Key"
        keyStatusText.text = if (hasKey) {
            "Private key saved (encrypted in Android Keystore)."
        } else {
            "No private key saved."
        }

        val fp = profile.hostKeyFingerprint
        fingerprintText.text = if (!fp.isNullOrBlank()) {
            "Saved host key: ${profile.hostKeyAlgorithm.orEmpty()}\n$fp"
        } else {
            "Saved host key: none"
        }

        val verified = profile.verified && !fp.isNullOrBlank() && hasKey
        verifiedBadge.text = if (verified) "VERIFIED" else "UNVERIFIED"
        editingTitle.text = "EDIT: ${profile.displayName().uppercase()}"
    }

    private fun saveDraftFields(resetHostIfChanged: Boolean): SshProfile? {
        val prefs = SharedPreferencesHelper(requireContext())
        val existing = prefs.getSshProfiles().firstOrNull { it.id == editingProfileId } ?: return null

        val label = labelInput.text?.toString()?.trim().orEmpty()
        val host = hostInput.text?.toString()?.trim().orEmpty()
        val port = portInput.text?.toString()?.trim()?.toIntOrNull() ?: 22
        val username = usernameInput.text?.toString()?.trim().orEmpty()
        val passphrase = passphraseInput.text?.toString().orEmpty()

        if (host.isBlank()) {
            Toast.makeText(requireContext(), "Enter a Host / IP.", Toast.LENGTH_SHORT).show()
            return null
        }
        if (port !in 1..65535) {
            Toast.makeText(requireContext(), "Port must be between 1 and 65535.", Toast.LENGTH_SHORT).show()
            return null
        }
        if (username.isBlank()) {
            Toast.makeText(requireContext(), "Enter a username.", Toast.LENGTH_SHORT).show()
            return null
        }

        val endpointChanged = host != existing.host || port != existing.port
        val userChanged = username != existing.username

        val updated = existing.copy(
            label = label,
            host = host,
            port = port,
            username = username,
            hostKeyAlgorithm = if (resetHostIfChanged && endpointChanged) null else existing.hostKeyAlgorithm,
            hostKeyFingerprint = if (resetHostIfChanged && endpointChanged) null else existing.hostKeyFingerprint,
            verified = if (resetHostIfChanged && (endpointChanged || userChanged)) false else existing.verified,
            allowSudoPasswordPrompt = allowSudoSwitch.isChecked
        )
        prefs.upsertSshProfile(updated)

        if (!updated.verified && prefs.getActiveSshProfileId() == updated.id) {
            prefs.setActiveSshProfileId(null)
        }

        if (passphrase.isNotEmpty()) {
            prefs.saveSshPassphrase(updated.id, passphrase)
        } else {
            prefs.clearSshPassphrase(updated.id)
        }

        return updated
    }

    private fun markProfileUnverified(profileId: String, clearFingerprint: Boolean) {
        SshTestHelper.disconnectCached()
        val prefs = SharedPreferencesHelper(requireContext())
        val existing = prefs.getSshProfiles().firstOrNull { it.id == profileId } ?: return
        prefs.upsertSshProfile(
            existing.copy(
                verified = false,
                hostKeyAlgorithm = if (clearFingerprint) null else existing.hostKeyAlgorithm,
                hostKeyFingerprint = if (clearFingerprint) null else existing.hostKeyFingerprint
            )
        )
        if (prefs.getActiveSshProfileId() == profileId) {
            prefs.setActiveSshProfileId(null)
        }
    }

    private fun runConnectAndVerifyTest() {
        val profile = saveDraftFields(resetHostIfChanged = true) ?: return
        val prefs = SharedPreferencesHelper(requireContext())

        val privateKeyText = prefs.getSshPrivateKey(profile.id)
        if (privateKeyText.isBlank()) {
            Toast.makeText(requireContext(), "Import or paste a private key first.", Toast.LENGTH_SHORT).show()
            return
        }
        val passphrase = prefs.getSshPassphrase(profile.id)

        testConnectButton.isEnabled = false
        testOutputText.visibility = View.VISIBLE
        testOutputText.text = "Connecting to ${profile.username}@${profile.host}:${profile.port}..."

        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = try {
                SshTestHelper.testConnectAndAuth(
                    host = profile.host,
                    port = profile.port,
                    username = profile.username,
                    privateKeyData = privateKeyText.toByteArray(Charsets.UTF_8),
                    passphrase = passphrase,
                    savedFingerprint = profile.hostKeyFingerprint,
                    onPromptTrustHost = { hostKey ->
                        SshTestHelper.awaitDialogDecision { onResult ->
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Verify Host Key")
                                .setMessage(
                                    "First time connecting to ${profile.host}:${profile.port}.\n\n" +
                                            "Algorithm: ${hostKey.algorithm}\n" +
                                            "Fingerprint:\n${hostKey.sha256Fingerprint}\n\n" +
                                            "Trust and remember this host?"
                                )
                                .setPositiveButton("Trust & Save") { _, _ -> onResult(true) }
                                .setNegativeButton("Cancel") { _, _ -> onResult(false) }
                                .setOnCancelListener { onResult(false) }
                                .create()
                                .apply {
                                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_warn)
                                }
                                .show()
                        }
                    },
                    onHostKeyMismatch = { expected, actual ->
                        SshTestHelper.awaitDialogDecision { onResult ->
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Host Key Changed!")
                                .setMessage(
                                    "WARNING: The host key for ${profile.host}:${profile.port} does not match the saved fingerprint.\n\n" +
                                            "Expected:\n$expected\n\n" +
                                            "Received (${actual.algorithm}):\n${actual.sha256Fingerprint}\n\n" +
                                            "Connection aborted. Delete the entry first if you intentionally rebuilt the server."
                                )
                                .setPositiveButton("OK") { _, _ -> onResult(false) }
                                .setOnCancelListener { onResult(false) }
                                .create()
                                .apply {
                                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
                                }
                                .show()
                        }
                    }
                )
            } finally {
                testConnectButton.isEnabled = true
            }

            when (outcome) {
                is SshTestHelper.TestOutcome.Success -> {
                    val verifiedProfile = profile.copy(
                        hostKeyAlgorithm = outcome.hostKey.algorithm,
                        hostKeyFingerprint = outcome.hostKey.sha256Fingerprint,
                        verified = true
                    )
                    prefs.upsertSshProfile(verifiedProfile)
                    // Auto-select if nothing is active yet
                    if (prefs.getActiveSshProfileId() == null) {
                        prefs.setActiveSshProfileId(verifiedProfile.id)
                    }
                    testOutputText.text = "SUCCESS\n\n${outcome.message}"
                    renderProfilesList()
                    refreshEditorStatusOnly()
                }

                is SshTestHelper.TestOutcome.HostKeyRejected -> {
                    testOutputText.text = "Host key not trusted.\n${outcome.hostKey.algorithm}\n${outcome.hostKey.sha256Fingerprint}"
                    renderProfilesList()
                    refreshEditorStatusOnly()
                }

                is SshTestHelper.TestOutcome.HostKeyMismatch -> {
                    testOutputText.text = "HOST KEY MISMATCH — connection aborted.\n\n" +
                            "Expected: ${outcome.expectedFingerprint}\n" +
                            "Received (${outcome.actual.algorithm}): ${outcome.actual.sha256Fingerprint}"
                    renderProfilesList()
                    refreshEditorStatusOnly()
                }

                is SshTestHelper.TestOutcome.Failure -> {
                    markProfileUnverified(profile.id, clearFingerprint = false)
                    testOutputText.text = "FAILED [${outcome.stage}]\n\n${outcome.detail}"
                    renderProfilesList()
                    refreshEditorStatusOnly()
                }
            }
        }
    }

    private fun showImportOrPasteKeyDialog() {
        val options = arrayOf("Pick key file", "Paste private key text")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Add SSH Private Key")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openKeyFileLauncher.launch(arrayOf("*/*"))
                    1 -> showPasteKeyDialog()
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
            }
            .show()
    }

    private fun showPasteKeyDialog() {
        val input = EditText(requireContext()).apply {
            hint = "-----BEGIN OPENSSH PRIVATE KEY-----"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 6
            maxLines = 12
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Paste Private Key")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(requireContext(), "Key text is empty.", Toast.LENGTH_SHORT).show()
                } else {
                    savePrivateKey(text)
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
            }
            .show()
    }

    private fun importPrivateKeyFromUri(uri: Uri) {
        try {
            val content = requireContext().contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            }?.trim().orEmpty()

            if (content.isBlank()) {
                Toast.makeText(requireContext(), "Selected file is empty.", Toast.LENGTH_SHORT).show()
                return
            }
            savePrivateKey(content)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Failed to read key file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun savePrivateKey(keyText: String) {
        val prefs = SharedPreferencesHelper(requireContext())
        prefs.saveSshPrivateKey(editingProfileId, keyText)
        markProfileUnverified(editingProfileId, clearFingerprint = false)
        renderProfilesList()
        refreshEditorStatusOnly()
        Toast.makeText(requireContext(), "Private key saved.", Toast.LENGTH_SHORT).show()
    }

    private fun confirmDeleteEntry() {
        val prefs = SharedPreferencesHelper(requireContext())
        val profile = prefs.getSshProfiles().firstOrNull { it.id == editingProfileId } ?: return

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete SSH Entry")
            .setMessage("Delete '${profile.displayName()}', its saved fingerprint, private key, and passphrase?")
            .setPositiveButton("Delete") { _, _ ->
                SshTestHelper.disconnectCached()
                prefs.deleteSshProfile(profile.id)
                ensureAtLeastOneProfile()
                editingProfileId = prefs.getSshProfiles().first().id
                renderProfilesList()
                loadProfileIntoEditor(editingProfileId)
                testOutputText.visibility = View.GONE
                testOutputText.text = ""
                Toast.makeText(requireContext(), "SSH entry and key deleted.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
            }
            .show()
    }

    private fun showSecurityWarningDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Powerful Tool — Use With Care")
            .setMessage(
                "Giving an AI SSH access lets it run commands directly on your computer.\n\n" +
                        "• Commands can read, modify, or delete files on the remote machine.\n" +
                        "• The AI (whether local or via a provider like OpenRouter) can receive information obtained from your computer.\n" +
                        "• We strongly recommend enabling Tool Approval in Settings so you review every command before it runs.\n" +
                        "• You are solely responsible for the commands executed on your devices.\n\n" +
                        "Recommended for advanced users only."
            )
            .setPositiveButton("Got it", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_warn)
            }
            .show()
    }
}
