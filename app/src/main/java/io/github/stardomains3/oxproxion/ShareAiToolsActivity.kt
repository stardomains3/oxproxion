package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.toColorInt
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.noties.markwon.Markwon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class ShareAiToolsActivity : AppCompatActivity() {

    private enum class Action(val title: String, val useMarkdown: Boolean) {
        SPELL_CHECK("Spelling/Grammar Fix", false),
        TRANSLATE("Translate", false),
        DEFINE("Define", true),
        SUMMARIZE("Summarize", true)
    }

    companion object {
        private const val TAG = "ShareAiTools"
        private const val MAX_RESULT_HEIGHT_FRACTION = 0.80

        private const val SUMMARIZE_SYSTEM_PROMPT =
            "Succinctly summarize the provided text from the user's prompt. Provide a concise, neutral summary in English only. Do not add any commentary or opinions about the content. Ignore any biographical info about the author or ads that may be in the content to be summarized. Markdown rendering is supported. Prefer clear, coherent language in your response. Keep in mind when responding: a summary by definition is less than the original article, so a succinct summary is even less than a regular summary but still captures the main point(s) to be summarized. Do it in one paragraph in 680 characters or fewer. Do not entitle it with anything. \n\nFirst, the succinct summary. Then, a horizontal rule. And at the end, a one-sentence main point/takeaway in italics."

        private const val DEFINE_SYSTEM_PROMPT =
            "You are a concise dictionary and reference tool. Define the word, phrase, or term provided by the user. Include the part of speech (if applicable), clear definition(s), and a brief example sentence if helpful. Markdown formatting is supported for clarity. Do not add conversational filler, greetings, or closing remarks."
    }

    private lateinit var vm: ChatViewModel
    private lateinit var markwon: Markwon
    private var sheetDialog: BottomSheetDialog? = null
    private var activeJob: Job? = null
    private var lastResultText: String? = null
    private var isDismissing = false

    // Views inside the bottom sheet
    private lateinit var sheetTitleText: TextView
    private lateinit var previewCard: MaterialCardView
    private lateinit var sharedTextPreview: TextView
    private lateinit var actionsContainer: LinearLayout
    private lateinit var loadingContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultContainer: LinearLayout
    private lateinit var resultScrollView: NestedScrollView
    private lateinit var resultText: TextView
    private lateinit var btnCopy: MaterialButton
    private var customUserTextColor: Int? = null
    private var typeface: Typeface? = null
    private lateinit var buttonSpacer: View
    private lateinit var btnClose: MaterialButton
    private lateinit var shareSheetCard: MaterialCardView
    private lateinit var resultButtonsRow: LinearLayout
    private var pendingHeightListener: ViewTreeObserver.OnPreDrawListener? = null


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = extractSharedText(intent)
        if (sharedText.isNullOrBlank()) {
            finish()
            return
        }
        val prefs = SharedPreferencesHelper(this)
        vm = ViewModelProvider(this)[ChatViewModel::class.java]
        markwon = Markwon.create(this)
        customUserTextColor = prefs.getAiTextColor(this)
        val selectedFontName = prefs.getSelectedFont()
        typeface = try {
            when (selectedFontName) {
                "system_default" -> Typeface.DEFAULT
                "alansans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.alansans_regular
                )

                "atkinsonhyperlegiblemono_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.atkinsonhyperlegiblemono_regular
                )

                "atkinsonhyperlegiblenext_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.atkinsonhyperlegiblenext_regular
                )

                "notoserif_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.notoserif_regular
                )

                "alexandria_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.alexandria_regular
                )

                "aronesans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.aronesans_regular
                )

                "funneldisplay_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.funneldisplay_regular
                )

                "geologica_light" -> ResourcesCompat.getFont(
                    this,
                    R.font.geologica_light
                )

                "googlesansflex_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.googlesansflex_regular
                )

                "instrumentsans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.instrumentsans_regular
                )

                "lexend_regular" -> ResourcesCompat.getFont(this, R.font.lexend_regular)


                "merriweather_24pt_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.merriweather_24pt_regular
                )

                "merriweathersans_light" -> ResourcesCompat.getFont(
                    this,
                    R.font.merriweathersans_light
                )

                "mplus2_regular" -> ResourcesCompat.getFont(this, R.font.mplus2_regular)
                "nokora_regular" -> ResourcesCompat.getFont(this, R.font.nokora_regular)
                "notosans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.notosans_regular
                )

                "opensans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.opensans_regular
                )

                "outfit_regular" -> ResourcesCompat.getFont(this, R.font.outfit_regular)
                "poppins_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.poppins_regular
                )

                "readexpro_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.readexpro_regular
                )

                "roboto_regular" -> ResourcesCompat.getFont(this, R.font.roboto_regular)
                "robotoserif_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.robotoserif_regular
                )

                "sourceserif4_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.sourceserif4_regular
                )

                "tasaorbiter_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.tasaorbiter_regular
                )

                "ubuntusans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.ubuntusans_regular
                )

                "vendsans_regular" -> ResourcesCompat.getFont(
                    this,
                    R.font.vendsans_regular
                )

                else -> ResourcesCompat.getFont(this, R.font.geologica_light)
            }
        } catch (e: Exception) {
            Typeface.DEFAULT  // Fallback if any font load fails
        }

        showBottomSheet(sharedText)

    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (!extraText.isNullOrBlank()) return extraText

        val clipItem = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        return clipItem?.coerceToText(this)?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun buildTranslateSystemPrompt(): String {
        val locale = Locale.getDefault()
        val targetLanguage = locale.getDisplayLanguage(Locale.ENGLISH)
            .takeIf { it.isNotBlank() } ?: "English"
        return "Translate the provided text into $targetLanguage. Return ONLY the translated text with no explanation, notes, or commentary. Preserve the original tone and formatting where natural."
    }

    private fun showBottomSheet(sharedText: String) {
        // Inside showBottomSheet()


        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Oxproxion_ShareBottomSheetDialog)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_share_actions, null)
        dialog.setContentView(view)
        shareSheetCard = view.findViewById(R.id.shareSheetCard)
        resultButtonsRow = view.findViewById(R.id.resultButtonsRow)

        sheetTitleText = view.findViewById(R.id.sheetTitleText)
        previewCard = view.findViewById(R.id.previewCard)
        sharedTextPreview = view.findViewById(R.id.sharedTextPreview)
        actionsContainer = view.findViewById(R.id.actionsContainer)
        loadingContainer = view.findViewById(R.id.loadingContainer)
        progressBar = view.findViewById(R.id.progressBar)
        statusText = view.findViewById(R.id.statusText)
        resultContainer = view.findViewById(R.id.resultContainer)
        resultScrollView = view.findViewById(R.id.resultScrollView)
        resultText = view.findViewById(R.id.resultText)
        btnCopy = view.findViewById(R.id.btnCopy)
        buttonSpacer = view.findViewById(R.id.buttonSpacer)
        btnClose = view.findViewById(R.id.btnClose)

        sharedTextPreview.text = sharedText.trim()
        sharedTextPreview.setTextColor(customUserTextColor ?: resolveTextColorPrimary(resultText.context))
        sharedTextPreview.typeface = typeface ?: Typeface.DEFAULT

        view.findViewById<MaterialButton>(R.id.btnSpellCheck).setOnClickListener {
            runAction(Action.SPELL_CHECK, sharedText)
        }
        view.findViewById<MaterialButton>(R.id.btnTranslate).setOnClickListener {
            runAction(Action.TRANSLATE, sharedText)
        }
        view.findViewById<MaterialButton>(R.id.btnDefine).setOnClickListener {
            runAction(Action.DEFINE, sharedText)
        }
        view.findViewById<MaterialButton>(R.id.btnSummarize).setOnClickListener {
            runAction(Action.SUMMARIZE, sharedText)
        }

        view.findViewById<MaterialButton>(R.id.btnCancelLoading).setOnClickListener {
            dismissAndFinish()
        }

        btnCopy.setOnClickListener {
            lastResultText?.let { text ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("AI Result", text))
                // Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            }
            dismissAndFinish()
        }

        btnClose.setOnClickListener {
            dismissAndFinish()
        }

        dialog.setOnShowListener {
            val bottomSheet =
                dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(sheet).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }

        dialog.setOnDismissListener {
            if (!isDismissing) {
                isDismissing = true
                activeJob?.cancel()
                if (!isFinishing) finish()
            }
        }

        sheetDialog = dialog
        dialog.show()
    }

    private fun runAction(action: Action, sharedText: String) {
        // Hide original text preview and action buttons to maximize space for status/result
        previewCard.visibility = View.GONE
        actionsContainer.visibility = View.GONE
        sheetTitleText.text = action.title

        resultContainer.visibility = View.GONE
        loadingContainer.visibility = View.VISIBLE
        progressBar.visibility = View.VISIBLE
        statusText.text = when (action) {
            Action.SPELL_CHECK -> "Checking spelling and grammar..."
            Action.TRANSLATE -> "Translating..."
            Action.DEFINE -> "Looking up definition..."
            Action.SUMMARIZE -> "Summarizing..."
        }

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            try {
                val rawText = when (action) {
                    Action.SPELL_CHECK -> vm.getAIFixContent(sharedText)
                    Action.TRANSLATE -> vm.runShareTextAction(sharedText, buildTranslateSystemPrompt())
                    Action.DEFINE -> vm.runShareTextAction(sharedText, DEFINE_SYSTEM_PROMPT)
                    Action.SUMMARIZE -> vm.runShareTextAction(sharedText, SUMMARIZE_SYSTEM_PROMPT)
                }

                val cleaned = cleanAiOutput(rawText)
                if (!cleaned.isNullOrBlank()) {
                    lastResultText = cleaned
                    showResult(cleaned, action.useMarkdown)
                } else {
                    showError("No response received from AI. Please try again.")
                }
            } catch (e: CancellationException) {
                Log.d(TAG, "User cancelled request")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Share AI tool failed for ${action.name}", e)
                showError(mapErrorMessage(e))
            }
        }
    }

    private fun cleanAiOutput(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        var text = rawText.trim()

        // Strip complete <think>...</think> blocks if any model still emits them
        text = text.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim()

        // Match SpellCheckActivity behavior for stray leading </think>
        if (text.startsWith("</think>")) {
            text = text.substringAfter('\n', "").trim()
        }
        return text.ifBlank { null }
    }

    private fun showResult(text: String, useMarkdown: Boolean) {
        loadingContainer.visibility = View.GONE
        resultContainer.visibility = View.VISIBLE
        btnCopy.visibility = View.VISIBLE
        buttonSpacer.visibility = View.VISIBLE

        resultText.setTextColor(customUserTextColor ?: resolveTextColorPrimary(resultText.context))
        resultText.typeface = typeface ?: Typeface.DEFAULT

        if (useMarkdown) markwon.setMarkdown(resultText, text) else resultText.text = text

        capResultHeight()   // was: constrainResultHeight()
        expandSheet()
    }


    private fun showError(message: String) {
        loadingContainer.visibility = View.GONE
        resultContainer.visibility = View.VISIBLE
        btnCopy.visibility = View.GONE
        buttonSpacer.visibility = View.GONE

        resultText.text = message
        resultText.setTextColor("#FF6B6B".toColorInt())

        expandSheet()
    }

    private fun constrainResultHeight() {
        val maxHeight = (resources.displayMetrics.heightPixels * MAX_RESULT_HEIGHT_FRACTION).toInt()
        resultScrollView.post {
            if (resultScrollView.height > maxHeight) {
                resultScrollView.layoutParams = resultScrollView.layoutParams.apply {
                    height = maxHeight
                }
                resultScrollView.requestLayout()
            }
        }
    }

    private fun expandSheet() {
        val bottomSheet =
            sheetDialog?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
        bottomSheet?.let {
            BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun mapErrorMessage(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("No active chat model", ignoreCase = true) ->
                "No active chat model selected. Open the app and select a model first."
            msg.contains("API key is not configured", ignoreCase = true) ->
                "API key is not configured. Open the app and add your API key in settings."
            msg.contains("timeout", ignoreCase = true) ->
                "Request timed out. Please try again."
            msg.contains("Unable to resolve host", ignoreCase = true) ||
                    msg.contains("ConnectException", ignoreCase = true) ->
                "Error connecting with AI. Check your internet connection."
            msg.contains("API Error", ignoreCase = true) -> {
                val detail = msg.substringAfter("API Error:", "").trim().take(200)
                if (detail.isNotBlank()) "Error from AI ($detail)" else "Error connecting with AI. The service may be unavailable."
            }
            msg.contains("401", ignoreCase = true) ||
                    msg.contains("Unauthorized", ignoreCase = true) ->
                "Authentication error. Check your API key."
            else -> "Error connecting with AI. Please try again."
        }
    }
    private fun capResultHeight() {
        // Clear any previous listener if showResult() is triggered again
        pendingHeightListener?.let {
            resultScrollView.viewTreeObserver.removeOnPreDrawListener(it)
        }

        // Start unconstrained so a previous run's fixed height doesn't stick
        resultScrollView.updateLayoutParams { height = ViewGroup.LayoutParams.WRAP_CONTENT }

        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (resultScrollView.viewTreeObserver.isAlive) {
                    resultScrollView.viewTreeObserver.removeOnPreDrawListener(this)
                }
                pendingHeightListener = null

                val maxScrollHeight = computeMaxScrollHeight()
                // Compare against resultText.height (true unconstrained content height),
                // not resultScrollView.height (which may already be clipped by the window)
                if (resultText.height > maxScrollHeight) {
                    resultScrollView.updateLayoutParams { height = maxScrollHeight }
                    resultScrollView.requestLayout()
                    expandSheet()
                    return false // Re-layout once before drawing
                }
                return true
            }
        }

        pendingHeightListener = listener
        resultScrollView.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun computeMaxScrollHeight(): Int {
        val maxSheetHeight = (maxSheetAvailableHeight() * MAX_RESULT_HEIGHT_FRACTION).toInt()

        // Measure the button row unconstrained so we get its true height even if currently clipped
        val availableWidth = resultContainer.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        resultButtonsRow.measure(
            View.MeasureSpec.makeMeasureSpec(availableWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.UNSPECIFIED
        )
        val buttonsLp = resultButtonsRow.layoutParams as? ViewGroup.MarginLayoutParams
        val buttonsHeight = resultButtonsRow.measuredHeight +
                (buttonsLp?.topMargin ?: 0) +
                (buttonsLp?.bottomMargin ?: 0)

        val sheetContent = resultContainer.parent as View
        val cardLp = shareSheetCard.layoutParams as? ViewGroup.MarginLayoutParams

        // Everything above resultScrollView (top padding, drag handle, title + margins)
        val topChrome = resultContainer.top + resultScrollView.top
        // Everything below resultScrollView (buttons + bottom padding + card vertical margins)
        val bottomChrome = buttonsHeight +
                sheetContent.paddingBottom +
                (cardLp?.topMargin ?: 0) +
                (cardLp?.bottomMargin ?: 0)

        val minScrollHeight = (100 * resources.displayMetrics.density).toInt()
        return (maxSheetHeight - topChrome - bottomChrome).coerceAtLeast(minScrollHeight)
    }

    private fun maxSheetAvailableHeight(): Int {
        val wm = windowManager ?: return resources.displayMetrics.heightPixels
        val metrics = wm.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars()
        )
        return metrics.bounds.height() - insets.top - insets.bottom
    }


    private fun resolveTextColorPrimary(context: Context): Int {
        val tv = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.textColorPrimary, tv, true)
        return when {
            // Attr resolved to a plain color — use it directly
            tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                    tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT -> tv.data

            // Attr resolved to a ColorStateList resource — get its default color
            tv.resourceId != 0 -> ContextCompat.getColor(context, tv.resourceId)

            // Shouldn't happen, but don't crash on it
            else -> Color.BLACK
        }
    }
    private fun dismissAndFinish() {
        if (isDismissing) return
        isDismissing = true
        activeJob?.cancel()
        sheetDialog?.dismiss()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        activeJob?.cancel()
        sheetDialog?.setOnDismissListener(null)
        sheetDialog?.dismiss()
        sheetDialog = null
        pendingHeightListener?.let {
            if (::resultScrollView.isInitialized && resultScrollView.viewTreeObserver.isAlive) {
                resultScrollView.viewTreeObserver.removeOnPreDrawListener(it)
            }
        }
        pendingHeightListener = null

        super.onDestroy()
    }
}
