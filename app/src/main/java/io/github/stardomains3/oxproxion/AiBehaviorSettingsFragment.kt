package io.github.stardomains3.oxproxion

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout

class AiBehaviorSettingsFragment : Fragment(R.layout.fragment_settings_ai_behavior) {
    private val viewModel: ChatViewModel by activityViewModels()
    private var utilityModelInputRef: TextInputEditText? = null
    private var utilityModelLanInputRef: TextInputEditText? = null
    private var embeddingModelLanInputRef: TextInputEditText? = null
    private var embeddingModelCloudInputRef: TextInputEditText? = null
    private var prefsRef: SharedPreferencesHelper? = null
    private var isEmbeddingInProgress = false

    override fun onPause() {
        super.onPause()
        prefsRef?.let { prefs ->
            utilityModelInputRef?.let { prefs.saveUtilityModel(it.text?.toString() ?: "") }
            utilityModelLanInputRef?.let { prefs.saveUtilityModelLan(it.text?.toString() ?: "") }
            embeddingModelLanInputRef?.let { prefs.saveEmbeddingModelLan(it.text?.toString() ?: "") }
            embeddingModelCloudInputRef?.let { prefs.saveEmbeddingModelCloud(it.text?.toString() ?: "") }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        fun handleExitRequest() {
            if (isEmbeddingInProgress) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Embedding in Progress")
                    .setMessage(
                        "Avoid making other network calls while embedding is running. " +
                                "It is best to stay on this screen until it finishes.\n\n" +
                                "Leave anyway?"
                    )
                    .setPositiveButton("Leave") { _, _ ->
                        parentFragmentManager.popBackStack()
                    }
                    .setNegativeButton("Stay", null)
                    .create()
                    .also { dialog ->
                        dialog.show()
                        dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                    }
            } else {
                parentFragmentManager.popBackStack()
            }
        }
        toolbar.setNavigationOnClickListener { handleExitRequest() }
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isEmbeddingInProgress) {
                        handleExitRequest()
                    } else {
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        val prefs = SharedPreferencesHelper(requireContext())
        prefsRef = prefs
        val utilityModelInput = view.findViewById<TextInputEditText>(R.id.utilityModelInput)
        val utilityModelLanInput = view.findViewById<TextInputEditText>(R.id.utilityModelLanInput)
        utilityModelInputRef = utilityModelInput
        utilityModelLanInputRef = utilityModelLanInput
        val utilityModelInfoButton = view.findViewById<ImageButton>(R.id.utilityModelInfoButton)
        val utilityTitleProviderToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.utilityTitleProviderToggle)
        val utilitySpellProviderToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.utilitySpellProviderToggle)
        val utilityAiToolsProviderToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.utilityAiToolsProviderToggle)
        val utilityTitleReasoningSwitch =
            view.findViewById<MaterialSwitch>(R.id.utilityTitleReasoningSwitch)
        val utilitySpellReasoningSwitch =
            view.findViewById<MaterialSwitch>(R.id.utilitySpellReasoningSwitch)
        val utilityAiToolsReasoningSwitch =
            view.findViewById<MaterialSwitch>(R.id.utilityAiToolsReasoningSwitch)
        val embeddingInfoButton = view.findViewById<ImageButton>(R.id.embeddingInfoButton)
        val embeddingProviderToggle =
            view.findViewById<MaterialButtonToggleGroup>(R.id.embeddingProviderToggle)
        val embeddingModelLanInput = view.findViewById<TextInputEditText>(R.id.embeddingModelLanInput)
        val embeddingModelCloudInput = view.findViewById<TextInputEditText>(R.id.embeddingModelCloudInput)
        embeddingModelLanInputRef = embeddingModelLanInput
        embeddingModelCloudInputRef = embeddingModelCloudInput
        val embedOnSaveSwitch = view.findViewById<MaterialSwitch>(R.id.embedOnSaveSwitch)
        val embedSavedChatsButton = view.findViewById<MaterialButton>(R.id.embedSavedChatsButton)
        val redoEmbeddingsButton = view.findViewById<MaterialButton>(R.id.redoEmbeddingsButton)
        val deleteEmbeddingsButton = view.findViewById<MaterialButton>(R.id.deleteEmbeddingsButton)
        val inferenceParamsButton = view.findViewById<MaterialButton>(R.id.inferenceParamsButton)
        val systemMessageButton = view.findViewById<MaterialButton>(R.id.systemMessageButton)
        val presetsButton = view.findViewById<MaterialButton>(R.id.presetsButton)
        val chatMemoryButton = view.findViewById<MaterialButton>(R.id.chatMemoryButton)
        val promptsButton = view.findViewById<MaterialButton>(R.id.promptsButton)
        val toolsButton = view.findViewById<MaterialButton>(R.id.toolsButton)
        val openRouterTransformsSwitch = view.findViewById<MaterialSwitch>(R.id.openRouterTransformsSwitch)
        val autoDisableWebSearchSwitch = view.findViewById<MaterialSwitch>(R.id.autoDisableWebSearchSwitch)
        val advancedReasoningButton =
            view.findViewById<MaterialButton>(R.id.advancedReasoningButton)
        val toolApprovalSwitch = view.findViewById<MaterialSwitch>(R.id.toolApprovalSwitch)
        val chatMemoryInfoButton = view.findViewById<ImageButton>(R.id.chatMemoryInfoButton)
        val maxToolRoundsButton = view.findViewById<MaterialButton>(R.id.maxToolRoundsButton)
        val maxToolRoundsInfoButton = view.findViewById<ImageButton>(R.id.maxToolRoundsInfoButton)


        // Show only when the active model supports reasoning.
        // Observe so it updates if the model changes while this screen is open.
        viewModel.activeChatModel.observe(viewLifecycleOwner) { modelId ->
            advancedReasoningButton.visibility =
                if (viewModel.isReasoningModel(modelId)) View.VISIBLE else View.GONE
        }
        advancedReasoningButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, AdvancedReasoningFragment())
                .addToBackStack(null)
                .commit()
        }
        // Load current utility model values (blank shows hints)
        utilityModelInput.setText(prefs.getUtilityModel())
        utilityModelLanInput.setText(prefs.getUtilityModelLan())
        embeddingModelLanInput.setText(prefs.getEmbeddingModelLan())
        embeddingModelCloudInput.setText(prefs.getEmbeddingModelCloud())

        // Save on focus loss (no save button needed; onPause() also saves on back/leave)
        utilityModelInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                prefs.saveUtilityModel(utilityModelInput.text?.toString() ?: "")
            }
        }
        utilityModelLanInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                prefs.saveUtilityModelLan(utilityModelLanInput.text?.toString() ?: "")
            }
        }
        embeddingModelLanInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                prefs.saveEmbeddingModelLan(embeddingModelLanInput.text?.toString() ?: "")
            }
        }
        embeddingModelCloudInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                prefs.saveEmbeddingModelCloud(embeddingModelCloudInput.text?.toString() ?: "")
            }
        }
        // Also save when leaving the screen via toolbar
        toolbar.setOnFocusChangeListener { _, _ ->
            prefs.saveUtilityModel(utilityModelInput.text?.toString() ?: "")
            prefs.saveUtilityModelLan(utilityModelLanInput.text?.toString() ?: "")
            prefs.saveEmbeddingModelLan(embeddingModelLanInput.text?.toString() ?: "")
            prefs.saveEmbeddingModelCloud(embeddingModelCloudInput.text?.toString() ?: "")
        }

        // Load & wire per-function provider toggles (LAN vs Cloud)
        utilityTitleProviderToggle.check(
            if (prefs.getUtilityProviderTitle() == SharedPreferencesHelper.UTILITY_PROVIDER_LAN)
                R.id.utilityTitleLanButton else R.id.utilityTitleCloudButton
        )
        utilityTitleProviderToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val provider = if (checkedId == R.id.utilityTitleLanButton)
                    SharedPreferencesHelper.UTILITY_PROVIDER_LAN else SharedPreferencesHelper.UTILITY_PROVIDER_CLOUD
                prefs.saveUtilityProviderTitle(provider)
            }
        }

        utilitySpellProviderToggle.check(
            if (prefs.getUtilityProviderSpell() == SharedPreferencesHelper.UTILITY_PROVIDER_LAN)
                R.id.utilitySpellLanButton else R.id.utilitySpellCloudButton
        )
        utilitySpellProviderToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val provider = if (checkedId == R.id.utilitySpellLanButton)
                    SharedPreferencesHelper.UTILITY_PROVIDER_LAN else SharedPreferencesHelper.UTILITY_PROVIDER_CLOUD
                prefs.saveUtilityProviderSpell(provider)
            }
        }

        utilityAiToolsProviderToggle.check(
            if (prefs.getUtilityProviderAiTools() == SharedPreferencesHelper.UTILITY_PROVIDER_LAN)
                R.id.utilityAiToolsLanButton else R.id.utilityAiToolsCloudButton
        )
        utilityAiToolsProviderToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val provider = if (checkedId == R.id.utilityAiToolsLanButton)
                    SharedPreferencesHelper.UTILITY_PROVIDER_LAN else SharedPreferencesHelper.UTILITY_PROVIDER_CLOUD
                prefs.saveUtilityProviderAiTools(provider)
            }
        }

        // Load & wire per-function reasoning toggles (default OFF)
        utilityTitleReasoningSwitch.isChecked = prefs.getUtilityReasoningTitle()
        utilityTitleReasoningSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveUtilityReasoningTitle(isChecked)
        }

        utilitySpellReasoningSwitch.isChecked = prefs.getUtilityReasoningSpell()
        utilitySpellReasoningSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveUtilityReasoningSpell(isChecked)
        }

        utilityAiToolsReasoningSwitch.isChecked = prefs.getUtilityReasoningAiTools()
        utilityAiToolsReasoningSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveUtilityReasoningAiTools(isChecked)
        }

        // Load & wire Chat Embeddings provider toggle (defaults to LAN; warns strongly on Cloud)
        var ignoreEmbeddingToggleEvent = false
        embeddingProviderToggle.check(
            if (prefs.getEmbeddingProvider() == SharedPreferencesHelper.UTILITY_PROVIDER_CLOUD)
                R.id.embeddingCloudButton else R.id.embeddingLanButton
        )
        embeddingProviderToggle.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked || ignoreEmbeddingToggleEvent) return@addOnButtonCheckedListener
            if (checkedId == R.id.embeddingCloudButton) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Privacy Warning: Cloud Embeddings")
                    .setMessage(
                        "WARNING: When set to Cloud, ALL of your saved chats will be sent to a cloud provider AI model to generate embeddings and can be seen by that provider.\n\n" +
                                "If your saved chats contain sensitive or private information, keep this set to LAN (local)."
                    )
                    .setPositiveButton("Use Cloud") { _, _ ->
                        prefs.saveEmbeddingProvider(SharedPreferencesHelper.UTILITY_PROVIDER_CLOUD)
                    }
                    .setNegativeButton("Cancel") { _, _ ->
                        ignoreEmbeddingToggleEvent = true
                        group.check(R.id.embeddingLanButton)
                        ignoreEmbeddingToggleEvent = false
                    }
                    .setOnCancelListener {
                        ignoreEmbeddingToggleEvent = true
                        group.check(R.id.embeddingLanButton)
                        ignoreEmbeddingToggleEvent = false
                    }
                    .create()
                    .also { dialog ->
                        dialog.show()
                        dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
                    }
            } else {
                prefs.saveEmbeddingProvider(SharedPreferencesHelper.UTILITY_PROVIDER_LAN)
            }
        }

        embedOnSaveSwitch.isChecked = prefs.getEmbedOnSave()
        embedOnSaveSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveEmbedOnSave(isChecked)
        }

        embeddingInfoButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Chat Embeddings")
                .setMessage(
                    "Chat embeddings enable meaning-based (semantic) search across your saved chats. " +
                            "Instead of only matching exact words, you can search by topic or idea.\n\n" +
                            "• LAN (Local): Sends your chats only to your local LAN server.\n" +
                            "• Cloud($$$): Sends your chats to the configured cloud provider's embedding model.\n\n" +
                            "Embed on each save:\n" +
                            "Automatically embeds a chat whenever you save it. Turn this off if your local server " +
                            "cannot keep both a chat model and an embedding model loaded at the same time—you can " +
                            "use \"Embed Saved Chats\" instead to batch-embed them all at once.\n\n" +
                            "Tip:\n" +
                            "Avoid making other network calls while batch embedding is running. It is best to stay " +
                            "on this screen until the process finishes(Can take awhile if there are lots of saved chats.)\n\n" +
                            "Privacy Warning:\n" +
                            "If set to Cloud, ALL of your saved chats that you embed will be sent to a cloud provider " +
                            "AI model and can be seen by that provider. Be mindful of costs."
                )
                .setPositiveButton("Got it", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }

        fun refreshEmbedButtonLabel() {
            viewLifecycleOwner.lifecycleScope.launch {
                val (embeddedCount, totalCount) = viewModel.getEmbeddingStatus()
                if (isAdded && !isEmbeddingInProgress) {
                    embedSavedChatsButton.text = "Embed Saved Chats ($embeddedCount/$totalCount)"
                }
            }
        }
        refreshEmbedButtonLabel()

        embedSavedChatsButton.setOnClickListener {
            prefs.saveEmbeddingModelLan(embeddingModelLanInput.text?.toString() ?: "")
            prefs.saveEmbeddingModelCloud(embeddingModelCloudInput.text?.toString() ?: "")

            val activeModel = viewModel.getActiveEmbeddingModel()
            if (activeModel == null) {
                android.widget.Toast.makeText(
                    requireContext(),
                    "Please enter an embedding model ID first.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            fun runBatchEmbed(forceReembed: Boolean) {
                isEmbeddingInProgress = true
                embedSavedChatsButton.isEnabled = false
                redoEmbeddingsButton.isEnabled = false
                deleteEmbeddingsButton.isEnabled = false
                embedSavedChatsButton.text = "Embedding chats..."
                viewModel.embedAllSavedChats(
                    forceReembed = forceReembed,
                    onProgress = { done, total ->
                        if (isAdded) {
                            embedSavedChatsButton.text = "Embedding $done/$total..."
                        }
                    },
                    onComplete = { embedded, failed, error ->
                        isEmbeddingInProgress = false
                        if (!isAdded) return@embedAllSavedChats
                        embedSavedChatsButton.isEnabled = true
                        redoEmbeddingsButton.isEnabled = true
                        deleteEmbeddingsButton.isEnabled = true
                        refreshEmbedButtonLabel()
                        val msg = when {
                            error != null -> error
                            embedded == 0 && failed == 0 -> "All saved chats are already embedded."
                            failed == 0 -> "Embedded $embedded chat(s)."
                            else -> "Embedded $embedded chat(s), $failed failed."
                        }
                        android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                )
            }

            viewLifecycleOwner.lifecycleScope.launch {
                val mismatched = viewModel.getMismatchedEmbeddingModels()
                if (mismatched.isNotEmpty()) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Embedding Model Changed")
                        .setMessage(
                            "Some saved chats were embedded with a different model (${mismatched.joinToString(", ")}). " +
                                    "Embeddings from different models cannot be compared.\n\n" +
                                    "Re-embed all saved chats using \"$activeModel\"?"
                        )
                        .setPositiveButton("Re-embed All") { _, _ -> runBatchEmbed(forceReembed = true) }
                        .setNegativeButton("Cancel", null)
                        .create()
                        .also { dialog ->
                            dialog.show()
                            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                        }
                } else {
                    runBatchEmbed(forceReembed = false)
                }
            }
        }

        redoEmbeddingsButton.setOnClickListener {
            prefs.saveEmbeddingModelLan(embeddingModelLanInput.text?.toString() ?: "")
            prefs.saveEmbeddingModelCloud(embeddingModelCloudInput.text?.toString() ?: "")

            val activeModel = viewModel.getActiveEmbeddingModel()
            if (activeModel == null) {
                android.widget.Toast.makeText(
                    requireContext(),
                    "Please enter an embedding model ID first.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Redo All Embeddings")
                .setMessage("This will delete all existing chat embeddings and re-embed every saved chat using \"$activeModel\".")
                .setPositiveButton("Redo All") { _, _ ->
                    isEmbeddingInProgress = true
                    embedSavedChatsButton.isEnabled = false
                    redoEmbeddingsButton.isEnabled = false
                    deleteEmbeddingsButton.isEnabled = false
                    redoEmbeddingsButton.text = "Embedding..."
                    viewModel.embedAllSavedChats(
                        forceReembed = true,
                        onProgress = { done, total ->
                            if (isAdded) redoEmbeddingsButton.text = "$done/$total"
                        },
                        onComplete = { embedded, failed, error ->
                            isEmbeddingInProgress = false
                            if (!isAdded) return@embedAllSavedChats
                            embedSavedChatsButton.isEnabled = true
                            redoEmbeddingsButton.isEnabled = true
                            deleteEmbeddingsButton.isEnabled = true
                            redoEmbeddingsButton.text = "Redo Embeddings"
                            refreshEmbedButtonLabel()
                            val msg = when {
                                error != null -> error
                                failed == 0 -> "Re-embedded $embedded chat(s)."
                                else -> "Re-embedded $embedded chat(s), $failed failed."
                            }
                            android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_LONG).show()
                        }
                    )
                }
                .setNegativeButton("Cancel", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }

        deleteEmbeddingsButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Delete Embeddings")
                .setMessage("Delete all stored chat embeddings? Your saved chats will not be deleted, and search will fall back to standard keyword matching.")
                .setPositiveButton("Delete") { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        viewModel.deleteAllEmbeddings()
                        refreshEmbedButtonLabel()
                        if (isAdded) {
                            android.widget.Toast.makeText(
                                requireContext(),
                                "All embeddings deleted.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
                }
        }
        // ---- Load current state ----
        val memoryCount = prefs.getChatMemoryCount()
        chatMemoryButton.text = if (memoryCount == Int.MAX_VALUE) "All messages" else "$memoryCount messages"
        openRouterTransformsSwitch.isChecked = prefs.getOpenRouterTransformsEnabled()
        autoDisableWebSearchSwitch.isChecked = prefs.getDisableWebSearchAfterSend()
        toolApprovalSwitch.isChecked = prefs.getToolApprovalEnabled()
        maxToolRoundsButton.text = "${prefs.getMaxToolRounds()} rounds"


        // ---- Listeners (verbatim from your original) ----
        inferenceParamsButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, InferenceParametersFragment())
                .addToBackStack(null)
                .commit()
        }

        chatMemoryButton.setOnClickListener {
            val dialog = ChatMemoryDialogFragment()
            dialog.onMemoryChanged = { count ->
                chatMemoryButton.text = if (count == Int.MAX_VALUE) "All messages" else "$count messages"
            }
            dialog.show(childFragmentManager, "ChatMemoryDialogFragment")
        }
        utilityModelInfoButton.setOnClickListener {
            // Persist any in-progress edits before showing the summary
            val liveCloudInput = utilityModelInput.text?.toString()?.trim().orEmpty()
            val liveLanInput = utilityModelLanInput.text?.toString()?.trim().orEmpty()
            prefs.saveUtilityModel(liveCloudInput)
            prefs.saveUtilityModelLan(liveLanInput)

            val cloudLabel = prefs.getUtilityModelOrDefault()
            val lanLabel = liveLanInput.ifBlank { "Active LAN chat model (if LAN)" }
            fun fmt(p: String) =
                if (p == SharedPreferencesHelper.UTILITY_PROVIDER_LAN) "LAN" else "Cloud"
            fun fmtReasoning(on: Boolean) = if (on) "On" else "Off"

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Utility Models")
                .setMessage(
                    "Configure dedicated helper models independently of your active main chat model:\n\n" +
                            "• Title Suggestion — generates a title when saving a chat\n" +
                            "• Spell/Grammar Checks — process-text intent & prompt box correction\n" +
                            "• AI Tools/Image Query — share-target actions. For image query use vision model.\n\n" +
                            "Reasoning Toggles:\n" +
                            "Optionally enable reasoning per feature to give the model more effort. " +
                            "When enabled, reasoning is sent with the model's default effort level. " +
                            "Leave off for faster responses.\n\n" +
                            "LAN (Local):\n" +
                            "Enter the model ID served by your LAN endpoint. If left blank, it falls back " +
                            "to your main chat model only when that chat is using a LAN model.\n\n" +
                            "Cloud (OpenRouter):\n" +
                            "Enter an OpenRouter model ID (e.g. ${SharedPreferencesHelper.DEFAULT_UTILITY_MODEL}). " +
                            "Leave blank to use the default (${SharedPreferencesHelper.DEFAULT_UTILITY_MODEL}).\n\n" +
                            "Privacy Note:\n" +
                            "When a helper task is set to Cloud, potentially sensitive text you select, " +
                            "share, or have in your chat is sent to an external model/provider that you do " +
                            "not control—unlike a local LAN server.\n\n" +
                            "Current setup:\n" +
                            "• LAN model: $lanLabel\n" +
                            "• Cloud model: $cloudLabel\n" +
                            "• Title Suggestion: ${fmt(prefs.getUtilityProviderTitle())} (Reasoning: ${fmtReasoning(prefs.getUtilityReasoningTitle())})\n" +
                            "• Spell/Grammar Checks: ${fmt(prefs.getUtilityProviderSpell())} (Reasoning: ${fmtReasoning(prefs.getUtilityReasoningSpell())})\n" +
                            "• AI Tools/Image Query: ${fmt(prefs.getUtilityProviderAiTools())} (Reasoning: ${fmtReasoning(prefs.getUtilityReasoningAiTools())})"
                )
                .setPositiveButton("Got it", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }
        chatMemoryInfoButton.setOnClickListener {
            val count = prefs.getChatMemoryCount()
            val label = if (count == Int.MAX_VALUE) "All messages" else "$count messages"
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Chat Memory")
                .setMessage(
                    "This sets how much of your conversation the AI gets to see.\n\n" +
                            "The AI doesn't truly remember your chat. Each time you send a message, " +
                            "the app copies the last few messages back to it so it knows what you've " +
                            "been talking about. This setting controls how many.\n\n" +
                            "• More messages = the AI remembers more of the conversation, " +
                            "but each reply takes longer and uses more of the AI's limit.\n" +
                            "• Fewer messages = faster replies and less memory used, " +
                            "but the AI may forget things you said earlier.\n\n" +
                            "Set it to \"All messages\" if you want it to see everything, " +
                            "or a smaller number if replies feel slow, or for quick side tasks " +
                            "like summarizing or spelling correction.\n\n" +
                            "Note: tool calls count as messages, so chats that use tools fill up " +
                            "this limit much faster. A small setting can make the AI lose track " +
                            "mid-task, so \"All messages\" is safer for tool-heavy chats.\n\n" +
                            "Currently: $label"
                )
                .setPositiveButton("Got it", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }


        promptsButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PromptLibraryFragment())
                .addToBackStack(null)
                .commit()
        }
        systemMessageButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, SystemMessageLibraryFragment())
                .addToBackStack(null)
                .commit()
        }
        presetsButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PresetsListFragment())
                .addToBackStack(null)
                .commit()
        }

        toolsButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, ToolsFragment())
                .addToBackStack(null)
                .commit()
        }
        toolApprovalSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveToolApprovalEnabled(isChecked)
        }

        maxToolRoundsButton.setOnClickListener {
            val current = prefs.getMaxToolRounds()
            val input = EditText(requireContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(current.toString())
                setSelection(text.length)
                hint = "Default: ${SharedPreferencesHelper.DEFAULT_MAX_TOOL_ROUNDS}"
            }
            val padH = (24 * resources.displayMetrics.density).toInt()
            val padV = (8 * resources.displayMetrics.density).toInt()
            val container = FrameLayout(requireContext()).apply {
                setPadding(padH, padV, padH, 0)
                addView(input)
            }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Max Tool Rounds Per Turn")
                .setMessage("Enter the maximum number of tool-call rounds allowed before stopping (1–100):")
                .setView(container)
                .setPositiveButton("Save") { _, _ ->
                    val entered = input.text?.toString()?.trim()?.toIntOrNull()
                    if (entered != null && entered in 1..100) {
                        prefs.saveMaxToolRounds(entered)
                        maxToolRoundsButton.text = "$entered rounds"
                    }
                }
                .setNeutralButton("Default (${SharedPreferencesHelper.DEFAULT_MAX_TOOL_ROUNDS})") { _, _ ->
                    val def = SharedPreferencesHelper.DEFAULT_MAX_TOOL_ROUNDS
                    prefs.saveMaxToolRounds(def)
                    maxToolRoundsButton.text = "$def rounds"
                }
                .setNegativeButton("Cancel", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }

        maxToolRoundsInfoButton.setOnClickListener {
            val current = prefs.getMaxToolRounds()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Max Tool Rounds")
                .setMessage(
                    "Sets how many times the AI can run local/client-side tools in a row during a single message before stopping automatically.\n\n" +
                            "• A single round can execute one or more tools at the same time.\n" +
                            "• Higher values give the AI more room for multi-step tasks (like reading, searching, and editing several files).\n" +
                            "• Lower values stop runaway loops sooner.\n\n" +
                            "Note: This limit does NOT apply to server-side tools (such as OpenRouter web search, web fetch, or datetime), which are controlled by their own server settings.\n\n" +
                            "Default: ${SharedPreferencesHelper.DEFAULT_MAX_TOOL_ROUNDS} rounds\n" +
                            "Currently: $current rounds"
                )
                .setPositiveButton("Got it", null)
                .create()
                .also { dialog ->
                    dialog.show()
                    dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }


        openRouterTransformsSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveOpenRouterTransformsEnabled(isChecked)
        }

        autoDisableWebSearchSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.saveDisableWebSearchAfterSend(isChecked)
        }

        // ---- Style switches ----
        styleAllSwitches(
            view,
            R.id.openRouterTransformsSwitch,
            R.id.autoDisableWebSearchSwitch,
            R.id.toolApprovalSwitch,
            R.id.utilityTitleReasoningSwitch,
            R.id.utilitySpellReasoningSwitch,
            R.id.utilityAiToolsReasoningSwitch,
            R.id.embedOnSaveSwitch
        )
    }
}
