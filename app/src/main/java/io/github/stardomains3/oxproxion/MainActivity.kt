package io.github.stardomains3.oxproxion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt

class MainActivity : AppCompatActivity() {

    companion object {
        private const val STATE_BIOMETRIC_UNLOCKED = "state_biometric_unlocked"
        private const val STATE_AWAITING_BIOMETRIC_AUTH = "state_awaiting_biometric_auth"
    }

    private val prefs by lazy { SharedPreferencesHelper(this) }
    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    private lateinit var biometricPrompt: BiometricPrompt
    private var isBiometricUnlocked = false
    private var awaitingBiometricAuth = false

    override fun onStart() {
        super.onStart()
        if (!awaitingBiometricAuth && (!prefs.getBiometricEnabled() || isBiometricUnlocked)) {
            ensureServiceRunning()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_BIOMETRIC_UNLOCKED, isBiometricUnlocked)
        outState.putBoolean(STATE_AWAITING_BIOMETRIC_AUTH, awaitingBiometricAuth)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        /* ------------------------------------------------------ */
        /* 0. Night mode setup — MUST run before super.onCreate() */
        /* ------------------------------------------------------ */
        val savedTheme = prefs.getThemeMode()

        val nightMode = when (savedTheme) {
            SharedPreferencesHelper.THEME_LIGHT ->
                AppCompatDelegate.MODE_NIGHT_NO

            SharedPreferencesHelper.THEME_DARK ->
                AppCompatDelegate.MODE_NIGHT_YES

            else ->
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }

        AppCompatDelegate.setDefaultNightMode(nightMode)

        super.onCreate(savedInstanceState)

        // Apply AMOLED overlay AFTER AppCompat finishes its night-mode theme pass,
        // and BEFORE setContentView() / fragment view inflation.
        val isDark = when (savedTheme) {
            SharedPreferencesHelper.THEME_DARK -> true
            SharedPreferencesHelper.THEME_LIGHT -> false
            else -> {
                (resources.configuration.uiMode and
                        Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
            }
        }

        if (isDark && prefs.isAmoledModeEnabled()) {
            theme.applyStyle(R.style.ThemeOverlay_Oxproxion_Amoled, true)
        }

        // Full-document render for WebView-based PDF printing (printButton)
        android.webkit.WebView.enableSlowWholeDocumentDraw()

        if (savedInstanceState != null) {
            isBiometricUnlocked = savedInstanceState.getBoolean(STATE_BIOMETRIC_UNLOCKED, false)
            awaitingBiometricAuth = savedInstanceState.getBoolean(STATE_AWAITING_BIOMETRIC_AUTH, false)
        }

        // Always construct BiometricPrompt in onCreate() so configuration changes
        // re-attach the callback to any active prompt without orphaning it.
        biometricPrompt = createBiometricPrompt()

        /* ------------------------------------------------------ */
        /* 1.  Auth gate: halt until unlocked                     */
        /* ------------------------------------------------------ */
        if (prefs.getBiometricEnabled() && !isBiometricUnlocked) {
            val bm = BiometricManager.from(this)
            when (bm.canAuthenticate(BIOMETRIC_STRONG)) {
                BiometricManager.BIOMETRIC_SUCCESS,
                BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> {
                    if (!awaitingBiometricAuth) {
                        awaitingBiometricAuth = true
                        showBiometricGate()
                    }
                }
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
                    Toast.makeText(
                        this,
                        "Biometric hardware temporarily unavailable. Try again shortly.",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
                else -> {
                    prefs.saveBiometricEnabled(false)
                    Toast.makeText(
                        this,
                        "Biometrics unavailable—proceeding without lock. Enable in Settings > Security for added security.",
                        Toast.LENGTH_LONG
                    ).show()
                    isBiometricUnlocked = true
                    continueOnCreate()
                }
            }
            return
        }

        /* ------------------------------------------------------ */
        /* 2.  Normal onCreate continues only after unlock        */
        /* ------------------------------------------------------ */
        continueOnCreate()
    }

    private fun createBiometricPrompt(): BiometricPrompt {
        return BiometricPrompt(
            this,
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    awaitingBiometricAuth = false
                    val message = when (errorCode) {
                        BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> errString
                        else -> "Authentication error"
                    }
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                    finish()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    Toast.makeText(this@MainActivity, "Authentication failed", Toast.LENGTH_SHORT).show()
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    awaitingBiometricAuth = false
                    isBiometricUnlocked = true
                    ensureServiceRunning()
                    continueOnCreate()
                }
            }
        )
    }

    private fun showBiometricGate() {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock oxproxion")
            .setSubtitle("Use your biometric credential")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .build()

        biometricPrompt.authenticate(info)
    }

    private fun continueOnCreate() {
        setContentView(R.layout.activity_main)
        askNotificationPermission()

        prefs.seedDefaultModelsIfNeeded()
        prefs.seedDefaultSystemMessagesIfNeeded()
        prefs.migrateNotiActionsIfNeeded()
        if (!prefs.hasMigratedMaverick()) {
            val currentSavedModel = prefs.getPreferenceModelnew()
            if (currentSavedModel == "meta-llama/llama-4-maverick") {
                prefs.savePreferenceModelnewchat("openrouter/free")
            }

            val customModels = prefs.getCustomModels()
            val initialSize = customModels.size
            customModels.removeAll { it.apiIdentifier.equals("openrouter/free", ignoreCase = true) }
            if (customModels.size < initialSize) {
                prefs.saveCustomModels(customModels)
            }

            prefs.setMigratedMaverick()
        }

        if (supportFragmentManager.findFragmentById(R.id.fragment_container) == null) {
            val chatFragment = ChatFragment().apply {
                arguments = Bundle().apply {
                    if (intent?.action == Intent.ACTION_SEND && "text/plain" == intent.type) {
                        putString("shared_text", intent.getStringExtra(Intent.EXTRA_TEXT))
                    }
                    if (intent?.action in listOf(Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND)) {
                        putBoolean("start_stt_on_launch", true)
                    }
                }
            }
            supportFragmentManager.beginTransaction()
                .add(R.id.fragment_container, chatFragment, "ChatFragment")
                .commitNow()

            if (intent?.getBooleanExtra("open_reader_mode", false) == true) {
                chatFragment.enterReaderModeFromNotification()
            }
        }

        if (intent?.action in listOf(Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND)) {
            val digitalAssistantPreset = findDigitalAssistantPreset()
            if (digitalAssistantPreset != null) {
                val vm: ChatViewModel by viewModels()
                PresetManager.applyPreset(this, vm, digitalAssistantPreset)
                vm.signalPresetApplied()
            }
        }

        val vm: ChatViewModel by viewModels()
        handlePresetIntent(intent)
        if (intent.getBooleanExtra("autosend", false)) {
            intent.getStringExtra("shared_text")?.let { text ->
                val clearChat = intent.getBooleanExtra("clear_chat", false)
                if (clearChat) vm.startNewChat()
                vm.consumeSharedTextautosend(text)
            }
        } else if (intent.getBooleanExtra("input_only", false)) {
            intent.getStringExtra("shared_text")?.let { text ->
                val clearChat = intent.getBooleanExtra("clear_chat", false)
                if (clearChat) vm.startNewChat()
                vm.consumeSharedText(text)

                val systemMessageTitle = prefs.getSelectedSystemMessage().title
                Toast.makeText(this, systemMessageTitle, Toast.LENGTH_SHORT).show()
            }
        } else if (intent.getBooleanExtra("attach_image", false)) {
            // From the "Attach Image" share target: apply preset (done above), optionally
            // clear the chat, then hand the image URI to ChatFragment to attach (no send).
            intent.getStringExtra("shared_image")?.let { imageUri ->
                if (intent.getBooleanExtra("clear_chat", false)) vm.startNewChat()
                vm.consumeSharedImage(imageUri)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
                val handled = (fragment as? ChatFragment)?.onBackPressed() ?: false
                if (!handled) {
                    if (supportFragmentManager.backStackEntryCount == 0) moveTaskToBack(true)
                    else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment is OnKeyboardShortcutListener) {
            if (currentFragment.handleKeyDown(keyCode, event)) {
                return true
            }
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            event?.startTracking()
        }
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment is OnKeyboardShortcutListener) {
            if (currentFragment.handleKeyDown(keyCode, event)) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        // Defer intent execution if the biometric gate has not been cleared yet
        if (prefs.getBiometricEnabled() && !isBiometricUnlocked) {
            return
        }

        if (intent.getBooleanExtra("from_notification", false)) {
            if (intent.getBooleanExtra("open_reader_mode", false)) {
                val topFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
                if (topFragment is UnsavedChangesGuard && topFragment.hasUnsavedChanges()) {
                    topFragment.showUnsavedChangesDialog(
                        onDiscard = { popToChatAndOpenReader() }
                    )
                } else {
                    popToChatAndOpenReader()
                }
            } else {
                val chatFragment = supportFragmentManager.findFragmentById(R.id.fragment_container) as? ChatFragment
                chatFragment?.onOpenedFromNotification()
            }
        }

        handlePresetIntent(intent)

        if (intent.action == Intent.ACTION_SEND && "text/plain" == intent.type && !intent.getBooleanExtra("autosend", false)) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                val vm: ChatViewModel by viewModels()
                vm.consumeSharedText(text)
                val systemMessageTitle = prefs.getSelectedSystemMessage().title
                Toast.makeText(this, systemMessageTitle, Toast.LENGTH_SHORT).show()
            }
        }

        val vm: ChatViewModel by viewModels()
        if (intent.getBooleanExtra("autosend", false)) {
            intent.getStringExtra("shared_text")?.let { text ->
                val clearChat = intent.getBooleanExtra("clear_chat", false)
                if (clearChat) vm.startNewChat()
                vm.consumeSharedTextautosend(text)
            }
        } else if (intent.getBooleanExtra("input_only", false)) {
            intent.getStringExtra("shared_text")?.let { text ->
                val clearChat = intent.getBooleanExtra("clear_chat", false)
                if (clearChat) vm.startNewChat()
                vm.consumeSharedText(text)

                val systemMessageTitle = prefs.getSelectedSystemMessage().title
                Toast.makeText(this, systemMessageTitle, Toast.LENGTH_SHORT).show()
            }
        } else if (intent.getBooleanExtra("attach_image", false)) {
            // From the "Attach Image" share target: apply preset (done earlier), optionally
            // clear the chat, then hand the image URI to ChatFragment to attach (no send).
            intent.getStringExtra("shared_image")?.let { imageUri ->
                if (intent.getBooleanExtra("clear_chat", false)) vm.startNewChat()
                vm.consumeSharedImage(imageUri)
            }
        }

        val isAssistLaunch = intent.action in listOf(Intent.ACTION_ASSIST)
        if (isAssistLaunch) {
            val digitalAssistantPreset = findDigitalAssistantPreset()
            if (digitalAssistantPreset != null) {
                val assistVm: ChatViewModel by viewModels()
                PresetManager.applyPreset(this, assistVm, digitalAssistantPreset)
                assistVm.signalPresetApplied()
            }
            val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container) as? ChatFragment
            fragment?.startSpeechRecognitionSafely()
        }
    }

    private fun popToChatAndOpenReader() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStackImmediate(
                null,
                androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        }
        val chatFragment = supportFragmentManager.findFragmentByTag("ChatFragment") as? ChatFragment
            ?: supportFragmentManager.findFragmentById(R.id.fragment_container) as? ChatFragment
        chatFragment?.enterReaderModeFromNotification()
    }

    private fun findDigitalAssistantPreset(): Preset? {
        val repository = PresetRepository(this)
        val allPresets = repository.getAll()
        return allPresets.find { preset ->
            preset.title.lowercase().trim() == "digital assistant"
        }
    }

    private fun handlePresetIntent(intent: Intent) {
        if (intent.getBooleanExtra("apply_preset", false)) {
            val presetId = intent.getStringExtra("preset_id") ?: return

            val repository = PresetRepository(this)
            val preset = repository.findById(presetId)

            if (preset == null) {
                Toast.makeText(this, "Preset not found (ID: $presetId)", Toast.LENGTH_LONG).show()
                return
            }

            val vm: ChatViewModel by viewModels()

            val allModels = (vm.getBuiltInModels() + prefs.getCustomModels()).distinctBy { it.apiIdentifier.lowercase() }
            if (allModels.none { it.apiIdentifier.equals(preset.modelIdentifier, ignoreCase = true) }) {
                Toast.makeText(this, "Preset not applied: Model \"${preset.modelIdentifier}\" no longer exists.", Toast.LENGTH_LONG).show()
                return
            }

            val allMessages = listOf(prefs.getDefaultSystemMessage()) + prefs.getCustomSystemMessages()
            if (allMessages.none { it.title == preset.systemMessage.title && it.prompt == preset.systemMessage.prompt }) {
                Toast.makeText(this, "Preset not applied: System message \"${preset.systemMessage.title}\" no longer exists.", Toast.LENGTH_LONG).show()
                return
            }

            PresetManager.applyPreset(this, vm, preset)
            vm.signalPresetApplied()

            val sharedText = intent.getStringExtra("shared_text")
            if (sharedText != null) {
                if (intent.getBooleanExtra("clear_chat", false)) {
                    vm.startNewChat()
                }

                if (intent.getBooleanExtra("autosend_preset", false)) {
                    vm.consumeSharedTextautosend(sharedText)
                } else if (intent.getBooleanExtra("input_only_preset", false)) {
                    vm.consumeSharedText(sharedText)
                }
            }

            intent.removeExtra("apply_preset")
        }
    }

    private fun ensureServiceRunning() {
        if (!ForegroundService.isRunningForeground) {
            val intent = Intent(this, ForegroundService::class.java)
            startForegroundService(intent)
        }
    }
}
