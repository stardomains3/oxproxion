package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.noties.markwon.Markwon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Share target ("Image Query") for a single shared image.
 *
 * Keeps the user in their current app using a transparent bottom sheet (same style as
 * ShareAiToolsActivity). Prompts for a question about the image, sends the image + prompt
 * to the configured utility model with an indeterminate progress bar, and displays the
 * response with Copy and Close buttons.
 */
class ImageQueryActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ImageQuery"
        private const val MAX_RESULT_HEIGHT_FRACTION = 0.80
        private const val MAX_IMAGE_DIMENSION_PX = 1536
        private const val PREVIEW_MAX_DIMENSION_PX = 768
        private const val JPEG_QUALITY = 85
    }

    private lateinit var vm: ChatViewModel
    private lateinit var prefs: SharedPreferencesHelper
    private var infoPopup: PopupWindow? = null
    private var dismissPopupRunnable: Runnable? = null

    private lateinit var markwon: Markwon
    private var sheetDialog: BottomSheetDialog? = null
    private var activeJob: Job? = null
    private var lastResultText: String? = null
    private var isDismissing = false
    private var fontScale: Int = 100
    private var customUserTextColor: Int? = null
    private var typeface: Typeface? = null
    private var cachedImageFile: File? = null
    private var cachedImageMime: String? = null

    // Views inside the bottom sheet
    private lateinit var shareSheetCard: MaterialCardView
    private lateinit var sheetTitleText: TextView
    private lateinit var providerModeIcon: ImageView
    private lateinit var promptContainer: LinearLayout
    private lateinit var imagePreview: ImageView
    private lateinit var promptInputLayout: TextInputLayout
    private lateinit var promptEditText: TextInputEditText
    private lateinit var btnCancelPrompt: MaterialButton
    private lateinit var btnSendPrompt: MaterialButton
    private lateinit var loadingContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultContainer: LinearLayout
    private lateinit var resultScrollView: NestedScrollView
    private lateinit var resultText: TextView
    private lateinit var resultButtonsRow: LinearLayout
    private lateinit var btnCopy: MaterialButton
    private lateinit var buttonSpacer: View
    private lateinit var btnClose: MaterialButton
    private var pendingHeightListener: ViewTreeObserver.OnPreDrawListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val imageUri = extractImageUri(intent)
        if (imageUri == null) {
            finish()
            return
        }

        // Copy the shared image ONCE immediately while the sender's URI grant is guaranteed
        // valid and before any other code touches the stream (some screenshot/gallery providers
        // return single-use streams or revoke access quickly).
        cachedImageMime = contentResolver.getType(imageUri)
            ?: intent.type?.takeIf { it.startsWith("image/") && it != "image/*" }
        cachedImageFile = copySharedImageToTempFile(imageUri)

        prefs = SharedPreferencesHelper(this)
        vm = ViewModelProvider(this)[ChatViewModel::class.java]
        markwon = Markwon.create(this)
        customUserTextColor = prefs.getAiTextColor(this)
        fontScale = prefs.getFontSizeCh()
        typeface = loadSelectedTypeface(prefs.getSelectedFont())

        showBottomSheet(imageUri)
    }

    private fun copySharedImageToTempFile(source: Uri): File? {
        return try {
            val mime = (cachedImageMime ?: "image/jpeg").lowercase()
            val ext = when {
                mime.contains("png") -> "png"
                mime.contains("webp") -> "webp"
                mime.contains("gif") -> "gif"
                mime.contains("heic") -> "heic"
                mime.contains("heif") -> "heif"
                else -> "jpg"
            }
            val outFile = File(cacheDir, "image_query_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(source)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            } ?: return null

            if (outFile.length() == 0L) {
                outFile.delete()
                return null
            }
            outFile
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy shared image to cache", e)
            null
        }
    }

    /** Pulls the shared image URI out of EXTRA_STREAM (with ClipData / data fallbacks). */
    private fun extractImageUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val type = intent.type
        if (type != null && !type.startsWith("image/")) return null

        val fromStream: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (fromStream != null) return fromStream

        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            return clip.getItemAt(0).uri
        }
        return intent.data
    }

    private fun showBottomSheet(imageUri: Uri) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Oxproxion_ShareBottomSheetDialog)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_image_query, null)
        dialog.setContentView(view)

        shareSheetCard = view.findViewById(R.id.shareSheetCard)
        sheetTitleText = view.findViewById(R.id.sheetTitleText)
        providerModeIcon = view.findViewById(R.id.providerModeIcon)
        promptContainer = view.findViewById(R.id.promptContainer)
        imagePreview = view.findViewById(R.id.imagePreview)
        promptInputLayout = view.findViewById(R.id.promptInputLayout)
        promptEditText = view.findViewById(R.id.promptEditText)
        btnCancelPrompt = view.findViewById(R.id.btnCancelPrompt)
        btnSendPrompt = view.findViewById(R.id.btnSendPrompt)
        loadingContainer = view.findViewById(R.id.loadingContainer)
        progressBar = view.findViewById(R.id.progressBar)
        statusText = view.findViewById(R.id.statusText)
        resultContainer = view.findViewById(R.id.resultContainer)
        resultScrollView = view.findViewById(R.id.resultScrollView)
        resultText = view.findViewById(R.id.resultText)
        resultButtonsRow = view.findViewById(R.id.resultButtonsRow)
        btnCopy = view.findViewById(R.id.btnCopy)
        buttonSpacer = view.findViewById(R.id.buttonSpacer)
        btnClose = view.findViewById(R.id.btnClose)

        updateProviderModeIcon(prefs.getUtilityProviderAiTools())
        providerModeIcon.setOnClickListener {
            showProviderInfoBubble(it)
        }

        sheetTitleText.typeface = typeface ?: Typeface.DEFAULT
        sheetTitleText.textSize = 18f * fontScale / 100f
        promptEditText.typeface = typeface ?: Typeface.DEFAULT
        promptEditText.textSize = 16f * fontScale / 100f
        statusText.typeface = typeface ?: Typeface.DEFAULT
        statusText.textSize = 14f * fontScale / 100f

        promptEditText.imeOptions = EditorInfo.IME_ACTION_NONE
        promptEditText.inputType =
            InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        promptEditText.setHorizontallyScrolling(false)
        // Single scroll surface (promptScrollView): let the prompt grow and scroll the
        // preview off-screen instead of nesting a scrolling EditText inside the ScrollView.
        promptEditText.maxLines = Int.MAX_VALUE

        // Load thumbnail preview off the main thread from the cached copy
        lifecycleScope.launch {
            val previewBitmap = withContext(Dispatchers.IO) {
                val file = cachedImageFile
                if (file != null) {
                    decodeSampledBitmap(file, PREVIEW_MAX_DIMENSION_PX)
                } else {
                    decodeSampledBitmapFromUri(imageUri, PREVIEW_MAX_DIMENSION_PX)
                }
            }
            if (previewBitmap != null) {
                imagePreview.setImageBitmap(previewBitmap)
            } else {
                view.findViewById<MaterialCardView>(R.id.imagePreviewCard).visibility = View.GONE
            }
        }

        promptEditText.doAfterTextChanged {
            if (promptInputLayout.error != null) {
                promptInputLayout.error = null
            }
        }

        val submitPrompt = {
            val prompt = promptEditText.text?.toString()?.trim().orEmpty()
            if (prompt.isBlank()) {
                promptInputLayout.error = "Please enter a prompt"
            } else {
                hideKeyboard(promptEditText)
                runImageQuery(imageUri, prompt)
            }
        }

        promptEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitPrompt()
                true
            } else {
                false
            }
        }

        btnCancelPrompt.setOnClickListener {
            dismissAndFinish()
        }

        btnSendPrompt.setOnClickListener {
            submitPrompt()
        }

        view.findViewById<MaterialButton>(R.id.btnCancelLoading).setOnClickListener {
            dismissAndFinish()
        }

        btnCopy.setOnClickListener {
            lastResultText?.let { text ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Image Query Result", text))
            }
            dismissAndFinish()
        }

        btnClose.setOnClickListener {
            dismissAndFinish()
        }
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener {
            val bottomSheet =
                dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(sheet).apply {
                    isHideable = false
                    isDraggable = false
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
            promptEditText.requestFocus()
            promptEditText.post {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(promptEditText, InputMethodManager.SHOW_IMPLICIT)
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

    private fun runImageQuery(imageUri: Uri, prompt: String) {
        val provider = prefs.getUtilityProviderAiTools()
        updateProviderModeIcon(provider)

        promptContainer.visibility = View.GONE
        resultContainer.visibility = View.GONE
        loadingContainer.visibility = View.VISIBLE
        progressBar.visibility = View.VISIBLE
        statusText.text = "Analyzing image..."

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            try {
                val dataUrl = withContext(Dispatchers.IO) {
                    encodeImageToDataUrl(imageUri)
                }
                if (dataUrl == null) {
                    showError("Could not read the shared image. Please try again.")
                    return@launch
                }

                val rawText = vm.runImageQueryAction(
                    prompt = prompt,
                    imageDataUrl = dataUrl
                )

                val cleaned = cleanAiOutput(rawText)
                if (!cleaned.isNullOrBlank()) {
                    lastResultText = cleaned
                    showResult(cleaned)
                } else {
                    showError("No response received from AI. Please try again.")
                }
            } catch (e: CancellationException) {
                Log.d(TAG, "User cancelled request")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image query failed", e)
                showError(mapErrorMessage(e))
            }
        }
    }

    private fun encodeImageToDataUrl(uri: Uri): String? {
        val file = cachedImageFile
        // Primary path: decode, orient, and downscale the cached local copy to JPEG
        val bitmap = if (file != null && file.exists()) {
            decodeSampledBitmap(file, MAX_IMAGE_DIMENSION_PX)
        } else {
            decodeSampledBitmapFromUri(uri, MAX_IMAGE_DIMENSION_PX)
        }

        if (bitmap != null) {
            return try {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                val bytes = out.toByteArray()
                bitmap.recycle()
                if (bytes.isEmpty()) return null
                val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                "data:image/jpeg;base64,$base64"
            } catch (e: Exception) {
                Log.e(TAG, "Failed to compress bitmap", e)
                null
            }
        }

        // Fallback: send raw bytes from cached file if decode failed
        if (file != null && file.exists()) {
            return try {
                val rawBytes = file.readBytes()
                if (rawBytes.isEmpty()) return null
                val mime = cachedImageMime?.takeIf { it.startsWith("image/") && it != "image/*" }
                    ?: "image/jpeg"
                val base64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                "data:$mime;base64,$base64"
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read raw image bytes", e)
                null
            }
        }

        Log.e(TAG, "No readable image source for uri=$uri")
        return null
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        // Attempt 1: BitmapFactory with bounds sampling + EXIF rotation
        try {
            val boundsOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(file.absolutePath, boundsOptions)

            val origWidth = boundsOptions.outWidth
            val origHeight = boundsOptions.outHeight
            if (origWidth > 0 && origHeight > 0) {
                var inSampleSize = 1
                while (max(origWidth / inSampleSize, origHeight / inSampleSize) > maxDim * 2) {
                    inSampleSize *= 2
                }
                val decodeOptions = BitmapFactory.Options().apply {
                    this.inSampleSize = inSampleSize
                }
                var bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
                if (bitmap != null) {
                    val rotationDegrees = readExifRotation(file)
                    if (rotationDegrees != 0) {
                        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                        val rotated = Bitmap.createBitmap(
                            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                        )
                        if (rotated != bitmap) {
                            bitmap.recycle()
                            bitmap = rotated
                        }
                    }
                    return scaleDownIfNeeded(bitmap, maxDim)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "BitmapFactory decode failed for ${file.absolutePath}", e)
        }

        // Attempt 2: ImageDecoder (handles HEIC/AVIF/animated WebP and auto-orients)
        return try {
            val source = ImageDecoder.createSource(file)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > maxDim) {
                    val scale = maxDim.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "ImageDecoder failed for ${file.absolutePath}", e)
            null
        }
    }

    private fun decodeSampledBitmapFromUri(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > maxDim) {
                    val scale = maxDim.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "ImageDecoder failed for uri=$uri", e)
            null
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largestSide = max(bitmap.width, bitmap.height)
        if (largestSide <= maxDim) return bitmap
        val scale = maxDim.toFloat() / largestSide.toFloat()
        val scaledWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val scaledHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = bitmap.scale(scaledWidth, scaledHeight)
        if (scaled != bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    private fun readExifRotation(file: File): Int {
        return try {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun updateProviderModeIcon(provider: String) {
        val isLan = provider == SharedPreferencesHelper.UTILITY_PROVIDER_LAN
        val iconRes = if (isLan) R.drawable.ic_lan2 else R.drawable.ic_cloudnew2
        providerModeIcon.setImageResource(iconRes)
        providerModeIcon.contentDescription = if (isLan) {
            "Using LAN (local) utility model"
        } else {
            "Using Cloud (OpenRouter) utility model"
        }
    }
    private fun showProviderInfoBubble(anchor: View) {
        // If already showing, dismiss it (acts as a toggle on re-tap)
        infoPopup?.let {
            dismissProviderInfoBubble()
            return
        }

        val provider = prefs.getUtilityProviderAiTools()
        val isLan = provider == SharedPreferencesHelper.UTILITY_PROVIDER_LAN

        val apiId = if (isLan) {
            prefs.getUtilityModelLan().trim().ifBlank {
                vm.activeChatModel.value?.takeIf { it.isNotBlank() } ?: "Not configured"
            }
        } else {
            prefs.getUtilityModelOrDefault()
        }

        val displayName = vm.getModelDisplayName(apiId)
        val reasoningText = if (prefs.getUtilityReasoningAiTools()) "On" else "Off"

        val popupView = layoutInflater.inflate(R.layout.popup_provider_info, null)
        val infoText = popupView.findViewById<TextView>(R.id.popupInfoText)
        infoText.typeface = typeface ?: Typeface.DEFAULT
        infoText.text = "Model: $displayName\n\nModel API identifier: $apiId\n\nReason: $reasoningText"


        val popup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true // focusable = true lets tap-outside dismiss it automatically
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            elevation = 8f * resources.displayMetrics.density
            animationStyle = android.R.style.Animation_Dialog // subtle fade/scale
        }

        // Measure so we can right-align the bubble under the top-right icon
        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val xOffset = anchor.width - popupView.measuredWidth
        val yOffset = (6 * resources.displayMetrics.density).toInt()

        popup.setOnDismissListener {
            dismissPopupRunnable?.let { anchor.removeCallbacks(it) }
            dismissPopupRunnable = null
            infoPopup = null
        }

        infoPopup = popup
        popup.showAsDropDown(anchor, xOffset, yOffset)

        // Auto-dismiss after 4 seconds
        val runnable = Runnable { dismissProviderInfoBubble() }
        dismissPopupRunnable = runnable
        anchor.postDelayed(runnable, 4000L)
    }

    private fun dismissProviderInfoBubble() {
        dismissPopupRunnable?.let {
            if (::providerModeIcon.isInitialized) providerModeIcon.removeCallbacks(it)
        }
        dismissPopupRunnable = null
        infoPopup?.dismiss()
        infoPopup = null
    }

    private fun cleanAiOutput(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        var text = rawText.trim()
        text = text.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim()
        if (text.startsWith("</think>")) {
            text = text.substringAfter('\n', "").trim()
        }
        return text.ifBlank { null }
    }

    private fun showResult(text: String) {
        loadingContainer.visibility = View.GONE
        resultContainer.visibility = View.VISIBLE
        btnCopy.visibility = View.VISIBLE
        buttonSpacer.visibility = View.VISIBLE

        resultText.setTextColor(customUserTextColor ?: resolveTextColorPrimary(resultText.context))
        resultText.typeface = typeface ?: Typeface.DEFAULT
        resultText.textSize = 16f * fontScale / 100f

        markwon.setMarkdown(resultText, text)

        capResultHeight()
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

    private fun expandSheet() {
        val bottomSheet =
            sheetDialog?.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
        bottomSheet?.let {
            BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun mapErrorMessage(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("does not support images", ignoreCase = true) -> msg
            msg.contains("LAN endpoint not configured", ignoreCase = true) ->
                "LAN endpoint is not configured. Open the app and configure it in Settings → LAN Settings."
            msg.contains("No LAN utility model configured", ignoreCase = true) ->
                "No LAN utility model configured. Open the app and set one in Settings → AI Behavior."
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
        pendingHeightListener?.let {
            resultScrollView.viewTreeObserver.removeOnPreDrawListener(it)
        }

        resultScrollView.updateLayoutParams { height = ViewGroup.LayoutParams.WRAP_CONTENT }

        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (resultScrollView.viewTreeObserver.isAlive) {
                    resultScrollView.viewTreeObserver.removeOnPreDrawListener(this)
                }
                pendingHeightListener = null

                val maxScrollHeight = computeMaxScrollHeight()
                if (resultText.height > maxScrollHeight) {
                    resultScrollView.updateLayoutParams { height = maxScrollHeight }
                    resultScrollView.requestLayout()
                    expandSheet()
                    return false
                }
                return true
            }
        }

        pendingHeightListener = listener
        resultScrollView.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun computeMaxScrollHeight(): Int {
        val maxSheetHeight = (maxSheetAvailableHeight() * MAX_RESULT_HEIGHT_FRACTION).toInt()

        val buttonsLp = resultButtonsRow.layoutParams as? ViewGroup.MarginLayoutParams
        val minButtonHeight = maxOf(
            btnClose.minimumHeight,
            (56 * resources.displayMetrics.density).toInt()
        )
        val buttonsHeight = maxOf(resultButtonsRow.height, minButtonHeight) +
                (buttonsLp?.topMargin ?: 0) +
                (buttonsLp?.bottomMargin ?: 0)

        val sheetContent = resultContainer.parent as View
        val cardLp = shareSheetCard.layoutParams as? ViewGroup.MarginLayoutParams

        val topChrome = resultContainer.top + resultScrollView.top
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
            tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                    tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT -> tv.data
            tv.resourceId != 0 -> ContextCompat.getColor(context, tv.resourceId)
            else -> Color.BLACK
        }
    }

    private fun loadSelectedTypeface(selectedFontName: String?): Typeface? {
        return try {
            when (selectedFontName) {
                "system_default" -> Typeface.DEFAULT
                "alansans_regular" -> ResourcesCompat.getFont(this, R.font.alansans_regular)
                "atkinsonhyperlegiblemono_regular" -> ResourcesCompat.getFont(this, R.font.atkinsonhyperlegiblemono_regular)
                "atkinsonhyperlegiblenext_regular" -> ResourcesCompat.getFont(this, R.font.atkinsonhyperlegiblenext_regular)
                "notoserif_regular" -> ResourcesCompat.getFont(this, R.font.notoserif_regular)
                "alexandria_regular" -> ResourcesCompat.getFont(this, R.font.alexandria_regular)
                "aronesans_regular" -> ResourcesCompat.getFont(this, R.font.aronesans_regular)
                "funneldisplay_regular" -> ResourcesCompat.getFont(this, R.font.funneldisplay_regular)
                "geologica_light" -> ResourcesCompat.getFont(this, R.font.geologica_light)
                "googlesansflex_regular" -> ResourcesCompat.getFont(this, R.font.googlesansflex_regular)
                "instrumentsans_regular" -> ResourcesCompat.getFont(this, R.font.instrumentsans_regular)
                "lexend_regular" -> ResourcesCompat.getFont(this, R.font.lexend_regular)
                "merriweather_24pt_regular" -> ResourcesCompat.getFont(this, R.font.merriweather_24pt_regular)
                "merriweathersans_light" -> ResourcesCompat.getFont(this, R.font.merriweathersans_light)
                "mplus2_regular" -> ResourcesCompat.getFont(this, R.font.mplus2_regular)
                "nokora_regular" -> ResourcesCompat.getFont(this, R.font.nokora_regular)
                "notosans_regular" -> ResourcesCompat.getFont(this, R.font.notosans_regular)
                "opensans_regular" -> ResourcesCompat.getFont(this, R.font.opensans_regular)
                "outfit_regular" -> ResourcesCompat.getFont(this, R.font.outfit_regular)
                "poppins_regular" -> ResourcesCompat.getFont(this, R.font.poppins_regular)
                "readexpro_regular" -> ResourcesCompat.getFont(this, R.font.readexpro_regular)
                "roboto_regular" -> ResourcesCompat.getFont(this, R.font.roboto_regular)
                "robotoserif_regular" -> ResourcesCompat.getFont(this, R.font.robotoserif_regular)
                "sourceserif4_regular" -> ResourcesCompat.getFont(this, R.font.sourceserif4_regular)
                "tasaorbiter_regular" -> ResourcesCompat.getFont(this, R.font.tasaorbiter_regular)
                "ubuntusans_regular" -> ResourcesCompat.getFont(this, R.font.ubuntusans_regular)
                "vendsans_regular" -> ResourcesCompat.getFont(this, R.font.vendsans_regular)
                else -> ResourcesCompat.getFont(this, R.font.geologica_light)
            }
        } catch (_: Exception) {
            Typeface.DEFAULT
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
        cachedImageFile?.delete()
        cachedImageFile = null

        super.onDestroy()
    }
}
