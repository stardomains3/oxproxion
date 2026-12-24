package io.github.stardomains3.oxproxion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

class ToolsFragment : Fragment(R.layout.fragment_tools) {

    private lateinit var locationPermissionLauncher: ActivityResultLauncher<String>
    private lateinit var notificationPolicyLauncher: ActivityResultLauncher<Intent>
    private lateinit var folderPickerLauncher: ActivityResultLauncher<Uri?>

    private lateinit var sharedPreferencesHelper: SharedPreferencesHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        locationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            val msg = if (isGranted) {
                "Location permission granted"
            } else {
                "Location permission is required for this tool"
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            refreshUI()
        }

        notificationPolicyLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            refreshUI()
        }

        folderPickerLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                requireContext().contentResolver.takePersistableUriPermission(uri, takeFlags)
                sharedPreferencesHelper.saveSafFolderUri(uri.toString())
                Toast.makeText(requireContext(), "Folder access granted!", Toast.LENGTH_SHORT).show()
                refreshUI()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        sharedPreferencesHelper = SharedPreferencesHelper(requireContext())

        ensureFolderExists()

        val toolbar = view.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }
        setupToolsList(view)
    }

    private fun ensureFolderExists() {
        val folderPath = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "oxproxion"
        )
        if (!folderPath.exists()) {
            folderPath.mkdirs()
        }
    }

    private fun setupToolsList(rootView: View) {
        val container = rootView.findViewById<LinearLayout>(R.id.tools_container)
        container.removeAllViews()

        val enabledTools = sharedPreferencesHelper.getEnabledTools()
        val hasStoredPrefs = sharedPreferencesHelper.hasEnabledToolsStored()
        val effectiveEnabledSet = if (!hasStoredPrefs) {
            ToolItem.getAllToolItems(emptySet()).map { it.name }.toSet()
        } else {
            enabledTools
        }

        val braveApiKey = sharedPreferencesHelper.getApiKeyFromPrefs("brave_search_api_key")
        val hasBraveKey = braveApiKey.isNotEmpty()

        val lanProvider = sharedPreferencesHelper.getLanProvider()
        val activeModelId = sharedPreferencesHelper.getPreferenceModelnew()
        val activeIsLan = activeModelId.let { id ->
            sharedPreferencesHelper.getCustomModels().any { it.apiIdentifier == id && it.isLANModel }
        }

        val hasVerifiedSsh = sharedPreferencesHelper.getActiveVerifiedSshProfile() != null

        val allItems = ToolItem.getAllToolItems(effectiveEnabledSet).filter { item ->
            val braveAllowed = item.name !in setOf("brave_search", "brave_news", "find_nearby_places") || hasBraveKey
            val modelAllowed = when {
                item.name.startsWith("openrouter:") -> !activeIsLan
                item.name == "web_search" -> activeIsLan && lanProvider == SharedPreferencesHelper.LAN_PROVIDER_OMLX
                else -> true
            }
            val sshAllowed = item.name !in setOf("ssh_exec", "sftp_transfer") || hasVerifiedSsh
            braveAllowed && modelAllowed && sshAllowed
        }

        val notificationManager = requireContext().getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val hasNotificationPolicy = notificationManager.isNotificationPolicyAccessGranted
        val hasLocationPermission = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasSafPermission = hasFolderPermission()

        val inflater = layoutInflater

        for ((name, displayName, description, isEnabled) in allItems) {
            val row = inflater.inflate(R.layout.item_tool_toggle2, container, false)
            val checkBox = row.findViewById<MaterialSwitch>(R.id.checkbox_tool)
            val titleTv = row.findViewById<TextView>(R.id.text_tool_title)
            val descTv = row.findViewById<TextView>(R.id.text_tool_desc)
            val permissionWarning = row.findViewById<TextView>(R.id.text_permission_warning)

            checkBox.styleSwitch()
            titleTv.text = displayName
            descTv.text = description

            var needsPermission = false
            var permissionGranted = true
            var permissionIntent: Intent? = null
            var isSafTool = false

            when {
                name == "get_location" -> {
                    needsPermission = true
                    permissionGranted = hasLocationPermission
                }
                name == "set_sound_mode" -> {
                    needsPermission = true
                    permissionGranted = hasNotificationPolicy
                    permissionIntent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                }
                name.contains("file") || name.contains("saf") || name == "list_files" || name == "sftp_transfer" -> {
                    needsPermission = true
                    permissionGranted = hasSafPermission
                    isSafTool = true
                }
            }

            checkBox.isChecked = isEnabled
            checkBox.isEnabled = permissionGranted

            if (needsPermission && !permissionGranted) {
                permissionWarning.text = if (isSafTool) {
                    "Tap to select Download/oxproxion folder"
                } else {
                    "Permission required. Tap to grant."
                }
                permissionWarning.visibility = View.VISIBLE

                row.setOnClickListener {
                    when {
                        isSafTool -> {
                            ensureFolderExists()
                            folderPickerLauncher.launch(null)
                        }
                        name == "get_location" -> {
                            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                        permissionIntent != null -> {
                            notificationPolicyLauncher.launch(permissionIntent)
                        }
                    }
                }
            } else {
                permissionWarning.visibility = View.GONE
                row.setOnClickListener {
                    checkBox.toggle()
                }
            }

            if (name == "openrouter:web_fetch") {
                row.setOnLongClickListener {
                    showWebFetchEngineDialog()
                    true
                }
            } else if (name == "openrouter:web_search") {
                row.setOnLongClickListener {
                    showWsServerEngineDialog()
                    true
                }
            }

            checkBox.setOnCheckedChangeListener { _, isChecked ->
                val currentEnabled = if (!sharedPreferencesHelper.hasEnabledToolsStored()) {
                    ToolItem.getAllToolItems(emptySet()).map { it.name }.toMutableSet()
                } else {
                    sharedPreferencesHelper.getEnabledTools().toMutableSet()
                }
                if (isChecked) currentEnabled.add(name) else currentEnabled.remove(name)
                sharedPreferencesHelper.saveEnabledTools(currentEnabled)
            }

            container.addView(row)
        }
    }

    private fun createCenteredDialogBuilder(
        title: String,
        subtitle: String? = null
    ): MaterialAlertDialogBuilder {
        val density = resources.displayMetrics.density
        val horizontalPad = (24 * density).toInt()
        val topPad = (20 * density).toInt()
        val bottomPad = (12 * density).toInt()

        val headerContainer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(horizontalPad, topPad, horizontalPad, bottomPad)
        }

        val titleView = TextView(requireContext()).apply {
            text = title
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            maxLines = Int.MAX_VALUE
            ellipsize = null
        }
        headerContainer.addView(titleView)

        if (!subtitle.isNullOrBlank()) {
            val subtitleView = TextView(requireContext()).apply {
                text = subtitle
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                alpha = 0.75f
                maxLines = Int.MAX_VALUE
                ellipsize = null
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            headerContainer.addView(subtitleView)
        }

        return MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        ).setCustomTitle(headerContainer)
    }


    private fun showWebFetchEngineDialog() {
        val engines = listOf(
            "openrouter" to "OpenRouter (Free — direct HTTP fetch)",
            "exa" to "Exa ($1/1k or BYOK)",
            "parallel" to "Parallel ($1/1k)",
            "firecrawl" to "Firecrawl ($2.50/1k — OpenRouter credits)",
            "native" to "Native (Provider's built-in fetch, falls back to OpenRouter)",
            "auto" to "Auto (Native if available, falls back to Exa ($))"
        )

        val currentEngine = sharedPreferencesHelper.getWebFetchEngine()
        var selectedEngine = currentEngine

        createCenteredDialogBuilder("Web Fetch Engine")
            .setSingleChoiceItems(
                engines.map { it.second }.toTypedArray(),
                engines.indexOfFirst { it.first == currentEngine }.takeIf { it >= 0 } ?: 0
            ) { _, which -> selectedEngine = engines[which].first }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveWebFetchEngine(selectedEngine)
                showWebFetchMaxUsesDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWebFetchMaxUsesDialog() {
        // 0 = no limit; 1-10 = caps fetches per request
        val options = listOf(0, 1, 2, 3, 4, 5, 6, 8, 10)
        val optionLabels = options.map {
            if (it == 0) "No limit" else "$it ${if (it == 1) "fetch" else "fetches"} per request"
        }.toTypedArray()

        val currentMax = sharedPreferencesHelper.getWebFetchMaxUses()
        var selectedMax = currentMax

        createCenteredDialogBuilder(
            title = "Max Fetches Per Request",
            subtitle = "Higher values increase token usage"
        )

            .setSingleChoiceItems(
                optionLabels,
                options.indexOf(currentMax).takeIf { it >= 0 } ?: 0
            ) { _, which -> selectedMax = options[which] }
            .setPositiveButton("Save") { _, _ ->
                sharedPreferencesHelper.saveWebFetchMaxUses(selectedMax)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // =====================================================================
    // Web Search server tool (openrouter:web_search) — long-press options.
    // Uses its own prefs; the legacy plugin's settings are never touched.
    // Chain: engine → context size → max results → max uses → max total results
    // =====================================================================

    private fun showWsServerEngineDialog() {
        val engines = listOf(
            "auto" to "Auto (Native if available, falls back to Exa)",
            "native" to "Native (Provider's built-in search)",
            "exa" to "Exa ($ — always Exa search)",
            "firecrawl" to "Firecrawl ($$ — charged to your OpenRouter credits)",
            "parallel" to "Parallel ($ — always Parallel search)",
            "perplexity" to "Perplexity ($ — ranked results via Perplexity Search)"
        )

        val currentEngine = sharedPreferencesHelper.getWsServerEngine()
        var selectedEngine = currentEngine

        createCenteredDialogBuilder("Web Search Engine (Server Tool)")
            .setSingleChoiceItems(
                engines.map { it.second }.toTypedArray(),
                engines.indexOfFirst { it.first == currentEngine }.takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selectedEngine = engines[which].first
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveWsServerEngine(selectedEngine)
                showWsServerContextSizeDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWsServerContextSizeDialog() {
        val sizes = listOf(
            "low" to "Low (Minimal context, basic queries)",
            "medium" to "Medium (Moderate context, general queries)",
            "high" to "High (Extensive context, detailed research)"
        )

        val currentSize = sharedPreferencesHelper.getWsServerContextSize()
        var selectedSize = currentSize

        createCenteredDialogBuilder("Search Context Size (Server Tool)")
            .setSingleChoiceItems(
                sizes.map { it.second }.toTypedArray(),
                sizes.indexOfFirst { it.first == currentSize }.takeIf { it >= 0 } ?: 1
            ) { _, which ->
                selectedSize = sizes[which].first
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveWsServerContextSize(selectedSize)
                showWsServerMaxResultsDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWsServerMaxResultsDialog() {
        val options = (1..20).toList()
        val currentMax = sharedPreferencesHelper.getWsServerMaxResults()
        var selectedMax = currentMax

        createCenteredDialogBuilder(
            title = "Max Results Per Search",
            subtitle = "Higher values increase token usage"
        )

            .setSingleChoiceItems(
                options.map { it.toString() }.toTypedArray(),
                options.indexOf(currentMax).takeIf { it >= 0 } ?: 4 // Index 4 is '5'
            ) { _, which ->
                selectedMax = options[which]
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveWsServerMaxResults(selectedMax)
                showWsServerMaxUsesDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWsServerMaxUsesDialog() {
        // 0 = no limit; 1-10 = caps how many searches the model may run per request
        val options = listOf(0, 1, 2, 3, 4, 5, 6, 8, 10)
        val optionLabels = options.map {
            if (it == 0) "No limit" else "$it ${if (it == 1) "search" else "searches"} per request"
        }.toTypedArray()

        val currentMax = sharedPreferencesHelper.getWsServerMaxUses()
        var selectedMax = currentMax

        createCenteredDialogBuilder(
            title = "Max Searches Per Request",
            subtitle = "Cost control — each search is billed"
        )

            .setSingleChoiceItems(
                optionLabels,
                options.indexOf(currentMax).takeIf { it >= 0 } ?: 0
            ) { _, which -> selectedMax = options[which] }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveWsServerMaxUses(selectedMax)
                showWsServerMaxTotalResultsDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWsServerMaxTotalResultsDialog() {
        // 0 = no limit; caps cumulative results across ALL searches in one request
        val options = listOf(0, 5, 10, 15, 20, 30, 50)
        val optionLabels = options.map {
            if (it == 0) "No limit" else "$it ${if (it == 1) "result" else "results"} total"
        }.toTypedArray()

        val currentMax = sharedPreferencesHelper.getWsServerMaxTotalResults()
        var selectedMax = currentMax

        createCenteredDialogBuilder(
            title = "Max Total Results Per Request",
            subtitle = "Cost/context control — across all searches"
        )

            .setSingleChoiceItems(
                optionLabels,
                options.indexOf(currentMax).takeIf { it >= 0 } ?: 0
            ) { _, which -> selectedMax = options[which] }
            .setPositiveButton("Save") { _, _ ->
                sharedPreferencesHelper.saveWsServerMaxTotalResults(selectedMax)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun hasFolderPermission(): Boolean {
        val uriString = sharedPreferencesHelper.getSafFolderUri() ?: return false
        val treeUri = uriString.toUri()
        val persistedUriPermissions = requireContext().contentResolver.persistedUriPermissions
        return persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }
    }

    private fun MaterialSwitch.styleSwitch() {
        val thumbTintSelector = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf(
                "#000000".toColorInt(),
                "#686868".toColorInt()
            )
        )
        val trackTintSelector = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf(
                "#a0610a".toColorInt(),
                "#000000".toColorInt()
            )
        )

        trackTintList = trackTintSelector
        thumbTintList = thumbTintSelector
        thumbTintMode = PorterDuff.Mode.SRC_ATOP
        trackTintMode = PorterDuff.Mode.SRC_ATOP
    }

    private fun refreshUI() {
        val container = view?.findViewById<LinearLayout>(R.id.tools_container)
        container?.let {
            setupToolsList(requireView())
        }
    }
}
