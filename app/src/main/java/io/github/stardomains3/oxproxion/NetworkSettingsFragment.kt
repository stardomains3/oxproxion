package io.github.stardomains3.oxproxion

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class NetworkSettingsFragment : Fragment(R.layout.fragment_settings_network) {
    // keep references as fields so refreshButtons() can reach them
    private lateinit var orClearButton: MaterialButton
    private lateinit var braveClearButton: MaterialButton
    private lateinit var braveSetButton: MaterialButton
    private lateinit var orSetButton: MaterialButton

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
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }

        val viewModel: ChatViewModel by activityViewModels()
        val orAuthorizeButton = view.findViewById<MaterialButton>(R.id.orAuthorizeButton)
        val lanButton = view.findViewById<MaterialButton>(R.id.lanButton)
        val timeoutButton = view.findViewById<MaterialButton>(R.id.timeoutButton)
        // ---- Brave Search API Key ----
        // ---- assign the FIELDS (no val/local here) ----
        orSetButton = view.findViewById(R.id.apiKeyButton)
        orClearButton = view.findViewById(R.id.apiKeyClearButton)
        braveSetButton = view.findViewById(R.id.braveApiKeyButton)
        braveClearButton = view.findViewById(R.id.braveApiKeyClearButton)
        val creditsButton = view.findViewById<MaterialButton>(R.id.creditsButton)

        // ---- LAN Settings ----
        /*lanButton.setOnClickListener {
            SaveLANDialogFragment().show(childFragmentManager, SaveLANDialogFragment.TAG)
        }*/
        // ---- LAN Settings ----
        lanButton.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, LanSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        // ---- Request Timeout ----
        timeoutButton.setOnClickListener {
            TimeoutDialogFragment().show(childFragmentManager, TimeoutDialogFragment.TAG)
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

            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)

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

            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)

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
        // Original behavior: leave settings entirely, then query.
        // We're now one level deeper (settings → Network), so pop TWICE:
        // Network → Settings → Chat.
        creditsButton.setOnClickListener {
            if (viewModel.activeChatApiKey.isBlank()) {
                Toast.makeText(requireContext(), "API Key is not set.", Toast.LENGTH_SHORT).show()
            } else {
                parentFragmentManager.popBackStack() // Network → Settings
                parentFragmentManager.popBackStack() // Settings → Chat
                viewModel.checkRemainingCredits()
            }
        }
        childFragmentManager.setFragmentResultListener(
            SharedPreferencesHelper.REQ_API_KEY_CHANGED, this
        ) { _, _ -> refreshApiKeyButtons() }
    }

}

