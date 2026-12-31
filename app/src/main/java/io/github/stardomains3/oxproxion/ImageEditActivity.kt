package io.github.stardomains3.oxproxion

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StrictMode
import android.provider.DocumentsContract
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Share target ("Image Edit") for a single shared image.
 *
 * Shows a transparent bottom sheet (same style as ShareAiToolsActivity / ImageQueryActivity)
 * with image metadata (format, dimensions, size, EXIF status) and a natural-language prompt.
 * Uses the configured AI Tools utility model to produce a structured JSON edit plan, executes
 * the edits natively on Android (optimized for minSdk 31 / targetSdk 37), saves the result to
 * the app's SAF folder, and shows a preview + summary with View, Open Folder, and Close buttons.
 */
class ImageEditActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ImageEdit"
        private const val PREVIEW_MAX_DIMENSION_PX = 384
    }

    private lateinit var vm: ChatViewModel
    private lateinit var prefs: SharedPreferencesHelper
    private var infoPopup: PopupWindow? = null
    private var dismissPopupRunnable: Runnable? = null

    private lateinit var markwon: Markwon
    private var sheetDialog: BottomSheetDialog? = null
    private var loadJob: Job? = null
    private var activeJob: Job? = null
    private var isDismissing = false
    private var fontScale: Int = 100
    private var customUserTextColor: Int? = null
    private var typeface: Typeface? = null
    private var cachedImageFile: File? = null
    private var cachedImageMime: String? = null
    private var referenceImageFile: File? = null
    private var referencePreviewBitmap: Bitmap? = null
    private var referenceLoadJob: Job? = null
    private var metadata: ImageMetadata? = null
    private var lastResult: ImageEditResult? = null
    private var displayedResultBitmap: Bitmap? = null

    // Views inside the bottom sheet
    private lateinit var shareSheetCard: MaterialCardView
    private lateinit var btnAddReference: MaterialButton
    private lateinit var sheetTitleText: TextView
    private lateinit var targetImageLabel: TextView
    private lateinit var referencePreviewContainer: LinearLayout
    private lateinit var referenceImagePreview: ImageView
    private lateinit var providerModeIcon: ImageView
    private lateinit var promptContainer: LinearLayout
    private lateinit var imagePreviewCard: MaterialCardView
    private lateinit var imagePreview: ImageView
    private lateinit var metadataText: TextView
    private lateinit var promptInputLayout: TextInputLayout
    private lateinit var promptEditText: TextInputEditText
    private lateinit var btnCancelPrompt: MaterialButton
    private lateinit var btnApplyEdit: MaterialButton
    private lateinit var loadingContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultContainer: LinearLayout
    private lateinit var editedPreviewCard: MaterialCardView
    private lateinit var editedPreview: ImageView
    private lateinit var resultText: TextView
    private lateinit var doneActionsRow: LinearLayout
    private lateinit var btnViewImage: MaterialButton
    private lateinit var btnOpenFolder: MaterialButton
    private lateinit var btnRetry: MaterialButton
    private lateinit var btnClose: MaterialButton

    private val referenceImagePicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadReferenceImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val imageUri = extractImageUri(intent)
        if (imageUri == null) {
            finish()
            return
        }

        cachedImageMime = contentResolver.getType(imageUri)
            ?: intent.type?.takeIf { it.startsWith("image/") && it != "image/*" }

        prefs = SharedPreferencesHelper(this)
        vm = ViewModelProvider(this)[ChatViewModel::class.java]
        markwon = Markwon.create(this)
        customUserTextColor = prefs.getAiTextColor(this)
        fontScale = prefs.getFontSizeCh()
        typeface = loadSelectedTypeface(prefs.getSelectedFont())

        showBottomSheet(imageUri)
    }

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

    private fun copySharedImageToTempFile(source: Uri): File? {
        return copyImageToTempFile(source, "image_edit_src", cachedImageMime)
    }

    private fun copyImageToTempFile(source: Uri, prefix: String, fallbackMime: String?): File? {
        return try {
            val mime = (contentResolver.getType(source) ?: fallbackMime ?: "image/jpeg").lowercase()
            val ext = when {
                mime.contains("png") -> "png"
                mime.contains("webp") -> "webp"
                mime.contains("gif") -> "gif"
                mime.contains("heic") -> "heic"
                mime.contains("heif") -> "heif"
                mime.contains("avif") -> "avif"
                else -> "jpg"
            }
            val outFile = File(cacheDir, "${prefix}_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(source)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            } ?: return null

            if (outFile.length() == 0L) {
                outFile.delete()
                return null
            }
            outFile
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy image to cache", e)
            null
        }
    }

    private fun showBottomSheet(imageUri: Uri) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Oxproxion_ShareBottomSheetDialog)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_image_edit, null)
        dialog.setContentView(view)

        shareSheetCard = view.findViewById(R.id.shareSheetCard)
        btnAddReference = view.findViewById(R.id.btnAddReference)
        sheetTitleText = view.findViewById(R.id.sheetTitleText)
        targetImageLabel = view.findViewById(R.id.targetImageLabel)
        referencePreviewContainer = view.findViewById(R.id.referencePreviewContainer)
        referenceImagePreview = view.findViewById(R.id.referenceImagePreview)
        providerModeIcon = view.findViewById(R.id.providerModeIcon)
        promptContainer = view.findViewById(R.id.promptContainer)
        imagePreviewCard = view.findViewById(R.id.imagePreviewCard)
        imagePreview = view.findViewById(R.id.imagePreview)
        metadataText = view.findViewById(R.id.metadataText)
        promptInputLayout = view.findViewById(R.id.promptInputLayout)
        promptEditText = view.findViewById(R.id.promptEditText)
        btnCancelPrompt = view.findViewById(R.id.btnCancelPrompt)
        btnApplyEdit = view.findViewById(R.id.btnApplyEdit)
        loadingContainer = view.findViewById(R.id.loadingContainer)
        progressBar = view.findViewById(R.id.progressBar)
        statusText = view.findViewById(R.id.statusText)
        resultContainer = view.findViewById(R.id.resultContainer)
        editedPreviewCard = view.findViewById(R.id.editedPreviewCard)
        editedPreview = view.findViewById(R.id.editedPreview)
        resultText = view.findViewById(R.id.resultText)
        doneActionsRow = view.findViewById(R.id.doneActionsRow)
        btnViewImage = view.findViewById(R.id.btnViewImage)
        btnOpenFolder = view.findViewById(R.id.btnOpenFolder)
        btnRetry = view.findViewById(R.id.btnRetry)
        btnClose = view.findViewById(R.id.btnClose)

        updateProviderModeIcon(prefs.getUtilityProviderAiTools())
        providerModeIcon.setOnClickListener {
            showProviderInfoBubble(it)
        }

        sheetTitleText.typeface = typeface ?: Typeface.DEFAULT
        sheetTitleText.textSize = 18f * fontScale / 100f
        metadataText.typeface = typeface ?: Typeface.DEFAULT
        metadataText.textSize = 13f * fontScale / 100f
        promptEditText.typeface = typeface ?: Typeface.DEFAULT
        promptEditText.textSize = 16f * fontScale / 100f
        statusText.typeface = typeface ?: Typeface.DEFAULT
        statusText.textSize = 14f * fontScale / 100f

        // Normal multiline text box with Enter inserting a new line
        promptEditText.imeOptions = EditorInfo.IME_ACTION_NONE
        promptEditText.inputType =
            InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        promptEditText.setHorizontallyScrolling(false)
        // Single scroll surface (promptScrollView): let the prompt grow and scroll the
        // metadata off-screen instead of nesting a scrolling EditText inside the ScrollView.
        promptEditText.maxLines = Int.MAX_VALUE


        // Copy shared image + extract thumbnail/metadata immediately on IO thread (non-blocking UI)
        loadJob = lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val file = copySharedImageToTempFile(imageUri) ?: return@withContext null
                cachedImageFile = file
                val meta = ImageEditEngine.extractMetadata(
                    context = this@ImageEditActivity,
                    file = file,
                    sourceUri = imageUri,
                    intentMime = cachedImageMime
                )
                val thumb = decodePreviewBitmap(file)
                meta to thumb
            }
            if (loaded == null) {
                showError("Could not read the shared image. Please try again.", allowRetry = false)
                return@launch
            }
            metadata = loaded.first
            metadataText.text = buildMetadataDisplay(loaded.first)
            if (loaded.second != null) {
                imagePreview.setImageBitmap(loaded.second)
            } else {
                imagePreviewCard.visibility = View.GONE
            }
        }

        promptEditText.doAfterTextChanged {
            if (promptInputLayout.error != null) {
                promptInputLayout.error = null
            }
        }

        val submitPrompt = {
            val instruction = promptEditText.text?.toString()?.trim().orEmpty()
            if (instruction.isBlank()) {
                promptInputLayout.error = "Describe what you want to do"
            } else {
                hideKeyboard(promptEditText)
                runImageEdit(instruction)
            }
        }



        btnCancelPrompt.setOnClickListener { dismissAndFinish() }
        btnApplyEdit.setOnClickListener { submitPrompt() }
        btnAddReference.setOnClickListener {
            hideKeyboard(promptEditText)
            referenceImagePicker.launch("image/*")
        }
        view.findViewById<MaterialButton>(R.id.btnCancelLoading).setOnClickListener { dismissAndFinish() }

        btnViewImage.setOnClickListener {
            val res = lastResult ?: return@setOnClickListener
            openEditedImage(res)
        }

        btnOpenFolder.setOnClickListener {
            val res = lastResult ?: return@setOnClickListener
            val folderPath = resolveFolderFile(res.folderUri)
            openFolderWithSystemChooser(folderPath)
        }

        btnRetry.setOnClickListener {
            resultContainer.visibility = View.GONE
            promptContainer.visibility = View.VISIBLE
            btnAddReference.visibility = View.VISIBLE
            sheetTitleText.text = "Image Edit"
            expandSheet()
            promptEditText.requestFocus()
        }

        btnClose.setOnClickListener { dismissAndFinish() }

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
                loadJob?.cancel()
                activeJob?.cancel()
                if (!isFinishing) finish()
            }
        }

        sheetDialog = dialog
        dialog.show()
    }

    private fun loadReferenceImage(source: Uri) {
        referenceLoadJob?.cancel()
        referenceLoadJob = lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val file = copyImageToTempFile(
                    source = source,
                    prefix = "image_edit_ref",
                    fallbackMime = contentResolver.getType(source)
                ) ?: return@withContext null
                val thumb = decodePreviewBitmap(file)
                if (thumb == null) {
                    file.delete()
                    null
                } else {
                    file to thumb
                }
            }

            if (loaded == null) {
                Toast.makeText(
                    this@ImageEditActivity,
                    "Could not read that reference image. Please try another.",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            val [newFile, newThumb] = loaded
            val oldFile = referenceImageFile
            val oldThumb = referencePreviewBitmap
            referenceImageFile = newFile
            referencePreviewBitmap = newThumb
            referenceImagePreview.setImageBitmap(newThumb)
            referencePreviewContainer.visibility = View.VISIBLE
            targetImageLabel.visibility = View.VISIBLE
            btnAddReference.contentDescription = "Replace reference image"
            expandSheet()

            oldFile?.delete()
            if (oldThumb != null && !oldThumb.isRecycled) oldThumb.recycle()
        }
    }

    private fun buildMetadataDisplay(meta: ImageMetadata): String = buildString {
        appendLine("${meta.shortFormatLabel()} • ${meta.width}×${meta.height} • ${meta.formatSize()}")
        val exifParts = mutableListOf<String>()
        exifParts.add(if (meta.hasExif) "EXIF present" else "No EXIF")
        if (meta.hasGps) exifParts.add("GPS")
        if (!meta.cameraModel.isNullOrBlank()) exifParts.add(meta.cameraModel)
        append(exifParts.joinToString(" • "))
        if (!meta.dateTaken.isNullOrBlank()) {
            append("\n")
            append(meta.dateTaken)
        }
    }

    private fun decodePreviewBitmap(file: File): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > PREVIEW_MAX_DIMENSION_PX) {
                    val scale = PREVIEW_MAX_DIMENSION_PX.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode preview bitmap", e)
            null
        }
    }

    /**
     * Decodes [file] upright via ImageDecoder (matching ImageEditEngine.executePlan),
     * downscales proportionally to fit within [maxDim], and returns a JPEG data URI.
     */
    private fun encodeImageForVision(file: File, maxDim: Int = 1024): String? {
        return try {
            val source = ImageDecoder.createSource(file)
            val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > maxDim) {
                    val scale = maxDim.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            bmp.recycle()
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (e: Exception) {
            Log.w(TAG, "Failed to encode image for vision", e)
            null
        }
    }

    private fun resolveSafFolderUri(): Uri? {
        val uriString = prefs.getSafFolderUri() ?: return null
        val treeUri = uriString.toUri()
        val hasWrite = contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isWritePermission
        }
        return if (hasWrite) treeUri else null
    }

    private fun runImageEdit(instruction: String) {
        val safTreeUri = resolveSafFolderUri()
        if (safTreeUri == null) {
            showError(
                "No writable output folder configured. Open oxproxion → Help (or Tools) and select your Download/oxproxion folder first.",
                allowRetry = false
            )
            return
        }

        val provider = prefs.getUtilityProviderAiTools()
        updateProviderModeIcon(provider)

        promptContainer.visibility = View.GONE
        resultContainer.visibility = View.GONE
        btnAddReference.visibility = View.GONE
        loadingContainer.visibility = View.VISIBLE
        progressBar.visibility = View.VISIBLE
        statusText.text = "Planning edits..."

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            try {
                // Ensure the initial background copy + metadata probe has completed
                loadJob?.join()
                referenceLoadJob?.join()

                val sourceFile = cachedImageFile
                val meta = metadata
                if (sourceFile == null || !sourceFile.exists() || meta == null) {
                    showError("Could not read the shared image. Please try again.", allowRetry = false)
                    return@launch
                }

                val referenceFile = referenceImageFile?.takeIf { it.exists() }
                val [visionDataUri, referenceDataUri] = withContext(Dispatchers.IO) {
                    encodeImageForVision(sourceFile, maxDim = 1024) to
                            referenceFile?.let { encodeImageForVision(it, maxDim = 1024) }
                }

                val aiInput = buildString {
                    appendLine("IMAGE INFO:")
                    appendLine(meta.toPromptContext())
                    appendLine()
                    if (referenceDataUri != null) {
                        appendLine("ATTACHMENTS:")
                        appendLine("Image 1 is the TARGET image to edit. Image 2 is the REFERENCE image for visual/style guidance only.")
                        appendLine()
                    }
                    appendLine("USER REQUEST:")
                    append(instruction)
                }

                val rawPlan = vm.runShareTextAction(
                    input = aiInput,
                    systemPrompt = ImageEditEngine.SYSTEM_PROMPT,
                    maxTokens = 8192,
                    temperature = 0.0,
                    imageDataUri = visionDataUri,
                    referenceImageDataUri = referenceDataUri
                )

                if (rawPlan.isNullOrBlank()) {
                    showError("No response received from AI. Please try again.")
                    return@launch
                }

                val plan = ImageEditEngine.parsePlan(rawPlan)
                val result = withContext(Dispatchers.IO) {
                    ImageEditEngine.executePlan(
                        context = this@ImageEditActivity,
                        sourceFile = sourceFile,
                        metadata = meta,
                        plan = plan,
                        safTreeUri = safTreeUri,
                        onStatus = { status ->
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) statusText.text = status
                            }
                        }
                    )
                }

                lastResult?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                lastResult = result
                showDone(result)
            } catch (e: CancellationException) {
                // Check if it's a timeout, not a real cancellation:
                if (e is TimeoutCancellationException) {
                    showError("Request timed out. The AI model took too long. Try again.", allowRetry = true)
                } else {
                    throw e
                }
            } catch (e: Exception) {
                Log.e(TAG, "Image edit failed", e)
                showError(mapErrorMessage(e))
            }
        }
    }

    private fun showDone(result: ImageEditResult) {
        loadingContainer.visibility = View.GONE
        resultContainer.visibility = View.VISIBLE
        doneActionsRow.visibility = View.VISIBLE
        btnRetry.visibility = View.GONE
        sheetTitleText.text = "All Done!"

        val preview = result.previewBitmap
        if (preview != null && !preview.isRecycled) {
            displayedResultBitmap?.let { if (it !== preview && !it.isRecycled) it.recycle() }
            val toShow = if (preview.hasAlpha()) compositeOverCheckerboard(preview) else preview
            displayedResultBitmap = toShow
            editedPreview.setImageBitmap(toShow)
            editedPreviewCard.visibility = View.VISIBLE
        } else {
            editedPreviewCard.visibility = View.GONE
        }

        val qualityPart = result.qualityUsed?.let { " (Q$it)" }.orEmpty()
        val stepsText = if (result.appliedSteps.isEmpty()) {
            "Re-encoded / metadata update only"
        } else {
            result.appliedSteps.joinToString(" → ")
        }

        val summaryMd = buildString {
            appendLine("**Saved:** `${result.fileName}`")
            appendLine()
            appendLine("- **Size:** ${result.originalWidth}×${result.originalHeight} → **${result.outputWidth}×${result.outputHeight}**")
            appendLine("- **Format:** ${result.formatLabel}$qualityPart")
            appendLine("- **File size:** ${ImageEditEngine.formatBytes(result.originalBytes)} → **${ImageEditEngine.formatBytes(result.outputBytes)}**")
            appendLine("- **Metadata:** ${result.exifStatus}")
            appendLine("- **Edits:** $stepsText")
        }

        resultText.setTextColor(customUserTextColor ?: resolveTextColorPrimary(resultText.context))
        resultText.typeface = typeface ?: Typeface.DEFAULT
        resultText.textSize = 15f * fontScale / 100f
        markwon.setMarkdown(resultText, summaryMd)

        expandSheet()
    }

    /** Composites a transparent preview over a subtle checkerboard so rounded corners/alpha are clearly visible. */
    private fun compositeOverCheckerboard(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val tile = (max(w, h) / 24).coerceIn(8, 20)
        val lightPaint = Paint().apply { color = Color.rgb(225, 225, 225) }
        val darkPaint = Paint().apply { color = Color.rgb(185, 185, 185) }
        var y = 0
        var row = 0
        while (y < h) {
            var x = 0
            var col = 0
            while (x < w) {
                val p = if ((row + col) and 1 == 0) lightPaint else darkPaint
                canvas.drawRect(
                    x.toFloat(),
                    y.toFloat(),
                    (x + tile).coerceAtMost(w).toFloat(),
                    (y + tile).coerceAtMost(h).toFloat(),
                    p
                )
                x += tile
                col++
            }
            y += tile
            row++
        }
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun showError(message: String, allowRetry: Boolean = true) {
        promptContainer.visibility = View.GONE
        loadingContainer.visibility = View.GONE
        resultContainer.visibility = View.VISIBLE
        editedPreviewCard.visibility = View.GONE
        doneActionsRow.visibility = View.GONE
        btnRetry.visibility = if (allowRetry && cachedImageFile != null) View.VISIBLE else View.GONE
        btnAddReference.visibility = if (btnRetry.isVisible) View.VISIBLE else View.GONE

        resultText.text = message
        resultText.setTextColor("#FF6B6B".toColorInt())
        resultText.typeface = typeface ?: Typeface.DEFAULT
        resultText.textSize = 15f * fontScale / 100f

        expandSheet()
    }

    private fun openEditedImage(result: ImageEditResult) {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(result.savedUri, result.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(viewIntent)
            dismissAndFinish()
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open this file.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveFolderFile(folderUri: Uri): File {
        try {
            val docId = DocumentsContract.getDocumentId(folderUri)
            if (docId.startsWith("primary:")) {
                val rel = docId.removePrefix("primary:").trimStart('/')
                if (rel.isNotEmpty()) {
                    return File(Environment.getExternalStorageDirectory(), rel)
                }
            }
        } catch (_: Exception) {
            // Fall back to default Download/oxproxion
        }
        return File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "oxproxion"
        )
    }

    private fun openFolderWithSystemChooser(
        folderPath: File,
        title: String = "Open with File Manager"
    ) {
        if (!folderPath.exists()) folderPath.mkdirs()

        // Disable StrictMode check for file:// URI
        try {
            StrictMode::class.java
                .getMethod("disableDeathOnFileUriExposure")
                .invoke(null)
        } catch (_: Exception) {
        }

        val context = this
        val pm = context.packageManager

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType("file://${folderPath.absolutePath}".toUri(), "resource/folder")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        // 1. Get all apps that can handle the resource/folder intent
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

        val systemFilesPackages = setOf(
            "com.android.documentsui",
            "com.google.android.documentsui"
        )

        // 2. Exclude apps that don't declare MANAGE_EXTERNAL_STORAGE (always keep system Files)
        val toExclude = activities.filter { resolveInfo ->
            val pkg = resolveInfo.activityInfo.packageName
            if (pkg in systemFilesPackages) return@filter false

            try {
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                }
                val perms = pkgInfo.requestedPermissions ?: emptyArray()
                !perms.contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
            } catch (_: Exception) {
                true // can't read → exclude to be safe
            }
        }.map {
            ComponentName(it.activityInfo.packageName, it.activityInfo.name)
        }.toTypedArray()

        // 3. Build a separate intent for the system Files app (if not already in the list)
        val systemFilesAlreadyIncluded = activities.any {
            it.activityInfo.packageName in systemFilesPackages
        }

        val extraIntents = mutableListOf<Intent>()
        if (!systemFilesAlreadyIncluded) {
            val rootPath = Environment.getExternalStorageDirectory().absolutePath
            val relativePath = folderPath.absolutePath
                .removePrefix(rootPath)
                .trimStart('/')

            val docUri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:$relativePath"
            )
            val systemFilesIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val systemMatches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    systemFilesIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(systemFilesIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }

            val systemFilesMatch = systemMatches.firstOrNull {
                it.activityInfo.packageName in systemFilesPackages
            }
            if (systemFilesMatch != null) {
                systemFilesIntent.setClassName(
                    systemFilesMatch.activityInfo.packageName,
                    systemFilesMatch.activityInfo.name
                )
                extraIntents.add(systemFilesIntent)
            }
        }

        // 4. Build and launch chooser
        val chooser = Intent.createChooser(intent, title).apply {
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, toExclude)
            if (extraIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
            }
        }

        try {
            startActivity(chooser)
            dismissAndFinish()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No file manager found", Toast.LENGTH_SHORT).show()
        }
    }

    /*
    private fun openOutputFolder(result: ImageEditResult) {
        val docIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(result.folderUri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(docIntent)
            dismissAndFinish()
            return
        } catch (_: Exception) {
            // Fall through to generic folder viewer
        }

        val fallbackIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(result.folderUri, "resource/folder")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(fallbackIntent)
            dismissAndFinish()
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Saved to Download/oxproxion/${result.fileName}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    */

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
            msg.contains("valid edit plan", ignoreCase = true) ->
                "The AI didn't return a valid edit plan. Try rephrasing your request more simply."
            msg.contains("SAF folder", ignoreCase = true) ||
                    msg.contains("Write permission", ignoreCase = true) -> msg
            msg.contains("LAN endpoint not configured", ignoreCase = true) ->
                "LAN endpoint is not configured. Open the app and configure it in Settings → LAN Settings."
            msg.contains("No LAN utility model configured", ignoreCase = true) ->
                "No LAN utility model configured. Open the app and set one in Settings → AI Behavior."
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
            else -> "Could not edit image: ${msg.ifBlank { "Unknown error" }}"
        }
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
        loadJob?.cancel()
        activeJob?.cancel()
        sheetDialog?.dismiss()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        activeJob?.cancel()
        referenceLoadJob?.cancel()
        sheetDialog?.setOnDismissListener(null)
        sheetDialog?.dismiss()
        sheetDialog = null
        displayedResultBitmap?.let { if (!it.isRecycled) it.recycle() }
        displayedResultBitmap = null
        lastResult?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        lastResult = null
        cachedImageFile?.delete()
        cachedImageFile = null
        referenceImageFile?.delete()
        referenceImageFile = null
        referencePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        referencePreviewBitmap = null

        super.onDestroy()
    }
}
