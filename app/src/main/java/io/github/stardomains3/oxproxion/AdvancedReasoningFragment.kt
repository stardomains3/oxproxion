package io.github.stardomains3.oxproxion

import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText


class AdvancedReasoningFragment : Fragment(R.layout.fragment_advanced_reasoning) {

    private lateinit var sharedPreferencesHelper: SharedPreferencesHelper
    private val viewModel: ChatViewModel by activityViewModels()
    // Fixed set for LAN servers (canonical values; request code maps per provider)
    private val lanEfforts = listOf("none", "low", "medium", "high")

    private lateinit var effortGroup: MaterialButtonToggleGroup
    private lateinit var includeSwitch: MaterialSwitch
    private lateinit var maxTokensEdit: TextInputEditText

    // Maps generated button IDs -> effort values ("default", "high", "none", etc.)
    //private val effortButtonMap = mutableMapOf<Int, String>()

    // Shown when the model publishes no supported_efforts (or is unknown)
    private val fallbackEfforts = listOf("minimal", "low", "medium", "high")

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        sharedPreferencesHelper = SharedPreferencesHelper(requireContext())

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }

        // ---- Toolbar advanced on/off toggle ----
        toolbar.inflateMenu(R.menu.advanced_reasoning_menu)
        val menuItem = toolbar.menu.findItem(R.id.menu_advanced_toggle)
        view.findViewById<ImageView>(R.id.infoIcon).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Advanced Reasoning")
                .setMessage(
                    "Set Effort OR Max Reasoning Tokens, not both — a token value overrides Effort.\n\n" +
                            "Display in Response shows the model's reasoning in a collapsible bubble above the reply. " +
                            "When off, reasoning is still generated (and billed) but not shown.\n\n" +
                            "Default = let the model use its own effort level"
                )
                .setPositiveButton("Got it", null)
                .create()
                .apply {
                    show()
                    window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                }
        }
        if (menuItem != null) {
            val advancedToggle = menuItem.actionView as MaterialSwitch
            advancedToggle.isChecked = sharedPreferencesHelper.getAdvancedReasoningEnabled()

            val thumbTint = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf(-android.R.attr.state_checked)
                ),
                intArrayOf("#000000".toColorInt(), "#686868".toColorInt())
            )
            val trackTint = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf(-android.R.attr.state_checked)
                ),
                intArrayOf("#a0610a".toColorInt(), "#000000".toColorInt())
            )
            advancedToggle.trackTintList = trackTint
            advancedToggle.thumbTintList = thumbTint
            advancedToggle.thumbTintMode = PorterDuff.Mode.SRC_ATOP
            advancedToggle.trackTintMode = PorterDuff.Mode.SRC_ATOP
            advancedToggle.setOnCheckedChangeListener { _, isChecked ->
                sharedPreferencesHelper.saveAdvancedReasoningEnabled(isChecked)
                updateControlsEnabled()
            }
        }

        // ---- Wire up views ----
        effortGroup = view.findViewById(R.id.effortGroup)
        includeSwitch = view.findViewById(R.id.includeSwitch)
        maxTokensEdit = view.findViewById(R.id.maxTokensEdit)

        // ---- Build dynamic effort buttons from the active model's capabilities ----
        // ---- Build dynamic effort buttons from the active model's capabilities ----
        buildEffortButtons()


        // ---- Include (display) switch ----
        val switchThumbTint = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf("#000000".toColorInt(), "#686868".toColorInt())
        )
        val switchTrackTint = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf("#a0610a".toColorInt(), "#000000".toColorInt())
        )
        includeSwitch.trackTintList = switchTrackTint
        includeSwitch.thumbTintList = switchThumbTint
        includeSwitch.thumbTintMode = PorterDuff.Mode.SRC_ATOP
        includeSwitch.trackTintMode = PorterDuff.Mode.SRC_ATOP
        includeSwitch.isChecked = !sharedPreferencesHelper.getReasoningExclude()
        includeSwitch.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferencesHelper.saveReasoningExclude(!isChecked)  // exclude = !include
            viewModel.refreshReasoningVisibility()
        }

        // ---- Max reasoning tokens ----
        maxTokensEdit.setText(sharedPreferencesHelper.getReasoningMaxTokens()?.toString() ?: "")
        maxTokensEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                sharedPreferencesHelper.saveReasoningMaxTokens(s?.toString()?.toIntOrNull())
                updateControlsEnabled()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // ---- Apply initial enabled state (single source of truth) ----
        updateControlsEnabled()
    }

    /**
     * Builds the effort buttons: "Default" first, then the model's supported efforts.
     * Restores the stored selection; if the stored effort isn't valid for this model,
     * visually selects the model's default_effort (or "Default").
     * The stored pref is NOT rewritten here — resolveReasoningEffort() in the
     * ViewModel handles invalid values at request time.
     */
    private fun buildEffortButtons() {
        effortGroup.removeAllViews()

        val activeModelId = viewModel.activeChatModel.value
        val isLan = viewModel.isLanModel(activeModelId)
        val modelSupported = viewModel.getSupportedReasoningEfforts(activeModelId)
            .map { it.lowercase() }

        val allowedEfforts = when {
            modelSupported.isNotEmpty() -> modelSupported.toSet()
            isLan -> lanEfforts.toSet()
            else -> fallbackEfforts.toSet()
        }

        val allEfforts = listOf(
            "default" to "Default",
            "none" to "None",
            "minimal" to "Minimal",
            "low" to "Low",
            "medium" to "Medium",
            "high" to "High",
            "xhigh" to "X-High",
            "max" to "Max"
        )

        val visibleEfforts = allEfforts.filter { [key, _] ->
            key == "default" || key in allowedEfforts
        }

        // If the user's saved effort isn't supported by this model, highlight "default" in the UI
        // without overwriting their saved preference for other models.
        val storedEffort = sharedPreferencesHelper.getReasoningEffort()
        val selectedEffort = if (visibleEfforts.any { it.first == storedEffort }) {
            storedEffort
        } else {
            "default"
        }

        val bgTint = ContextCompat.getColorStateList(requireContext(), R.color.toggle_background_selector)
        val strokeColor = ContextCompat.getColorStateList(requireContext(), R.color.chestnut)
        val density = resources.displayMetrics.density
        val strokeWidthPx = (1 * density).toInt()
        val hPadPx = (4 * density).toInt()

        val isVertical = effortGroup.orientation == LinearLayout.VERTICAL

        visibleEfforts.forEach { [effortValue, label] ->
            val button = MaterialButton(
                requireContext(),
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                id = View.generateViewId()
                layoutParams = if (isVertical) {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                } else {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }
                minWidth = 0
                minimumWidth = 0
                maxLines = 1
                setPadding(hPadPx, paddingTop, hPadPx, paddingBottom)
                text = label
                tag = effortValue
                isCheckable = true
                backgroundTintList = bgTint
                this.strokeColor = strokeColor
                strokeWidth = strokeWidthPx
            }

            effortGroup.addView(button)

            if (effortValue == selectedEffort) {
                effortGroup.check(button.id)
            }
        }


        effortGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val chosen = effortGroup.findViewById<MaterialButton>(checkedId)?.tag as? String
                ?: return@addOnButtonCheckedListener
            sharedPreferencesHelper.saveReasoningEffort(chosen)
        }
    }




    private fun updateControlsEnabled() {
        val advancedOn = sharedPreferencesHelper.getAdvancedReasoningEnabled()

        val maxTokens = sharedPreferencesHelper.getReasoningMaxTokens()
        val effortAllowedByTokens = maxTokens == null || maxTokens <= 0

        val effortEnabled = advancedOn && effortAllowedByTokens   // ← no more effortRelevant

        effortGroup.isEnabled = effortEnabled
        for (i in 0 until effortGroup.childCount) {
            val button = effortGroup.getChildAt(i) as MaterialButton
            button.isEnabled = effortEnabled
            button.isClickable = effortEnabled
        }

        includeSwitch.isEnabled = advancedOn
        includeSwitch.isClickable = advancedOn
        maxTokensEdit.isEnabled = advancedOn
    }

}