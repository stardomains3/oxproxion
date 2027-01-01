package io.github.stardomains3.oxproxion

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.browser.customtabs.CustomTabsIntent
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.widget.RadioGroup
import androidx.core.content.ContextCompat


class NetworkSettingsFragment : Fragment(R.layout.fragment_settings_network), UnsavedChangesGuard {
    // keep references as fields so refreshButtons() can reach them
    private lateinit var orClearButton: MaterialButton
    private lateinit var proxySaveButton: MaterialButton
    private lateinit var proxyModeGroup: RadioGroup
    private var defaultSaveStrokeColor: ColorStateList? = null

    private lateinit var braveClearButton: MaterialButton
    private lateinit var braveSetButton: MaterialButton
    private lateinit var orSetButton: MaterialButton

    // ---- Proxy views ----
    private lateinit var proxyEnabledSwitch: MaterialSwitch
    private lateinit var proxyModeHttp: MaterialRadioButton
    private lateinit var proxyModeSocks: MaterialRadioButton
    private lateinit var proxyHostInput: TextInputEditText
    private lateinit var proxyPortInput: TextInputEditText

    // ---- Saved-state snapshot (updated on load AND after every save) ----
    private var savedEnabled = false
    private var savedMode = AppProxyMode.HTTP
    private var savedHost = ""
    private var savedPortText = ""

    private fun refreshApiKeyButtons() {
        val prefs = SharedPreferencesHelper(requireContext())

        orClearButton.isEnabled = prefs.hasApiKey(SharedPreferencesHelper.ALIAS_OPENROUTER)
        braveClearButton.isEnabled = prefs.hasApiKey(SharedPreferencesHelper.ALIAS_BRAVE)

        // optional nicety: Set → Replace once a key exists
        orSetButton.text = if (orClearButton.isEnabled) "Replace" else "Set"
        braveSetButton.text = if (braveClearButton.isEnabled) "Replace" else "Set"
    }

    override fun onResume() {
        super.onResume()
        refreshApiKeyButtons()  // runs on first show AND after the Set dialogs are dismissed
        // NOTE: no proxy reload here — re-running it on every app-switch
        // wiped unsaved proxy input (fixed).
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)

        val viewModel: ChatViewModel by activityViewModels()
        val orAuthorizeButton = view.findViewById<MaterialButton>(R.id.orAuthorizeButton)
        val lanButton = view.findViewById<MaterialButton>(R.id.lanButton)
        val sshButton = view.findViewById<MaterialButton>(R.id.sshButton)
        val timeoutButton = view.findViewById<MaterialButton>(R.id.timeoutButton)
        // ---- assign the FIELDS (no val/local here) ----
        orSetButton = view.findViewById(R.id.apiKeyButton)
        orClearButton = view.findViewById(R.id.apiKeyClearButton)
        braveSetButton = view.findViewById(R.id.braveApiKeyButton)
        braveClearButton = view.findViewById(R.id.braveApiKeyClearButton)
        val creditsButton = view.findViewById<MaterialButton>(R.id.creditsButton)

        // ---- Proxy views ----
        proxyEnabledSwitch = view.findViewById(R.id.proxyEnabledSwitch)
        proxyModeHttp = view.findViewById(R.id.proxyModeHttp)
        proxyModeSocks = view.findViewById(R.id.proxyModeSocks)
        proxyHostInput = view.findViewById(R.id.proxyHostInput)
        proxyPortInput = view.findViewById(R.id.proxyPortInput)
        proxySaveButton = view.findViewById(R.id.proxySaveButton)
        proxyModeGroup = view.findViewById(R.id.proxyModeGroup)
        defaultSaveStrokeColor = proxySaveButton.strokeColor

        loadProxyFields()
        proxyEnabledSwitch.styleSwitch()
// ---- Live "unsaved changes" indicator on the Save button ----
        val proxyWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateSaveButtonState()
            }
            override fun afterTextChanged(s: Editable?) {}
        }

        proxyEnabledSwitch.setOnCheckedChangeListener { _, _ -> updateSaveButtonState() }
        proxyModeGroup.setOnCheckedChangeListener { _, _ -> updateSaveButtonState() }
        proxyHostInput.addTextChangedListener(proxyWatcher)
        proxyPortInput.addTextChangedListener(proxyWatcher)
        updateSaveButtonState()   // initial state (should be "clean")
        // ---- LAN Settings ----
        lanButton.setOnClickListener {
            // hide/add keeps this fragment's view alive, so unsaved proxy
            // input survives the round trip — no guard needed here.
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, LanSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        // ---- SSH Tool Settings ----
        sshButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, SshSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        // ---- Request Timeout ----
        timeoutButton.setOnClickListener {
            TimeoutDialogFragment().show(childFragmentManager, TimeoutDialogFragment.TAG)
        }

        // ---- Proxy Save ----
        proxySaveButton.setOnClickListener {
            val mode = if (proxyModeSocks.isChecked) AppProxyMode.SOCKS5 else AppProxyMode.HTTP
            val candidate = AppProxyConfig(
                enabled = proxyEnabledSwitch.isChecked,
                mode = mode,
                host = proxyHostInput.text?.toString()?.trim().orEmpty(),
                port = proxyPortInput.text?.toString()?.trim()?.toIntOrNull() ?: 0
                // bypassRules intentionally omitted — defaults to emptyList()
            )

            // Only validate when the proxy is actually being turned on —
            // the user is allowed to save incomplete info with the toggle off.
            if (candidate.enabled) {
                val error = candidate.validationError()
                if (error != null) {
                    Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
            }

            SharedPreferencesHelper(requireContext()).saveProxyConfig(candidate)
            viewModel.refreshPublicHttpClient()

            // Re-snapshot so back-navigation doesn't prompt after a save
            savedEnabled = candidate.enabled
            savedMode = candidate.mode
            savedHost = candidate.host
            savedPortText = if (candidate.port > 0) candidate.port.toString() else ""
            updateSaveButtonState()
            val msg = if (candidate.enabled) {
                "Proxy enabled: ${candidate.host}:${candidate.port}"
            } else {
                "Proxy settings saved (proxy off)"
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
        }

        // ---- OpenRouter API Key ----
        orSetButton.setOnClickListener {
            SaveApiDialogFragment().show(childFragmentManager, "SaveApiDialogFragment")
        }

        orClearButton.setOnClickListener {
            val prefs = SharedPreferencesHelper(requireContext())

            if (!prefs.hasApiKey(SharedPreferencesHelper.ALIAS_OPENROUTER)) {
                Toast.makeText(requireContext(), "No OpenRouter API key saved.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear OpenRouter API Key")
                .setMessage("Remove the saved OpenRouter API key from this device?")
                .setPositiveButton("Clear") { _, _ ->
                    prefs.clearApiKey(SharedPreferencesHelper.ALIAS_OPENROUTER)
                    refreshApiKeyButtons()
                    Toast.makeText(requireContext(), "OpenRouter API key cleared.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)

                }

            dialog.show()
        }

        braveSetButton.setOnClickListener {
            SaveBraveApiDialogFragment().show(childFragmentManager, SaveBraveApiDialogFragment.TAG)
        }

        braveClearButton.setOnClickListener {
            val prefs = SharedPreferencesHelper(requireContext())

            if (!prefs.hasApiKey(SharedPreferencesHelper.ALIAS_BRAVE)) {
                Toast.makeText(requireContext(), "No Brave API key saved.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear Brave API Key")
                .setMessage("Remove the saved Brave Search API key from this device?")
                .setPositiveButton("Clear") { _, _ ->
                    prefs.clearApiKey(SharedPreferencesHelper.ALIAS_BRAVE)
                    refreshApiKeyButtons()
                    Toast.makeText(requireContext(), "Brave API key cleared.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)

                }

            dialog.show()
        }

        // ---- OAuth Authorize ----
        orAuthorizeButton.setOnClickListener {
            viewModel.startOpenRouterOAuth { uri ->
                val ctx = context ?: return@startOpenRouterOAuth false
                try {
                    CustomTabsIntent.Builder().build().launchUrl(ctx, uri)
                    true
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(ctx, "No browser found to complete authorization.", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.oauthEvents.collect { success ->
                    refreshApiKeyButtons()
                    val msg = if (success) {
                        "OpenRouter authorized — API key saved."
                    } else {
                        "Authorization failed or was cancelled."
                    }
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        // ---- Check Remaining Credits ----
        // Also leaves the screen, so it goes through the unsaved-changes guard.
        creditsButton.setOnClickListener {
            if (viewModel.activeChatApiKey.isBlank()) {
                Toast.makeText(requireContext(), "API Key is not set.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            confirmLeave {
                parentFragmentManager.popBackStack() // Network → Settings
                parentFragmentManager.popBackStack() // Settings → Chat
                viewModel.checkRemainingCredits()
            }
        }

        // ---- Proxy info icon ----
        view.findViewById<View>(R.id.proxyInfoIcon).setOnClickListener {
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("About the proxy")
                .setMessage(
                    "Proxy support is experimental and may not work with every server or configuration.\n\n" +
                            "When enabled, this app's internet traffic goes through the proxy:\n\n" +
                            "• OpenRouter chats, streaming, model list, images, and web search. " +
                            "Browser-based OAuth login uses your browser's own connection.\n\n" +
                            "LAN server traffic is never proxied. If the proxy is " +
                            "unreachable, requests fail — they never silently fall " +
                            "back to a direct connection.\n\n" +
                            "You are responsible for complying with your AI provider's terms of use."
                )
                .setPositiveButton("Got it", null)
                .create()
                .apply {
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)

                }

            dialog.show()
        }

        childFragmentManager.setFragmentResultListener(
            SharedPreferencesHelper.REQ_API_KEY_CHANGED, this
        ) { _, _ -> refreshApiKeyButtons() }

        // ---- Unsaved changes guard (same pattern as LanSettingsFragment) ----

        // Intercept toolbar back arrow
        toolbar.setNavigationOnClickListener {
            confirmLeave { parentFragmentManager.popBackStack() }
        }

        // Intercept system back button / predictive back gesture
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    confirmLeave { parentFragmentManager.popBackStack() }
                }
            }
        )
    }

    /** Restores the saved proxy config into the inline fields and snapshots it. */
    private fun loadProxyFields() {
        val config = SharedPreferencesHelper(requireContext()).getProxyConfig()

        savedEnabled = config.enabled
        savedMode = config.mode
        savedHost = config.host
        savedPortText = if (config.port > 0) config.port.toString() else ""

        proxyEnabledSwitch.isChecked = savedEnabled
        proxyModeHttp.isChecked = savedMode == AppProxyMode.HTTP
        proxyModeSocks.isChecked = savedMode == AppProxyMode.SOCKS5
        proxyHostInput.setText(savedHost)
        proxyPortInput.setText(savedPortText)
    }

    private fun hasUnsavedProxyChanges(): Boolean {
        val currentMode = if (proxyModeSocks.isChecked) AppProxyMode.SOCKS5 else AppProxyMode.HTTP
        return proxyEnabledSwitch.isChecked != savedEnabled ||
                currentMode != savedMode ||
                proxyHostInput.text?.toString()?.trim().orEmpty() != savedHost ||
                proxyPortInput.text?.toString()?.trim().orEmpty() != savedPortText
    }
    private fun updateSaveButtonState() {
        proxySaveButton.strokeColor = if (hasUnsavedProxyChanges()) {
            ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.chestnut))
        } else {
            defaultSaveStrokeColor
        }
    }

    /** Runs [leaveAction] immediately when clean; asks first when there are unsaved edits. */
    private fun confirmLeave(leaveAction: () -> Unit) {
        if (!hasUnsavedProxyChanges()) {
            leaveAction()
            return
        }
        showUnsavedChangesDialog(leaveAction)
    }

    // ---- UnsavedChangesGuard implementation ----

    override fun hasUnsavedChanges(): Boolean = hasUnsavedProxyChanges()

    override fun showUnsavedChangesDialog(onDiscard: () -> Unit) {
        if (!isAdded) return

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Discard changes?")
            .setMessage("You have unsaved proxy settings. Are you sure you want to leave?")
            .setPositiveButton("Discard") { _, _ -> onDiscard() }
            .setNegativeButton("Keep Editing", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_warn)
            }

        dialog.show()
    }
}

