package io.github.stardomains3.oxproxion

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText

class AiBehaviorSettingsFragment : Fragment(R.layout.fragment_settings_ai_behavior) {
    private val viewModel: ChatViewModel by activityViewModels()
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }

        val prefs = SharedPreferencesHelper(requireContext())
        val utilityModelInput = view.findViewById<TextInputEditText>(R.id.utilityModelInput)
        val utilityModelInfoButton = view.findViewById<ImageButton>(R.id.utilityModelInfoButton)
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
// Load current value (blank shows the hint = default gemma)
        utilityModelInput.setText(prefs.getUtilityModel())

// Save on focus loss (no save button needed)
        utilityModelInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                prefs.saveUtilityModel(utilityModelInput.text?.toString() ?: "")
            }
        }
        // Also save when leaving the screen
        view.findViewById<View>(R.id.toolbar).setOnFocusChangeListener { _, _ ->
            prefs.saveUtilityModel(utilityModelInput.text?.toString() ?: "")
        }
        // ---- Load current state ----
        val memoryCount = prefs.getChatMemoryCount()
        chatMemoryButton.text = if (memoryCount == Int.MAX_VALUE) "All messages" else "$memoryCount messages"
        openRouterTransformsSwitch.isChecked = prefs.getOpenRouterTransformsEnabled()
        autoDisableWebSearchSwitch.isChecked = prefs.getDisableWebSearchAfterSend()
        toolApprovalSwitch.isChecked = prefs.getToolApprovalEnabled()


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
            val current = prefs.getUtilityModelOrDefault()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Utility Model")
                .setMessage(
                    "Sets the OpenRouter model used for background helper tasks:\n\n" +
                            "• AI Fix (spelling/grammar correction)\n" +
                            "• Suggested Chat Title\n\n" +
                            "Enter the model's API identifier (e.g. google/gemma-4-26b-a4b-it). " +
                            "Leave blank to use the default (google/gemma-4-26b-a4b-it).\n\n" +
                            "Only applies when your chat's current model is an OpenRouter model. " +
                            "Only use a model that can have its reasoning off. " +
                            "LAN chats always use the current LAN model instead.\n\n" +
                            "Currently using: $current"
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
            R.id.toolApprovalSwitch
        )
    }
}
