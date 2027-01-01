package io.github.stardomains3.oxproxion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.security.KeyChain
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class LanSettingsFragment : Fragment(R.layout.fragment_settings_lan), UnsavedChangesGuard {

    private val viewModel: ChatViewModel by activityViewModels()

    // ---- UnsavedChangesGuard state ----
    // View references exposed so the guard can read current field values
    // even though the screens are wired up locally in onViewCreated().
    private var guardUrl: TextInputEditText? = null
    private var guardApiKey: TextInputEditText? = null
    private var guardAdminKey: TextInputEditText? = null
    private var guardTlsSwitch: MaterialSwitch? = null
    private var guardRadioGroup: RadioGroup? = null
    private var guardWgSwitch: MaterialSwitch? = null
    private var guardWgTunnel: TextInputEditText? = null

    // Snapshot of saved values, taken when the screen loads
    private var initialUrl = ""
    private var initialApiKey = ""
    private var initialTls = false
    private var initialRadioId = -1
    private var initialAdminKey = ""
    private var initialWgEnabled = false
    private var initialWgTunnel = ""
    private var initialClientCertAlias = ""
    private var selectedClientCertAlias = ""

    // Registered at property initialization so view recreation never throws
    private val wgPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            view?.findViewById<MaterialSwitch>(R.id.wgAutoSwitch)?.isChecked = false
            view?.findViewById<View>(R.id.wgConfigContainer)?.isVisible = false
            Toast.makeText(
                requireContext(),
                "WireGuard tunnel control permission denied — auto-activation stays off.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        val prefs = SharedPreferencesHelper(requireContext())
        val scrollView = view.findViewById<ScrollView>(R.id.lanScroll)
        val urlLayout = view.findViewById<TextInputLayout>(R.id.lanUrlInputLayout)
        val editTextUrl = view.findViewById<TextInputEditText>(R.id.edit_text_lan_url)
        val apiKeyLayout = view.findViewById<TextInputLayout>(R.id.lanApiKeyInputLayout)
        val editTextApiKey = view.findViewById<TextInputEditText>(R.id.edit_text_lan_api_key)
        val radioGroup = view.findViewById<RadioGroup>(R.id.providerRadioGroup)
        val tlsSection = view.findViewById<View>(R.id.tlsSection)
        val tlsSwitch = view.findViewById<MaterialSwitch>(R.id.insecureLanTlsSwitch)
        val btnSave = view.findViewById<MaterialButton>(R.id.button_save_lan)
        val editTextAdminKey = view.findViewById<TextInputEditText>(R.id.edit_text_omlx_admin_key)
        val adminKeyLabel = view.findViewById<View>(R.id.omlxAdminKeyLabel)
        val adminKeyHint = view.findViewById<View>(R.id.omlxAdminKeyHint)
        val adminKeyLayout = view.findViewById<View>(R.id.omlxAdminKeyInputLayout)
        val wgAutoSwitch = view.findViewById<MaterialSwitch>(R.id.wgAutoSwitch)
        val wgConfigContainer = view.findViewById<View>(R.id.wgConfigContainer)
        val wgTunnelNameInput = view.findViewById<TextInputEditText>(R.id.wgTunnelNameInput)
        val wgInfoIcon = view.findViewById<View>(R.id.wgInfoIcon)
        val clientCertInfoIcon = view.findViewById<View>(R.id.clientCertInfoIcon)
        val clientCertStatusText = view.findViewById<TextView>(R.id.clientCertStatusText)
        val btnSelectClientCert = view.findViewById<MaterialButton>(R.id.button_select_client_cert)
        val btnClearClientCert = view.findViewById<MaterialButton>(R.id.button_clear_client_cert)

        // ---- Expose views to the UnsavedChangesGuard ----
        guardUrl = editTextUrl
        guardApiKey = editTextApiKey
        guardAdminKey = editTextAdminKey
        guardTlsSwitch = tlsSwitch
        guardRadioGroup = radioGroup
        guardWgSwitch = wgAutoSwitch
        guardWgTunnel = wgTunnelNameInput

        // ---- Single source of truth for provider <-> radio mapping ----
        val providerToRadio = mapOf(
            SharedPreferencesHelper.LAN_PROVIDER_OLLAMA to R.id.radio_ollama,
            SharedPreferencesHelper.LAN_PROVIDER_LM_STUDIO to R.id.radio_lm_studio,
            SharedPreferencesHelper.LAN_PROVIDER_LLAMA_CPP to R.id.radio_llama_cpp,
            SharedPreferencesHelper.LAN_PROVIDER_MLX_LM to R.id.radio_mlx_lm,
            SharedPreferencesHelper.LAN_PROVIDER_HERMES_AGENT to R.id.radio_hermes_agent,
            SharedPreferencesHelper.LAN_PROVIDER_OMLX to R.id.radio_olmx,
            SharedPreferencesHelper.LAN_PROVIDER_NATIV to R.id.radio_nativ,
            SharedPreferencesHelper.LAN_PROVIDER_SPLASH to R.id.radio_splash
        )
        val radioToProvider = providerToRadio.entries.associate { [provider, id] -> id to provider }

        // ---- Load current values (into fields so the guard can compare) ----
        initialUrl = prefs.getLanEndpoint().orEmpty().trim()
        initialApiKey = prefs.getLanApiKey().trim()
        initialTls = prefs.getAllowInsecureLanTls()
        initialRadioId = providerToRadio[prefs.getLanProvider()] ?: R.id.radio_ollama
        initialAdminKey = prefs.getLanAdminKey().trim()
        initialWgEnabled = prefs.getWgAutoEnabled()
        initialWgTunnel = prefs.getWgTunnelName().trim()

        editTextUrl.setText(initialUrl)
        editTextApiKey.setText(initialApiKey)
        tlsSwitch.isChecked = initialTls
        radioGroup.check(initialRadioId)
        editTextAdminKey.setText(initialAdminKey)
        wgAutoSwitch.isChecked = initialWgEnabled
        wgTunnelNameInput.setText(initialWgTunnel)
        wgConfigContainer.isVisible = initialWgEnabled

        initialClientCertAlias = prefs.getLanClientCertAlias()
        selectedClientCertAlias = initialClientCertAlias

        fun updateClientCertUi() {
            val hasCert = selectedClientCertAlias.isNotBlank()
            clientCertStatusText.text = if (hasCert) {
                "Selected: $selectedClientCertAlias"
            } else {
                "None selected"
            }
            btnClearClientCert.isEnabled = hasCert
        }
        updateClientCertUi()

        fun updateAdminKeyVisibility(checkedId: Int) {
            val show = checkedId == R.id.radio_olmx
            adminKeyLabel.isVisible = show
            adminKeyHint.isVisible = show
            adminKeyLayout.isVisible = show
        }

        fun scrollToView(target: View) {
            // post {} so any just-revealed views are measured/laid out first
            target.post {
                target.requestRectangleOnScreen(
                    Rect(0, 0, target.width, target.height),
                    true
                )
            }
        }

        updateAdminKeyVisibility(radioGroup.checkedRadioButtonId)

        val defaultSaveStrokeColor = btnSave.strokeColor
        val chestnutStrokeColor = ColorStateList.valueOf(
            ContextCompat.getColor(requireContext(), R.color.chestnut)
        )
        var lastDirty: Boolean? = null

        fun updateSaveButtonState() {
            val dirty = hasUnsavedChanges()
            if (dirty == lastDirty) return
            lastDirty = dirty

            btnSave.strokeColor = if (dirty) chestnutStrokeColor else defaultSaveStrokeColor
        }

        val dirtyWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateSaveButtonState()
            }
        }
        editTextApiKey.addTextChangedListener(dirtyWatcher)
        editTextAdminKey.addTextChangedListener(dirtyWatcher)
        wgTunnelNameInput.addTextChangedListener(dirtyWatcher)

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val wasShown = adminKeyLayout.isVisible
            updateAdminKeyVisibility(checkedId)

            if (checkedId == R.id.radio_olmx) {
                if (!wasShown) scrollToView(adminKeyLayout)
            } else {
                scrollToView(apiKeyLayout)
            }
            updateSaveButtonState()
        }

        wgAutoSwitch.setOnCheckedChangeListener { _, isChecked ->
            wgConfigContainer.isVisible = isChecked

            if (isChecked) {
                scrollView.post {
                    val content = scrollView.getChildAt(0)
                    val maxScroll = content.height - scrollView.height
                    if (maxScroll > 0) {
                        scrollView.smoothScrollBy(0, maxScroll - scrollView.scrollY)
                    }
                }

                if (ContextCompat.checkSelfPermission(
                        requireContext(),
                        "com.wireguard.android.permission.CONTROL_TUNNELS"
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    wgPermissionLauncher.launch("com.wireguard.android.permission.CONTROL_TUNNELS")
                }
            }
            updateSaveButtonState()
        }

        tlsSwitch.setOnCheckedChangeListener { _, _ -> updateSaveButtonState() }

        btnSelectClientCert.setOnClickListener {
            KeyChain.choosePrivateKeyAlias(
                requireActivity(),
                { alias ->
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        if (alias != null) {
                            selectedClientCertAlias = alias
                            updateClientCertUi()
                            updateSaveButtonState()
                        }
                    }
                },
                null, // all key types
                null, // all issuers
                null, // host (optional)
                -1,   // port (optional)
                selectedClientCertAlias.ifBlank { null }
            )
        }

        btnClearClientCert.setOnClickListener {
            selectedClientCertAlias = ""
            updateClientCertUi()
            updateSaveButtonState()
        }

        clientCertInfoIcon.setOnClickListener {
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Client Certificate (mTLS)")
                .setMessage(
                    "Optional. Use this only if your server or reverse proxy (e.g., nginx with ssl_verify_client on) requires a TLS client certificate.\n\n" +
                            "Install your client certificate bundle (.p12 / .pfx) in Android Settings → Security → Encryption & credentials → Install a certificate → VPN & app user certificate, then select it here.\n\n" +
                            "Tap Clear if you switch to a server that does not require a client certificate."
                )
                .setPositiveButton("Got it", null)
                .create()

            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
        }
        val serverTypeInfoIcon = view.findViewById<View>(R.id.serverTypeInfoIcon)
        serverTypeInfoIcon.setOnClickListener {
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Supported servers & endpoints")
                .setMessage(
                    "Works with local network IPs, Tailscale/VPN addresses, and remote HTTPS domains with custom ports.\n\n" +
                            "• Other OpenAI-compatible servers (vLLM, LiteLLM, SGLang, LocalAI, proxies): select \"llama.cpp (or generic OpenAI-compatible)\"\n" +
                            "• API Key: leave blank for keyless servers; no Authorization header is sent\n" +
                            "• Models: after saving, fetch models from /v1/models in the model picker, or add a custom model ID marked as LAN if your endpoint doesn't list models"
                )
                .setPositiveButton("Got it", null)
                .create()

            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
        }

        // ---- WireGuard info icon ----
        wgInfoIcon.setOnClickListener {
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("How WireGuard auto-activation works")
                .setMessage(
                    "Lets you use your home LAN models while you're away from home by " +
                            "automatically bringing up your WireGuard tunnel when your LAN server " +
                            "is not reachable from your current network.\n\n" +
                            "Requirements:\n" +
                            "• The official WireGuard app installed with your home tunnel configured\n" +
                            "• \"Allow remote control apps\" enabled in WireGuard (Settings → Tools)\n" +
                            "• Tunnel toggled on manually at least once so Android's VPN permission is granted\n\n" +
                            "How it works:\n" +
                            "When you attempt to use a LAN model, the app tries to connect directly to your server. " +
                            "If you are away from home and the connection fails (e.g., times out), the app " +
                            "automatically activates your specified WireGuard tunnel to establish remote access. " +
                            "It will retry until the server responds. Switching back to a cloud model shuts the " +
                            "tunnel down again (only if this app started it — a tunnel you started yourself is never touched)."
                )
                .setPositiveButton("Got it", null)
                .create()

            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
        }

        // ---- https detection: reveal + theme-aware pulse + scroll + dirty check ----
        var wasHttps = initialUrl.startsWith("https://", ignoreCase = true)
        tlsSection.isVisible = wasHttps

        editTextUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: Editable?) {
                urlLayout.error = null
                val isHttps = s?.toString()?.trim()?.startsWith("https://", ignoreCase = true) == true
                tlsSection.isVisible = isHttps

                if (isHttps && !wasHttps) {
                    val pulseStart = MaterialColors.getColor(
                        tlsSection,
                        com.google.android.material.R.attr.colorTertiaryContainer,
                        Color.argb(90, 160, 97, 10)
                    )
                    val pulseEnd = MaterialColors.getColor(
                        tlsSection,
                        com.google.android.material.R.attr.colorSurface,
                        Color.TRANSPARENT
                    )

                    tlsSection.setBackgroundColor(pulseStart)
                    ObjectAnimator.ofArgb(tlsSection, "backgroundColor", pulseStart, pulseEnd).apply {
                        duration = 1400
                        startDelay = 400
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                tlsSection.setBackgroundColor(Color.TRANSPARENT)
                            }
                        })
                        start()
                    }

                    scrollView.post {
                        tlsSection.requestRectangleOnScreen(
                            Rect(0, 0, tlsSection.width, tlsSection.height),
                            true
                        )
                    }
                }
                wasHttps = isHttps
                updateSaveButtonState()
            }
        })

        // ---- Save (validate everything before writing any prefs) ----
        btnSave.setOnClickListener {
            val raw = editTextUrl.text?.toString()?.trim().orEmpty()
            val apiKey = editTextApiKey.text?.toString()?.trim()
            val adminKey = editTextAdminKey.text?.toString()?.trim().orEmpty()
            val checkedId = radioGroup.checkedRadioButtonId
            val wgEnabled = wgAutoSwitch.isChecked
            val wgTunnelName = wgTunnelNameInput.text?.toString()?.trim().orEmpty()

            when {
                raw.isBlank() -> {
                    urlLayout.error = "Please enter a LAN endpoint URL"
                    return@setOnClickListener
                }
                !raw.startsWith("http://", ignoreCase = true) &&
                        !raw.startsWith("https://", ignoreCase = true) -> {
                    urlLayout.error = "URL must contain a scheme (e.g. http:// or https://)"
                    return@setOnClickListener
                }
                checkedId == -1 -> {
                    Toast.makeText(requireContext(), "Please select a server type", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                wgEnabled && wgTunnelName.isBlank() -> {
                    Toast.makeText(
                        requireContext(),
                        "WireGuard tunnel name is required when auto-activation is on",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
            }

            // Normalize capitalized scheme (e.g., mobile auto-cap "Http://")
            val normalizedUrl = when {
                raw.startsWith("https://", ignoreCase = true) -> "https://" + raw.substring(8)
                raw.startsWith("http://", ignoreCase = true) -> "http://" + raw.substring(7)
                else -> raw
            }

            urlLayout.error = null
            prefs.setLanEndpoint(normalizedUrl)
            prefs.setLanApiKey(apiKey)
            prefs.saveAllowInsecureLanTls(tlsSwitch.isChecked)
            prefs.setLanProvider(
                radioToProvider[checkedId] ?: SharedPreferencesHelper.LAN_PROVIDER_OLLAMA
            )
            prefs.setLanAdminKey(adminKey)
            prefs.saveWgAutoEnabled(wgEnabled)
            prefs.saveWgTunnelName(wgTunnelName)
            prefs.saveLanClientCertAlias(selectedClientCertAlias)

            viewModel.refreshHttpClient()

            Toast.makeText(requireContext(), "LAN settings saved", Toast.LENGTH_SHORT).show()
            parentFragmentManager.popBackStack()
        }

        styleAllSwitches(view, R.id.insecureLanTlsSwitch, R.id.wgAutoSwitch)

        fun handleBackNavigation() {
            if (!hasUnsavedChanges()) {
                parentFragmentManager.popBackStack()
                return
            }
            showUnsavedChangesDialog { parentFragmentManager.popBackStack() }
        }

        toolbar.setNavigationOnClickListener { handleBackNavigation() }

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    handleBackNavigation()
                }
            }
        )

        updateSaveButtonState()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // Drop view references so the guard never reads a destroyed view
        guardUrl = null
        guardApiKey = null
        guardAdminKey = null
        guardTlsSwitch = null
        guardRadioGroup = null
        guardWgSwitch = null
        guardWgTunnel = null
    }

    // ---- UnsavedChangesGuard implementation ----

    override fun hasUnsavedChanges(): Boolean {
        val urlInput = guardUrl ?: return false
        val apiKeyInput = guardApiKey ?: return false
        val adminKeyInput = guardAdminKey ?: return false
        val tls = guardTlsSwitch ?: return false
        val radios = guardRadioGroup ?: return false
        val wg = guardWgSwitch ?: return false
        val wgTunnelInput = guardWgTunnel ?: return false

        return adminKeyInput.text?.toString()?.trim().orEmpty() != initialAdminKey ||
                urlInput.text?.toString()?.trim().orEmpty() != initialUrl ||
                apiKeyInput.text?.toString()?.trim().orEmpty() != initialApiKey ||
                tls.isChecked != initialTls ||
                radios.checkedRadioButtonId != initialRadioId ||
                wg.isChecked != initialWgEnabled ||
                wgTunnelInput.text?.toString()?.trim().orEmpty() != initialWgTunnel ||
                selectedClientCertAlias != initialClientCertAlias
    }

    override fun showUnsavedChangesDialog(onDiscard: () -> Unit) {
        if (!isAdded) return

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Discard changes?")
            .setMessage("You have unsaved LAN settings. Are you sure you want to leave?")
            .setPositiveButton("Discard") { _, _ ->
                onDiscard()
            }
            .setNegativeButton("Keep Editing", null)
            .create()

        dialog.show()
        dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_warn)
    }
}

