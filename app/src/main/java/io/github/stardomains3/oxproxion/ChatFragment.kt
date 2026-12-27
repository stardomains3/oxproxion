package io.github.stardomains3.oxproxion

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Color.luminance
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.media.AudioManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StrictMode
import android.print.PrintManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.RelativeSizeSpan
import android.text.util.Linkify
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isEmpty
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.LinkResolverDef
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.MarkwonVisitor
import io.noties.markwon.SoftBreakAddsNewLinePlugin
import io.noties.markwon.core.CoreProps
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableRowSpan
import io.noties.markwon.ext.tables.TableTheme
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.coil.CoilImagesPlugin
import io.noties.markwon.linkify.LinkifyPlugin
import io.noties.markwon.movement.MovementMethodPlugin
import io.noties.markwon.simple.ext.SimpleExtPlugin
import io.noties.markwon.syntax.Prism4jThemeDarkula
import io.noties.markwon.syntax.SyntaxHighlightPlugin
import io.noties.prism4j.Prism4j
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.CustomBlock
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.Text
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

interface OnKeyboardShortcutListener {
    fun handleKeyDown(keyCode: Int, event: KeyEvent?): Boolean
}

class ChatFragment : Fragment(R.layout.fragment_chat), OnKeyboardShortcutListener {
    // private var isFontUpdate = false
    companion object {
        // private const val READER_DIM_ALPHA = 0.35f
        const val UI_REQUEST_KEY = "chat_ui_request"
        private const val MAX_ATTACHED_IMAGES = 8
        private const val MAX_TOTAL_IMAGE_BYTES = 36_000_000
    }

    private var pendingReaderMode = false
    private var centerRetryJob: Job? = null
    private lateinit var dockHandleContainer: FrameLayout
    private var isDockHidden = false
    private var menuClosedByTouch = false
    private var isReadingMode = false
    private var readerFocusPosition: Int? = null
    private var readerDismissTouchListener: RecyclerView.SimpleOnItemTouchListener? = null

    private var originalRvPaddingTop = -1
    private var toolApprovalDialog: AlertDialog? = null
    private var sudoPasswordDialog: AlertDialog? = null
    private var sawAwaitingResponse: Boolean = false
    private lateinit var wgTunnelUpButton: MaterialButton
    private lateinit var wgTunnelDownButton: MaterialButton


    private var originalRvPaddingBottom = -1

    private lateinit var fullReaderButton: MaterialButton

    // private var dimmingActive = false
    private lateinit var speechLauncher: ActivityResultLauncher<Intent>
    private lateinit var textToSpeech: TextToSpeech
    private lateinit var floatingTranscribeButton: MaterialButton
    private var isSpeaking = false
    private var isInputExpanded = false
    private var isShare = false
    private lateinit var pttButton: MaterialButton
    private var fromPtt = false

    private lateinit var chatFrameView: FrameLayout

    private var currentSpeakingPosition = -1
    private lateinit var settingsButton: MaterialButton
    private lateinit var homeButton: MaterialButton
    private var recordStartMs = 0L
    private lateinit var presetsButton: MaterialButton
    private lateinit var presetsButton2: MaterialButton
    private lateinit var attachmentButton: MaterialButton
    private lateinit var topSettingsButton: MaterialButton

    //private lateinit var readingKeyboardButton: MaterialButton
    private lateinit var topPresetsButton: MaterialButton
    private lateinit var extendedTopBarContainer: LinearLayout

    private lateinit var topReasoningButton: MaterialButton
    private lateinit var topWebSearchButton: MaterialButton

    // private lateinit var topConvoButton: MaterialButton
    private lateinit var topToolsButton: MaterialButton

    data class PendingImage(
        val uri: Uri?,
        val bytes: ByteArray,
        val mime: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as PendingImage

            if (uri != other.uri) return false
            if (!bytes.contentEquals(other.bytes)) return false
            if (mime != other.mime) return false

            return true
        }

        override fun hashCode(): Int {
            var result = uri?.hashCode() ?: 0
            result = 31 * result + bytes.contentHashCode()
            result = 31 * result + mime.hashCode()
            return result
        }
    }

    private val selectedImages = mutableListOf<PendingImage>()
    private var multiPreviewScrollView: HorizontalScrollView? = null
    private var multiPreviewRow: LinearLayout? = null
    private lateinit var audioPicker: ActivityResultLauncher<Array<String>>
    private var selectedAudioBytes: ByteArray? = null
    private var selectedAudioFormat: String? = null
    private var doVolScroll: Boolean = false

    private var pttRestIconPx: Int = 0
    private var fromWater: Boolean = false
    private lateinit var plusButton: MaterialButton
    private lateinit var btnDecreaseFont: MaterialButton
    private lateinit var btnIncreaseFont: MaterialButton
    private lateinit var btnDoneFont: MaterialButton
    private lateinit var genButton: MaterialButton
    private lateinit var saveMarkdownFileButton: MaterialButton
    private lateinit var saveEpubButton: MaterialButton
    private lateinit var saveHtmlButton: MaterialButton
    private lateinit var printButton: MaterialButton
    private var originalSendIcon: Drawable? = null
    private lateinit var webSearchButton: MaterialButton
    private lateinit var toolsButton: MaterialButton
    private val viewModel: ChatViewModel by activityViewModels()
    private lateinit var modelNameTextView: TextView
    private lateinit var chatRecyclerView: RecyclerView
    private lateinit var chatEditText: EditText
    private lateinit var extBG: LinearLayout
    private lateinit var fontSizeControlsContainer: LinearLayout
    private lateinit var sendChatButton: MaterialButton
    private lateinit var resetChatButton: MaterialButton
    private lateinit var utilityButton: MaterialButton
    private lateinit var clearButton: MaterialButton
    private lateinit var speechButton: MaterialButton
    private lateinit var scrollToTopButton: MaterialButton
    private lateinit var scrollToBottomButton: MaterialButton

    private lateinit var saveChatButton: MaterialButton
    private lateinit var openSavedChatsButton: MaterialButton
    private lateinit var copyChatButton: MaterialButton
    private lateinit var buttonsRow2: LinearLayout
    private lateinit var chatInputContainer: LinearLayout
    private lateinit var expandedButtonContainer: LinearLayout
    private lateinit var tempCopyButton: MaterialButton
    private lateinit var leftButtonContainer: LinearLayout
    private lateinit var rightButtonContainer: LinearLayout
    private lateinit var menuButton: MaterialButton
    private lateinit var collapseAllButton: MaterialButton
    private lateinit var searchChatButton: MaterialButton
    private lateinit var searchBarContainer: LinearLayout
    private lateinit var searchQueryEditText: EditText
    private lateinit var searchMatchCountTextView: TextView
    private lateinit var searchPrevButton: MaterialButton
    private lateinit var searchNextButton: MaterialButton
    private lateinit var searchCloseButton: MaterialButton
    private var isSearchActive = false
    private var searchMatches: List<ChatAdapter.SearchMatch> = emptyList()
    private var currentSearchMatchIndex = -1
    private var currentSearchQuery = ""
    private var searchDebounceJob: Job? = null
    private lateinit var closeMenuButton: MaterialButton

    private lateinit var magicCorrectButton: MaterialButton
    private lateinit var chatMemoryMenuButton: MaterialButton

    private lateinit var backcopyButton: MaterialButton
    private lateinit var backButton: MaterialButton
    private lateinit var progressBar: View
    private lateinit var pdfChatButton: MaterialButton
    private lateinit var systemMessageButton: MaterialButton
    private lateinit var topBarLayout: ConstraintLayout
    private lateinit var reasoningButton: MaterialButton
    private var ttsAvailable = true
    private lateinit var dateFmt: SimpleDateFormat
    private lateinit var timeFmt: SimpleDateFormat
    private lateinit var datetimeFmt: SimpleDateFormat
    private lateinit var humanFmt: SimpleDateFormat

    private lateinit var buttonsContainer: LinearLayout
    private lateinit var chatAdapter: ChatAdapter
    private lateinit var markwon: Markwon
    private lateinit var pdfGenerator: PdfGenerator
    private lateinit var sharedPreferencesHelper: SharedPreferencesHelper
    private lateinit var attachmentPreviewContainer: View
    private lateinit var previewImageView: ImageView
    private lateinit var centerWatermarkIcon: ImageView
    private lateinit var removeAttachmentButton: ImageButton

    private lateinit var headerContainer: LinearLayout
    private var overlayView: View? = null
    private var tempCopyHideJob: Job? = null
    private lateinit var permissionLauncher: ActivityResultLauncher<String>
    private lateinit var cameraLauncher: ActivityResultLauncher<Intent>
    private var currentCameraUri: Uri? = null
    private lateinit var cameraPermissionLauncher: ActivityResultLauncher<String>
    private lateinit var localNetworkPermissionLauncher: ActivityResultLauncher<String>
    private lateinit var locationPermissionLauncher: ActivityResultLauncher<String>
    private lateinit var notificationPolicyLauncher: ActivityResultLauncher<Intent>
    private var readerLayoutListener: View.OnLayoutChangeListener? = null
    private var lastCenteredRvH = -1
    private var lastCenteredItemH = -1
    private var lastCenteredPos = -1
    private lateinit var imagePicker: ActivityResultLauncher<Intent>  // Renamed for clarity (gallery picker)
    private lateinit var folderPickerLauncher: ActivityResultLauncher<Uri?>
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var pdfPicker: ActivityResultLauncher<Array<String>>
    private val currentTempImageFiles = mutableListOf<File>()  // Tracks PDF PNG temp files

    data class AttachedFile(
        val fileName: String,
        val content: String,
        val size: Long
    )

    private var isScrollersEnabled = false     // 🔥 Cache → NO prefs/VM in onScroll
    private var isScrollProgressEnabled = false
    private lateinit var chatInputRow: LinearLayout

    private var lastContentLength = 0
    private var hasScrolled = false
    private var iconAnimator: ValueAnimator? = null
    private var imeSeenSinceExpand = false
    private var mediaRecorder: MediaRecorder? = null
    private var voiceRecordFile: File? = null
    private var isRecording = false
    private lateinit var textFilePicker: ActivityResultLauncher<String>
    private val pendingFiles = mutableListOf<AttachedFile>()
    private val MAX_FILE_SIZE = 3 * 1024 * 1024 // 3MB total
    private val MAX_SINGLE_FILE_SIZE = 1024 * 1024 // 1MB per file

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        sharedPreferencesHelper = SharedPreferencesHelper(requireContext())
        speechLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    val data = result.data
                    val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    if (!results.isNullOrEmpty()) {
                        val recognizedText = results[0]
                        chatEditText.setText(recognizedText)
                        chatEditText.setSelection(chatEditText.text.length)
                        if (sharedPreferencesHelper.getConversationModeEnabled()) {
                            sendChatButton.performClick()
                        }

                        //   updateButtonVisibility()  // Update your buttons
                    }
                }
            }
        permissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
                if (isGranted) {
                    startSpeechRecognition()  // Auto-start after grant
                } else {
                    Toast.makeText(
                        requireContext(),
                        "Microphone permission needed for voice input",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        cameraPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
                if (isGranted) {
                    launchCamera()
                } else {
                    Toast.makeText(
                        requireContext(),
                        "Camera permission needed to take photo",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        localNetworkPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            if (isGranted) {
                Toast.makeText(requireContext(), "Local Network access granted", Toast.LENGTH_SHORT)
                    .show()
                // Optional: Auto-trigger send or model connection if you interrupted it
            } else {
                Toast.makeText(
                    requireContext(),
                    "Local Network permission is required to talk to local LLMs",
                    Toast.LENGTH_LONG
                ).show()
                // Optional: Revert model selection to a cloud model
            }
        }
        locationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            if (!isGranted) {
                Toast.makeText(
                    requireContext(),
                    "Location permission is required for this tool",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        notificationPolicyLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            // You could re-check the permission here and update the UI if necessary,
            // but usually, the user just grants it in Settings and comes back.
        }

        cameraLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val imageUri = currentCameraUri ?: run {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        result.data?.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        result.data?.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
                    }
                } ?: result.data?.data  // Fallbacks

                if (result.resultCode == Activity.RESULT_OK && imageUri != null) {
                    try {
                        // Read raw bytes first (fresh stream, one-time read)
                        val rawBytes = requireContext().contentResolver.openInputStream(imageUri)
                            ?.use { stream ->
                                stream.readBytes()
                            } ?: run {
                            Toast.makeText(
                                requireContext(),
                                "Failed to read image",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@registerForActivityResult
                        }

                        if (rawBytes.size > 12_000_000) {
                            Toast.makeText(
                                requireContext(),
                                "Image too large (max 12MB)",
                                Toast.LENGTH_SHORT
                            ).show()
                            requireContext().contentResolver.delete(imageUri, null, null)
                            return@registerForActivityResult
                        }

                        if (addPendingImage(imageUri, rawBytes, "image/jpeg")) {
                            Toast.makeText(
                                requireContext(),
                                "Photo saved to gallery",
                                Toast.LENGTH_SHORT
                            ).show()
                        }

                        // Notify for gallery refresh
                        requireContext().contentResolver.notifyChange(imageUri, null)
                    } catch (e: Exception) {
                        //   Log.e("ChatFragment", "Error processing photo: ${e.message}", e)
                        Toast.makeText(
                            requireContext(),
                            "Failed to process photo",
                            Toast.LENGTH_SHORT
                        ).show()
                        requireContext().contentResolver.delete(imageUri, null, null)
                    }
                } else {
                    // Cancel or error
                    Toast.makeText(
                        requireContext(),
                        if (result.resultCode == Activity.RESULT_CANCELED) "Capture canceled" else "Capture failed",
                        Toast.LENGTH_SHORT
                    ).show()
                    imageUri?.let { uri ->
                        requireContext().contentResolver.delete(
                            uri,
                            null,
                            null
                        )  // Clean up placeholder
                    }
                }
                currentCameraUri = null  // Always reset after callback
            }

        folderPickerLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                // Take persistable permissions so it survives app restarts
                val takeFlags: Int =
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                requireContext().contentResolver.takePersistableUriPermission(uri, takeFlags)

                // Save via your helper
                sharedPreferencesHelper.saveSafFolderUri(uri.toString())

                Toast.makeText(
                    requireContext(),
                    "Folder access granted! You can now use file tools.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        audioPicker =
            registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                uri?.let { processAudioUri(it) }
            }
        imagePicker =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    val data = result.data ?: return@registerForActivityResult
                    val uris = mutableListOf<Uri>()
                    val clipData = data.clipData
                    if (clipData != null) {
                        for (i in 0 until clipData.itemCount) {
                            clipData.getItemAt(i)?.uri?.let { uris.add(it) }
                        }
                    } else {
                        data.data?.let { uris.add(it) }
                    }

                    for (u in uris) {
                        if (selectedImages.size >= MAX_ATTACHED_IMAGES) {
                            Toast.makeText(
                                requireContext(),
                                "Maximum $MAX_ATTACHED_IMAGES images allowed",
                                Toast.LENGTH_SHORT
                            ).show()
                            break
                        }
                        try {
                            requireContext().contentResolver.openInputStream(u)?.use { stream ->
                                val bytes = stream.readBytes()
                                if (bytes.size > 12_000_000) {
                                    Toast.makeText(
                                        requireContext(),
                                        "Image too large (max 12MB)",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@use
                                }
                                val mime = requireContext().contentResolver.getType(u)
                                when (mime) {
                                    "image/jpeg", "image/png", "image/webp", "image/gif" -> {
                                        // Valid MIME type - proceed
                                    }

                                    else -> {
                                        Toast.makeText(
                                            requireContext(),
                                            "Unsupported image format",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@use
                                    }
                                }

                                // Make URI persistent (no copy/save)
                                try {
                                    val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    requireContext().contentResolver.takePersistableUriPermission(
                                        u,
                                        takeFlags
                                    )
                                } catch (_: SecurityException) {
                                    // Photo Picker URIs are temporary; Coil/base64 handles display
                                }

                                addPendingImage(u, bytes, mime)
                            }
                        } catch (e: Exception) {
                            Toast.makeText(
                                requireContext(),
                                "Failed to read image: ${e.message}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        pdfPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { processPdfUri(it) }  // Null-safe: Call if non-null
        }
        textFilePicker =
            registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
                if (uris.isNotEmpty()) {
                    // Process each URI (with size/MIME checks via processTextFile)
                    var successCount = 0
                    var errorCount = 0
                    uris.forEach { uri ->
                        processTextFile(uri)  // Your updated function—handles one at a time
                        // Note: Since processTextFile is async, we don't await here; toasts/UI update inside it
                        // For batch feedback, you could collect results, but simple loop + toasts work fine
                    }
                    // Optional: Single toast after all (but since async, use a counter or LiveData)

                    //  Toast.makeText(requireContext(), "${uris.size} files processed", Toast.LENGTH_SHORT).show()
                }
            }
        // --- Initialize Views from fragment_chat.xml ---
        pdfChatButton = view.findViewById(R.id.pdfChatButton)
        systemMessageButton = view.findViewById(R.id.systemMessageButton)
        floatingTranscribeButton = view.findViewById(R.id.floatingTranscribeButton)
        reasoningButton = view.findViewById(R.id.reasoningButton)
        chatInputRow = view.findViewById(R.id.chatInputRow)
        webSearchButton = view.findViewById(R.id.webSearchButton)
        toolsButton = view.findViewById(R.id.toolsButton)
        scrollToBottomButton = view.findViewById(R.id.scrollToBottomButton)
        scrollToTopButton = view.findViewById(R.id.scrollToTopButton)
        clearButton = view.findViewById(R.id.clearButton)
        utilityButton = view.findViewById(R.id.utilityButton)
        // readingKeyboardButton = view.findViewById(R.id.readingKeyboardButton)
        speechButton = view.findViewById(R.id.speechButton)
        chatRecyclerView = view.findViewById(R.id.chatRecyclerView)
        chatEditText = view.findViewById(R.id.chatEditText)
        sendChatButton = view.findViewById(R.id.sendChatButton)
        extBG = view.findViewById(R.id.extBG)
        topBarLayout = view.findViewById(R.id.topBarLayout)

        fontSizeControlsContainer = view.findViewById(R.id.fontSizeControlsContainer)
        originalSendIcon = sendChatButton.icon
        resetChatButton = view.findViewById(R.id.resetChatButton)
        saveChatButton = view.findViewById(R.id.saveChatButton)
        openSavedChatsButton = view.findViewById(R.id.openSavedChatsButton)
        copyChatButton = view.findViewById(R.id.copyChatButton)
        saveMarkdownFileButton = view.findViewById(R.id.saveMarkdownFileButton)
        saveEpubButton = view.findViewById(R.id.saveEpubButton)
        saveHtmlButton = view.findViewById(R.id.saveHtmlButton)
        printButton = view.findViewById(R.id.printButton)
        buttonsRow2 = view.findViewById(R.id.buttonsRow2)
        chatInputContainer = view.findViewById(R.id.chatInputContainer)
        expandedButtonContainer = view.findViewById(R.id.expandedButtonContainer)
        tempCopyButton = view.findViewById(R.id.tempCopyButton)
        leftButtonContainer = view.findViewById(R.id.leftButtonContainer)
        rightButtonContainer = view.findViewById(R.id.rightButtonContainer)
        extendedTopBarContainer = view.findViewById(R.id.extendedTopBarContainer)
        topReasoningButton = view.findViewById(R.id.topReasoningButton)
        topWebSearchButton = view.findViewById(R.id.topWebSearchButton)
        //topConvoButton = view.findViewById(R.id.topConvoButton)
        topToolsButton = view.findViewById(R.id.topToolsButton)

        topPresetsButton = view.findViewById(R.id.topPresetsButton)
        topSettingsButton = view.findViewById(R.id.topSettingsButton)
        wgTunnelUpButton = view.findViewById(R.id.wgTunnelUpButton)
        wgTunnelDownButton = view.findViewById(R.id.wgTunnelDownButton)
        fullReaderButton = view.findViewById(R.id.fullReaderButton)
        menuButton = view.findViewById(R.id.menuButton)
        closeMenuButton = view.findViewById(R.id.closeMenuButton)
        collapseAllButton = view.findViewById(R.id.collapseAllButton)
        searchChatButton = view.findViewById(R.id.searchChatButton)
        searchBarContainer = view.findViewById(R.id.searchBarContainer)
        searchQueryEditText = view.findViewById(R.id.searchQueryEditText)
        searchMatchCountTextView = view.findViewById(R.id.searchMatchCountTextView)
        searchPrevButton = view.findViewById(R.id.searchPrevButton)
        searchNextButton = view.findViewById(R.id.searchNextButton)
        searchCloseButton = view.findViewById(R.id.searchCloseButton)
        magicCorrectButton = view.findViewById(R.id.magicCorrectButton)
        chatMemoryMenuButton = view.findViewById(R.id.chatMemoryMenuButton)
        chatMemoryMenuButton.isVisible = true
        updateChatMemoryButtonText()
        backcopyButton = view.findViewById(R.id.backcopyButton)
        homeButton = view.findViewById(R.id.homeButton)
        backButton = view.findViewById(R.id.backButton)
        progressBar = view.findViewById(R.id.progressBar)
        progressBar.pivotX = 0f
        chatFrameView = view.findViewById(R.id.chatFrameView)
        attachmentButton = view.findViewById(R.id.attachmentButton)
        buttonsContainer = view.findViewById(R.id.buttonsContainer)
        modelNameTextView = view.findViewById(R.id.modelNameTextView)
        attachmentPreviewContainer = view.findViewById(R.id.attachmentPreviewContainer)
        previewImageView = view.findViewById(R.id.previewImageView)
        centerWatermarkIcon = view.findViewById(R.id.centerWatermarkIcon)
        if (!sharedPreferencesHelper.isWatermarkIconVisible()) {
            centerWatermarkIcon.visibility = View.GONE
            centerWatermarkIcon.isClickable = false
        }
        removeAttachmentButton = view.findViewById(R.id.removeAttachmentButton)
        headerContainer = view.findViewById(R.id.headerContainer)
        settingsButton = view.findViewById(R.id.settingsButton)
        presetsButton = view.findViewById(R.id.presetsButton)
        presetsButton2 = view.findViewById(R.id.presetsButton2)
        // AMOLED: swap input/topbar backgrounds (drawables can't follow the theme overlay)
        val effectiveDark = when (sharedPreferencesHelper.getThemeMode()) {
            SharedPreferencesHelper.THEME_DARK -> true
            SharedPreferencesHelper.THEME_LIGHT -> false
            else -> (resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        val amoledBg = effectiveDark && sharedPreferencesHelper.isAmoledModeEnabled()
        chatInputContainer.setBackgroundResource(
            if (amoledBg) R.drawable.bg_rounded_lin_blacker else R.drawable.bg_rounded_lin
        )
        searchBarContainer.setBackgroundResource(
            if (amoledBg) R.drawable.bg_rounded_lin_blacker else R.drawable.bg_rounded_lin
        )
        /*headerContainer.setBackgroundResource(
            if (amoledBg) R.drawable.bg_rounded_frameamoled else R.drawable.bg_rounded_frame
        )*/

        if (amoledBg) {
            // Sets the background to solid black
            buttonsRow2.setBackgroundColor("#000000".toColorInt())
            headerContainer.setBackgroundResource(R.drawable.rounded_no_topbar)
        } else {
            // Sets the background to your XML drawable resource
            buttonsRow2.setBackgroundResource(R.drawable.bg_charcoal_rounded)
            headerContainer.setBackgroundResource(R.drawable.rounded_dialog_bg)
        }
        val colorRes = if (amoledBg || sharedPreferencesHelper.getThemeMode() == SharedPreferencesHelper.THEME_LIGHT) {
            R.color.button_background_col_amoled
        } else {
            R.color.send_colors
        }

        sendChatButton.backgroundTintList = ContextCompat.getColorStateList(requireContext(), colorRes)
        //applyHeaderButtonStrokes(amoledBg)
        topBarLayout.setBackgroundResource(
            if (amoledBg) R.drawable.bg_rounded_lin_blacker else R.drawable.bg_rounded_lin
        )
        textToSpeech = TextToSpeech(requireContext()) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId?.startsWith("TTS_SAVE_") == true) {
                            val parts = utteranceId.split("_")
                            if (parts.size == 4 && parts[0] == "TTS" && parts[1] == "SAVE") {
                                val timestamp = parts[2].toLongOrNull() ?: return
                                val position = parts[3].toIntOrNull() ?: return
                                val context = requireContext()
                                val tempFile = File(context.cacheDir, "temp_tts_${timestamp}.wav")
                                val fileName = "TTS_${timestamp}_msg${position}.wav"

                                // 🎯 COROUTINES: IO → Main (Structured, Cancellable, No Thread Leaks!)
                                lifecycleScope.launch(Dispatchers.IO) {  // 🔧 BACKGROUND I/O
                                    var success = false
                                    try {
                                        // 🔍 File ready (onDone guarantees!)
                                        if (!tempFile.exists() || tempFile.length() == 0L) {
                                            throw Exception("TTS file empty (0 bytes)")
                                        }

                                        // 🎯 MediaStore Downloads (NO PERMISSIONS)
                                        val contentValues = ContentValues().apply {
                                            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                                            put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                                            //  put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                                            put(
                                                MediaStore.MediaColumns.RELATIVE_PATH,
                                                "${Environment.DIRECTORY_DOWNLOADS}/oxproxion"
                                            )
                                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                                        }

                                        val resolver = context.contentResolver
                                        val uri = resolver.insert(
                                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                            contentValues
                                        )
                                            ?: throw Exception("Failed to create MediaStore URI")

                                        resolver.openOutputStream(uri)?.use { outputStream ->
                                            tempFile.inputStream().use { inputStream ->
                                                inputStream.copyTo(outputStream)
                                            }
                                        } ?: throw Exception("Failed to open OutputStream")

                                        // ✅ Complete
                                        contentValues.clear()
                                        contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                                        resolver.update(uri, contentValues, null, null)

                                        success = true
                                        //   Log.d("TTS", "✅ Coroutines MediaStore save: $fileName (${tempFile.length()} bytes)")

                                    } catch (e: Exception) {
                                        //    Log.e("TTS", "Coroutines save failed", e)
                                    } finally {
                                        // 🧹 Cleanup
                                        tempFile.delete()
                                    }

                                    // 🎯 MAIN THREAD TOAST (Auto-switched!)
                                    withContext(Dispatchers.Main) {
                                        if (success) {
                                            val rootView = view   // nullable — safe if fragment view is gone
                                            if (rootView != null) {
                                                Snackbar.make(rootView, "✅ Saved to Downloads: $fileName", Snackbar.LENGTH_LONG)
                                                    .setAction("Open Folder") {
                                                        if (isAdded) {
                                                            val folderPath = File(
                                                                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                                                "oxproxion"
                                                            )
                                                            openFolderWithSystemChooser(folderPath)
                                                        }
                                                    }
                                                    .show()
                                            } else {
                                                // Fragment view destroyed — fall back to plain Toast
                                                Toast.makeText(context, "✅ Saved to Downloads: $fileName", Toast.LENGTH_LONG).show()
                                            }
                                        } else {
                                            Toast.makeText(context, "❌ Save failed", Toast.LENGTH_LONG).show()
                                        }
                                    }

                                }
                            }
                        } else {
                            requireActivity().runOnUiThread { onSpeechFinished() }  // Run on main thread
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId?.startsWith("TTS_SAVE_") == true) {
                            Toast.makeText(
                                requireContext(),
                                "❌ TTS synthesis error",
                                Toast.LENGTH_SHORT
                            ).show()
                            //Log.e("TTS", "TTS error for: $utteranceId")
                        } else {
                            requireActivity().runOnUiThread {
                                Toast.makeText(
                                    requireContext(),
                                    "TTS error: Check TTS settings or engine",
                                    Toast.LENGTH_SHORT
                                ).show()
                                onSpeechFinished()
                            }
                        }
                    }
                })
                ttsAvailable = true
            } else {
                Toast.makeText(requireContext(), "TTS failed", Toast.LENGTH_SHORT).show()
                ttsAvailable = false
            }
        }
        markwon = buildMarkwon()
        // 🔥 Cache formatters (init once)
        dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        datetimeFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        humanFmt = SimpleDateFormat("MMMM d, yyyy 'at' h:mm a", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        setupRecyclerView()
        applyAutoHideTopBar()
        // In onViewCreated(), after initializing chatEditText and before setupClickListeners()
        chatEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (headerContainer.isVisible && count > 0) { // Hide on first character input (touch on key)
                    hideMenu()
                    // Optional: chatEditText.removeTextChangedListener(this) // Remove after first hide
                }
            }

            override fun afterTextChanged(s: android.text.Editable?) {
                updateButtonVisibility()
                magicCorrectButton.isVisible = !s.isNullOrEmpty()
                updateMenuRowVisibilities()
            }
        })
        pdfGenerator = PdfGenerator(requireContext())
        plusButton = view.findViewById(R.id.plusButton)
        btnDecreaseFont = view.findViewById(R.id.btnDecreaseFont)
        btnIncreaseFont = view.findViewById(R.id.btnIncreaseFont)
        btnDoneFont = view.findViewById(R.id.btnDoneFont)
        genButton = view.findViewById(R.id.genButton)
        setupClickListeners()
        setupSearchBar()

        setupPlusButtonListener()
        setupTextFilePicker()
        updateSystemMessageButtonState()
        updateInitialUI()
        val rootView = view as FrameLayout
        overlayView = View(requireContext()).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            elevation = 9f   // above floatingTranscribeButton (8dp) so it dims too
            setBackgroundColor(Color.argb(204, 0, 0, 0))   // same 0.8 black you had

            setOnTouchListener { _, event ->
                if (event.actionMasked != MotionEvent.ACTION_DOWN) return@setOnTouchListener false
                if (!headerContainer.isVisible) return@setOnTouchListener false

                val x = event.rawX
                val y = event.rawY

                // Tap on the toggle itself → let the button handle it, do NOT dismiss here
                //if (isTouchInside(menuButton, x, y)) return@setOnTouchListener false

                // Tap inside the popup → pass through to the menu
                if (!isTouchOutsideHeader(x, y)) return@setOnTouchListener false

                // Any other tap → dismiss (and consume so it doesn't leak to views below)
                hideMenu()
                menuClosedByTouch = true
                true
            }

        }
        rootView.addView(overlayView)

        viewModel.pendingToolApproval.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let { pending ->
                val dialogView = layoutInflater.inflate(R.layout.dialog_tool_approval, null)
                val namesContainer = dialogView.findViewById<LinearLayout>(R.id.toolNamesContainer)
                val paramsText = dialogView.findViewById<TextView>(R.id.toolParamsText)
                val approveButton =
                    dialogView.findViewById<MaterialButton>(R.id.approveButton)
                val denyButton =
                    dialogView.findViewById<MaterialButton>(R.id.denyButton)

                val sshToolNames = setOf("ssh_exec", "sftp_transfer")
                val activeSshHost = if (pending.toolCalls.any { it.function.name in sshToolNames }) {
                    sharedPreferencesHelper.getActiveVerifiedSshProfile()?.displayName()
                } else null

                // --- Tool names, one line each ---
                pending.toolCalls.forEach { tc ->
                    val hostSuffix =
                        if (tc.function.name in sshToolNames && !activeSshHost.isNullOrBlank()) {
                            "  →  $activeSshHost"
                        } else ""
                    namesContainer.addView(
                        TextView(requireContext()).apply {
                            text = "•  ${tc.function.name}$hostSuffix"
                            textSize = 15f
                            setTextColor("#a0610a".toColorInt())
                        }
                    )
                }

                // --- Parameters: full (for expandable viewer) + per-tool capped preview ---
                val formattedCalls = pending.toolCalls.map { tc ->
                    val pretty = runCatching {
                        kotlinx.serialization.json.Json.parseToJsonElement(tc.function.arguments)
                            .toString()
                    }.getOrDefault(tc.function.arguments)
                    tc.function.name to pretty
                }

                val fullParams = formattedCalls.joinToString("\n\n") { (name, pretty) ->
                    "«$name»\n$pretty"
                }

                val previewParams = formattedCalls.joinToString("\n\n") { (name, pretty) ->
                    "«$name»\n${truncateForDisplay(pretty)}"
                }

                paramsText.text = previewParams

                if (fullParams.length > previewParams.length) {
                    namesContainer.addView(
                        TextView(requireContext()).apply {
                            text = "View full parameters (${fullParams.length} chars) ↗"
                            textSize = 13f
                            setTextColor("#a0610a".toColorInt())
                            setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
                            setOnClickListener {
                                val pad = (16 * resources.displayMetrics.density).toInt()
                                val fullTextView = TextView(requireContext()).apply {
                                    text = fullParams
                                    textSize = 12.5f
                                    typeface = Typeface.MONOSPACE
                                    setTextIsSelectable(true)
                                    setPadding(pad, pad, pad, pad)
                                }
                                val scroll = ScrollView(requireContext()).apply {
                                    addView(fullTextView)
                                }
                                MaterialAlertDialogBuilder(requireContext())
                                    .setTitle("Full Tool Parameters")
                                    .setView(scroll)
                                    .setPositiveButton("Close", null)
                                    .show()
                            }
                        }
                    )
                }

                toolApprovalDialog = MaterialAlertDialogBuilder(requireContext())
                    .setView(dialogView)
                    .setOnCancelListener {
                        toolApprovalDialog = null
                        viewModel.denyPendingTools()
                    }
                    .create()

                approveButton.setOnClickListener {
                    toolApprovalDialog?.dismiss()
                    toolApprovalDialog = null
                    viewModel.approvePendingTools()
                }
                denyButton.setOnClickListener {
                    toolApprovalDialog?.dismiss()
                    toolApprovalDialog = null
                    viewModel.denyPendingTools()
                }

                toolApprovalDialog?.show()

                toolApprovalDialog?.window?.apply {
                    setDimAmount(0.8f)
                }
            }
        }
        viewModel.pendingSudoPrompt.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let { prompt ->
                sudoPasswordDialog?.dismiss()
                sudoPasswordDialog = null

                val dialogView = layoutInflater.inflate(R.layout.dialog_sudo_password, null)
                val hostText = dialogView.findViewById<TextView>(R.id.sudoHostText)
                val commandText = dialogView.findViewById<TextView>(R.id.sudoCommandText)
                val retryText = dialogView.findViewById<TextView>(R.id.sudoRetryText)
                val passwordInput =
                    dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(
                        R.id.sudoPasswordInput
                    )
                val cancelButton = dialogView.findViewById<MaterialButton>(R.id.sudoCancelButton)
                val submitButton = dialogView.findViewById<MaterialButton>(R.id.sudoSubmitButton)

                hostText.text = "Host: ${prompt.hostDisplayName}"
                commandText.text = prompt.command
                commandText.movementMethod = android.text.method.ScrollingMovementMethod()

                when {
                    prompt.isRetry -> {
                        retryText.visibility = View.VISIBLE
                        retryText.text = "Incorrect password — try again (attempt ${prompt.attempt}/3)"
                    }
                    prompt.attempt > 1 -> {
                        retryText.visibility = View.VISIBLE
                        retryText.text = "Another sudo command in this chain needs your password (prompt ${prompt.attempt}/3)"
                    }
                    else -> {
                        retryText.visibility = View.GONE
                    }
                }

                var handled = false
                fun finishSubmit() {
                    if (handled) return
                    handled = true
                    val password = passwordInput.text?.toString().orEmpty()
                    passwordInput.text?.clear()
                    sudoPasswordDialog?.dismiss()
                    sudoPasswordDialog = null
                    viewModel.submitSudoPassword(password)
                }
                fun finishCancel() {
                    if (handled) return
                    handled = true
                    passwordInput.text?.clear()
                    sudoPasswordDialog?.dismiss()
                    sudoPasswordDialog = null
                    viewModel.cancelSudoPassword()
                }

                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setView(dialogView)
                    .setOnCancelListener { finishCancel() }
                    .create()
                dialog.setCanceledOnTouchOutside(false)
                dialog.setOnDismissListener {
                    passwordInput.text?.clear()
                    if (sudoPasswordDialog === dialog) {
                        sudoPasswordDialog = null
                    }
                    if (!handled) {
                        handled = true
                        viewModel.cancelSudoPassword()
                    }
                }

                cancelButton.setOnClickListener { finishCancel() }
                submitButton.setOnClickListener { finishSubmit() }
                passwordInput.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        finishSubmit()
                        true
                    } else {
                        false
                    }
                }

                sudoPasswordDialog = dialog
                dialog.show()
                dialog.window?.apply {
                    addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    setDimAmount(0.8f)
                    setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                }
            }
        }



        viewModel.activeChatModel.observe(viewLifecycleOwner) { model ->
            if (model != null) {
                modelNameTextView.text = viewModel.getModelDisplayName(model)
                if (model.contains("google/lyria", ignoreCase = true)) {
                    // Only toggle if it's currently OFF to avoid redundant toasts
                    if (viewModel.isStreamingEnabled.value == false) {
                        viewModel.toggleStreaming()
                        Toast.makeText(
                            requireContext(),
                            "Streaming enabled: Required for music generation",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }


                // Handle attachment button (plusButton) based on model capabilities
                if (viewModel.isTranscriptionModel(model)) {
                    plusButton.icon.alpha = 255
                    plusButton.isEnabled = true
                    plusButton.setIconResource(R.drawable.ic_uprec)
                } else if (viewModel.isVisionModel(model)) {
                    plusButton.icon.alpha = 255
                    plusButton.isEnabled = true
                    plusButton.setIconResource(R.drawable.ic_imgup)  // original plus icon
                } else {
                    plusButton.setIconResource(R.drawable.ic_imgup)
                    plusButton.icon.alpha = 102
                    plusButton.isEnabled = false
                }
                genButton.visibility =
                    if (viewModel.isImageGenerationModel(model)) View.VISIBLE else View.GONE

                // Auto-disable web search if switching to LAN model
                if (viewModel.activeModelIsLan() && viewModel.isWebSearchEnabled.value == true) {
                    viewModel.toggleWebSearch()
                }

                // Clear staged images if model doesn't support vision
                if (selectedImages.isNotEmpty() && !viewModel.isVisionModel(model)) {
                    clearPendingImages()
                    Toast.makeText(
                        requireContext(),
                        "Images removed: selected model doesn't support images.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                // Clear staged audio if model doesn't support transcription
                if (selectedAudioBytes != null && !viewModel.isTranscriptionModel(model)) {
                    selectedAudioBytes = null
                    selectedAudioFormat = null
                    attachmentPreviewContainer.visibility = View.GONE
                    Toast.makeText(
                        requireContext(),
                        "Audio removed: selected model doesn't support transcription.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            // Update button visibility based on current model and preference
            updateExtendedTopBarVisibility(sharedPreferencesHelper.getExtendedTopBarEnabled())
            updateModelSourceIndicator()
        }


        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.sharedText.filterNotNull().collect { text ->
                    setSharedText(text)
                    viewModel.textConsumed()
                }
            }
        }
        // Attach-only image delivered from the "Attach Image" share target.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.sharedImageUri.filterNotNull().collect { uriString ->
                    handleSharedImage(uriString)
                    viewModel.imageConsumed()
                }
            }
        }
        viewModel.isExtendedDockEnabled.observe(viewLifecycleOwner) { isEnabled ->
            utilityButton.visibility = if (isEnabled) View.VISIBLE else View.GONE

            val hasText = !chatEditText.text.isNullOrEmpty()
            if (isEnabled) {
                clearButton.visibility = if (hasText) View.VISIBLE else View.GONE
                speechButton.visibility = if (hasText) View.GONE else View.VISIBLE
            } else {
                clearButton.visibility = View.GONE
                speechButton.visibility = View.GONE
            }
        }

        viewModel.isPresetsExtendedEnabled.observe(viewLifecycleOwner) { isPresetsOnChatScreen ->
            val isTopBarEnabled = sharedPreferencesHelper.getExtendedTopBarEnabled()

            // 1. The button near the Send Button (presetsButton2)
            presetsButton2.isVisible = isPresetsOnChatScreen

            // 2. The button in the Menu Area (presetsButton)
            // ONLY show in menu if it's NOT on the chat screen AND NOT in the top bar
            presetsButton.isVisible = !isPresetsOnChatScreen && !isTopBarEnabled
            updateMenuRowVisibilities()
        }
        viewModel.chatMessages.observe(viewLifecycleOwner) { messages ->
            chatAdapter.setMessages(messages)
            val hasMessages = messages.isNotEmpty()
            updateFloatingImmersiveVisibility()
            val isFeatureEnabled = sharedPreferencesHelper.getWatermarkSttEnabled()
            val isIconVisible = sharedPreferencesHelper.isWatermarkIconVisible()    // ← NEW
            if (hasMessages || !isFeatureEnabled || !isIconVisible) {               // ← NEW
                centerWatermarkIcon.isClickable = false
            } else {
                centerWatermarkIcon.isClickable = true
            }
            if (hasMessages) {
                resetChatButton.icon.alpha = 255
                saveChatButton.icon.alpha = 255
                if (centerWatermarkIcon.isVisible) {                      // ← NEW guard
                    centerWatermarkIcon.animate()
                        .alpha(0f)
                        .setDuration(800)
                        .withEndAction { centerWatermarkIcon.visibility = View.GONE }
                        .start()
                }
                resetChatButton.isVisible = true
                val lastMessage = messages.last()
                if (lastMessage.role == "assistant" && lastMessage.content is JsonPrimitive) {
                    val contentStr = lastMessage.content.content
                    val currentLen = contentStr.length
                    if (contentStr == "working...") {
                        lastContentLength = 0
                        /*huh? chatRecyclerView.post {
                             chatRecyclerView.post {
                                 chatRecyclerView.post {
                                     val lastPos = chatAdapter.itemCount - 1
                                     val lastVh = chatRecyclerView.findViewHolderForAdapterPosition(lastPos)
                                     if (lastVh != null) {
                                         // Start with good position: leave some margin at top (-12px)
                                         layoutManager.scrollToPositionWithOffset(lastPos, -12)
                                     } else {
                                         layoutManager.scrollToPositionWithOffset(lastPos, -1000000)
                                     }
                                 }
                             }
                         }*/
                        chatRecyclerView.post {
                            chatRecyclerView.post {
                                val lastPos = chatAdapter.itemCount - 1
                                val lastVh =
                                    chatRecyclerView.findViewHolderForAdapterPosition(lastPos)
                                if (lastVh != null) {
                                    // Exact: Bottom-align (RV height - item height)
                                    val offset = -(chatRecyclerView.height - lastVh.itemView.height)
                                    layoutManager.scrollToPositionWithOffset(lastPos, offset)
                                } else {
                                    // Fallback: smooth scroll
                                    layoutManager.scrollToPositionWithOffset(lastPos, -1000000)
                                }
                            }
                        }
                    } else if (currentLen > lastContentLength && !hasScrolled && !isReadingMode && !pendingReaderMode) {
                        lastContentLength = currentLen
                        chatRecyclerView.post {
                            chatRecyclerView.post {
                                chatRecyclerView.post {  // Triple post handles layout/draw timing
                                    if (isShare) {
                                        homeButton.visibility = View.GONE
                                        backcopyButton.visibility = View.VISIBLE
                                        backButton.visibility = View.VISIBLE
                                        isShare = false
                                    }
                                    val lastPos = chatAdapter.itemCount - 1
                                    val lastVh =
                                        chatRecyclerView.findViewHolderForAdapterPosition(lastPos)

                                    if (lastVh != null) {
                                        val bubbleTop = lastVh.itemView.top

                                        // Fix the jitter: use more conservative threshold
                                        // Only stop when we're really getting close to going off-screen
                                        if (bubbleTop >= -8) {
                                            // Still OK → keep auto-scrolling with fixed offset
                                            layoutManager.scrollToPositionWithOffset(lastPos, -12)
                                        } else {
                                            // Too high! Stop here and lock position
                                            hasScrolled = true
                                            viewModel.setUserScrolledDuringStream(true)
                                            layoutManager.scrollToPositionWithOffset(lastPos, -12)
                                        }

                                    } else {
                                        // Fallback until view is ready
                                        chatRecyclerView.smoothScrollToPosition(lastPos)
                                    }
                                }
                            }
                        }
                    } else {
                        lastContentLength = currentLen
                    }
                }
            } else {
                resetChatButton.icon.alpha = 102
                saveChatButton.icon.alpha = 102
                if (isSearchActive) {
                    closeSearch()
                }
                if (sharedPreferencesHelper.isWatermarkIconVisible()) {   // ← NEW guard
                    centerWatermarkIcon.visibility = View.VISIBLE
                    centerWatermarkIcon.animate()
                        .alpha(0.50f)
                        .setDuration(800)
                        .start()
                }
            }
            updateScrollButtonsVisibility()
            saveChatButton.isEnabled = hasMessages
            resetChatButton.isEnabled = hasMessages
            updateMenuRowVisibilities()
            // NEW: consume pending reader-mode request from notification

        }

        fun areAnimationsEnabled(context: Context): Boolean {
            val resolver = context.contentResolver
            return try {
                val durationScale = Settings.Global.getFloat(
                    resolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1.0f
                )
                durationScale != 0.0f
            } catch (e: Exception) {
                true // Default to true if we can't read settings
            }
        }

        viewModel.isAwaitingResponse.observe(viewLifecycleOwner) { isAwaiting ->
            if (isAwaiting) {
                sawAwaitingResponse = true          // a real request started this session
                // Safety net: collapse the extended input on every send path
                // (send button, autosend, PTT, redo, etc.). Safe if already collapsed.
                collapseExpandedInput()
            }
            // If the request chain died (stop button, timeout) while the
// approval dialog was open, close the orphaned dialog.
            if (!isAwaiting && toolApprovalDialog != null) {
                toolApprovalDialog?.dismiss()
                toolApprovalDialog = null
            }
            if (!isAwaiting && sudoPasswordDialog != null) {
                sudoPasswordDialog?.dismiss()
                sudoPasswordDialog = null
            }

            if (!isAwaiting && sharedPreferencesHelper.getConversationModeEnabled()) {
                val messages = viewModel.chatMessages.value ?: return@observe
                if (messages.isNotEmpty()) {
                    val lastMessage = messages.last()
                    if (lastMessage.role == "assistant" &&
                        viewModel.getMessageText(lastMessage.content) != "working..." &&
                        lastMessage.toolCalls == null
                    ) {
                        // Speak directly — no ViewHolder needed, so it works
                        // even if the user scrolled away and the bubble is off-screen
                        chatRecyclerView.post {
                            val position = messages.size - 1
                            val text = viewModel.getMessageText(lastMessage.content)
                            if (text.isNotEmpty()) {
                                ForegroundService.stopTtsSpeaking()
                                speakText(text, position)
                            }
                        }

                    }
                }
            }
            if (!isAwaiting) { //&& sharedPreferencesHelper.getStreamingPreference()) {
                chatAdapter.finalizeStreaming()
                // NEW: Auto reader mode on fresh, non-tool, non-error assistant messages


                if (sawAwaitingResponse &&
                    sharedPreferencesHelper.getAutoReaderModeOnResponse() &&
                    !pendingReaderMode
                ) {
                    val messages = viewModel.chatMessages.value
                    if (!messages.isNullOrEmpty()) {
                        val lastMessage = messages.last()
                        val isError = (lastMessage.content as? JsonPrimitive)
                            ?.content?.startsWith("**Error:**") == true
                        if (isFocusableAiMessage(lastMessage) && !isError) {
                            val lastPos = messages.size - 1
                            if (isReadingMode) {
                                // A previous background response already put us in
                                // reader mode — refocus on the NEW latest response
                                readerFocusPosition = lastPos
                                chatAdapter.setReaderFocus(lastPos)
                                centerFocusedItem(lastPos)
                                installReaderDismissListener()
                            } else {
                                toggleReadingMode(lastPos)
                            }
                        }
                    }
                }
                sawAwaitingResponse = false
            }
            sendChatButton.isEnabled = true
            val materialButton = sendChatButton
            if (isAwaiting) {
                materialButton.setIconResource(R.drawable.ic_stop)
            } else {
                materialButton.icon = originalSendIcon
                val messages = viewModel.chatMessages.value
                if (messages?.isNotEmpty() == true) {
                    val lastMessage = messages.last()
                    if (lastMessage.role == "assistant") {
                        val originalColor = modelNameTextView.currentTextColor
                        val isError = lastMessage.content
                            .let { it as? JsonPrimitive }?.content?.startsWith("**Error:**") == true
                        val targetColor = if (isError) "#8c1911".toColorInt()
                        else "#222f3d".toColorInt()
                        modelNameTextView.animateColor(originalColor, targetColor, 1000)
                        modelNameTextView.animateColor(targetColor, originalColor, 3000)
                        if (sharedPreferencesHelper.getAnimateBarOnError()) {
                            //  animateBarBackground(topBarLayout, targetColor)
                            // animateBarBackground(chatInputContainer, targetColor)
                            val borderOverlayView = view.findViewById<View>(R.id.borderOverlayView)
                            borderOverlayView.animateOutlineFlash(
                                targetColorStr = if (isError) "#8c1911" else "#6D2E0F",
                                glowDuration = 600,
                                stayDuration = 1600,
                                fadeDuration = 600,
                                maxStrokeWidth = 12
                            )
                        }
                    }
                }
            }

            /* if (!isAwaiting && viewModel.shouldAutoOffWebSearch()) {
                 viewModel.resetWebSearchAutoOff()
                 if (viewModel.isWebSearchEnabled.value == true) {
                     viewModel.toggleWebSearch()  // Turn it off
                     Toast.makeText(requireContext(), "Web search auto-disabled (one-time use)", Toast.LENGTH_SHORT).show()
                 }
             }*/
            if (!isAwaiting //&& viewModel.shouldAutoOffWebSearch()
                &&
                sharedPreferencesHelper.getDisableWebSearchAfterSend() &&
                viewModel.isWebSearchEnabled.value == true
            ) {
                viewModel._isWebSearchEnabled.value = false
                sharedPreferencesHelper.saveWebSearchEnabled(false)
                //   viewModel.resetWebSearchAutoOff()
                // viewModel.toggleWebSearch() // Turn it off
                Toast.makeText(
                    requireContext(),
                    "Web search auto-disabled (one-time use)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            /* if (isAwaiting) {
                 if (areAnimationsEnabled(requireContext())) {
                     // Stop any existing animation first
                     // (materialButton.icon as? Animatable)?.stop()

                     // Set and start new animated drawable
                     val avd = AnimatedVectorDrawableCompat.create(requireContext(), R.drawable.avd_rotating_arc)
                     materialButton.icon = avd
                     avd?.start()
                 }
                 else {
                     // Fallback: show static arc or different icon when animations are off
                     materialButton.setIconResource(R.drawable.ic_stop) // or another static indicator
                 }
             } else {
                 // Stop animation and reset to original icon
                 (materialButton.icon as? Animatable)?.stop()
                 materialButton.icon = originalSendIcon
             }*/
        }

        viewModel.modelPreferenceToSave.observe(viewLifecycleOwner) { model ->
            model?.let {
                sharedPreferencesHelper.savePreferenceModelnewchat(it)
                viewModel.onModelPreferenceSaved()
            }
        }
        viewModel.autosendEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                // Perform autosend: Simulate send button click
                sendChatButton.performClick()
                homeButton.visibility = View.GONE
                backButton.visibility = View.VISIBLE
                isShare = true
                if (sharedPreferencesHelper.getAutoBack()) {
                    activity?.moveTaskToBack(true)
                }
            }
        }

        // --- Credits Observer ---
        viewModel.creditsResult.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let { resultMessage ->
                Toast.makeText(requireContext(), resultMessage, Toast.LENGTH_LONG).show()
            }
        }

        viewModel.isWebSearchEnabled.observe(viewLifecycleOwner) { isEnabled ->
            webSearchButton.isSelected = isEnabled
            topWebSearchButton.isSelected = isEnabled
        }
        viewModel.isToolsEnabled.observe(viewLifecycleOwner) { isEnabled ->
            toolsButton.isSelected = isEnabled
            topToolsButton.isSelected = isEnabled
        }
        viewModel.isExpandableInputEnabled.observe(viewLifecycleOwner) { isEnabled ->
            if (isEnabled) {
                attachExpandableInputListeners()
            } else {
                detachExpandableInputListeners()
            }
        }
        viewModel.isScrollersEnabled.observe(viewLifecycleOwner) { isEnabled ->
            isScrollersEnabled = isEnabled
            updateScrollButtonsVisibility()
        }

        viewModel.isExpandableInputEnabled.observe(viewLifecycleOwner) { isEnabled ->
            if (isEnabled) {
                attachExpandableInputListeners()
            } else {
                detachExpandableInputListeners()
            }
        }
        viewModel.isReasoningEnabled.observe(viewLifecycleOwner) { isEnabled ->
            reasoningButton.isSelected = isEnabled
            topReasoningButton.isSelected = isEnabled
            updateReasoningButtonAppearance()
        }

        viewModel.isAdvancedReasoningOn.observe(viewLifecycleOwner) { isAdvanced ->
            updateReasoningButtonAppearance() // Call helper
        }
        viewModel.reasoningVisibilityRefresh.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                chatAdapter.notifyDataSetChanged()
            }
        }

        viewModel.isExtendedTopBarEnabled.observe(viewLifecycleOwner) { isTopBarEnabled ->
            updateExtendedTopBarVisibility(isTopBarEnabled)
            val isPresetsOnChatScreen = viewModel.isPresetsExtendedEnabled.value ?: false
            // Re-verify the menu button visibility whenever top bar changes
            presetsButton.isVisible = !isPresetsOnChatScreen && !isTopBarEnabled
        }
        viewModel.isVolumeScrollEnabled.observe(viewLifecycleOwner) { isEnabled ->
            doVolScroll = isEnabled
        }
        viewModel.isScrollProgressEnabled.observe(viewLifecycleOwner) { enabled ->
            isScrollProgressEnabled = enabled  // Cache for perf
            progressBar.visibility = if (enabled) View.VISIBLE else View.GONE
        }
        viewModel.isChatLoading.observe(viewLifecycleOwner) { isLoading ->
            if (isLoading) {
                if (isSearchActive) closeSearch()
                chatAdapter.clearCache()
            }

        }
        viewModel.toastUiEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let { message ->
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            }
        }
        viewModel.toolUiEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let { message ->

                Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG)
                    .setAction("Open Folder") {
                        val folderPath = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "oxproxion"
                        )
                        openFolderWithSystemChooser(folderPath)
                    }


                    .show()
            }
        }
        /* viewModel.toolUiEvent.observe(viewLifecycleOwner) { event ->
             event.getContentIfNotHandled()?.let { message ->

                 val fossifyPackage = "org.fossify.filemanager"
                 val packageManager = requireContext().packageManager

                 // 1. Check if app is installed
                 val isInstalled = try {
                     packageManager.getPackageInfo(fossifyPackage, 0)
                     true
                 } catch (e: PackageManager.NameNotFoundException) {
                     false
                 }

                 if (isInstalled) {
                     // 2. App found: Show Snackbar with Action
                     Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG)
                         .setAction("Open Folder") {
                             val path = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"oxproxion")
                             //val path = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                             val intent = Intent(Intent.ACTION_VIEW)
                             intent.setPackage(fossifyPackage)
                             intent.setDataAndType("file://${path.absolutePath}".toUri(), "resource/folder")
                            // intent.setDataAndType(Uri.fromFile(path), "resource/folder")

                             // --- THIS IS THE FIX ---
                             // This forces the app to open in its own stack/window
                             intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                             // Optional: Clears the file manager if it was already open, so it refreshes to this folder
                             intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                             // -----------------------

                             // Disable StrictMode check for file:// URI
                             try {
                                 val m = StrictMode::class.java.getMethod("disableDeathOnFileUriExposure")
                                 m.invoke(null)
                             } catch (e: Exception) {
                                 e.printStackTrace()
                             }

                             startActivity(intent)
                         }
                         .show()
                 } else {
                     // 3. App not found: Just show the Toast
                     Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                 }
             }
         }*/
        viewModel.presetAppliedEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                updateSystemMessageButtonState()
            }
        }
        /*viewModel.scrollToBottomEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                if (chatAdapter.itemCount > 0) {
                    chatRecyclerView.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            chatRecyclerView.viewTreeObserver.removeOnPreDrawListener(this)
                            val position = chatAdapter.itemCount - 1
                            layoutManager.scrollToPositionWithOffset(position, -12)
                            return true
                        }
                    })
                }
            }
        }*/
        viewModel.scrollToBottomEvent.observe(viewLifecycleOwner) { event ->
            event.getContentIfNotHandled()?.let {
                chatRecyclerView.post {
                    val position = chatAdapter.itemCount - 1
                    if (position >= 0) {
                        hasScrolled = false
                        layoutManager.scrollToPositionWithOffset(position, -12)
                        updateScrollButtonsVisibility()
                    }
                }
            }
        }
        val shouldStartStt = arguments?.getBoolean("start_stt_on_launch", false) ?: false
        if (shouldStartStt) {
            arguments?.remove("start_stt_on_launch")  // Clear flag to prevent re-trigger
            hideKeyboard()
            if (ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)  // NEW: Use launcher
            } else {
                startSpeechRecognition()  // Your existing method
            }
        }
        val selectedFontName = sharedPreferencesHelper.getSelectedFont()
        val typeface = try {
            when (selectedFontName) {
                "system_default" -> Typeface.DEFAULT
                "alansans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.alansans_regular
                )

                "atkinsonhyperlegiblemono_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.atkinsonhyperlegiblemono_regular
                )

                "atkinsonhyperlegiblenext_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.atkinsonhyperlegiblenext_regular
                )

                "notoserif_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.notoserif_regular
                )

                "alexandria_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.alexandria_regular
                )

                "aronesans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.aronesans_regular
                )

                "funneldisplay_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.funneldisplay_regular
                )

                "geologica_light" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.geologica_light
                )

                "googlesansflex_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.googlesansflex_regular
                )

                "instrumentsans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.instrumentsans_regular
                )

                "lexend_regular" -> ResourcesCompat.getFont(requireContext(), R.font.lexend_regular)
                "merriweather_24pt_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.merriweather_24pt_regular
                )

                "merriweathersans_light" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.merriweathersans_light
                )

                "mplus2_regular" -> ResourcesCompat.getFont(requireContext(), R.font.mplus2_regular)
                "nokora_regular" -> ResourcesCompat.getFont(requireContext(), R.font.nokora_regular)
                "notosans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.notosans_regular
                )

                "opensans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.opensans_regular
                )

                "outfit_regular" -> ResourcesCompat.getFont(requireContext(), R.font.outfit_regular)
                "poppins_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.poppins_regular
                )

                "readexpro_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.readexpro_regular
                )

                "roboto_regular" -> ResourcesCompat.getFont(requireContext(), R.font.roboto_regular)
                "robotoserif_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.robotoserif_regular
                )

                "sourceserif4_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.sourceserif4_regular
                )

                "tasaorbiter_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.tasaorbiter_regular
                )

                "ubuntusans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.ubuntusans_regular
                )

                "vendsans_regular" -> ResourcesCompat.getFont(
                    requireContext(),
                    R.font.vendsans_regular
                )

                else -> ResourcesCompat.getFont(requireContext(), R.font.geologica_light)
            }
        } catch (e: Exception) {
            Typeface.DEFAULT  // Fallback if any font load fails
        }
        chatEditText.typeface = typeface ?: Typeface.DEFAULT
        modelNameTextView.typeface = typeface ?: Typeface.DEFAULT
        chatAdapter.updateFont(typeface)
        if (sharedPreferencesHelper.getKeepScreenOnPreference()) {
            requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        dockHandleContainer = view.findViewById(R.id.dockHandleContainer)

// Center the handle at ~75% from the left (clear of the gesture bar)
        val rootFrame = view as FrameLayout
        rootFrame.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val parentWidth = right - left
            val lp = dockHandleContainer.layoutParams as FrameLayout.LayoutParams
            val handleWidth = (72 * resources.displayMetrics.density).toInt()
            val targetLeft = ((parentWidth * 0.75f) - (handleWidth / 2f))
                .toInt()
                .coerceIn(0, (parentWidth - handleWidth).coerceAtLeast(0))
            if (lp.leftMargin != targetLeft) {
                lp.leftMargin = targetLeft
                dockHandleContainer.layoutParams = lp
            }
        }

// Keep the handle above the bottom navigation / gesture bar
        ViewCompat.setOnApplyWindowInsetsListener(dockHandleContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = v.layoutParams as FrameLayout.LayoutParams
            if (lp.bottomMargin != bars.bottom) {
                lp.bottomMargin = bars.bottom
                v.layoutParams = lp
            }
            insets
        }

        dockHandleContainer.setOnClickListener {
            showDock()
        }
        pttButton = view.findViewById(R.id.pttButton)
        setupPttButton()
        setupFloatingTranscribeButton()

        val notificationManager =
            context?.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (notificationManager != null) {
            val channels = notificationManager.notificationChannels
            val channelIds = channels.map { it.id }
            if (channelIds.contains("SilentUpdatesChannel")) {
                notificationManager.deleteNotificationChannel("SilentUpdatesChannel")
            }
        }
        requireActivity().addOnUserLeaveHintListener {
            backcopyButton.visibility = View.GONE
            backButton.visibility = View.GONE
            updateHomeButtonVisibility()
        }
        parentFragmentManager.setFragmentResultListener(
            "edit_request_key",
            viewLifecycleOwner
        ) { _, bundle ->
            val position = bundle.getInt("position")
            val newContent = bundle.getString("content")

            if (newContent != null) {
                chatAdapter.flagEditUpdate(position)
                viewModel.updateMessageAt(position, newContent)
            }
        }
        parentFragmentManager.setFragmentResultListener(
            "watermark_icon_visibility", viewLifecycleOwner
        ) { _, bundle ->
            val visible = bundle.getBoolean("visible", true)
            if (!visible) {
                centerWatermarkIcon.animate().alpha(0f).setDuration(200)
                    .withEndAction { centerWatermarkIcon.visibility = View.GONE }
                    .start()
            } else {
                centerWatermarkIcon.visibility = View.VISIBLE
                centerWatermarkIcon.animate().alpha(0.50f).setDuration(300).start()
            }
        }
        // Launched from Settings → Display & Theme (font / font size buttons)
        parentFragmentManager.setFragmentResultListener(
            UI_REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            when (bundle.getString("action")) {
                "font_dialog" -> showFontPickerDialog()
                "font_size" -> showFontSizeControls()
            }
        }

        parentFragmentManager.setFragmentResultListener("prompt_request", this) { _, bundle ->
            val prompt = bundle.getString("prompt")
            prompt?.let {
                chatEditText.text.clear()
                chatEditText.setText(it)
                /*  chatEditText.postDelayed({
                      sendChatButton.performClick()
                  }, 100)*/
            }
        }
        chatRecyclerView.post { updateScrollProgress() }

        updateExtendedTopBarVisibility(sharedPreferencesHelper.getExtendedTopBarEnabled())
        updateModelSourceIndicator()
        val savedScale = sharedPreferencesHelper.getFontSizeCh()
        chatAdapter.updateFontSize(savedScale)
        /*rootView.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                // 1. IMPORTANT: Remove the listener immediately so it doesn't fire
                // every time the layout changes (like when a message arrives)
                view.viewTreeObserver.removeOnGlobalLayoutListener(this)

                val mode = when (sharedPreferencesHelper.getThemeMode()) {
                    SharedPreferencesHelper.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                    SharedPreferencesHelper.THEME_DARK  -> AppCompatDelegate.MODE_NIGHT_YES
                    else                               -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
                AppCompatDelegate.setDefaultNightMode(mode)

            }
        })*/
        if (viewModel.activeModelIsLan()) {
            checkLocalNetworkPermission()
        }
        maybeShowLanTlsMigrationNotice()
        applyButtonIconDim()

        // Clean up any orphaned voice recordings from previous sessions
        clearStaleVoiceFiles()
        // Clean up temp copies from previous tap-to-open sessions
        clearStaleViewedImages()
        ViewCompat.setOnApplyWindowInsetsListener(topBarLayout) { v, insets ->
            if (!isReadingMode) {
                val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
                v.setPadding(v.paddingLeft, statusBars.top, v.paddingRight, v.paddingBottom)
            } else {
                v.setPadding(v.paddingLeft, 0, v.paddingRight, v.paddingBottom)
            }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(chatRecyclerView) { v, insets ->
            if (isReadingMode && readerFocusPosition != null) {
                return@setOnApplyWindowInsetsListener insets
            }
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val basePadding = (8 * resources.displayMetrics.density).toInt()
            val hidden = topBarLayout.isGone
            val topPadding = if (hidden) statusBars.top + basePadding else basePadding
            v.setPadding(v.paddingLeft, topPadding, v.paddingRight, v.paddingBottom)
            chatRecyclerView.clipToPadding = hidden
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(chatInputContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val baseTop = (2 * resources.displayMetrics.density).toInt()

            // Only pad below the status bar when expanded to full height —
            // otherwise the wrap_content container would grow permanently
            val topPad =
                if (topBarLayout.isGone && isInputExpanded) bars.top
                else baseTop

            v.setPadding(v.paddingLeft, topPad, v.paddingRight, maxOf(ime.bottom, bars.bottom))
            insets
        }
        // end onviewcreated
    }
    /** AMOLED only counts when we're actually in a dark context. */
    private fun isAmoledActive(): Boolean {
        val effectiveDark = when (sharedPreferencesHelper.getThemeMode()) {
            SharedPreferencesHelper.THEME_DARK -> true
            SharedPreferencesHelper.THEME_LIGHT -> false
            else -> (resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        return effectiveDark && sharedPreferencesHelper.isAmoledModeEnabled()
    }
    private fun updateSystemMessageButtonState() {
        val selectedSystemMessage = sharedPreferencesHelper.getSelectedSystemMessage()

        val colorRes = if (isAmoledActive() || sharedPreferencesHelper.getThemeMode() == SharedPreferencesHelper.THEME_LIGHT) {
            R.color.button_background_col_amoled
        } else {
            R.color.button_background_col
        }

        systemMessageButton.backgroundTintList = ContextCompat.getColorStateList(requireContext(), colorRes)
        systemMessageButton.isSelected = !selectedSystemMessage.isDefault
        updateChatEditTextHint()
    }


    private fun updateChatEditTextHint() {
        val selectedMessage = sharedPreferencesHelper.getSelectedSystemMessage()
        val isDefault = selectedMessage.isDefault
        val title = selectedMessage.title.trim()
        if (isDefault) {
            chatEditText.hint = "Type a message..."
        } else {
            chatEditText.hint = "($title) Type a message..."
        }
    }

    private fun setSharedText(sharedText: String) {
        if (sharedText.isBlank()) {
            chatEditText.setText("")  // Handle empty case
            return
        }

        // Just set the raw text (trimmed for leading/trailing spaces)
        chatEditText.setText(sharedText.trim())
        chatEditText.setSelection(chatEditText.length())
    }

    private fun moveView(view: View, newParent: ViewGroup) {
        val oldParent = view.parent as? ViewGroup
        oldParent?.removeView(view)
        newParent.addView(view)
    }

    private fun setInputExpandedState(expanded: Boolean) {
        isInputExpanded = expanded
        if (expanded) imeSeenSinceExpand = false
        val containerParams = chatInputContainer.layoutParams
        val editParams = chatEditText.layoutParams as LinearLayout.LayoutParams
        val rowParams = chatInputRow.layoutParams as LinearLayout.LayoutParams   // ← NEW

        val expandedOrder = listOf(
            menuButton, resetChatButton, speechButton, clearButton,
            utilityButton, systemMessageButton, sendChatButton
        )
        val leftCollapsed = listOf(menuButton, speechButton, clearButton, resetChatButton)
        val rightCollapsed = listOf(sendChatButton, utilityButton, systemMessageButton)

        if (expanded) {
            containerParams.height = LinearLayout.LayoutParams.MATCH_PARENT

            // Row takes all vertical space EXCEPT the button strip below it
            rowParams.height = 0
            rowParams.weight = 1f                                                // ← NEW

            editParams.width = 0
            editParams.weight = 1f
            editParams.height = LinearLayout.LayoutParams.MATCH_PARENT
            chatEditText.maxLines = Integer.MAX_VALUE


            chatFrameView.visibility = View.GONE

            expandedOrder.forEach { btn ->
                moveView(btn, expandedButtonContainer)
                val params =
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                params.gravity = Gravity.CENTER
                btn.layoutParams = params
            }

            leftButtonContainer.visibility = View.GONE
            rightButtonContainer.visibility = View.GONE
            expandedButtonContainer.visibility = View.VISIBLE

        } else {
            containerParams.height = LinearLayout.LayoutParams.WRAP_CONTENT

            // Restore your XML default (match_parent behaves like wrap_content
            // inside the wrap_content container when collapsed)
            rowParams.height = LinearLayout.LayoutParams.MATCH_PARENT
            rowParams.weight = 0f                                                // ← NEW

            editParams.width = 0
            editParams.weight = 1f
            editParams.height = LinearLayout.LayoutParams.MATCH_PARENT
            chatEditText.maxLines = 5

            chatFrameView.visibility = View.VISIBLE

            leftCollapsed.forEach { btn ->
                moveView(btn, leftButtonContainer)
                applyCollapsedParams(btn)
            }
            rightCollapsed.forEach { btn ->
                moveView(btn, rightButtonContainer)
                applyCollapsedParams(btn)
            }

            expandedButtonContainer.visibility = View.GONE
            leftButtonContainer.visibility = View.VISIBLE
            rightButtonContainer.visibility = View.VISIBLE
        }

        chatInputContainer.layoutParams = containerParams
        chatEditText.layoutParams = editParams
        chatInputRow.layoutParams = rowParams                                    // ← NEW
        ViewCompat.requestApplyInsets(chatInputContainer)

    }

    // Helper to keep the code clean
    private fun applyCollapsedParams(btn: View) {
        val size = resources.getDimensionPixelSize(R.dimen.touch_target_size)
        val margin = resources.getDimensionPixelSize(R.dimen.button_margin_small)
        val params = LinearLayout.LayoutParams(size, size)
        params.setMargins(0, 0, 0, margin)
        btn.layoutParams = params
    }

    // Single deterministic collapse: clear focus, collapse state, hide keyboard.
    // Safe to call even when already collapsed, so it doubles as a safety net
    // for every send path (send button, autosend, PTT, redo, etc.).
    private fun collapseExpandedInput() {
        imeSeenSinceExpand = false
        if (chatEditText.hasFocus()) {
            chatEditText.clearFocus()
        }
        if (isInputExpanded) {
            setInputExpandedState(false)
        }
        hideKeyboard()
    }

    private fun attachExpandableInputListeners() {
        // 1. Focus Listener: Expands when touched; collapses if focus is lost
        //    while the keyboard is already gone (e.g. keyboard's down-arrow).
        chatEditText.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                setInputExpandedState(true)
            } else if (isInputExpanded) {
                val imeVisible = ViewCompat.getRootWindowInsets(chatEditText)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                if (!imeVisible) {
                    setInputExpandedState(false)
                }
            }
        }
        val rootView = view as FrameLayout
        // 2. Insets Listener: Collapses when Keyboard closes (Back button or hideKeyboard())
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val isKeyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime())

            if (isKeyboardVisible) {
                imeSeenSinceExpand = true
            } else if (isInputExpanded && imeSeenSinceExpand) {
                // Post so clearFocus() + layout swap doesn't collide mid-inset-dispatch
                rootView.post {
                    if (isInputExpanded) {
                        imeSeenSinceExpand = false
                        chatEditText.clearFocus()
                        setInputExpandedState(false)
                    }
                }
            }
            insets
        }
    }

    private fun detachExpandableInputListeners() {
        // 1. Force collapse immediately (in case user disabled it while it was open)
        setInputExpandedState(false)
        val rootView = view as FrameLayout
        // 2. Remove Focus Listener
        chatEditText.onFocusChangeListener = null

        // 3. Remove Insets Listener (Stop listening to keyboard)
        ViewCompat.setOnApplyWindowInsetsListener(rootView, null)
    }

    private fun setupRecyclerView() {
        layoutManager = NonScrollingOnFocusLayoutManager(requireContext()).apply {
            stackFromEnd = false
        }
        chatAdapter = ChatAdapter(
            viewLifecycleOwner.lifecycleScope,
            markwon,
            // viewModel,
            { text, position -> speakText(text, position) },
            { text, position -> synthesizeToWavFile(text, position) },
            ttsAvailable,
            onEditMessage = { position, text ->
                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Edit this message?")
                    .setMessage("This will load the message into the prompt box for editing and remove it along with all following messages (AI responses and later prompts) from the chat history. This action cannot be undone.\n\nProceed?")
                    .setNegativeButton(
                        "Cancel",
                        null
                    )          // null = auto-dismiss, no need for dialog.dismiss()
                    .setPositiveButton("Edit") { _, _ ->
                        if (isReadingMode) toggleReadingMode()

                        // clear any pending attachment
                        clearPendingImages()

                        viewModel.truncateHistory(position)
                        chatEditText.setText(text)
                        chatEditText.setSelection(text.length)
                        hideMenu()
                        chatEditText.showKeyboard()
                    }
                    .setCancelable(true)
                    .create()
                    .apply {
                        window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                    }

                dialog.show()
            },
            // <-- NEW: Add this entire callback
            onRedoMessage = { position, originalContent ->
                // Show confirmation dialog for redo
                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Resend this message?")
                    .setMessage("This will remove all following messages from the chat, then resend the prompt automatically to generate a new response. This action cannot be undone.\n\nProceed?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Resend") { _, _ ->
                        // NEW: Truncate only AFTER position (keep original user message)
                        viewModel.truncateHistory(position + 1)

                        // NEW: Get system message (as before)
                        val systemMessage =
                            sharedPreferencesHelper.getSelectedSystemMessage().prompt
                                .trim().takeIf { it.isNotBlank() }

                        if (sharedPreferencesHelper.getAutoReaderModeOnResponse()) {
                            // Reader mode will trigger when the response arrives — don't enter it on send
                        } else if (sharedPreferencesHelper.getPreferFullscreenChat() && !isReadingMode) {
                            toggleReadingMode()
                        }

                        // NEW: Use specialized resend (keeps original UI, sends content)
                        viewModel.resendExistingPrompt(position, systemMessage)

                        /* if (ForegroundService.isRunningForeground && sharedPreferencesHelper.getNotiPreference()) {
                             val apiIdentifier = viewModel.activeChatModel.value ?: "Unknown Model"
                             val displayName = viewModel.getModelDisplayName(apiIdentifier)
                             ForegroundService.updateNotificationStatusSilently(displayName, "Prompt resent. Awaiting Response.")
                         }*/
                        // UI polish: Hide menu, scroll to bottom (after resend starts)
                        hideMenu()
                        // Scroll to the kept user message + new thinking
                        chatRecyclerView.post {
                            if (chatAdapter.itemCount > 0) {
                                layoutManager.scrollToPosition(chatAdapter.itemCount - 1)
                            }
                        }
                    }
                    .setCancelable(true)
                    .create()
                    .apply {
                        window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
                    }
                dialog.show()
            },
            onDeleteMessage = { position ->
                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Delete this message?")
                    .setMessage("This will remove the message and all following responses from the chat. This action cannot be undone.\n\nProceed?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        viewModel.deleteMessageAt(position)
                        hideMenu()
                        chatRecyclerView.post {
                            if (chatAdapter.itemCount > 0) {
                                layoutManager.scrollToPosition(chatAdapter.itemCount - 1)
                            }
                        }
                    }
                    .setCancelable(true)
                    .create()
                    .apply {
                        window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
                    }
                dialog.show()

            },
            onEditAssistantMessage = { position, currentRawText ->
                val editFragment = EditMessageFragment.newInstance(position, currentRawText)
                parentFragmentManager.beginTransaction()
                    .hide(this)
                    .add(R.id.fragment_container, editFragment)
                    .addToBackStack(null)
                    .commit()
            },
            onSaveMarkdown = { position, rawMarkdown ->
                viewModel.saveMarkdownToDownloads(rawMarkdown)  // Your ViewModel method
            },
            onCaptureItemToBitmap = ::captureItemToBitmap,
            onShowMarkdown = { markdown ->
                val modelString = viewModel.activeChatModel.value ?: "AI"
                val modeltoPass = viewModel.getModelDisplayName(modelString)
                val selectedFontName = sharedPreferencesHelper.getSelectedFont()
                parentFragmentManager.beginTransaction()
                    //.setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out, android.R.anim.fade_in, android.R.anim.fade_out)
                    .hide(this)  // Hides chat fragment
                    .add(
                        R.id.fragment_container,
                        MarkdownViewerFragment.newInstance(markdown, selectedFontName, modeltoPass)
                    )
                    .addToBackStack(null)
                    .commit()
            },
            onSaveHtml = { markdown ->
                // Generate clean HTML (light theme, no custom font)
                val htmlContent = MarkdownRenderer.toHtmlExp(markdown)
                viewModel.saveHtmlSingleToDownloads(htmlContent)
            },
            onSaveText = { position, text ->
                viewModel.saveTextToDownloads(text)
            }, onCollapse = {
                if (isScrollProgressEnabled) {
                    updateScrollProgress()
                }
                updateScrollButtonsVisibility()
            },
            onSaveAsFile = { content ->
                showSaveFileDialog(content)
            },
            onReadingMode = { position -> toggleReadingMode(position) },
            onOpenFolder = { folderPath ->
                if (isAdded) openFolderWithSystemChooser(folderPath)
            },
            onToolCallClick = { message ->
                showToolCallsDialog(message)
            }
        )
        chatRecyclerView.apply {
            adapter = chatAdapter
            layoutManager = this@ChatFragment.layoutManager
        }
        chatRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if ((newState == RecyclerView.SCROLL_STATE_DRAGGING && !hasScrolled) && viewModel.isAwaitingResponse.value == true) {
                    hasScrolled = true
                    viewModel.setUserScrolledDuringStream(true)
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                // applyReadingFocusDim()   // no-ops (just a few float compares) when not dimming
                if (isScrollProgressEnabled) {
                    updateScrollProgress()
                }
                updateScrollButtonsVisibility()

            }
        })
        chatRecyclerView.setOnTouchListener { _, event ->
            if (viewModel.isAwaitingResponse.value == true &&
                (event.actionMasked == MotionEvent.ACTION_DOWN && !hasScrolled)
            ) {  // ACTION_DOWN catches tap/scroll start reliably
                hasScrolled = true
                viewModel.setUserScrolledDuringStream(true)

                // If you use this flag locally too!
            }

            false  // Pass through touch so RecyclerView still works normally
        }
    }

    fun View.showKeyboard() {
        doOnPreDraw {
            if (!isFocusable || !isFocusableInTouchMode) return@doOnPreDraw
            requestFocus()
            windowInsetsController?.show(WindowInsets.Type.ime())
        }
    }

    fun View.hideKeyboard() {
        doOnPreDraw {
            windowInsetsController?.hide(WindowInsets.Type.ime())
            requestFocus()
        }
    }
    override fun onDestroyView() {
        toolApprovalDialog?.dismiss()
        toolApprovalDialog = null
        sudoPasswordDialog?.dismiss()
        sudoPasswordDialog = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::textToSpeech.isInitialized) {
            textToSpeech.stop()
            textToSpeech.shutdown()
        }
        toolApprovalDialog = null
        sudoPasswordDialog = null

        mediaRecorder?.release()
        mediaRecorder = null
        voiceRecordFile?.delete()
        //if (!isFontUpdate) {  // Only stop the service if not a font update (i.e., actual app closure)
        //    stopForegroundService()
        //  }
        chatAdapter.clearCache()
        val notificationManager =
            requireContext().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(2)

    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupClickListeners() {
        removeAttachmentButton.setOnClickListener {
            selectedAudioBytes = null
            selectedAudioFormat = null
            clearPendingImages()
            Toast.makeText(requireContext(), "Attachment removed", Toast.LENGTH_SHORT).show()
        }
        webSearchButton.setOnClickListener {
            //  hideMenu()
            viewModel.toggleWebSearch()
            // NEW: Set flag to auto-disable after next response
            // viewModel.setWebSearchAutoOff(true)
        }
        webSearchButton.setOnLongClickListener {
            showWebSearchEngineDialog()
            true
        }
        /* toolsButton.setOnLongClickListener {
             if (!hasFolderPermission()) {
                 val folderPath = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "oxproxion")
                 if (!folderPath.exists()) folderPath.mkdirs()
                 android.widget.Toast.makeText(requireContext(), "Please select the Download/oxproxion folder first.", android.widget.Toast.LENGTH_LONG).show()
                 folderPickerLauncher.launch(null)
             } else {
                 val folderPath = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "oxproxion")
                 if (!folderPath.exists()) folderPath.mkdirs()
                 hideMenu()
                 showToolsSelectionDialog()
             }
             true   // consume the long‑click
         }*/

        toolsButton.setOnLongClickListener {
            collapseExpandedInput()
            // Simply open the ToolsFragment
            // The ToolsFragment will handle creating the folder and checking permissions
            hideMenu()

            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, ToolsFragment())
                .addToBackStack(null)
                .commit()

            true // consume the long-click
        }

        toolsButton.setOnClickListener {
            if (!hasFolderPermission()) {
                val folderPath = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "oxproxion"
                )
                if (!folderPath.exists()) folderPath.mkdirs()
                android.widget.Toast.makeText(
                    requireContext(),
                    "Please select the Download/oxproxion folder first.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                folderPickerLauncher.launch(null)
            } else {
                val folderPath = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "oxproxion"
                )
                if (!folderPath.exists()) folderPath.mkdirs()
                // hideMenu()
                viewModel.toggleToolsEnabled()
            }
        }
        sendChatButton.setOnClickListener {
            hideTempCopyButton()
            if (viewModel.isAwaitingResponse.value == true) {
                hasScrolled = false
                viewModel.cancelCurrentRequest()
                //   viewModel.playCancelTone()
            } else {
                // --- API Key Check ---
                if (viewModel.activeModelIsLan()) {
                    // LAN model: Check endpoint instead of API key
                    val lanEndpoint = viewModel.getLanEndpoint()
                    if (lanEndpoint.isNullOrBlank()) {
                        Toast.makeText(
                            requireContext(),
                            "LAN endpoint is not configured.",
                            Toast.LENGTH_SHORT
                        )
                            .show()
                        return@setOnClickListener
                    }
                } else {
                    // Non-LAN model: Check API key
                    if (viewModel.activeChatApiKey.isBlank()) {
                        Toast.makeText(requireContext(), "API Key is not set.", Toast.LENGTH_SHORT)
                            .show()
                        return@setOnClickListener
                    }
                }
                if (viewModel.isTranscriptionModel(viewModel.activeChatModel.value) && selectedAudioBytes != null) {
                    collapseExpandedInput()
                    hasScrolled = false

                    val audioBytes = selectedAudioBytes!!
                    val audioFormat = selectedAudioFormat ?: "wav"

                    if (viewModel.activeModelIsLan()) {
                        viewModel.sendTranscriptionLan(
                            audioBytes,
                            audioFormat,
                            "audio.$audioFormat"
                        )
                    } else {
                        viewModel.sendTranscriptionOpenRouter(audioBytes, audioFormat)
                    }

                    // Clear audio attachment
                    selectedAudioBytes = null
                    selectedAudioFormat = null
                    attachmentPreviewContainer.visibility = View.GONE

                    return@setOnClickListener
                }
                collapseExpandedInput()
                hasScrolled = false
                var prompt = chatEditText.text.toString().trim()
                if (pendingFiles.isNotEmpty()) {
                    val fileSections =
                        pendingFiles.mapIndexed { index, file ->  // Explicit -> String
                            val cleanContent = file.content.trim()
                            if (cleanContent.isNotBlank()) {
                                // Raw string for if branch: No escaping needed, newline after filename
                                """File ${index + 1} (${file.fileName}):

```text
$cleanContent
```"""
                            } else {
                                // Raw string for else branch: Matches type, no escaping
                                """File ${index + 1} (${file.fileName}): (empty file)"""
                            }
                        }.joinToString("\n\n")  // Now safely String

                    // Reassign prompt: Type-safe since fileSections is String
                    prompt = if (prompt.isNotBlank()) {
                        "$fileSections\n\n**User message:**\n$prompt"
                    } else {
                        "$fileSections\n\nPlease analyze these attached files."
                    }
                }
                val substitutedPrompt = substituteVariables(prompt)  //#subpromptcode
                val systemMessage =
                    sharedPreferencesHelper.getSelectedSystemMessage()//#subpromptcode
                val substitutedSystemPrompt = substituteVariables(systemMessage.prompt).trim()
                    .takeIf { it.isNotBlank() }   // null if empty → no system role sent
                //if (prompt.isNotBlank() || selectedImageBytes != null) { //#subpromptcode replaced
                if (substitutedPrompt.isNotBlank() || selectedImages.isNotEmpty()) { //#subpromptcode
                    chatEditText.setText("")
                    chatEditText.text.clear()

                    val userContent = if (selectedImages.isNotEmpty()) {
                        buildJsonArray {
                            if (substitutedPrompt.isNotBlank()) { //#subpromptcode
                                add(
                                    JsonObject(
                                        mapOf(
                                            "type" to JsonPrimitive("text"),
                                            "text" to JsonPrimitive(substitutedPrompt) //#subpromptcode
                                        )
                                    )
                                )
                            }
                            selectedImages.forEach { img ->
                                val base64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                                val imageUrl = "data:${img.mime};base64,$base64"
                                add(
                                    JsonObject(
                                        mapOf(
                                            "type" to JsonPrimitive("image_url"),
                                            "image_url" to JsonObject(
                                                mapOf(
                                                    "url" to JsonPrimitive(imageUrl)
                                                )
                                            )
                                        )
                                    )
                                )
                            }
                        }
                    } else {
                        JsonPrimitive(substitutedPrompt)  //#subpromptcode
                    }
                    viewModel.sendUserMessage(userContent, substitutedSystemPrompt) //#subpromptcode
                    hideMenu()
                    selectedImages.clear()
                    multiPreviewScrollView?.visibility = View.GONE
                    multiPreviewRow?.removeAllViews()
                    previewImageView.setImageBitmap(null)
                    attachmentPreviewContainer.visibility = View.GONE
                    pendingFiles.clear()
                    updateAttachmentButton()
                    if (sharedPreferencesHelper.getAutoReaderModeOnResponse()) {
                        // Reader mode will trigger when the response arrives — don't enter it on send
                    } else if (sharedPreferencesHelper.getPreferFullscreenChat() && !isReadingMode) {
                        toggleReadingMode()
                    }
                }
            }
        }
        genButton.setOnClickListener {
            val model = viewModel.activeChatModel.value ?: return@setOnClickListener

            // All image generation models → OpenRouter /api/v1/images options (per-model)
            lifecycleScope.launch {
                val caps = viewModel.getImageGenCapabilities(model)
                showImageGenOptionsDialog(model, caps)
            }
        }
        collapseAllButton.setOnClickListener {
            hideMenu()
            chatAdapter.toggleCollapseAll(includeUser = false)
            if (isScrollProgressEnabled) updateScrollProgress()
            updateScrollButtonsVisibility()
        }

        collapseAllButton.setOnLongClickListener {
            hideMenu()
            chatAdapter.toggleCollapseAll(includeUser = true)
            if (isScrollProgressEnabled) updateScrollProgress()
            updateScrollButtonsVisibility()
            true
        }




        modelNameTextView.setOnClickListener {
            hideKeyboard()
            val picker = BotModelPickerFragment().apply {
                onModelSelected = { modelString ->
                    val newModelSupportsWebp = viewModel.supportsWebp(modelString)
                    val isStagedImageWebp = selectedImages.any { it.mime == "image/webp" }
                    val historyHasWebp = viewModel.hasWebpInHistory()
                    val hasImagesInCurrentChat = viewModel.hasImagesInChat()
                    if (!newModelSupportsWebp && (isStagedImageWebp || historyHasWebp)) {
                        Toast.makeText(
                            requireContext(),
                            "Cannot switch: Model does not support WebP image in chat.",
                            Toast.LENGTH_LONG
                        ).show()
                    } else if (hasImagesInCurrentChat && !viewModel.isVisionModel(modelString)) {
                        Toast.makeText(
                            requireContext(),
                            "Cannot switch: Model does not support images and current chat has images.",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        viewModel.setModel(modelString)
                        if (viewModel.activeModelIsLan()) {
                            checkLocalNetworkPermission()
                        }
                        /*if (ForegroundService.isRunningForeground && sharedPreferencesHelper.getNotiPreference()) {
                            val apiIdentifier = viewModel.activeChatModel.value ?: "Unknown Model"
                            val displayName = viewModel.getModelDisplayName(apiIdentifier)
                            ForegroundService.updateNotificationStatusSilently(displayName, "Model Changed")
                        }*/
                    }
                }
            }
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, picker)
                .addToBackStack(null)
                .commit()
        }

        systemMessageButton.setOnClickListener {
            hideKeyboard()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, SystemMessageLibraryFragment())
                .addToBackStack(null)
                .commit()
        }
        /*readingKeyboardButton.setOnClickListener {
            toggleReadingMode()          // exits reading mode (restores bars + input)
            chatEditText.requestFocus()
            chatEditText.showKeyboard()   // your existing View extension — shows IME
        }
        readingKeyboardButton.setOnLongClickListener {
            if (isReadingMode) {
                toggleReadingMode()   // exit reading mode first
            }
            hideKeyboard()
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                startSpeechRecognition()
            }
            true
        }*/
        resetChatButton.setOnLongClickListener {
            hideTempCopyButton()
            /* if (ForegroundService.isRunningForeground && sharedPreferencesHelper.getNotiPreference()) {
                 val apiIdentifier = viewModel.activeChatModel.value ?: "Unknown Model"
                 val displayName = viewModel.getModelDisplayName(apiIdentifier)
                 ForegroundService.updateNotificationStatusSilently(displayName, "oxproxion is Ready.")
             }*/
            viewModel.startNewChat()
            clearPendingImages()
            selectedAudioBytes = null
            selectedAudioFormat = null
            // Add to reset logic
            pendingFiles.clear()
            chatAdapter.clearCache()
            updateAttachmentButton()
            true
        }
        resetChatButton.setOnClickListener {
            hideTempCopyButton()
            if (viewModel.chatMessages.value.isNullOrEmpty()) {
                return@setOnClickListener
            }

            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Start New Chat?")
                .setMessage("Are you sure you want to clear the current conversation? This action cannot be undone.")
                .setNegativeButton("Cancel") { dialog, which ->
                    dialog.dismiss()
                }
                .setPositiveButton("Reset") { dialog, which ->
                    /* if (ForegroundService.isRunningForeground && sharedPreferencesHelper.getNotiPreference()) {
                         val apiIdentifier = viewModel.activeChatModel.value ?: "Unknown Model"
                         val displayName = viewModel.getModelDisplayName(apiIdentifier)
                         ForegroundService.updateNotificationStatusSilently(displayName, "oxproxion is Ready.")
                     }*/
                    /*if (ForegroundService.isRunningForeground) {
                        stopForegroundService()
                    }
                    else{
                        ChatServiceGate.shouldRunService = false
                    }*/
                    viewModel.startNewChat()
                    clearPendingImages()
                    selectedAudioBytes = null
                    selectedAudioFormat = null
                    pendingFiles.clear()
                    updateAttachmentButton()
                    chatAdapter.clearCache()
                }
                .create()
            dialog.show()
            dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg_red)
        }
        centerWatermarkIcon.setOnTouchListener { v, event ->
            val isFeatureEnabled = sharedPreferencesHelper.getWatermarkSttEnabled()
            val isIconVisible = sharedPreferencesHelper.isWatermarkIconVisible()
            val isChatEmpty = viewModel.chatMessages.value.isNullOrEmpty()
            if (!isFeatureEnabled || !isIconVisible || !isChatEmpty) {
                return@setOnTouchListener false
            }

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    // Prevent parent scroll views from stealing the gesture
                    v.parent?.requestDisallowInterceptTouchEvent(true)

                    if (ContextCompat.checkSelfPermission(
                            requireContext(),
                            Manifest.permission.RECORD_AUDIO
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        startVoiceRecording()
                        fromWater = true
                        v.animate().scaleX(2.6f).scaleY(2.6f).setDuration(300).start()
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    // Keep disallowing parent intercept while finger is moving/holding
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Release parent lock and stop recording
                    v.parent?.requestDisallowInterceptTouchEvent(false)

                    if (isRecording) {
                        stopVoiceRecording()
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(300).start()
                    }
                    true
                }

                else -> false
            }
        }


// IMPORTANT: Remove the OnLongClickListener to prevent conflict with OnTouchListener
        centerWatermarkIcon.setOnLongClickListener { true }
        topReasoningButton.setOnClickListener { reasoningButton.performClick() }
        topWebSearchButton.setOnClickListener { webSearchButton.performClick() }
        // topConvoButton.setOnClickListener { convoButton.performClick() }
        topPresetsButton.setOnClickListener { presetsButton.performClick() }
        topPresetsButton.setOnLongClickListener {
            hideMenu()
            //chatEditText.hideKeyboard()
            collapseExpandedInput()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PromptLibraryFragment())
                .addToBackStack(null)
                .commit()
            true
        }
        topSettingsButton.setOnClickListener { settingsButton.performClick() }
        topSettingsButton.setOnLongClickListener {
            openEasterEgg()
            true
        }
        topToolsButton.setOnClickListener { toolsButton.performClick() }
        topToolsButton.setOnLongClickListener {
            toolsButton.performLongClick()
            true
        }
        btnIncreaseFont.setOnClickListener {
            val newScale = (sharedPreferencesHelper.getFontSizeCh() + 5).coerceAtMost(300)
            sharedPreferencesHelper.saveFontSizeCh(newScale)
            chatAdapter.updateFontSize(newScale)
        }

        btnDecreaseFont.setOnClickListener {
            val newScale = (sharedPreferencesHelper.getFontSizeCh() - 5).coerceAtLeast(50)
            sharedPreferencesHelper.saveFontSizeCh(newScale)
            chatAdapter.updateFontSize(newScale)
        }

// Hide controls
        btnDoneFont.setOnClickListener {
            fontSizeControlsContainer.visibility = View.GONE
        }
        saveChatButton.setOnClickListener {
            if (viewModel.chatMessages.value.isNullOrEmpty()) {
                return@setOnClickListener
            } else {
                showSaveChatDialogWithResultApi()
            }
        }
        topWebSearchButton.setOnLongClickListener {
            showWebSearchEngineDialog()
            true
        }
        topReasoningButton.setOnLongClickListener {
            if (reasoningButton.isSelected) {
                collapseExpandedInput()
                hideMenu()
                parentFragmentManager.beginTransaction()
                    .hide(this)
                    .add(R.id.fragment_container, AdvancedReasoningFragment())
                    .addToBackStack(null)
                    .commit()
            }
            return@setOnLongClickListener true
        }

        openSavedChatsButton.setOnClickListener {
            hideKeyboard()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, SavedChatsFragment())
                .addToBackStack(null)
                .commit()

        }

        pdfChatButton.setOnClickListener {
            val messages = viewModel.chatMessages.value ?: emptyList()

            if (messages.isEmpty()) {
                Toast.makeText(requireContext(), "No chat history to export", Toast.LENGTH_SHORT)
                    .show()
                return@setOnClickListener
            }

            pdfChatButton.setIconResource(R.drawable.ic_check)
            Handler(Looper.getMainLooper()).postDelayed({
                hideMenu()
                pdfChatButton.setIconResource(R.drawable.ic_pdfnew)
            }, 500)

            lifecycleScope.launch {
                val modelIdentifier = viewModel.activeChatModel.value ?: "Unknown Model"
                val modelName = viewModel.getModelDisplayName(modelIdentifier)

                val filePath = withContext(Dispatchers.IO) {
                    try {
                        val messages = viewModel.chatMessages.value ?: emptyList()
                        val generatedImagesMap = mutableMapOf<Int, String>()
                        messages.forEachIndexed { index, message ->
                            if (message.role == "assistant" && !message.imageUri.isNullOrEmpty()) {
                                generatedImagesMap[index] = message.imageUri
                            }
                        }
                        when {
                            generatedImagesMap.isNotEmpty() -> {
                                pdfGenerator.generateStyledChatPdfWithGeneratedImages(
                                    requireContext(),
                                    messages,
                                    modelName,
                                    generatedImagesMap
                                )
                            }

                            viewModel.hasImagesInChat() -> {
                                pdfGenerator.generateStyledChatPdfWithImages(
                                    requireContext(),
                                    messages,
                                    modelName
                                )
                            }

                            else -> {
                                val markdownText = viewModel.getFormattedChatHistory()
                                pdfGenerator.generateStyledChatPdf(
                                    requireContext(),
                                    markdownText,
                                    modelName
                                )
                            }
                        }
                    } catch (e: Exception) {
                        null
                    }
                }

                withContext(Dispatchers.Main) {
                    if (filePath != null) {
                        val rootView = view ?: return@withContext
                        Snackbar.make(rootView, "PDF saved to Downloads", Snackbar.LENGTH_LONG)
                            .setAction("Open Folder") {
                                if (isAdded) {
                                    val folderPath = File(
                                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                        "oxproxion"
                                    )
                                    openFolderWithSystemChooser(folderPath)
                                }
                            }
                            .show()
                    } else {
                        Toast.makeText(requireContext(), "PDF Failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        chatEditText.setOnReceiveContentListener(
            arrayOf("text/*")
        ) { view, payload ->
            run {
                val text = payload.clip.getItemAt(0).text?.toString() ?: ""
                val editable = chatEditText.editableText
                val start = chatEditText.selectionStart
                val end = chatEditText.selectionEnd
                editable.replace(start, end, text)
                null
            }
        }

        copyChatButton.setOnLongClickListener {
            val chatText = viewModel.getFormattedChatHistory()  // Raw Markdown
            if (chatText.isNotBlank()) {
                val clipboard =
                    requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Chat History (Markdown)", chatText)
                @Suppress("UsePropertyAccessSyntax")
                clipboard.setPrimaryClip(clip)
                Toast.makeText(requireContext(), "Chat copied as Markdown!", Toast.LENGTH_SHORT)
                    .show()
                true  // Consume the long press
            } else {
                Toast.makeText(requireContext(), "Nothing to Copy", Toast.LENGTH_SHORT).show()
                true
            }
        }

        copyChatButton.setOnClickListener {
            val chatText =
                viewModel.getFormattedChatHistoryPlainText()  // Use the new plain-text function
            if (chatText.isNotBlank()) {
                val clipboard =
                    requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Chat History", chatText)
                @Suppress("UsePropertyAccessSyntax")
                clipboard.setPrimaryClip(clip)
                Toast.makeText(requireContext(), "Chat Copied!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "Nothing to Copy", Toast.LENGTH_SHORT).show()
            }
        }
        backButton.setOnLongClickListener {
            backButton.visibility = View.GONE
            backcopyButton.visibility = View.GONE
            updateHomeButtonVisibility()
            viewModel.startNewChat()
            clearPendingImages()
            // Add to reset logic
            pendingFiles.clear()
            updateAttachmentButton()
            chatAdapter.clearCache()
            activity?.moveTaskToBack(true) ?: false
            true
        }

        backcopyButton.setOnLongClickListener {
            copyLatestMessage()
            backButton.visibility = View.GONE
            backcopyButton.visibility = View.GONE
            updateHomeButtonVisibility()
            viewModel.startNewChat()
            clearPendingImages()
            // Add to reset logic
            pendingFiles.clear()
            updateAttachmentButton()
            chatAdapter.clearCache()
            activity?.moveTaskToBack(true) ?: false
            true
        }
        backcopyButton.setOnClickListener {
            copyLatestMessage()
            backButton.visibility = View.GONE
            backcopyButton.visibility = View.GONE
            updateHomeButtonVisibility()
            activity?.moveTaskToBack(true) ?: false
        }

        backButton.setOnClickListener {
            backButton.visibility = View.GONE
            backcopyButton.visibility = View.GONE
            updateHomeButtonVisibility()
            activity?.moveTaskToBack(true) ?: false
        }
        printButton.setOnClickListener {
            hideMenu()
            lifecycleScope.launch {
                val chatHtml = viewModel.getFormattedChatHistoryStyledHtml()
                if (chatHtml.isNotBlank()) {
                    printChatHtml(chatHtml)
                } else {
                    Toast.makeText(requireContext(), "Nothing to print", Toast.LENGTH_SHORT).show()
                }
            }
        }
        homeButton.setOnClickListener {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        }

        saveMarkdownFileButton.setOnClickListener {
            hideMenu()
            val chatText = viewModel.getFormattedChatHistoryMarkdownandPrint()
            if (chatText.isNotBlank()) {
                viewModel.saveMarkdownToDownloads(chatText)
                // No need for local Toast - ViewModel handles UI event via _toolUiEvent
            } else {
                Toast.makeText(requireContext(), "Nothing to save", Toast.LENGTH_SHORT).show()
            }
        }
        saveEpubButton.setOnClickListener {
            hideMenu()
            lifecycleScope.launch {
                // Reuse your existing HTML generation logic
                val innerHtml = viewModel.getFormattedChatHistoryEpubHtml()

                if (innerHtml.isNotBlank()) {
                    // Call the new ViewModel function
                    viewModel.saveEpubToDownloads(innerHtml)
                } else {
                    Toast.makeText(requireContext(), "Nothing to save", Toast.LENGTH_SHORT).show()
                }
            }
        }
        saveMarkdownFileButton.setOnLongClickListener {
            hideMenu()
            val chatText = viewModel.getFormattedChatHistoryTxt()
            if (chatText.isNotBlank()) {
                viewModel.saveTxtToDownloads(chatText)
            } else {
                Toast.makeText(requireContext(), "Nothing to save", Toast.LENGTH_SHORT).show()
            }
            true  // Required for onLongClickListener
        }
        saveHtmlButton.setOnClickListener {
            hideMenu()
            lifecycleScope.launch {
                val innerHtml = viewModel.getFormattedChatHistoryStyledHtml()
                if (innerHtml.isNotBlank()) {
                    viewModel.saveHtmlToDownloads(innerHtml)
                    // VM handles success Toast via _toolUiEvent
                } else {
                    Toast.makeText(requireContext(), "Nothing to save", Toast.LENGTH_SHORT).show()
                }
            }
        }

        magicCorrectButton.setOnClickListener {
            hideMenu()
            correctInputText()
        }

        chatMemoryMenuButton.setOnClickListener {
            hideMenu()
            val dialog = ChatMemoryDialogFragment()
            dialog.onMemoryChanged = { updateChatMemoryButtonText() }
            dialog.show(childFragmentManager, "ChatMemoryDialogFragment")
        }

        menuButton.setOnClickListener {
            hideTempCopyButton()
            if (headerContainer.isVisible) {
                hideMenu()
            } else {
                hideKeyboard()
                showMenu()
            }
        }
        closeMenuButton.setOnClickListener {
            hideMenu()
        }

        menuButton.setOnLongClickListener {
            correctInputText()
            true
        }

        fullReaderButton.setOnClickListener {
            hideMenu()
            toggleReadingMode()   // no focus position → full, non-dimmed reader mode
        }

        settingsButton.setOnClickListener {
            collapseExpandedInput()
            hideMenu()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, SettingsFragment())
                .addToBackStack(null)
                .commit()
        }
        settingsButton.setOnLongClickListener {
            openEasterEgg()
            true
        }
        wgTunnelUpButton.setOnClickListener {
            hideMenu()
            viewModel.startWireGuardTunnelManually()
        }

        wgTunnelDownButton.setOnClickListener {
            hideMenu()
            viewModel.stopWireGuardTunnelManually()
        }

        presetsButton.setOnClickListener {
            collapseExpandedInput()
            hideMenu()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PresetsListFragment())
                .addToBackStack(null)
                .commit()
        }

        presetsButton2.setOnClickListener {
            collapseExpandedInput()
            hideMenu()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PresetsListFragment())
                .addToBackStack(null)
                .commit()
        }
        presetsButton2.setOnLongClickListener {
            hideMenu()
            collapseExpandedInput()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PromptLibraryFragment())
                .addToBackStack(null)
                .commit()
            true
        }
        presetsButton.setOnLongClickListener {
            hideMenu()
            collapseExpandedInput()
            parentFragmentManager.beginTransaction()
                .hide(this)
                .add(R.id.fragment_container, PromptLibraryFragment())
                .addToBackStack(null)
                .commit()
            true
        }
        reasoningButton.setOnLongClickListener {
            if (reasoningButton.isSelected) {
                parentFragmentManager.beginTransaction()
                    .hide(this)
                    .add(R.id.fragment_container, AdvancedReasoningFragment())
                    .addToBackStack(null)
                    .commit()
            }
            return@setOnLongClickListener true
        }

        modelNameTextView.setOnLongClickListener {
            try {
                val intent = Intent(Intent.ACTION_VIEW, "https://openrouter.ai/models".toUri())
                startActivity(intent)
            } catch (e: Exception) {
                // Handle case where a web browser is not available
                Toast.makeText(requireContext(), "Could not open browser.", Toast.LENGTH_SHORT)
                    .show()
            }
            true // Consume the long click
        }



        reasoningButton.setOnClickListener {
            viewModel.toggleReasoning()
        }

        systemMessageButton.setOnLongClickListener {
            val defaultMessage = SharedPreferencesHelper(requireContext()).getDefaultSystemMessage()
            SharedPreferencesHelper(requireContext()).saveSelectedSystemMessage(defaultMessage)
            systemMessageButton.isSelected = false
            updateChatEditTextHint()
            // Toast.makeText(requireContext(), "System message reset to default", Toast.LENGTH_SHORT).show()
            true
        }

        sendChatButton.setOnLongClickListener {
            hideMenu()
            hideDock()
            true
        }

        scrollToTopButton.setOnClickListener {
            chatRecyclerView.post {
                chatRecyclerView.scrollToPosition(0)
                updateScrollButtonsVisibility()
            }
        }

        scrollToBottomButton.setOnClickListener {
            chatRecyclerView.post {
                val layoutManager = chatRecyclerView.layoutManager as LinearLayoutManager
                val lastIndex = chatAdapter.itemCount - 1
                if (lastIndex >= 0) {
                    layoutManager.scrollToPositionWithOffset(lastIndex, -1000000)  // Bottom-align
                }
                updateScrollButtonsVisibility()
            }
        }

        scrollToTopButton.setOnLongClickListener {
            scrollToPreviousScreen()
            true  // Consume long press
        }

        scrollToBottomButton.setOnLongClickListener {
            scrollToNextScreen()
            true  // Consume long press
        }


        utilityButton.setOnClickListener {
            hideTempCopyButton()
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val item = clip.getItemAt(0)
                val text = item.text
                if (text != null) {
                    // Safe to paste as text
                    val start = chatEditText.selectionStart
                    val end = chatEditText.selectionEnd
                    chatEditText.text.replace(start, end, text.toString())
                } else {
                    // Clipboard item is not text (e.g., image, URI, etc.)
                    Toast.makeText(
                        requireContext(),
                        "Clipboard does not contain text",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                Toast.makeText(requireContext(), "Nothing to paste", Toast.LENGTH_SHORT).show()
            }
        }

        utilityButton.setOnLongClickListener {
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val item = clip.getItemAt(0)
                val text = item.text
                if (text != null) {
                    // Safe to paste as text
                    val start = chatEditText.selectionStart
                    val end = chatEditText.selectionEnd
                    chatEditText.text.replace(start, end, text.toString())
                    sendChatButton.performClick()
                } else {
                    // Clipboard item is not text (e.g., image, URI, etc.)
                    Toast.makeText(
                        requireContext(),
                        "Clipboard does not contain text",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                Toast.makeText(requireContext(), "Nothing to paste", Toast.LENGTH_SHORT).show()
            }
            true
        }
        speechButton.setOnClickListener {
            hideTempCopyButton()

            // PTT mode: this button's only job is turning PTT off
            if (isPttMode()) {
                sharedPreferencesHelper.savePushToTalkEnabled(false)
                updatePttButtonVisibility()
                Toast.makeText(requireContext(), "Push to Talk off", Toast.LENGTH_SHORT).show()

                // If we were in expanded PTT mode, collapse back to normal input
                if (viewModel.isExpandableInputEnabled.value == true) {
                    setInputExpandedState(false)
                }
                chatEditText.clearFocus()
                return@setOnClickListener
            }

            // Normal mode: existing behavior unchanged
            if (isRecording) {
                stopVoiceRecording()
            } else {
                if (ContextCompat.checkSelfPermission(
                        requireContext(),
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    startSpeechRecognition()
                }
            }
        }

        speechButton.setOnLongClickListener {
            hideTempCopyButton()
            if (isRecording) {
                stopVoiceRecording()
            } else {
                startVoiceRecording()
            }
            true
        }

        clearButton.setOnClickListener {
            hideTempCopyButton()
            chatEditText.text.clear()
        }
        clearButton.setOnLongClickListener {
            val textToCopy = chatEditText.text.toString()
            if (textToCopy.isNotEmpty()) {
                val clipboard =
                    chatEditText.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Chat Message", textToCopy)
                @Suppress("UsePropertyAccessSyntax")
                clipboard.setPrimaryClip(clip)
                true // Return true to indicate we have consumed the long press event
            } else {
                false // Return false if text is empty so the system handles it normally
            }
        }
    }

    fun Fragment.hideKeyboard() {
        view?.let { activity?.hideKeyboard(it) }
    }

    fun Context.hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun isTouchOutsideHeader(x: Float, y: Float): Boolean {
        val location = IntArray(2)
        headerContainer.getLocationOnScreen(location)
        val headerLeft = location[0].toFloat()
        val headerTop = location[1].toFloat()
        val headerRight = headerLeft + headerContainer.width
        val headerBottom = headerTop + headerContainer.height

        return x !in headerLeft..headerRight || y < headerTop || y > headerBottom
    }

    private fun updateInitialUI() {
        val isExtended = sharedPreferencesHelper.getExtPreference()
        if (sharedPreferencesHelper.getExtPreference2()) {
            // extBG.visibility = View.VISIBLE
            presetsButton2.visibility = View.VISIBLE
            presetsButton.visibility = View.GONE
        }
        val hasText = !chatEditText.text.isNullOrEmpty()
        utilityButton.visibility = if (isExtended) View.VISIBLE else View.GONE

        if (isExtended) {
            if (hasText) {
                clearButton.visibility = View.VISIBLE
                speechButton.visibility = View.GONE
            } else {
                clearButton.visibility = View.GONE
                speechButton.visibility = View.VISIBLE
            }
        } else {
            clearButton.visibility = View.GONE
            speechButton.visibility = View.GONE
        }
    }

    private fun processAudioUri(uri: Uri) {
        lifecycleScope.launch {
            try {
                val mimeType = requireContext().contentResolver.getType(uri)
                val extension = uri.lastPathSegment?.substringAfterLast('.')?.lowercase() ?: "wav"

                // Validate audio format
                val supportedFormats =
                    setOf("wav", "mp3", "flac", "m4a", "ogg", "webm", "aac", "opus")
                val formatFromMime = when (mimeType) {
                    "audio/wav", "audio/x-wav" -> "wav"
                    "audio/mpeg", "audio/mp3" -> "mp3"
                    "audio/flac" -> "flac"
                    "audio/mp4", "audio/x-m4a" -> "m4a"
                    "audio/ogg" -> "ogg"
                    "audio/webm" -> "webm"
                    "audio/aac" -> "aac"
                    "audio/opus", "application/ogg" -> "opus"
                    else -> extension
                }


                if (formatFromMime !in supportedFormats && extension !in supportedFormats) {
                    Toast.makeText(requireContext(), "Unsupported audio format", Toast.LENGTH_SHORT)
                        .show()
                    return@launch
                }

                val audioFormat =
                    if (formatFromMime in supportedFormats) formatFromMime else extension

                val bytes = withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }

                if (bytes == null || bytes.size > 25_000_000) {
                    Toast.makeText(
                        requireContext(),
                        "Audio too large (max 25MB)",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }

                selectedAudioBytes = bytes
                selectedAudioFormat = audioFormat

                // Show audio attachment indicator
                previewImageView.setImageResource(android.R.drawable.ic_media_play) // or use a custom ic_audio
                attachmentPreviewContainer.visibility = View.VISIBLE
                Toast.makeText(requireContext(), "Audio attached", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(
                    requireContext(),
                    "Failed to read audio: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // 🚀 synthesizeToWavFile (MINIMAL CHANGE - still queues with utteranceId)
    private fun synthesizeToWavFile(text: String, position: Int) {
        val safeText = text.take(3900)
        val context = requireContext()

        if (safeText.length < text.length) {
            Toast.makeText(context, "Text truncated for TTS (too long)", Toast.LENGTH_SHORT).show()
        }

        try {
            val timestamp = System.currentTimeMillis()
            val utteranceId = "TTS_SAVE_${timestamp}_${position}"
            val tempFile = File(context.cacheDir, "temp_tts_${timestamp}.wav")
            // val fileName = "TTS_${timestamp}_msg${position}.wav"  // For Toast tracking

            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }

            val result = textToSpeech.synthesizeToFile(
                safeText,
                params,
                tempFile,
                utteranceId
            )

            when (result) {
                TextToSpeech.SUCCESS -> {
                    Toast.makeText(context, "Audio generating...", Toast.LENGTH_SHORT).show()
                    //  Log.d("TTS", "✅ Queued TTS: $utteranceId → ${tempFile.absolutePath}")
                }

                else -> {
                    Toast.makeText(context, "❌ TTS wav failed (code: $result)", Toast.LENGTH_SHORT)
                        .show()
                    //   Log.e("TTS", "synthesizeToFile failed: $result")
                }
            }

        } catch (e: Exception) {
            //  Log.e("TTS", "Queue error", e)
            Toast.makeText(context, "Error queuing TTS: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun speakText(text: String, position: Int) {
        if (isSpeaking) {
            if (position == currentSpeakingPosition) {
                // Stop current speech
                textToSpeech.stop()
                onSpeechFinished()
            } else {
                // Stop old and start new
                textToSpeech.stop()
                onSpeechFinished()
                // Start new
                isSpeaking = true
                currentSpeakingPosition = position
                chatAdapter.updateTtsState(isSpeaking, currentSpeakingPosition)
                // flashissue: Update icon directly if holder is attached, else notify
                updateIconDirectlyOrNotify(position, R.drawable.ic_stop_circle)
                val safeText = text.take(3900)
                if (safeText.length < text.length) {
                    Toast.makeText(
                        requireContext(),
                        "Text truncated for TTS (too long)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                textToSpeech.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, "tts_utterance")
            }
        } else {
            isSpeaking = true
            currentSpeakingPosition = position
            chatAdapter.updateTtsState(isSpeaking, currentSpeakingPosition)
            updateIconDirectlyOrNotify(position, R.drawable.ic_stop_circle)
            val safeText = text.take(3900)
            if (safeText.length < text.length) {
                Toast.makeText(
                    requireContext(),
                    "Text truncated for TTS (too long)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            textToSpeech.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, "tts_utterance")
        }
    }
    private fun langToExtension(lang: String): String? = when (lang.lowercase().trim()) {
        "kotlin", "kt" -> "kt"
        "java" -> "java"
        "diff", "patch" -> "diff"
        "python", "py" -> "py"
        "javascript", "js" -> "js"
        "typescript", "ts" -> "ts"
        "html", "htm" -> "html"
        "svg" -> "svg"
        "css" -> "css"
        "json" -> "json"
        "xml" -> "xml"
        "sql" -> "sql"
        "bash", "sh", "zsh", "shell" -> "sh"
        "yaml", "yml" -> "yaml"
        "markdown", "md" -> "md"
        "cpp", "c++" -> "cpp"
        "c" -> "c"
        "rust", "rs" -> "rs"
        "go" -> "go"
        "text", "txt", "" -> null // fall back to content detection
        else -> lang.lowercase().trim()
    }
    private val hasMermaidAsset: Boolean by lazy {
        try {
            requireContext().assets.open("mermaid.min.js").use { true }
        } catch (_: Exception) {
            false
        }
    }
    private fun openDiffArtifact(rawDiff: String) {
        val escaped = rawDiff
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        val wrappedHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes">
            <style>
                * { box-sizing: border-box; margin: 0; padding: 0; }
                html, body {
                    background: #18191A;
                    color: #D8DEE9;
                    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
                    font-size: 12.5px;
                    line-height: 1.5;
                }
                .toolbar {
                    position: sticky;
                    top: 0;
                    z-index: 10;
                    display: flex;
                    align-items: center;
                    justify-content: space-between;
                    gap: 8px;
                    padding: 8px 10px;
                    background: #121314;
                    border-bottom: 1px solid #2A2D32;
                }
                .stats {
                    font-size: 12px;
                    white-space: nowrap;
                }
                .stat-add { color: #56D364; font-weight: 600; margin-right: 6px; }
                .stat-del { color: #FF7B72; font-weight: 600; }
                .toggle-group {
                    display: flex;
                    background: #1E2024;
                    border-radius: 14px;
                    padding: 2px;
                    gap: 2px;
                }
                .toggle-group button {
                    border: none;
                    border-radius: 12px;
                    padding: 5px 10px;
                    font-size: 12px;
                    color: #A0A8B0;
                    background: transparent;
                    cursor: pointer;
                }
                .toggle-group button.active {
                    background: #32363D;
                    color: #FFFFFF;
                }
                .wrap-btn {
                    border: none;
                    border-radius: 12px;
                    padding: 5px 9px;
                    font-size: 12px;
                    color: #A0A8B0;
                    background: #1E2024;
                    cursor: pointer;
                }
                .wrap-btn.active {
                    background: #32363D;
                    color: #FFFFFF;
                }
                #diff {
                    overflow-x: auto;
                    padding-bottom: 48px;
                }
                table {
                    width: 100%;
                    border-collapse: collapse;
                    table-layout: auto;
                }
                td {
                    padding: 1px 6px;
                    vertical-align: top;
                    white-space: pre;
                }
                body.wrap td.code {
                    white-space: pre-wrap;
                    word-break: break-word;
                }
                td.ln {
                    width: 1%;
                    min-width: 34px;
                    text-align: right;
                    color: #6E7681;
                    user-select: none;
                    padding: 1px 6px;
                    border-right: 1px solid #26292E;
                }
                tr.add td { background: rgba(46, 160, 67, 0.16); }
                tr.add td.ln { background: rgba(46, 160, 67, 0.24); color: #7EE787; }
                tr.del td { background: rgba(248, 81, 73, 0.16); }
                tr.del td.ln { background: rgba(248, 81, 73, 0.24); color: #FFA198; }
                tr.hunk td {
                    background: rgba(56, 139, 253, 0.15);
                    color: #79C0FF;
                    padding: 4px 8px;
                    border-top: 1px solid #26292E;
                    border-bottom: 1px solid #26292E;
                }
                tr.meta td {
                    background: #1F2227;
                    color: #8B949E;
                    font-weight: 600;
                    padding: 3px 8px;
                }
                td.split-add { background: rgba(46, 160, 67, 0.16); }
                td.split-del { background: rgba(248, 81, 73, 0.16); }
                td.split-empty { background: #141517; }
                td.split-ln-add { background: rgba(46, 160, 67, 0.24); color: #7EE787; }
                td.split-ln-del { background: rgba(248, 81, 73, 0.24); color: #FFA198; }
                .divider { border-left: 2px solid #2A2D32; }
            </style>
        </head>
        <body>
            <div class="toolbar">
                <div class="stats" id="stats"></div>
                <div style="display:flex; gap:6px; align-items:center;">
                    <button class="wrap-btn" id="wrapBtn" onclick="toggleWrap()">Wrap</button>
                    <div class="toggle-group">
                        <button id="btnUnified" class="active" onclick="setMode('unified')">Unified</button>
                        <button id="btnSplit" onclick="setMode('split')">Split</button>
                    </div>
                </div>
            </div>
            <div id="diff"></div>
            <script id="raw-diff" type="text/plain">$escaped</script>
            <script>
                const raw = document.getElementById('raw-diff').textContent;
                const lines = raw.replace(/\r\n/g, '\n').split('\n');
                const parsed = [];
                let oldLn = 0, newLn = 0, adds = 0, dels = 0;

                for (const line of lines) {
                    if (line.startsWith('@@')) {
                        const m = line.match(/@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/);
                        if (m) {
                            oldLn = parseInt(m[1], 10);
                            newLn = parseInt(m[2], 10);
                        }
                        parsed.push({ type: 'hunk', text: line });
                    } else if (
                        line.startsWith('diff --git') ||
                        line.startsWith('index ') ||
                        line.startsWith('--- ') ||
                        line.startsWith('+++ ') ||
                        line.startsWith('new file mode') ||
                        line.startsWith('deleted file mode')
                    ) {
                        parsed.push({ type: 'meta', text: line });
                    } else if (line.startsWith('+')) {
                        adds++;
                        parsed.push({ type: 'add', oldNum: '', newNum: newLn || '', text: line });
                        if (newLn) newLn++;
                    } else if (line.startsWith('-')) {
                        dels++;
                        parsed.push({ type: 'del', oldNum: oldLn || '', newNum: '', text: line });
                        if (oldLn) oldLn++;
                    } else if (line.startsWith('\\ No newline')) {
                        parsed.push({ type: 'meta', text: line });
                    } else {
                        parsed.push({ type: 'ctx', oldNum: oldLn || '', newNum: newLn || '', text: line });
                        if (oldLn) oldLn++;
                        if (newLn) newLn++;
                    }
                }

                document.getElementById('stats').innerHTML =
                    '<span class="stat-add">+' + adds + '</span>' +
                    '<span class="stat-del">-' + dels + '</span>';

                function td(cls, text) {
                    const el = document.createElement('td');
                    el.className = cls;
                    el.textContent = text;
                    return el;
                }

                function renderUnified() {
                    const table = document.createElement('table');
                    for (const item of parsed) {
                        const tr = document.createElement('tr');
                        if (item.type === 'hunk' || item.type === 'meta') {
                            tr.className = item.type;
                            const cell = td('code', item.text);
                            cell.colSpan = 3;
                            tr.appendChild(cell);
                        } else {
                            tr.className = item.type;
                            tr.appendChild(td('ln', item.oldNum));
                            tr.appendChild(td('ln', item.newNum));
                            tr.appendChild(td('code', item.text));
                        }
                        table.appendChild(tr);
                    }
                    const container = document.getElementById('diff');
                    container.innerHTML = '';
                    container.appendChild(table);
                }

                function renderSplit() {
                    const table = document.createElement('table');
                    let i = 0;
                    while (i < parsed.length) {
                        const item = parsed[i];
                        if (item.type === 'hunk' || item.type === 'meta') {
                            const tr = document.createElement('tr');
                            tr.className = item.type;
                            const cell = td('code', item.text);
                            cell.colSpan = 4;
                            tr.appendChild(cell);
                            table.appendChild(tr);
                            i++;
                        } else if (item.type === 'ctx') {
                            const tr = document.createElement('tr');
                            tr.appendChild(td('ln', item.oldNum));
                            tr.appendChild(td('code', item.text));
                            tr.appendChild(td('ln divider', item.newNum));
                            tr.appendChild(td('code', item.text));
                            table.appendChild(tr);
                            i++;
                        } else {
                            const delsBlock = [];
                            const addsBlock = [];
                            while (i < parsed.length && parsed[i].type === 'del') {
                                delsBlock.push(parsed[i++]);
                            }
                            while (i < parsed.length && parsed[i].type === 'add') {
                                addsBlock.push(parsed[i++]);
                            }
                            const rows = Math.max(delsBlock.length, addsBlock.length);
                            for (let r = 0; r < rows; r++) {
                                const tr = document.createElement('tr');
                                const left = delsBlock[r];
                                const right = addsBlock[r];
                                if (left) {
                                    tr.appendChild(td('ln split-ln-del', left.oldNum));
                                    tr.appendChild(td('code split-del', left.text.slice(1)));
                                } else {
                                    tr.appendChild(td('ln split-empty', ''));
                                    tr.appendChild(td('code split-empty', ''));
                                }
                                if (right) {
                                    tr.appendChild(td('ln divider split-ln-add', right.newNum));
                                    tr.appendChild(td('code split-add', right.text.slice(1)));
                                } else {
                                    tr.appendChild(td('ln divider split-empty', ''));
                                    tr.appendChild(td('code split-empty', ''));
                                }
                                table.appendChild(tr);
                            }
                        }
                    }
                    const container = document.getElementById('diff');
                    container.innerHTML = '';
                    container.appendChild(table);
                }

                let currentMode = 'unified';
                function setMode(mode) {
                    currentMode = mode;
                    document.getElementById('btnUnified').classList.toggle('active', mode === 'unified');
                    document.getElementById('btnSplit').classList.toggle('active', mode === 'split');
                    if (mode === 'split') renderSplit();
                    else renderUnified();
                }

                function toggleWrap() {
                    const wrapped = document.body.classList.toggle('wrap');
                    document.getElementById('wrapBtn').classList.toggle('active', wrapped);
                }

                renderUnified();
            </script>
        </body>
        </html>
    """.trimIndent()

        openHtmlArtifact(wrappedHtml, "Diff Viewer")
    }

    private fun openJsonArtifact(rawJson: String) {
        val escaped = rawJson
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        val wrappedHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes">
            <style>
                * { box-sizing: border-box; margin: 0; padding: 0; }
                html, body {
                    background: #18191A;
                    color: #E0E0E0;
                    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
                    font-size: 13px;
                    line-height: 1.5;
                }
                .toolbar {
                    position: sticky;
                    top: 0;
                    z-index: 10;
                    display: flex;
                    gap: 6px;
                    align-items: center;
                    padding: 8px 10px;
                    background: #121314;
                    border-bottom: 1px solid #2A2D32;
                }
                .toolbar input {
                    flex: 1;
                    min-width: 0;
                    background: #1E2024;
                    color: #E0E0E0;
                    border: 1px solid #32363D;
                    border-radius: 16px;
                    padding: 6px 12px;
                    font-size: 13px;
                    outline: none;
                }
                .toolbar input:focus { border-color: #6B8AFA; }
                .toolbar button {
                    background: #2A2D32;
                    color: #E0E0E0;
                    border: none;
                    border-radius: 14px;
                    padding: 6px 10px;
                    font-size: 12px;
                    white-space: nowrap;
                    cursor: pointer;
                }
                .toolbar button:active { background: #3A3F47; }
                #tree {
                    padding: 12px 12px 72px 12px;
                    overflow-x: auto;
                }
                .node { margin-left: 16px; }
                .root { margin-left: 0; }
                .row {
                    white-space: nowrap;
                    padding: 1px 4px;
                    border-radius: 4px;
                }
                .toggle {
                    display: inline-block;
                    width: 16px;
                    color: #888;
                    cursor: pointer;
                    user-select: none;
                    text-align: center;
                }
                .spacer { display: inline-block; width: 16px; }
                .key {
                    color: #79C0FF;
                    cursor: pointer;
                }
                .key:active { text-decoration: underline; }
                .colon { color: #8B949E; }
                .str { color: #A5D6FF; }
                .num { color: #FFA657; }
                .bool { color: #FF7B72; }
                .nil { color: #8B949E; font-style: italic; }
                .meta { color: #6E7681; font-size: 11px; margin-left: 4px; }
                .brace { color: #C9D1D9; }
                .collapsed > .children { display: none; }
                .collapsed > .row .toggle::before { content: '▸'; }
                .expanded > .row .toggle::before { content: '▾'; }
                .hit > .row { background: rgba(255, 200, 60, 0.2); }
                .err {
                    color: #FF7B72;
                    white-space: pre-wrap;
                    padding: 16px;
                    font-size: 13px;
                }
                #toast {
                    position: fixed;
                    bottom: 18px;
                    left: 50%;
                    transform: translateX(-50%);
                    background: rgba(18, 19, 20, 0.92);
                    color: #FFF;
                    border: 1px solid rgba(255, 255, 255, 0.14);
                    padding: 6px 14px;
                    border-radius: 18px;
                    font-size: 12px;
                    opacity: 0;
                    pointer-events: none;
                    transition: opacity 0.2s;
                }
                #toast.show { opacity: 1; }
            </style>
        </head>
        <body>
            <div class="toolbar">
                <input id="search" type="search" placeholder="Search keys or values..." oninput="filterTree(this.value)">
                <button onclick="setAll(true)">Expand</button>
                <button onclick="setAll(false)">Collapse</button>
            </div>
            <div id="tree"></div>
            <div id="toast"></div>
            <script id="raw-json" type="application/json">$escaped</script>
            <script>
                const treeEl = document.getElementById('tree');
                const toastEl = document.getElementById('toast');
                let toastTimer = null;

                function showToast(msg) {
                    toastEl.textContent = msg;
                    toastEl.classList.add('show');
                    clearTimeout(toastTimer);
                    toastTimer = setTimeout(() => toastEl.classList.remove('show'), 1600);
                }

                function copyPath(path) {
                    if (navigator.clipboard && navigator.clipboard.writeText) {
                        navigator.clipboard.writeText(path).then(
                            () => showToast('Copied: ' + path),
                            () => showToast(path)
                        );
                    } else {
                        const ta = document.createElement('textarea');
                        ta.value = path;
                        document.body.appendChild(ta);
                        ta.select();
                        try { document.execCommand('copy'); showToast('Copied: ' + path); }
                        catch (_) { showToast(path); }
                        ta.remove();
                    }
                }

                function makeKeySpan(label, path) {
                    const s = document.createElement('span');
                    s.className = 'key';
                    s.textContent = label;
                    s.title = path;
                    s.onclick = (e) => { e.stopPropagation(); copyPath(path); };
                    return s;
                }

                function buildNode(value, keyLabel, path, isRoot, depth) {
                    const wrap = document.createElement('div');
                    wrap.className = isRoot ? 'root' : 'node';

                    const isArr = Array.isArray(value);
                    const isObj = value !== null && typeof value === 'object';

                    if (!isObj) {
                        const row = document.createElement('div');
                        row.className = 'row';
                        const sp = document.createElement('span');
                        sp.className = 'spacer';
                        row.appendChild(sp);

                        if (keyLabel !== null) {
                            row.appendChild(makeKeySpan('"' + keyLabel + '"', path));
                            const c = document.createElement('span');
                            c.className = 'colon';
                            c.textContent = ': ';
                            row.appendChild(c);
                        }

                        const v = document.createElement('span');
                        if (typeof value === 'string') {
                            v.className = 'str';
                            v.textContent = JSON.stringify(value);
                        } else if (typeof value === 'number') {
                            v.className = 'num';
                            v.textContent = String(value);
                        } else if (typeof value === 'boolean') {
                            v.className = 'bool';
                            v.textContent = String(value);
                        } else {
                            v.className = 'nil';
                            v.textContent = 'null';
                        }
                        row.appendChild(v);
                        wrap.dataset.search = ((keyLabel || '') + ' ' + String(value)).toLowerCase();
                        wrap.appendChild(row);
                        return wrap;
                    }

                    const entries = isArr
                        ? value.map((v, i) => [String(i), v])
                        : Object.entries(value);
                    const openBrace = isArr ? '[' : '{';
                    const closeBrace = isArr ? ']' : '}';

                    const expandedByDefault = depth < 2;
                    wrap.classList.add('branch', expandedByDefault ? 'expanded' : 'collapsed');

                    const row = document.createElement('div');
                    row.className = 'row';
                    row.style.cursor = 'pointer';

                    const toggle = document.createElement('span');
                    toggle.className = 'toggle';
                    row.appendChild(toggle);

                    if (keyLabel !== null) {
                        row.appendChild(makeKeySpan(isArr ? keyLabel : '"' + keyLabel + '"', path));
                        const c = document.createElement('span');
                        c.className = 'colon';
                        c.textContent = ': ';
                        row.appendChild(c);
                    }

                    const ob = document.createElement('span');
                    ob.className = 'brace';
                    ob.textContent = openBrace;
                    row.appendChild(ob);

                    const meta = document.createElement('span');
                    meta.className = 'meta';
                    meta.textContent = entries.length + (isArr ? ' items' : ' keys');
                    row.appendChild(meta);

                    const children = document.createElement('div');
                    children.className = 'children';

                    for (const [k, v] of entries) {
                        const childPath = isArr
                            ? path + '[' + k + ']'
                            : (/^[a-zA-Z_][a-zA-Z0-9_]*$/.test(k) ? path + '.' + k : path + '[' + JSON.stringify(k) + ']');
                        children.appendChild(buildNode(v, isArr ? null : k, childPath, false, depth + 1));
                    }

                    const closeRow = document.createElement('div');
                    closeRow.className = 'row';
                    const sp2 = document.createElement('span');
                    sp2.className = 'spacer';
                    closeRow.appendChild(sp2);
                    const cb = document.createElement('span');
                    cb.className = 'brace';
                    cb.textContent = closeBrace;
                    closeRow.appendChild(cb);
                    children.appendChild(closeRow);

                    row.onclick = () => {
                        wrap.classList.toggle('expanded');
                        wrap.classList.toggle('collapsed');
                    };

                    wrap.dataset.search = (keyLabel || '').toLowerCase();
                    wrap.appendChild(row);
                    wrap.appendChild(children);
                    return wrap;
                }

                function setAll(expand) {
                    document.querySelectorAll('.branch').forEach(b => {
                        b.classList.toggle('expanded', expand);
                        b.classList.toggle('collapsed', !expand);
                    });
                }

                function filterTree(query) {
                    const q = query.trim().toLowerCase();
                    document.querySelectorAll('.hit').forEach(el => el.classList.remove('hit'));
                    if (!q) return;

                    document.querySelectorAll('[data-search]').forEach(el => {
                        if (el.dataset.search.includes(q)) {
                            el.classList.add('hit');
                            let p = el.parentElement;
                            while (p && p !== treeEl) {
                                if (p.classList.contains('branch')) {
                                    p.classList.add('expanded');
                                    p.classList.remove('collapsed');
                                }
                                p = p.parentElement;
                            }
                        }
                    });
                }

                try {
                    const raw = document.getElementById('raw-json').textContent;
                    const parsed = JSON.parse(raw);
                    treeEl.appendChild(buildNode(parsed, null, '$', true, 0));
                } catch (e) {
                    treeEl.innerHTML = '<div class="err">Invalid JSON:\n' + e.message + '</div>';
                }
            </script>
        </body>
        </html>
    """.trimIndent()

        openHtmlArtifact(wrappedHtml, "JSON Tree")
    }



    private fun showSaveFileDialog(content: String, suggestedExt: String? = null) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_save_file, null)
        val fileNameInput =
            dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.fileNameInput)
        val fileExtensionInput =
            dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.fileExtensionInput)

        val trimmed = content.trimStart()
        val detectedExt = suggestedExt
            ?.trim()
            ?.removePrefix(".")
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()
            ?: when {
                // === PRIORITY 1: Markdown code fences (explicit language tags) ===
                content.contains("```svg", ignoreCase = true) -> "svg"
                content.contains("```mermaid", ignoreCase = true) -> "mmd"
                content.contains("```html", ignoreCase = true) ||
                        content.contains("```htm", ignoreCase = true) -> "html"

                content.contains("```kotlin", ignoreCase = true) ||
                        content.contains("```kt", ignoreCase = true) -> "kt"

                content.contains("```typescript", ignoreCase = true) ||
                        content.contains("```ts", ignoreCase = true) -> "ts"

                content.contains("```javascript", ignoreCase = true) ||
                        content.contains("```js", ignoreCase = true) -> "js"

                content.contains("```python", ignoreCase = true) ||
                        content.contains("```py", ignoreCase = true) -> "py"

                content.contains("```css", ignoreCase = true) -> "css"
                content.contains("```json", ignoreCase = true) -> "json"
                content.contains("```java", ignoreCase = true) -> "java"
                content.contains("```xml", ignoreCase = true) -> "xml"
                content.contains("```sql", ignoreCase = true) -> "sql"
                content.contains("```csv", ignoreCase = true) -> "csv"
                content.contains("```yaml", ignoreCase = true) ||
                        content.contains("```yml", ignoreCase = true) -> "yaml"
                content.contains("```bash", ignoreCase = true) ||
                        content.contains("```sh", ignoreCase = true) -> "sh"
                content.contains("```cpp", ignoreCase = true) ||
                        content.contains("```c++", ignoreCase = true) -> "cpp"
                content.contains("```markdown", ignoreCase = true) ||
                        content.contains("```md", ignoreCase = true) -> "md"

                // === PRIORITY 2: Content-based detection (plain text without fences) ===
                // SVG & HTML FIRST (before JS) because they can contain <script> tags
                trimmed.startsWith("<svg", ignoreCase = true) ||
                        content.contains("<svg ", ignoreCase = true) && content.contains("</svg>", ignoreCase = true) -> "svg"

                content.contains("<!DOCTYPE html>", ignoreCase = true) ||
                        content.contains("<html", ignoreCase = true) -> "html"

                // Kotlin
                content.contains(" fun ", ignoreCase = true) ||
                        (content.contains("class ", ignoreCase = true) && content.contains("{")) -> "kt"

                // JavaScript - only if NOT HTML
                !content.contains("<html", ignoreCase = true) &&
                        (content.contains("const ", ignoreCase = true) ||
                                content.contains("let ", ignoreCase = true)) &&
                        content.contains("{") -> "js"

                // Python
                content.contains("def ", ignoreCase = true) ||
                        (content.contains("import ", ignoreCase = true) && content.contains(":")) -> "py"

                else -> "txt"
            }

        fileExtensionInput.setText(detectedExt)

        val dialog = MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Save As File")
            .setView(dialogView)
            .setPositiveButton("Save") { _, _ ->
                val fileName = fileNameInput.text?.toString()?.trim() ?: ""
                // Strip any leading dot so typing ".svg" doesn't double up
                val extension = fileExtensionInput.text?.toString()?.trim()?.removePrefix(".")?.lowercase() ?: ""

                if (fileName.isNotEmpty() && extension.isNotEmpty()) {
                    viewModel.saveFileWithName(fileName, extension, content)
                } else {
                    Toast.makeText(
                        context,
                        "Please enter both file name and extension",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()

        dialog.window?.setDimAmount(0.8f)
        dialog.window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
        val saveButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        fileNameInput.showKeyboard()
        fileNameInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                saveButton.isEnabled = !s.isNullOrBlank()
            }
        })
        saveButton.isEnabled = false
    }


    private fun updateIconDirectlyOrNotify(position: Int, @DrawableRes iconRes: Int) {
        val lm = chatRecyclerView.layoutManager as? LinearLayoutManager ?: return
        val vh = lm.findViewByHolder(position)          // extension below
        if (vh is ChatAdapter.AssistantViewHolder && vh.itemView.isAttachedToWindow) {
            vh.ttsButton.setImageResource(iconRes)      // fast path – no flash
        } else {
            chatAdapter.notifyItemChanged(position)     // slow path
        }
    }

    /* helper – returns the ViewHolder that is *currently* bound to the given adapter position */
    private fun LinearLayoutManager.findViewByHolder(pos: Int): RecyclerView.ViewHolder? {
        return findViewByPosition(pos)?.let { chatRecyclerView.getChildViewHolder(it) }
    }

    private fun onSpeechFinished() {
        isSpeaking = false
        val pos = currentSpeakingPosition
        currentSpeakingPosition = -1
        chatAdapter.updateTtsState(isSpeaking, currentSpeakingPosition)
        if (pos != -1) {
            // flashissue: Update icon directly if holder is attached, else notify
            updateIconDirectlyOrNotify(pos, R.drawable.ic_volume_up)
        }
    }

    private fun updateButtonVisibility() {
        if (clearButton.isGone && speechButton.isGone) return

        val hasText = !chatEditText.text.isNullOrEmpty()

        if (isPttMode()) {
            // PTT mode: speechButton = "back to text" toggle, ALWAYS visible
            speechButton.setIconResource(R.drawable.ic_keyboard)
            speechButton.visibility = View.VISIBLE
            clearButton.visibility = if (hasText) View.VISIBLE else View.GONE
        } else {
            speechButton.setIconResource(R.drawable.ic_mic)
            if (hasText) {
                clearButton.visibility = View.VISIBLE
                speechButton.visibility = View.GONE
            } else {
                clearButton.visibility = View.GONE
                speechButton.visibility = View.VISIBLE
            }
        }
    }

    override fun handleKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (isSpeaking) return false // Let the system handle Volume Up

                // NEW: Singular reading mode → step to the PREVIOUS AI bubble (skip user bubbles)
                if (doVolScroll && isReadingMode && readerFocusPosition != null) {
                    when {
                        event?.isLongPress == true -> jumpReaderFocus(toEnd = false) // first AI bubble
                        event?.repeatCount == 0 -> stepReaderFocus(forward = false)
                    }
                    return true // always consume so volume doesn't change while reading
                }

                // Existing behavior (full reader mode / normal chat) — unchanged
                val hasMessages = (viewModel.chatMessages.value?.size ?: 0) > 0
                if (doVolScroll && hasMessages) {
                    when {
                        event?.isLongPress == true -> {
                            scrollToTopButton.performClick()
                            scrollToPreviousScreen()
                        }

                        event?.repeatCount == 0 -> scrollToPreviousScreen()
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (isSpeaking) return false // Let the system handle Volume Down

                // NEW: Singular reading mode → step to the NEXT AI bubble (skip user bubbles)
                if (doVolScroll && isReadingMode && readerFocusPosition != null) {
                    when {
                        event?.isLongPress == true -> jumpReaderFocus(toEnd = true) // last AI bubble
                        event?.repeatCount == 0 -> stepReaderFocus(forward = true)
                    }
                    return true
                }

                // Existing behavior — unchanged
                val messages = viewModel.chatMessages.value ?: emptyList()
                if (doVolScroll && messages.isNotEmpty()) {
                    when {
                        event?.isLongPress == true -> {
                            scrollToBottomButton.performClick()
                            scrollToNextScreen()
                        }

                        event?.repeatCount == 0 -> scrollToNextScreen()
                    }
                    return true
                }
            }

            // Add more fragment-specific shortcuts here
        }
        return false // Event not handled by this fragment
    }

    private fun showMenu() {
        liftHeaderAboveDim()                    // menu popup above the dim layer
        headerContainer.visibility = View.VISIBLE
        applyAutoHideTopBar()   // now sees headerContainer.isVisible == true → top bar VISIBLE
        chatRecyclerView.post { showOverlay() }   // post so topBarLayout.bottom is fresh
        updateChatMemoryButtonText()
        chatMemoryMenuButton.isVisible = true
        updateMenuRowVisibilities()
        if (centerWatermarkIcon.isVisible) {
            centerWatermarkIcon.animate().alpha(0f).setDuration(300).start()
        }
    }

    private fun hideMenu() {
        overlayView?.visibility = View.GONE
        headerContainer.visibility = View.GONE
        returnHeaderToChatFrame()
        applyAutoHideTopBar()
        val hasMessages = !(viewModel.chatMessages.value.isNullOrEmpty())
        if (!hasMessages && sharedPreferencesHelper.isWatermarkIconVisible()) {  // ← NEW
            centerWatermarkIcon.visibility = View.VISIBLE
            centerWatermarkIcon.animate().alpha(0.50f).setDuration(300).start()
        }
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

        val context = requireContext()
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
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No file manager found", Toast.LENGTH_SHORT).show()
        }
    }


    private fun applyPttRestIconSize() {
        pttButton.post {
            val shortestSide = minOf(pttButton.width, pttButton.height)
            // Icon = ~45% of the button, but never smaller than 64dp
            val minPx = (64 * resources.displayMetrics.density).toInt()
            pttRestIconPx = (shortestSide * 0.45f).toInt().coerceAtLeast(minPx)
            pttButton.iconSize = pttRestIconPx
        }
    }

    private fun correctInputText() {
        val inputText = chatEditText.text.toString().trim()
        when {
            inputText.isBlank() -> return
            viewModel.activeChatApiKey.isBlank() ->
                Toast.makeText(requireContext(), "API Key is not set.", Toast.LENGTH_SHORT).show()

            else -> {
                magicCorrectButton.isSelected = true
                lifecycleScope.launch {
                    val corrected = viewModel.correctText(inputText)
                    if (!corrected.isNullOrBlank()) {
                        chatEditText.setText(corrected)
                        chatEditText.setSelection(corrected.length)
                    } else {
                        Toast.makeText(requireContext(), "Correction failed", Toast.LENGTH_SHORT)
                            .show()
                    }
                    magicCorrectButton.isSelected = false
                }
            }
        }
    }

    private fun updateChatMemoryButtonText() {
        val count = sharedPreferencesHelper.getChatMemoryCount()
        chatMemoryMenuButton.text = if (count == Int.MAX_VALUE) "All" else count.toString()
    }


    private fun scrollToNextScreen() {
        chatRecyclerView.post {
            val page = chatRecyclerView.height -
                    chatRecyclerView.paddingTop - chatRecyclerView.paddingBottom
            chatRecyclerView.smoothScrollBy(0, page)
            updateScrollButtonsVisibility()
        }
    }

    private fun scrollToPreviousScreen() {
        chatRecyclerView.post {
            val page = chatRecyclerView.height -
                    chatRecyclerView.paddingTop - chatRecyclerView.paddingBottom
            chatRecyclerView.smoothScrollBy(0, -page)
            updateScrollButtonsVisibility()
        }
    }

    private fun updateScrollButtonsVisibility() {
        if (!isScrollersEnabled || isReadingMode) {
            scrollToTopButton.visibility = View.INVISIBLE
            scrollToBottomButton.visibility = View.INVISIBLE
            return
        }
        chatRecyclerView.post {
            if (!isScrollersEnabled || isReadingMode) {
                scrollToTopButton.visibility = View.INVISIBLE
                scrollToBottomButton.visibility = View.INVISIBLE
                return@post
            }
            val canScrollUp = chatRecyclerView.canScrollVertically(-1)
            val canScrollDown = chatRecyclerView.canScrollVertically(1)
            scrollToTopButton.visibility = if (canScrollUp) View.VISIBLE else View.INVISIBLE
            scrollToBottomButton.visibility = if (canScrollDown) View.VISIBLE else View.INVISIBLE
        }
    }
    private fun hideDock() {
        if (isReadingMode || isSearchActive) return
        isDockHidden = true
        collapseExpandedInput()
        chatInputContainer.visibility = View.GONE
        dockHandleContainer.visibility = View.VISIBLE

        if (!sharedPreferencesHelper.getAutoHideTopBarEnabled()) {
            topBarLayout.visibility = View.GONE
            ViewCompat.requestApplyInsets(chatRecyclerView)
        }
    }

    private fun showDock() {
        isDockHidden = false
        dockHandleContainer.visibility = View.GONE
        if (!isReadingMode && !isSearchActive) {
            chatInputContainer.visibility = View.VISIBLE
        }

        if (!sharedPreferencesHelper.getAutoHideTopBarEnabled() && !isReadingMode) {
            topBarLayout.visibility = View.VISIBLE
            ViewCompat.requestApplyInsets(chatRecyclerView)
            ViewCompat.requestApplyInsets(chatInputContainer)
        }
    }


    private fun showSaveChatDialogWithResultApi() {
        val dialog = SaveChatDialogFragment()
        childFragmentManager.setFragmentResultListener(
            SaveChatDialogFragment.REQUEST_KEY,
            viewLifecycleOwner
        ) { key, bundle ->
            if (key == SaveChatDialogFragment.REQUEST_KEY) {
                val title = bundle.getString(SaveChatDialogFragment.BUNDLE_KEY_TITLE)
                if (!title.isNullOrBlank()) {
                    // UPDATED: Extract saveAsNew and pass to ViewModel
                    val saveAsNew = bundle.getBoolean("save_as_new", false)
                    viewModel.saveCurrentChat(title, saveAsNew)

                    // Optional: Feedback
                    // val sessionId = bundle.getLong("session_id", -1L)  // Still available for toasts if needed
                    if (saveAsNew) {
                        // e.g., Toast.makeText(context, "Chat saved as new!", Toast.LENGTH_SHORT).show()
                    } else {
                        // e.g., Toast.makeText(context, "Chat updated!", Toast.LENGTH_SHORT).show()
                    }
                    // buttonsContainer.visibility = View.GONE
                    // modelNameTextView.isVisible = false
                }
            }
        }

        dialog.show(childFragmentManager, SaveChatDialogFragment.TAG)
    }

    private fun formatModelName(modelString: String): String {
        return modelString.substringAfterLast("/")
            .substringBefore("@")
            .substringBefore(":")
    }

    private fun setupTextFilePicker() {
        attachmentButton.setOnClickListener {
            // Launch multi-picker with primary MIME (broadens to text-like; client-side filters the rest)
            val mimeType = "*/*"  // Or "text/plain" for stricter start; fallback handles .kt etc.
            textFilePicker.launch(mimeType)
        }

        attachmentButton.setOnLongClickListener {
            showAttachedFiles()
            true
        }
    }

    private fun animatePttIcon(scaleUp: Boolean, targetColorHex: String) {
        iconAnimator?.cancel()

        val startSize = pttButton.iconSize
        val endSize = if (scaleUp) {
            (pttRestIconPx * 1.4f).toInt()          // pressed: 40% bigger
        } else {
            if (pttRestIconPx > 0) pttRestIconPx     // released: back to computed rest size
            else (64 * resources.displayMetrics.density).toInt()
        }

        iconAnimator = ValueAnimator.ofInt(startSize, endSize).apply {
            duration = 180
            addUpdateListener { animator ->
                pttButton.iconSize = animator.animatedValue as Int
            }
            start()
        }
        pttButton.iconTint = ColorStateList.valueOf(targetColorHex.toColorInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPttButton() {
        updatePttButtonVisibility()

        pttButton.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    if (ContextCompat.checkSelfPermission(
                            requireContext(), Manifest.permission.RECORD_AUDIO
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        startVoiceRecording()
                        fromPtt = true
                        // Grow the icon to 52dp and turn it red/active
                        animatePttIcon(scaleUp = true, targetColorHex = "#ff0002")
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    // Return to normal 32dp and original gray tint
                    animatePttIcon(scaleUp = false, targetColorHex = "#A8A8A8")
                    if (isRecording) stopVoiceRecording()
                    true
                }

                else -> false
            }
        }
        pttButton.setOnLongClickListener { true }
    }


    private fun isPttMode(): Boolean =
        sharedPreferencesHelper.getPushToTalkEnabled() &&
                sharedPreferencesHelper.getVoiceInputProvider() != "off"

    private fun updatePttButtonVisibility() {
        if (!::pttButton.isInitialized) return
        val ptt = isPttMode()

        pttButton.visibility = if (ptt) View.VISIBLE else View.GONE

        // PTT owns the whole input area — text box hidden whenever PTT is on.
        // This is correct in BOTH states:
        //   collapsed PTT  -> GONE (PTT fills the row)
        //   expanded PTT   -> GONE (PTT fills the screen)
        //   expanded normal-> VISIBLE (full-height text box, as before)
        chatEditText.visibility = if (ptt) View.GONE else View.VISIBLE
        if (ptt) applyPttRestIconSize()   // ← size the icon once the button is actually laid out

        updateButtonVisibility()   // keep the keyboard-toggle icon in sync
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingTranscribeButton() {
        updateFloatingImmersiveVisibility()

        // Restore saved drag position (if any)
        val [savedX, savedY] = sharedPreferencesHelper.getFloatingTranscribePos()
        if (savedX >= 0 && savedY >= 0) {
            floatingTranscribeButton.post {
                val lp = floatingTranscribeButton.layoutParams as FrameLayout.LayoutParams
                lp.leftMargin = savedX
                lp.topMargin = savedY
                lp.gravity = Gravity.TOP or Gravity.START
                floatingTranscribeButton.layoutParams = lp
            }
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        floatingTranscribeButton.setOnTouchListener { v, event ->
            val lp = v.layoutParams as FrameLayout.LayoutParams

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    // ✅ Measure REAL position: convert view coords → parent-relative margins.
                    // Works regardless of gravity (end-anchored XML default, or start-anchored saved pos).
                    val parentLoc = IntArray(2)
                    val viewLoc = IntArray(2)
                    (v.parent as View).getLocationOnScreen(parentLoc)
                    v.getLocationOnScreen(viewLoc)

                    initialX = viewLoc[0] - parentLoc[0]
                    initialY = viewLoc[1] - parentLoc[1]
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY

                    if (!isDragging && (abs(dx) > 10 || abs(dy) > 10)) {
                        isDragging = true
                        // Switch to START gravity ONCE, using the measured position,
                        // so the button stays exactly where it visually is.
                        lp.gravity = Gravity.TOP or Gravity.START
                        lp.leftMargin = initialX
                        lp.topMargin = initialY
                    }

                    if (isDragging) {
                        lp.leftMargin = initialX + dx.toInt()
                        lp.topMargin = initialY + dy.toInt()
                        v.layoutParams = lp
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        sharedPreferencesHelper.saveFloatingTranscribePos(
                            lp.leftMargin, lp.topMargin
                        )
                    } else if (event.action == MotionEvent.ACTION_UP) {
                        toggleReadingMode()
                    }
                    true
                }

                else -> false
            }
        }
    }


    private fun updateFloatingImmersiveVisibility() {
        if (!::floatingTranscribeButton.isInitialized) return
        val enabled = sharedPreferencesHelper.getFloatingTranscribeEnabled()
        val hasMessages = !(viewModel.chatMessages.value.isNullOrEmpty())
        // Show on chat screen only with messages; always while in reading mode
        floatingTranscribeButton.visibility =
            if (enabled && (hasMessages || isReadingMode)) View.VISIBLE else View.GONE
    }

    private fun setupPlusButtonListener() {
        plusButton.setOnClickListener {
            hideKeyboard()
            val model = viewModel.activeChatModel.value
            if (model != null && viewModel.isTranscriptionModel(model)) {
                audioPicker.launch(arrayOf("audio/*"))
                return@setOnClickListener
            }
            if (model == null || !viewModel.isVisionModel(model)) {
                Toast.makeText(
                    requireContext(),
                    "Image/PDF selection not supported for the current model.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            // NEW: Check if vision model supports PDF (all do, but future-proof)
            val supportsPdf = true // Or add model check if needed

            val items = mutableListOf("Take a Photo", "Choose from Gallery")
            if (supportsPdf) items.add("Choose PDF") // NEW: Add PDF option

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Load Image or PDF")
                .setItems(items.toTypedArray()) { _, which ->
                    when (which) {
                        0 -> { // Take Photo
                            if (ContextCompat.checkSelfPermission(
                                    requireContext(),
                                    Manifest.permission.CAMERA
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            } else {
                                launchCamera()
                            }
                        }

                        1 -> { // Gallery
                            val remainingSlots = MAX_ATTACHED_IMAGES - selectedImages.size
                            if (remainingSlots <= 0) {
                                Toast.makeText(
                                    requireContext(),
                                    "Maximum $MAX_ATTACHED_IMAGES images allowed",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@setItems
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val intent = Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                                    type = "image/*"
                                    if (remainingSlots > 1) {
                                        putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, remainingSlots)
                                    }
                                }
                                imagePicker.launch(intent)
                            } else {
                                val allowedMimeTypes = arrayOf(
                                    "image/jpeg",
                                    "image/png",
                                    "image/webp",
                                    "image/gif"
                                )
                                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "image/*"
                                    putExtra(Intent.EXTRA_MIME_TYPES, allowedMimeTypes)
                                    if (remainingSlots > 1) {
                                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                                    }
                                }
                                imagePicker.launch(intent)
                            }
                        }

                        2 -> { // Choose PDF
                            pdfPicker.launch(arrayOf("application/pdf"))  // NEW: Launches document picker with PDF filter
                        }

                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        // In setupPlusButtonListener(), after the existing setOnClickListener block
        plusButton.setOnLongClickListener {
            val model = viewModel.activeChatModel.value
            if (viewModel.isTranscriptionModel(model)) {
                audioPicker.launch(arrayOf("audio/*"))
                return@setOnLongClickListener true
            }
            if (model == null || !viewModel.isVisionModel(model)) {
                Toast.makeText(
                    requireContext(),
                    "Image selection not supported for the current model.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnLongClickListener false
            }

            // Direct camera launch on long-click
            if (ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.CAMERA
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } else {
                launchCamera()
            }
            true  // Consume long-click
        }

    }
    private fun startSpeechRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now...")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        val prefs = SharedPreferencesHelper(requireContext())
        val savedPkg = prefs.getOnDeviceSttPackage()

        if (!savedPkg.isNullOrBlank()) {
            val targetedIntent = Intent(intent).setPackage(savedPkg)
            if (targetedIntent.resolveActivity(requireContext().packageManager) != null) {
                try {
                    speechLauncher.launch(targetedIntent)
                    return
                } catch (_: Exception) {
                    // Fall through to default launcher below
                }
            } else {
                // Saved app was likely uninstalled; clear it so we don't keep failing
                prefs.saveOnDeviceStt(null, null)
            }
        }

        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Speech recognition not supported", Toast.LENGTH_SHORT)
                .show()
        }
    }

    /* doesn't pick FUTO VOICE private fun startSpeechRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now...")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        // 1. Find the package name of the user's Default Speech Recognition service
        val defaultServiceComponent = Settings.Secure.getString(
            requireContext().contentResolver,
            "voice_recognition_service" // e.g., "com.example.newstt/.MyRecognitionService"
        )
        val defaultPackage = defaultServiceComponent?.substringBefore("/")

        // 2. If the default STT package has an Activity for ACTION_RECOGNIZE_SPEECH, target it directly
        val targetedIntent = if (!defaultPackage.isNullOrBlank()) {
            Intent(intent).setPackage(defaultPackage)
        } else {
            null
        }

        try {
            if (targetedIntent?.resolveActivity(requireContext().packageManager) != null) {
                speechLauncher.launch(targetedIntent)
            } else {
                // Fallback: let Android pick (or show a chooser if multiple exist)
                speechLauncher.launch(Intent.createChooser(intent, "Choose speech recognizer"))

            }
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Speech recognition not supported", Toast.LENGTH_SHORT)
                .show()
        }
    }*/

    /*private fun startForegroundService() {
        try {
            val serviceIntent = Intent(requireContext(), ForegroundService::class.java)
            requireContext().startService(serviceIntent)
        } catch (e: Exception) {
            //  Log.e("ChatFragment", "Failed to start foreground service", e)
        }
    }*/
    private fun startForegroundService() {
        try {
            val serviceIntent = Intent(requireContext(), ForegroundService::class.java)
            // Add the display name extra if needed (from previous response)
            val displayName =
                viewModel.getModelDisplayName(viewModel.activeChatModel.value ?: "Unknown Model")
            serviceIntent.putExtra("initial_title", displayName)
            requireContext().startService(serviceIntent)
        } catch (e: Exception) {
            //  Log.e("ChatFragment", "Failed to start foreground service", e)
        }
    }

    private fun stopForegroundService() {
        try {
            ForegroundService.stopService()
        } catch (e: Exception) {
            // Log.e("ChatFragment", "Failed to stop foreground service", e)
        }
    }

    private fun updateModelSourceIndicator() {
        val isLan = viewModel.activeModelIsLan()
        val iconRes = if (isLan) R.drawable.ic_lan2 else R.drawable.ic_cloudnew2
        val description = if (isLan) "LAN Model" else "Cloud Model"

        modelNameTextView.setCompoundDrawablesRelativeWithIntrinsicBounds(

            null,  // start
            null,  // top
            ContextCompat.getDrawable(requireContext(), iconRes),  // end
            null   // bottom
        )
        modelNameTextView.contentDescription = description
    }

    private fun checkLocalNetworkPermission() {
        // Android 17 (API 37) requires explicit local network permission
        if (Build.VERSION.SDK_INT >= 37) {
            if (ContextCompat.checkSelfPermission(
                    requireContext(),
                    "android.permission.ACCESS_LOCAL_NETWORK"
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                // Request the permission
                localNetworkPermissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
            }
        }
        // If permission is already granted, or Android < 17, do nothing (let it proceed)
    }

    private fun updateReasoningButtonAppearance() {
        // Use .value to get the current state from LiveData
        val isReasoningOn = viewModel.isReasoningEnabled.value ?: false
        val isAdvancedOn = viewModel.isAdvancedReasoningOn.value ?: false


        if (isReasoningOn && isAdvancedOn) {
            // STATE: Advanced Reasoning is ON. Add the outline.
            val strokeColor = ContextCompat.getColor(requireContext(), R.color.ora)
            val strokeWidth =
                resources.getDimensionPixelSize(R.dimen.advanced_reasoning_outline_width)

            reasoningButton.strokeColor = ColorStateList.valueOf(strokeColor)
            reasoningButton.strokeWidth = strokeWidth
            topReasoningButton.strokeColor = ColorStateList.valueOf(strokeColor)
            topReasoningButton.strokeWidth = strokeWidth
        } else {
            // STATE: Normal or OFF. Remove the outline by setting its width to 0.
            reasoningButton.strokeWidth = 0
            topReasoningButton.strokeWidth = 0
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            updateSystemMessageButtonState()
            updatePttButtonVisibility()
            chatAdapter.refreshBubbleColors()
            updateFloatingImmersiveVisibility()
            viewModel.checkAdvancedReasoningStatus()
            applyAutoHideTopBar()   // ← NEW: re-evaluate on return from Settings
            applyButtonIconDim()
        }
    }

    override fun onStop() {
        super.onStop()
        // backButton.visibility = View.GONE
        // backcopyButton.visibility = View.GONE
        //updateHomeButtonVisibility()
        // Restore status bar if leaving while in reading mode
        if (isReadingMode) {
            val window = requireActivity().window
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume()
        updateSystemMessageButtonState()
        // chatEditText.requestFocus()
        viewModel.checkAdvancedReasoningStatus()
        // val notificationManager = requireContext().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        //notificationManager.cancel(2)
        ForegroundService.dismissNotificationIfNotSpeaking()
        if (isReadingMode) {
            val window = requireActivity().window
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        //  chatRecyclerView.post { applyReadingFocusDim() }

        /*if (viewModel.isChatLoading.value == false) {
            if (viewModel.chatMessages.value.isNullOrEmpty()) {
                chatEditText.post {
                    chatEditText.showKeyboard()
                }
            } else {
                chatEditText.post {
                    chatEditText.hideKeyboard()
                }
            }
        }*/
    }


    fun onBackPressed(): Boolean {
        if (isSearchActive) {
            closeSearch()
            return true
        }
        if (isReadingMode) {
            toggleReadingMode()
            return true
        }

        if (isInputExpanded) {                          // ← flag, not hasFocus()
            collapseExpandedInput()
            return true
        }
        chatEditText.clearFocus()
        if (headerContainer.isVisible) {
            hideMenu()
            return true
        } else if (menuClosedByTouch) {
            menuClosedByTouch = false  // Reset immediately
            return true  // Consume to prevent app hide (menu already closed by touch)
        }
        return false  // Allow normal back (e.g., exit app)
    }

    private fun launchCamera() {
        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "oxproxion_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera")
        }

        val uri = requireContext().contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        )
        uri?.let { imageUri ->
            currentCameraUri = imageUri  // NEW: Store for reliable retrieval
            val cameraIntent =
                Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply {
                        putExtra(MediaStore.EXTRA_OUTPUT, imageUri)
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)  // Allow camera to write
                    }
            if (cameraIntent.resolveActivity(requireContext().packageManager) != null) {
                cameraLauncher.launch(cameraIntent)
            } else {
                Toast.makeText(requireContext(), "No camera app available", Toast.LENGTH_SHORT)
                    .show()
                requireContext().contentResolver.delete(imageUri, null, null)
                currentCameraUri = null  // NEW: Clean up
            }
        } ?: run {
            Toast.makeText(requireContext(), "Could not create image entry", Toast.LENGTH_SHORT)
                .show()
        }
    }

    fun startSpeechRecognitionSafely() {
        hideKeyboard()
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)  // NEW: Use launcher
        } else {
            startSpeechRecognition()
        }
    }

    private fun processPdfUri(pdfUri: Uri) {
        lifecycleScope.launch {
            var parcelFd: ParcelFileDescriptor? = null
            var tempPdfFile: File? = null
            try {
                parcelFd = withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openFileDescriptor(pdfUri, "r")
                } ?: run {
                    val inputStream = requireContext().contentResolver.openInputStream(pdfUri)
                        ?: run {
                            Toast.makeText(
                                requireContext(),
                                "No read access to PDF.",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@launch
                        }

                    tempPdfFile = File(
                        requireContext().cacheDir,
                        "temp_pdf_${System.currentTimeMillis()}.pdf"
                    )
                    withContext(Dispatchers.IO) {
                        inputStream.use { input ->
                            FileOutputStream(tempPdfFile).use { output -> input.copyTo(output) }
                        }
                    }
                    ParcelFileDescriptor.open(tempPdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                }

                val pdfRenderer = PdfRenderer(parcelFd)
                val pageCount = pdfRenderer.pageCount
                val remainingSlots = MAX_ATTACHED_IMAGES - selectedImages.size

                when {
                    remainingSlots <= 0 -> {
                        Toast.makeText(
                            requireContext(),
                            "Maximum $MAX_ATTACHED_IMAGES images allowed",
                            Toast.LENGTH_SHORT
                        ).show()
                        pdfRenderer.close()
                        parcelFd.close()
                        tempPdfFile?.delete()
                    }

                    pageCount == 0 -> {
                        Toast.makeText(requireContext(), "PDF has no pages.", Toast.LENGTH_SHORT)
                            .show()
                        pdfRenderer.close()
                        parcelFd.close()
                        tempPdfFile?.delete()
                    }

                    pageCount <= remainingSlots -> {
                        try {
                            renderPdfPageRange(pdfRenderer, 0 until pageCount)
                        } finally {
                            pdfRenderer.close()
                            parcelFd.close()
                            tempPdfFile?.delete()
                        }
                    }

                    else -> {
                        // Ownership transfers to the dialog: IT closes renderer + fd + temp file
                        showPageSelectionDialog(
                            pdfRenderer,
                            parcelFd!!,
                            pageCount,
                            remainingSlots,
                            tempPdfFile
                        )
                        parcelFd = null      // prevent double-close if something throws later
                        tempPdfFile = null
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(
                    requireContext(),
                    "Failed to process PDF: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
                // On any failure here, we still own the resources → close them
                try {
                    parcelFd?.close()
                } catch (_: Exception) {
                }
            }
        }
    }


    private suspend fun renderPdfPageToBitmap(renderer: PdfRenderer, pageIndex: Int): Bitmap {
        return withContext(Dispatchers.IO) {
            val page = renderer.openPage(pageIndex)
            val scale = 2f
            val width = (page.width * scale).toInt()
            val height = (page.height * scale).toInt()
            val bounds = Rect(0, 0, width, height)

            // Pass 1: tiny probe render to determine polarity
            val probeW = 64
            val probeH = (64f * height / width).toInt().coerceAtLeast(1)
            val probe = createBitmap(probeW, probeH)
            page.render(
                probe,
                Rect(0, 0, probeW, probeH),
                null,
                PdfRenderer.Page.RENDER_MODE_FOR_PRINT
            )

            var darkPixels = 0
            var totalOpaque = 0
            val pixels = IntArray(probeW * probeH)
            probe.getPixels(pixels, 0, probeW, 0, 0, probeW, probeH)
            for (px in pixels) {
                val alpha = (px ushr 24) and 0xFF
                if (alpha > 32) {                       // only count actual ink
                    totalOpaque++
                    val lum = (0.299f * ((px shr 16) and 0xFF) +
                            0.587f * ((px shr 8) and 0xFF) +
                            0.114f * (px and 0xFF))
                    if (lum < 128) darkPixels++
                }
            }
            probe.recycle()

            // Mostly-dark ink → light theme page → white bg.
            // Mostly-light ink → dark theme page → black bg.
            val bgColor =
                if (totalOpaque == 0 || darkPixels > totalOpaque / 2) Color.WHITE else Color.BLACK

            // Pass 2: full render on chosen background
            val bitmap = createBitmap(width, height)
            bitmap.eraseColor(bgColor)
            page.render(bitmap, bounds, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            page.close()
            bitmap
        }
    }


    private suspend fun renderPdfPageRange(pdfRenderer: PdfRenderer, range: IntRange) {
        val total = range.last - range.first + 1
        if (total > 1) {
            Toast.makeText(requireContext(), "Converting $total PDF pages...", Toast.LENGTH_SHORT)
                .show()
        }
        var added = 0
        for (pageIndex in range) {
            if (selectedImages.size >= MAX_ATTACHED_IMAGES) break
            val bitmap = renderPdfPageToBitmap(pdfRenderer, pageIndex)
            val ok = processPdfBitmap(bitmap, "Page ${pageIndex + 1}", showToast = false)
            if (!ok) break
            added++
        }
        if (added > 0) {
            val msg = if (total == 1) {
                "Page ${range.first + 1} converted to image"
            } else {
                "Attached $added PDF page(s)"
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun processPdfBitmap(
        bitmap: Bitmap,
        description: String,
        showToast: Boolean = true
    ): Boolean {
        // ✅ Bracket @WorkerThread calls (compress + copy) in one IO block
        val [bytes, previewBmp] = withContext(Dispatchers.IO) {
            val byteArrayOutputStream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, byteArrayOutputStream)
            byteArrayOutputStream.toByteArray() to bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }

        if (bytes.size > 12_000_000) {
            Toast.makeText(
                requireContext(),
                "$description too large (max 12MB).",
                Toast.LENGTH_SHORT
            ).show()
            previewBmp.recycle()
            bitmap.recycle()
            return false
        }

        // Save PNG to temp file for chat preview
        val cacheDir = requireContext().cacheDir
        val tempPngFile = File(cacheDir, "pdf_page_${System.currentTimeMillis()}.png")
        withContext(Dispatchers.IO) {  // Off UI: Write bytes to file
            tempPngFile.outputStream().use { out ->
                out.write(bytes)
            }
        }

        val pngUri = FileProvider.getUriForFile(
            requireContext(),
            "${requireContext().packageName}.fileprovider",
            tempPngFile
        )

        val added = addPendingImage(pngUri, bytes, "image/png")
        if (added) {
            currentTempImageFiles.add(tempPngFile)  // Track for cleanup
            if (showToast) {
                Toast.makeText(
                    requireContext(),
                    "$description converted to image",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            tempPngFile.delete()
        }

        // Recycle originals
        previewBmp.recycle()
        bitmap.recycle()
        return added
    }


    private fun showPageSelectionDialog(
        pdfRenderer: PdfRenderer,
        parcelFd: ParcelFileDescriptor,
        pageCount: Int,
        chunkSize: Int,
        tempPdfFile: File?
    ) {
        val ranges = mutableListOf<IntRange>()
        var start = 0
        while (start < pageCount) {
            val end = minOf(start + chunkSize - 1, pageCount - 1)
            ranges.add(start..end)
            start += chunkSize
        }
        val sectionTitles = ranges.map { range ->
            if (range.first == range.last) "Page ${range.first + 1}"
            else "Pages ${range.first + 1}–${range.last + 1}"
        }.toTypedArray()
        var selectedSection = 0

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Select PDF Pages ($pageCount total)")
            .setSingleChoiceItems(sectionTitles, 0) { _, which -> selectedSection = which }
            .setPositiveButton("Convert") { _, _ ->
                lifecycleScope.launch {
                    try {
                        renderPdfPageRange(pdfRenderer, ranges[selectedSection])
                    } catch (e: Exception) {
                        Toast.makeText(
                            requireContext(),
                            "Render failed: ${e.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    } finally {
                        pdfRenderer.close()
                        parcelFd.close()
                        tempPdfFile?.delete()
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                pdfRenderer.close()
                parcelFd.close()
                tempPdfFile?.delete()
            }
            .setOnCancelListener {
                pdfRenderer.close()
                parcelFd.close()
                tempPdfFile?.delete()
            }
            .show()
    }

    /**
     * Handles an image shared to the "Attach Image" share target. The image is simply
     * attached to the composer (never auto-sent), mirroring what the gallery picker does.
     */
    private fun handleSharedImage(uriString: String) {
        val uri = try {
            Uri.parse(uriString)
        } catch (e: Exception) {
            null
        }
        if (uri == null) {
            Toast.makeText(requireContext(), "Failed to attach shared image", Toast.LENGTH_SHORT)
                .show()
            return
        }
        // The chosen preset's model must support vision, otherwise the preview would be
        // cleared immediately by the activeChatModel observer.
        val model = viewModel.activeChatModel.value
        if (model == null || !viewModel.isVisionModel(model)) {
            Toast.makeText(
                requireContext(),
                "Selected preset's model doesn't support images.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            requireContext().contentResolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > 12_000_000) {
                    Toast.makeText(
                        requireContext(),
                        "Image too large (max 12MB)",
                        Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                val mime = requireContext().contentResolver.getType(uri)
                if (mime !in listOf("image/jpeg", "image/png", "image/webp", "image/gif")) {
                    Toast.makeText(
                        requireContext(),
                        "Unsupported image format",
                        Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                // Keep the URI readable across recycle if the provider allows it; the
                // FileProvider cache copy from AttachImageActivity stays readable regardless.
                try {
                    requireContext().contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                addPendingImage(uri, bytes, mime!!)
            }
        } catch (e: Exception) {
            Toast.makeText(
                requireContext(),
                "Failed to attach image: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun addPendingImage(uri: Uri?, bytes: ByteArray, mime: String): Boolean {
        if (selectedImages.size >= MAX_ATTACHED_IMAGES) {
            Toast.makeText(
                requireContext(),
                "Maximum $MAX_ATTACHED_IMAGES images allowed",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        val currentTotal = selectedImages.sumOf { it.bytes.size }
        if (currentTotal + bytes.size > MAX_TOTAL_IMAGE_BYTES) {
            Toast.makeText(
                requireContext(),
                "Total attached image size limit reached",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        selectedImages.add(PendingImage(uri, bytes, mime))
        viewModel.setPendingUserImageUris(selectedImages.mapNotNull { it.uri?.toString() })
        updateImageAttachmentPreview()
        return true
    }

    private fun clearPendingImages() {
        selectedImages.clear()
        viewModel.setPendingUserImageUris(emptyList())
        currentTempImageFiles.forEach { it.delete() }
        currentTempImageFiles.clear()
        updateImageAttachmentPreview()
    }

    private fun ensureMultiPreviewStrip() {
        if (multiPreviewScrollView != null) return
        val container = attachmentPreviewContainer as? ViewGroup ?: return
        val ctx = requireContext()

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scroll = HorizontalScrollView(ctx).apply {
            id = View.generateViewId()
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(
                row,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        if (container is ConstraintLayout) {
            val lp = ConstraintLayout.LayoutParams(0, ConstraintLayout.LayoutParams.WRAP_CONTENT).apply {
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToStart = removeAttachmentButton.id
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            }
            container.addView(scroll, lp)
        } else {
            val idx = container.indexOfChild(previewImageView).coerceAtLeast(0)
            val lp = if (container is LinearLayout) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            container.addView(scroll, idx, lp)
        }

        multiPreviewRow = row
        multiPreviewScrollView = scroll
    }

    private fun updateImageAttachmentPreview() {
        if (selectedImages.isEmpty()) {
            multiPreviewScrollView?.visibility = View.GONE
            multiPreviewRow?.removeAllViews()
            previewImageView.setImageBitmap(null)
            previewImageView.visibility = View.VISIBLE
            if (selectedAudioBytes == null) {
                attachmentPreviewContainer.visibility = View.GONE
            }
            return
        }

        if (selectedImages.size == 1) {
            multiPreviewScrollView?.visibility = View.GONE
            multiPreviewRow?.removeAllViews()
            previewImageView.visibility = View.VISIBLE
            val img = selectedImages.first()
            if (img.uri != null) {
                previewImageView.setImageURI(img.uri)
            } else {
                val bmp = BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size)
                previewImageView.setImageBitmap(bmp)
            }
            attachmentPreviewContainer.visibility = View.VISIBLE
            return
        }

        ensureMultiPreviewStrip()
        val row = multiPreviewRow ?: return
        val scroll = multiPreviewScrollView ?: return

        previewImageView.visibility =
            if (attachmentPreviewContainer is ConstraintLayout) View.INVISIBLE else View.GONE
        scroll.visibility = View.VISIBLE
        row.removeAllViews()

        val ctx = requireContext()
        val density = ctx.resources.displayMetrics.density
        val thumbSize = (60 * density).toInt()
        val gap = (8 * density).toInt()
        val badgeSize = (20 * density).toInt()

        selectedImages.forEachIndexed { index, img ->
            val wrapper = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                    if (index < selectedImages.lastIndex) marginEnd = gap
                }
            }

            val thumb = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                if (img.uri != null) {
                    setImageURI(img.uri)
                } else {
                    val bmp = BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size)
                    setImageBitmap(bmp)
                }
            }

            val removeOneBtn = TextView(ctx).apply {
                text = "✕"
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(180, 0, 0, 0))
                }
                layoutParams = FrameLayout.LayoutParams(badgeSize, badgeSize).apply {
                    gravity = Gravity.TOP or Gravity.END
                }
                setOnClickListener {
                    if (index in selectedImages.indices) {
                        selectedImages.removeAt(index)
                        viewModel.setPendingUserImageUris(selectedImages.mapNotNull { it.uri?.toString() })
                        updateImageAttachmentPreview()
                    }
                }
            }

            wrapper.addView(thumb)
            wrapper.addView(removeOneBtn)
            row.addView(wrapper)
        }

        attachmentPreviewContainer.visibility = View.VISIBLE
    }

    private fun processTextFile(uri: Uri) {
        lifecycleScope.launch {
            try {
                // Get file info (your existing query for filename)
                val fileName = try {
                    val cursor = requireContext().contentResolver.query(uri, null, null, null, null)
                    cursor?.use {
                        if (it.moveToFirst()) {
                            val nameIndex =
                                it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (nameIndex != -1) it.getString(nameIndex) else "unknown.txt"
                        } else "unknown.txt"
                    } ?: "unknown.txt"
                } catch (e: Exception) {
                    "unknown.txt"
                }

                // Get MIME type and extension for validation (before reading content)
                val mimeType = requireContext().contentResolver.getType(uri)
                val extension = fileName.substringAfterLast('.', "").lowercase()

                // TEMP DEBUG LOG: Remove after testing
                // android.util.Log.d("ProcessTextFile", "File: $fileName, MIME: '$mimeType', Extension: '$extension'")

                // Allowed MIME types (your list from earlier)
                val allowedTypes = setOf(
                    "text/plain",
                    "text/html",
                    "text/css",
                    "text/javascript",
                    "application/javascript",
                    "application/json",
                    "application/xml",
                    "text/yaml",
                    "application/toml",
                    "text/csv",
                    "application/sql",
                    "text/markdown",
                    "image/svg+xml"
                )

                // FIXED: Fallback if MIME is known-good OR (unknown/non-text + code extension)
                val isAllowed = if (mimeType != null && allowedTypes.contains(mimeType)) {
                    true  // Known text MIME: Accept
                } else {
                    // MIME is null, unknown (e.g., octet-stream), or non-text: Fallback to extension
                    val codeExtensions = setOf(
                        "kt",
                        "java",
                        "py",
                        "js",
                        "ts",
                        "cpp",
                        "c",
                        "h",
                        "cs",
                        "php",
                        "rb",
                        "go",
                        "rs",
                        "swift",
                        "html",
                        "css",
                        "json",
                        "xml",
                        "yaml",
                        "yml",
                        "md",
                        "txt",
                        "sh",
                        "sql",
                        "csv",
                        "log"
                    )
                    codeExtensions.contains(extension)
                }

                if (!isAllowed) {
                    Toast.makeText(
                        requireContext(),
                        "Unsupported file: $fileName ($mimeType). Please select text/code files.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                // Check current total size first (your existing logic)
                val currentTotalSize = pendingFiles.sumOf { it.size }

                // Read content and check individual file size (your buffered reading)
                val content = withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.use { reader ->
                            val contentBuilder = StringBuilder()
                            val buffer = CharArray(8192)
                            var charsRead: Int
                            while (reader.read(buffer).also { charsRead = it } > 0) {
                                contentBuilder.append(buffer, 0, charsRead)
                            }
                            contentBuilder.toString()
                        }
                } ?: throw Exception("Could not read file")

                val fileSize = content.toByteArray().size.toLong()

                // Size validation (your existing checks)
                if (fileSize > MAX_SINGLE_FILE_SIZE) {
                    Toast.makeText(
                        requireContext(),
                        "File too large: $fileName (max ${MAX_SINGLE_FILE_SIZE / 1024 / 1024}MB per file)",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }

                if (currentTotalSize + fileSize > MAX_FILE_SIZE) {
                    Toast.makeText(
                        requireContext(),
                        "Total attachments exceed limit: $fileName would make ${(currentTotalSize + fileSize) / 1024 / 1024}MB (max ${MAX_FILE_SIZE / 1024 / 1024}MB total)",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }

                // Add to pending files (your existing AttachedFile)
                pendingFiles.add(AttachedFile(fileName, content, fileSize))

                // Update UI (your existing)
                updateAttachmentButton()
                Toast.makeText(requireContext(), "File attached: $fileName", Toast.LENGTH_SHORT)
                    .show()

            } catch (e: Exception) {
                Toast.makeText(
                    requireContext(),
                    "Failed to read file: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }


    private fun updateAttachmentButton() {
        attachmentButton.isSelected = pendingFiles.isNotEmpty()
    }

    private fun showAttachedFiles() {
        if (pendingFiles.isEmpty()) return

        val filesList = pendingFiles.joinToString("\n") { file ->
            "${file.fileName} (${formatFileSize(file.size)})"
        }

        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Attached Files (${pendingFiles.size})")
            .setMessage(filesList)
            .setPositiveButton("Remove All") { _, _ ->
                pendingFiles.clear()
                updateAttachmentButton()
            }
            .setNegativeButton("Close", null)

        val dialog = builder.show()

        // Apply dim amount of 0.8f
        dialog.window?.setDimAmount(0.8f)
    }

    private fun showToolsSelectionDialog() {
        // 1️⃣ Load current state from SharedPreferences
        val enabledTools = sharedPreferencesHelper.getEnabledTools()
        val hasStoredPrefs = sharedPreferencesHelper.hasEnabledToolsStored()

        // 2️⃣ Compute effective enabled set for display
        val effectiveEnabledSet = if (!hasStoredPrefs) {
            ToolItem.getAllToolItems(emptySet()).map { it.name }.toSet()
        } else {
            enabledTools
        }

        // 3️⃣ Get ALL items
        val allItems = ToolItem.getAllToolItems(effectiveEnabledSet)

        // --- NEW LOGIC: FILTERING ---
        // 4️⃣ Check if Brave API key exists
        val braveApiKey = sharedPreferencesHelper.getApiKeyFromPrefs("brave_search_api_key")
        val hasBraveKey = braveApiKey.isNotEmpty()

        // 5️⃣ Filter the list: Keep everything UNLESS it's brave_search and we don't have a key
        val filteredItems = allItems.filter { item ->
            if (item.name == "brave_search" || item.name == "find_nearby_places") {
                hasBraveKey // Only keep Brave tools if key exists
            } else {
                true // Keep all other tools
            }
        }
        // ----------------------------

        // 6️⃣ Create a mutable copy of the FILTERED list
        val mutableItems = filteredItems.toMutableList()

        // 7️⃣ Create the dialog
        val dialog = MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Enable / Disable Tools")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                // Note: We map from the mutableItems which is already filtered
                val newEnabledSet = mutableItems
                    .filter { it.isEnabled }
                    .map { it.name }
                    .toSet()
                sharedPreferencesHelper.saveEnabledTools(newEnabledSet)
            }
            .create()

        val scrollView = ScrollView(requireContext()).apply {
            setPadding(1.dpToPx(), 1.dpToPx(), 1.dpToPx(), 1.dpToPx())
        }
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 8️⃣ Loop through the FILTERED list
        for ([index, item] in mutableItems.withIndex()) {
            val row = LayoutInflater.from(requireContext()).inflate(
                R.layout.item_tool_toggle,
                container,
                false
            )

            val checkBox = row.findViewById<CheckBox>(R.id.checkbox_tool)
            val titleTv = row.findViewById<TextView>(R.id.text_tool_title)
            val descTv = row.findViewById<TextView>(R.id.text_tool_desc)

            titleTv.text = item.displayName
            descTv.text = item.description
            checkBox.isChecked = item.isEnabled

            val stableIndex = index

            // Row click
            row.setOnClickListener {
                val currentItem = mutableItems[stableIndex]
                val newState = !currentItem.isEnabled

                // --- INTERCEPT: set_sound_mode ---
                if (currentItem.name == "set_sound_mode" && newState) {
                    val notificationManager =
                        requireContext().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                    // Check if we already have permission
                    if (!notificationManager.isNotificationPolicyAccessGranted) {
                        // Permission not granted, open settings
                        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        // Using the launcher defined in onCreate
                        notificationPolicyLauncher.launch(intent)
                        return@setOnClickListener // Stop here, don't toggle checkbox yet
                    }
                }
                // ---------------------------------

                // --- INTERCEPT: get_location ---
                if (currentItem.name == "get_location" && newState) {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        requireContext(),
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED

                    if (!hasPermission) {
                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        return@setOnClickListener
                    }
                }
                // -------------------------------

                // Normal toggle behavior
                mutableItems[stableIndex] = currentItem.copy(isEnabled = newState)
                checkBox.isChecked = newState
            }

            // Checkbox click
            checkBox.setOnCheckedChangeListener { _, isChecked ->
                mutableItems[stableIndex] = mutableItems[stableIndex].copy(isEnabled = isChecked)
            }

            val layoutParams = row.layoutParams as LinearLayout.LayoutParams
            layoutParams.bottomMargin = 1.dpToPx()
            row.layoutParams = layoutParams

            container.addView(row)
        }

        scrollView.addView(container)
        dialog.setView(scrollView)
        dialog.window?.setDimAmount(0.8f)
        dialog.show()

        val titleView = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)
        titleView?.paintFlags = titleView.paintFlags.or(Paint.UNDERLINE_TEXT_FLAG)
    }

    private fun toggleReadingMode(focusPosition: Int? = null) {
        isReadingMode = !isReadingMode
        readerFocusPosition = if (isReadingMode) focusPosition else null
        applyReadingMode()
    }

    fun enterReaderModeFromNotification() {
        pendingReaderMode = true
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (!pendingReaderMode) return@repeatOnLifecycle
                repeat(20) {
                    val lastPos = chatAdapter.lastAssistantPosition()
                    if (lastPos != null) {
                        pendingReaderMode = false
                        if (!isReadingMode) {
                            toggleReadingMode(lastPos)
                        } else {
                            readerFocusPosition = lastPos
                            applyReadingMode()
                        }
                        return@repeatOnLifecycle
                    }
                    delay(50.milliseconds)
                }
            }
        }
    }


    /*private fun applyReadingFocusDim() {
        val shouldDim = isReadingMode && sharedPreferencesHelper.getReadingFocusDimEnabled()

        if (!shouldDim) {
            // Repair stale dim left on views (cached views re-attach WITHOUT rebind)
            for (i in 0 until chatRecyclerView.childCount) {
                val child = chatRecyclerView.getChildAt(i)
                if (child.alpha != 1f) child.alpha = 1f
            }
            dimmingActive = false
            return
        }
        val count = chatRecyclerView.childCount
        if (count == 0) return

        val atBottom = !chatRecyclerView.canScrollVertically(1)
        val atTop = !chatRecyclerView.canScrollVertically(-1)

        // Whole chat fits on screen: nothing to focus → don't dim anything
        if (atTop && atBottom) {
            for (i in 0 until count) {
                val child = chatRecyclerView.getChildAt(i)
                if (child.alpha != 1f) child.alpha = 1f
            }
            dimmingActive = false
            return
        }

        val rvCenter = chatRecyclerView.height / 2f

        val focused: View? = when {
            // Hard edges: first/last bubble physically can't reach the middle
            atTop -> chatRecyclerView.getChildAt(0)
            atBottom -> chatRecyclerView.getChildAt(count - 1)
            // Reading line: first bubble whose bottom edge reaches the middle
            else -> {
                var pick: View? = null
                for (i in 0 until count) {
                    val child = chatRecyclerView.getChildAt(i)
                    if (child.y + child.height >= rvCenter) {
                        pick = child
                        break
                    }
                }
                pick ?: chatRecyclerView.getChildAt(count - 1)  // safety net
            }
        }

        for (i in 0 until count) {
            val child = chatRecyclerView.getChildAt(i)
            child.alpha = if (child === focused) 1f else READER_DIM_ALPHA
        }
        dimmingActive = true

    }*/

    private fun installReaderDismissListener() {
        if (readerDismissTouchListener != null) return
        readerDismissTouchListener = object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                if (e.action != MotionEvent.ACTION_DOWN) return false
                val pos = readerFocusPosition ?: return false
                val itemView = rv.findViewHolderForAdapterPosition(pos)?.itemView ?: return false

                // Touch coordinates are RecyclerView-local, same as child bounds
                val insideItem = e.x >= itemView.left && e.x <= itemView.right &&
                        e.y >= itemView.top && e.y <= itemView.bottom

                if (!insideItem) {
                    toggleReadingMode()   // exits reader mode (focus cleared)
                    return true          // consume the tap
                }
                return false             // tap on the focused item → pass through
            }
        }
        chatRecyclerView.addOnItemTouchListener(readerDismissTouchListener!!)
    }

    private fun removeReaderDismissListener() {
        readerDismissTouchListener?.let { chatRecyclerView.removeOnItemTouchListener(it) }
        readerDismissTouchListener = null
    }

    private fun centerFocusedItem(position: Int) {
        centerRetryJob?.cancel()
        chatRecyclerView.alpha = 0f
        centerRetryJob = viewLifecycleOwner.lifecycleScope.launch {
            repeat(20) {
                if (tryCenter(position)) return@launch
                delay(16.milliseconds)
            }
            if (!tryCenter(position)) {
                chatRecyclerView.alpha = 1f
            }
        }
    }

    private fun tryCenter(position: Int): Boolean {
        if (chatRecyclerView.height == 0 ||
            chatRecyclerView.isEmpty() ||
            chatRecyclerView.isLayoutRequested ||
            chatRecyclerView.hasPendingAdapterUpdates()
        ) {
            return false
        }

        val vh = chatRecyclerView.findViewHolderForAdapterPosition(position)
        if (vh == null) {
            layoutManager.scrollToPositionWithOffset(position, 0)
            return false
        }

        val rvH = chatRecyclerView.height
        val itemH = vh.itemView.height
        if (itemH == 0) return false

        applyCenterPadding(position, rvH, itemH)
        installReaderLayoutListener()

        chatRecyclerView.doOnPreDraw {
            layoutManager.scrollToPositionWithOffset(position, 0)
            chatRecyclerView.alpha = 1f
        }
        return true
    }
    private fun installReaderLayoutListener() {
        if (readerLayoutListener != null) return
        readerLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val pos = readerFocusPosition ?: return@OnLayoutChangeListener
            val rvH = bottom - top
            val vh = chatRecyclerView.findViewHolderForAdapterPosition(pos) ?: return@OnLayoutChangeListener
            val itemH = vh.itemView.height
            if (rvH <= 0 || itemH <= 0) return@OnLayoutChangeListener

            val expectedPad = if (itemH >= rvH) 0 else (rvH - itemH) / 2
            val geometryChanged = rvH != lastCenteredRvH || itemH != lastCenteredItemH || pos != lastCenteredPos
            val paddingDrifted = chatRecyclerView.paddingTop != expectedPad || chatRecyclerView.paddingBottom != expectedPad

            if (geometryChanged || paddingDrifted) {
                applyCenterPadding(pos, rvH, itemH)
            }
        }
        chatRecyclerView.addOnLayoutChangeListener(readerLayoutListener)
    }


    private fun removeReaderLayoutListener() {
        readerLayoutListener?.let { chatRecyclerView.removeOnLayoutChangeListener(it) }
        readerLayoutListener = null
        lastCenteredRvH = -1
        lastCenteredItemH = -1
        lastCenteredPos = -1
    }

    private fun applyCenterPadding(position: Int, rvH: Int, itemH: Int) {
        lastCenteredRvH = rvH
        lastCenteredItemH = itemH
        lastCenteredPos = position

        if (originalRvPaddingTop == -1) {
            originalRvPaddingTop = chatRecyclerView.paddingTop
            originalRvPaddingBottom = chatRecyclerView.paddingBottom
        }

        val pad = if (itemH >= rvH) 0 else (rvH - itemH) / 2
        chatRecyclerView.clipToPadding = false
        if (chatRecyclerView.paddingTop != pad || chatRecyclerView.paddingBottom != pad) {
            chatRecyclerView.setPadding(0, pad, 0, pad)
        }
        layoutManager.scrollToPositionWithOffset(position, 0)
    }


    private fun restoreRecyclerViewPadding() {
        if (originalRvPaddingTop != -1) {
            chatRecyclerView.setPadding(0, originalRvPaddingTop, 0, originalRvPaddingBottom)
        }
    }

    private fun applyReadingMode() {
        if (isReadingMode) {
            dockHandleContainer.visibility = View.GONE
        } else if (isDockHidden && !isSearchActive) {
            dockHandleContainer.visibility = View.VISIBLE
        }
        chatInputContainer.visibility =
            if (isReadingMode || isSearchActive || isDockHidden) View.GONE else View.VISIBLE
        chatAdapter.setReaderModeUi(isReadingMode)
        // readingKeyboardButton.visibility =
        if (isReadingMode && sharedPreferencesHelper.getPreferFullscreenChat()) View.VISIBLE else View.GONE
        if (isReadingMode && isSearchActive) {
            closeSearch()
        }
        topBarLayout.visibility = if (isReadingMode) View.GONE else View.VISIBLE
        chatInputContainer.visibility = if (isReadingMode || isSearchActive) View.GONE else View.VISIBLE
        hideMenu()

        val window = requireActivity().window
        val controller = WindowCompat.getInsetsController(window, window.decorView)

        if (isReadingMode) {
            // 1. Extend into the display cutout / notch area
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // 2. Hide all system bars
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            // 1. Restore standard cutout handling
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
            // 2. Restore bars
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
        updateFloatingImmersiveVisibility()
        updateScrollProgress()
        updateScrollButtonsVisibility()

        if (readerFocusPosition != null) {
            chatRecyclerView.alpha = 0f
            chatAdapter.setReaderFocus(readerFocusPosition)
            centerFocusedItem(readerFocusPosition!!)
            installReaderDismissListener()
        } else {
            centerRetryJob?.cancel()
            chatAdapter.setReaderFocus(null)
            if (!isReadingMode) {
                restoreRecyclerViewPadding()
            }
            chatRecyclerView.alpha = 1f
            removeReaderDismissListener()
            removeReaderLayoutListener()
        }


    }

    private fun centerFocusedItemold(position: Int) {
        chatRecyclerView.post {
            val vh = chatRecyclerView.findViewHolderForAdapterPosition(position)
            if (vh == null) {
                // Not bound yet — scroll roughly there and retry once bound
                layoutManager.scrollToPositionWithOffset(position, 0)
                chatRecyclerView.post { centerFocusedItem(position) }
                return@post
            }
            val rvH = chatRecyclerView.height
            val itemH = vh.itemView.height
            // Fits on screen → center it. Taller than screen → top-aligned,
            // overflow hangs off the bottom, still scrollable.
            val offset = if (itemH >= rvH) 0 else (rvH - itemH) / 2
            layoutManager.scrollToPositionWithOffset(position, offset)
        }
    }


    private fun showWebSearchEngineDialog() {
        val engines = listOf(
            "default" to "Default (Native if available, falls back to Exa)",
            "native" to "Native (Provider's built-in search)",
            "exa" to "Exa ($0.007+ — highlights, adaptive context)",
            "firecrawl" to "Firecrawl ($0.005 + $0.0125/result — OpenRouter credits)",
            "parallel" to "Parallel ($0.001–$0.005/req — broad support)",
            "perplexity" to "Perplexity ($0.005/req — ranked results, max 20)"
        )


        val currentEngine = sharedPreferencesHelper.getWebSearchEngine()
        var selectedEngine = currentEngine

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Web Search Engine")
            .setSingleChoiceItems(
                engines.map { it.second }.toTypedArray(),
                engines.indexOfFirst { it.first == currentEngine }.takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selectedEngine = engines[which].first
            }
            .setPositiveButton("Save") { _, _ ->
                sharedPreferencesHelper.saveWebSearchEngine(selectedEngine)
                showWebSearchContextSizeDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // NEW: Dialog for Context Size
    private fun showWebSearchContextSizeDialog() {
        val sizes = listOf(
            "low" to "Low (Minimal context, basic queries)",
            "medium" to "Medium (Moderate context, general queries)",
            "high" to "High (Extensive context, detailed research)"
        )

        val currentSize = sharedPreferencesHelper.getWebSearchContextSize()
        var selectedSize = currentSize

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Search Context Size")
            .setSingleChoiceItems(
                sizes.map { it.second }.toTypedArray(),
                sizes.indexOfFirst { it.first == currentSize }.takeIf { it >= 0 }
                    ?: 1 // Default to medium
            ) { _, which ->
                selectedSize = sizes[which].first
            }
            .setPositiveButton("Save") { _, _ ->
                sharedPreferencesHelper.saveWebSearchContextSize(selectedSize)
                showWebSearchMaxResultsDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWebSearchMaxResultsDialog() {
        // Generate list 1 to 20
        val options = (1..20).toList()
        val optionsStrings = options.map { it.toString() }.toTypedArray()

        val currentMax = sharedPreferencesHelper.getWebSearchMaxResults()
        var selectedMax = currentMax

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            // Combine the title and the message here
            .setTitle("Max Search Results\n(Higher values increase costs)")
            .setSingleChoiceItems(
                optionsStrings,
                options.indexOf(currentMax).takeIf { it >= 0 } ?: 4 // Index 4 is '5'
            ) { _, which ->
                selectedMax = options[which]
            }
            .setPositiveButton("Save") { _, _ ->
                // Final save step
                sharedPreferencesHelper.saveWebSearchMaxResults(selectedMax)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "${bytes}B"
            bytes < 1024 * 1024 -> String.format("%.1fKB", bytes / 1024f)
            else -> String.format("%.1fMB", bytes / 1024f / 1024f)
        }
    }

    fun Int.dpToPx(): Int = (this * Resources.getSystem().displayMetrics.density).toInt()
    fun TextView.animateColor(from: Int, to: Int, dur: Long): ValueAnimator? =
        ValueAnimator.ofArgb(from, to).apply {
            duration = dur
            addUpdateListener { setTextColor(it.animatedValue as Int) }
            start()
        }

    private fun updateScrollProgress() {
        if (!isScrollProgressEnabled || isReadingMode) {
            progressBar.visibility = View.GONE
            return
        }
        val offset = chatRecyclerView.computeVerticalScrollOffset()
        val extent = chatRecyclerView.computeVerticalScrollExtent()
        val range = chatRecyclerView.computeVerticalScrollRange() - extent

        if (range > 0f) {
            val progress = (offset.toFloat() / range).coerceIn(0f, 1f)
            progressBar.visibility = View.VISIBLE
            progressBar.scaleX = progress
        } else {
            progressBar.visibility = View.GONE
        }
    }


    private fun updateExtendedTopBarVisibility(extendedEnabled: Boolean) {
        extendedTopBarContainer.visibility = if (extendedEnabled) View.VISIBLE else View.GONE

        val model = viewModel.activeChatModel.value // Get current model (may be null on startup)
        val isLan = viewModel.activeModelIsLan()

        val buttons = listOf(
            Triple(reasoningButton, topReasoningButton) {
                model != null && viewModel.isReasoningModel(model)
            },
            Triple(webSearchButton, topWebSearchButton) {
                !isLan // Hide web search for local models
            },

            //Triple(convoButton, topConvoButton) { true },
            Triple(toolsButton, topToolsButton) { true },
            // Triple(presetsButton, topPresetsButton) { true },
            Triple(settingsButton, topSettingsButton) { true }
        )

        buttons.forEach { (popup, top, condition) ->
            val shouldShow = condition()

            if (extendedEnabled) {
                popup.visibility = View.GONE
                top.visibility = if (shouldShow) View.VISIBLE else View.GONE
            } else {
                top.visibility = View.GONE
                popup.visibility = if (shouldShow) View.VISIBLE else View.GONE
            }
        }
        homeButton.visibility = if (extendedEnabled) View.VISIBLE else View.GONE
        val isPresetsOnChatScreen = viewModel.isPresetsExtendedEnabled.value ?: false

        if (extendedEnabled) {
            // TOP BAR ON: Menu preset is ALWAYS gone. Top preset is ALWAYS visible.
            presetsButton.visibility = View.GONE
            topPresetsButton.visibility = View.VISIBLE

        } else {
            // TOP BAR OFF: Hide the top bar versions
            topPresetsButton.visibility = View.GONE
            // PRESET LOGIC: Only show in menu if it's NOT already on the chat screen
            presetsButton.visibility = if (isPresetsOnChatScreen) View.GONE else View.VISIBLE
        }
        // ---> NEW: Clean up the empty rows here! <---
        updateMenuRowVisibilities()
    }

    private fun updateHomeButtonVisibility() {
        val extendedEnabled = sharedPreferencesHelper.getExtendedTopBarEnabled()
        homeButton.visibility =
            if (extendedEnabled) View.VISIBLE else View.GONE //backcopyButton.isGone &&
    }

    private fun captureItemToBitmap(position: Int, format: String) {
        val viewHolder =
            chatRecyclerView.findViewHolderForAdapterPosition(position) as? ChatAdapter.AssistantViewHolder
        if (viewHolder != null) {
            val bitmap = captureViewToBitmapNow(viewHolder.messageContainer)
            if (bitmap != null) {
                viewModel.saveBitmapToDownloads(bitmap, format)
            } else {
                Toast.makeText(requireContext(), "Failed to capture view", Toast.LENGTH_SHORT)
                    .show()
            }
        } else {
            Toast.makeText(requireContext(), "Item not visible; cannot capture", Toast.LENGTH_SHORT)
                .show()
        }
    }

    fun copyLatestMessage() {
        chatAdapter.getLatestPlainText()?.let { text ->
            if (text.isNotBlank()) {
                val clipboard =
                    requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                @Suppress("UsePropertyAccessSyntax")
                clipboard.setPrimaryClip(ClipData.newPlainText("Copied", text))
                Toast.makeText(requireContext(), "Copied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun View.animateOutlineFlash(
        targetColorStr: String,
        glowDuration: Long = 1000,
        stayDuration: Long = 500,  // <--- NEW: How long it stays fully lit
        fadeDuration: Long = 1000,
        maxStrokeWidth: Int = 6
    ) {
        val bgColor = Color.TRANSPARENT

        val outlineDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(bgColor)
            setStroke(maxStrokeWidth, bgColor)
            cornerRadius = 60f
        }

        this.background = outlineDrawable

        val targetColor = targetColorStr.toColorInt()

        // 1. Fade IN (Transparent -> Target Color)
        val glowAnimator = ValueAnimator.ofArgb(bgColor, targetColor).apply {
            duration = glowDuration
            addUpdateListener { animator ->
                val color = animator.animatedValue as Int
                outlineDrawable.setStroke(maxStrokeWidth, color)
            }
        }

        // 2. Fade OUT (Target Color -> Transparent)
        val fadeAnimator = ValueAnimator.ofArgb(targetColor, bgColor).apply {
            duration = fadeDuration

            // <--- CHANGED: Wait for glow + stay time before fading out
            startDelay = glowDuration + stayDuration

            addUpdateListener { animator ->
                val color = animator.animatedValue as Int
                outlineDrawable.setStroke(maxStrokeWidth, color)
            }
        }

        glowAnimator.start()
        fadeAnimator.start()
    }

    // Fragment-level helper (near your other private funs)
    private fun truncateForDisplay(s: String, maxChars: Int = 400): String {
        if (s.length <= maxChars) return s
        return s.take(maxChars) + "\n…(truncated for display, +${s.length - maxChars} chars)"
    }
    private fun showToolCallsDialog(message: FlexibleMessage) {
        val toolCalls = message.toolCalls.orEmpty()
        if (toolCalls.isEmpty()) return

        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }

        val fullDetails = StringBuilder()

        toolCalls.forEachIndexed { index, tc ->
            container.addView(
                TextView(ctx).apply {
                    text = "•  ${tc.function.name}"
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor("#a0610a".toColorInt())
                    if (index > 0) setPadding(0, (12 * density).toInt(), 0, 0)
                }
            )

            val formattedArgs = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(tc.function.arguments)
                    .toString()
            }.getOrDefault(tc.function.arguments)

            container.addView(
                TextView(ctx).apply {
                    text = truncateForDisplay(formattedArgs)
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setPadding(0, (4 * density).toInt(), 0, 0)
                }
            )

            if (fullDetails.isNotEmpty()) fullDetails.append("\n\n")
            fullDetails.append("«${tc.function.name}»\n$formattedArgs")
        }

        val scrollView = ScrollView(ctx).apply {
            addView(container)
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(if (toolCalls.size == 1) "Tool Used" else "Tools Used (${toolCalls.size})")
            .setView(scrollView)
            .setPositiveButton("Close", null)
            .setNeutralButton("Copy") { _, _ ->
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText("Tool Call Details", fullDetails.toString())
                )
                Toast.makeText(ctx, "Tool call copied", Toast.LENGTH_SHORT).show()
            }
            .create()

        dialog.show()
        dialog.window?.apply {
            setDimAmount(0.8f)
            setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
        }
    }


    private fun animateBarBackground(view: View, targetColor: Int) {
        // 1. Get the background and .mutate() it
        val bgDrawable = view.background?.mutate() as? android.graphics.drawable.GradientDrawable

        if (bgDrawable != null) {
            val defaultBgColor = "#18191a".toColorInt() // The "normal" state color

            // Fade to Target Color (e.g., Red if error, Blue if not)
            ValueAnimator.ofObject(ArgbEvaluator(), defaultBgColor, targetColor).apply {
                duration = 1000
                addUpdateListener { animator ->
                    bgDrawable.color =
                        android.content.res.ColorStateList.valueOf(animator.animatedValue as Int)
                }
                start()
            }

            // Fade back to Default Gray
            ValueAnimator.ofObject(ArgbEvaluator(), targetColor, defaultBgColor).apply {
                duration = 1000
                startDelay = 1000
                addUpdateListener { animator ->
                    bgDrawable.color =
                        android.content.res.ColorStateList.valueOf(animator.animatedValue as Int)
                }
                start()
            }
        }
    }

    fun onOpenedFromNotification() {
        homeButton.visibility = View.GONE
        backButton.visibility = View.VISIBLE
        backcopyButton.visibility = View.VISIBLE
    }

    private fun updateMenuRowVisibilities() {
        val root = view ?: return
        val hasMessages = !viewModel.chatMessages.value.isNullOrEmpty()

        val row1 = root.findViewById<LinearLayout>(R.id.buttonsRow1)
        val row3 = root.findViewById<LinearLayout>(R.id.buttonsRow3)
        val rowAux = root.findViewById<LinearLayout>(R.id.buttonsRowAux)
        val row2 = root.findViewById<LinearLayout>(R.id.buttonsRow2)

        val density = resources.displayMetrics.density
        val rowGap = (12 * density).toInt()
        val btnGap = (14 * density).toInt()

        // 1) Chat-content & config gated items
        fullReaderButton.isVisible = hasMessages
        collapseAllButton.isVisible = hasMessages
        searchChatButton.isVisible = hasMessages
        row2?.isVisible = hasMessages

        val hasTunnel = viewModel.hasWgTunnelName()
        wgTunnelUpButton.isVisible = hasTunnel
        wgTunnelDownButton.isVisible = hasTunnel

        // 2) Content rows: derive visibility from children
        for (row in listOfNotNull(row1, row3, rowAux)) {
            row.isVisible = hasVisibleChild(row)
        }

        // 3) Vertical spacing — GONE rows contribute nothing
        var firstSeen = false
        for (row in listOfNotNull(row1, row3, rowAux, row2)) {
            if (!row.isVisible) continue
            val lp = row.layoutParams as? LinearLayout.LayoutParams ?: continue
            val wantTop = if (firstSeen) rowGap else 0
            if (lp.topMargin != wantTop) {
                lp.topMargin = wantTop
                row.layoutParams = lp
            }
            firstSeen = true
            normalizeRowMargins(row, btnGap)
        }
    }


    private fun hasVisibleChild(row: LinearLayout): Boolean {
        for (i in 0 until row.childCount) if (row.getChildAt(i).isVisible) return true
        return false
    }

    // Gap *between* buttons, never after the last one (keeps wrap_content rows optically centered)
    private fun normalizeRowMargins(row: LinearLayout, btnGap: Int) {
        var lastVisible = -1
        for (i in 0 until row.childCount) if (row.getChildAt(i).isVisible) lastVisible = i
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val lp = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            val want = if (i == lastVisible) 0 else btnGap
            if (lp.marginEnd != want) {
                lp.marginEnd = want
                child.layoutParams = lp
            }
        }
    }


    @SuppressLint("MissingPermission")
    private fun startVoiceRecording() {
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        try {
            voiceRecordFile =
                File(requireContext().cacheDir, "voice_input_${System.currentTimeMillis()}.opus")

            mediaRecorder = MediaRecorder(requireContext()).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.OGG)
                setOutputFile(voiceRecordFile!!.absolutePath)
                setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                setAudioSamplingRate(16000)
                setAudioEncodingBitRate(32000)
                //setAudioBitRate(32000)
                prepare()
                start()
            }

            isRecording = true
            recordStartMs = System.currentTimeMillis()   // ← ADD THIS
            if (!isPttMode()) {
                speechButton.setIconResource(R.drawable.ic_stop_circle)
                speechButton.isSelected = true
            }

            // Toast.makeText(requireContext(), "Recording...", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            //Log.e("ChatFragment", "Failed to start recording", e)
            Toast.makeText(requireContext(), "Recording failed: ${e.message}", Toast.LENGTH_SHORT)
                .show()
            voiceRecordFile?.delete()
            voiceRecordFile = null
        }
    }


// Make sure to set: recordStartMs = System.currentTimeMillis() inside startVoiceRecording()!

    private fun stopVoiceRecording() {
        val duration = System.currentTimeMillis() - recordStartMs
        val recorder = mediaRecorder

        // Clear references immediately
        mediaRecorder = null
        isRecording = false

        var stopSuccessful = true

        // 1. Safely stop and release native resources
        try {
            if (duration >= 400) { // Ignore accidental taps under 400ms
                recorder?.stop()
            } else {
                stopSuccessful = false
            }
        } catch (e: Exception) {
            // Log.e("ChatFragment", "Failed to stop MediaRecorder", e)
            stopSuccessful = false
        } finally {
            // ALWAYS release, even if stop() throws an exception
            try {
                recorder?.release()
            } catch (e: Exception) {
                //  Log.e("ChatFragment", "Failed to release MediaRecorder", e)
            }
        }

        // 2. Reset UI
        if (!isPttMode()) {
            speechButton.setIconResource(R.drawable.ic_mic)
            speechButton.isSelected = false
        }

        // 3. Process or cleanup the recorded file
        val file = voiceRecordFile
        voiceRecordFile = null

        if (stopSuccessful && duration >= 400 && file != null && file.exists() && file.length() > 1024) {
            processVoiceRecording(file)
        } else {
            file?.delete()
            if (duration < 400) {
                Toast.makeText(requireContext(), "Hold button to speak", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    requireContext(),
                    "Recording failed or was empty",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun clearStaleViewedImages() {
        try {
            requireContext().cacheDir.listFiles { file ->
                file.name.startsWith("view_") &&
                        (file.name.endsWith(".png") || file.name.endsWith(".jpg") || file.name.endsWith(
                            ".webp"
                        ))
            }?.forEach { file ->
                file.delete()
            }
        } catch (e: Exception) {
            // Never crash on cache cleanup
        }
    }

    private fun clearStaleVoiceFiles() {
        try {
            requireContext().cacheDir.listFiles { file ->
                file.name.startsWith("voice_input_") && file.name.endsWith(".opus")
            }?.forEach { file ->
                file.delete()
            }
        } catch (e: Exception) {
            //  Log.e("ChatFragment", "Failed to clear stale voice files", e)
        }
    }
    private fun applyButtonIconDim() {
        val root = view ?: return
        val percent = sharedPreferencesHelper.getIconDimPercent()
        val alpha = (percent / 100f * 255).toInt().coerceIn(0, 255)

        // Resolve the current theme's base icon color (light in dark/AMOLED, dark in day mode)
        val baseColor = com.google.android.material.color.MaterialColors.getColor(
            requireContext(),
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.GRAY
        )
        val tintedColor = androidx.core.graphics.ColorUtils.setAlphaComponent(baseColor, alpha)
        val tintList = ColorStateList.valueOf(tintedColor)

        fun walk(v: View) {
            when (v) {
                is MaterialButton -> {
                    if (v.icon != null) {
                        v.iconTint = tintList
                    }
                }
                is ViewGroup -> {
                    for (i in 0 until v.childCount) {
                        walk(v.getChildAt(i))
                    }
                }
            }
        }
        walk(root)
        // Dim modelNameTextView text + its drawableEnd icon
        val primaryTextColor = com.google.android.material.color.MaterialColors.getColor(
            requireContext(),
            android.R.attr.textColorPrimary,
            Color.GRAY
        )
        modelNameTextView.setTextColor(
            androidx.core.graphics.ColorUtils.setAlphaComponent(primaryTextColor, alpha)
        )
        chatMemoryMenuButton.setTextColor(
            androidx.core.graphics.ColorUtils.setAlphaComponent(primaryTextColor, alpha)
        )
        val hintColor = com.google.android.material.color.MaterialColors.getColor(
            requireContext(),
            android.R.attr.textColorSecondary,
            Color.GRAY
        )
        chatEditText.setHintTextColor(
            androidx.core.graphics.ColorUtils.setAlphaComponent(hintColor, alpha)
        )
    }
    private fun showCopyButton(text: String) {
        // 1. Kill any pending auto-hide from a PREVIOUS transcription
        tempCopyHideJob?.cancel()
        tempCopyHideJob = null

        tempCopyButton.visibility = View.VISIBLE

        tempCopyButton.setOnClickListener {
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Transcribed Text", text)
            @Suppress("UsePropertyAccessSyntax")
            clipboard.setPrimaryClip(clip)

            // User acted → cancel timer + hide now
            tempCopyHideJob?.cancel()
            tempCopyHideJob = null
            tempCopyButton.visibility = View.GONE
        }

        tempCopyButton.setOnLongClickListener {
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Transcribed Text", text)
            @Suppress("UsePropertyAccessSyntax")
            clipboard.setPrimaryClip(clip)

            chatEditText.text.clear()

            tempCopyHideJob?.cancel()
            tempCopyHideJob = null
            tempCopyButton.visibility = View.GONE
            true
        }

        // 2. Start a FRESH timer for THIS transcription only
        tempCopyHideJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(6000.milliseconds)
            tempCopyButton.visibility = View.GONE
            tempCopyHideJob = null
        }
    }

    private fun hideTempCopyButton() {
        tempCopyHideJob?.cancel()
        tempCopyHideJob = null
        tempCopyButton.visibility = View.GONE
    }

    private fun showImageGenOptionsDialog(model: String, caps: ChatViewModel.ImageGenCapabilities) {
        if (caps.aspectRatios.isEmpty() && caps.resolutions.isEmpty() &&
            caps.qualities.isEmpty() && caps.outputFormats.isEmpty()
        ) {
            Toast.makeText(
                requireContext(),
                "This model has no configurable image options.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        showImageAspectRatioDialog(model, caps)
    }

    private fun showImageAspectRatioDialog(
        model: String,
        caps: ChatViewModel.ImageGenCapabilities
    ) {
        if (caps.aspectRatios.isEmpty()) {
            showImageResolutionDialog(model, caps)
            return
        }

        // "Default" first = omit the field from the request (provider default applies)
        val options = listOf("Default") + caps.aspectRatios
        val current = sharedPreferencesHelper.getOpenRouterImageAspectRatio(model)
        var selected = current

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Aspect Ratio")
            .setSingleChoiceItems(
                options.toTypedArray(),
                options.indexOf(current).takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selected = if (which == 0) null else options[which]
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveOpenRouterImageAspectRatio(model, selected)
                showImageResolutionDialog(model, caps)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImageResolutionDialog(model: String, caps: ChatViewModel.ImageGenCapabilities) {
        if (caps.resolutions.isEmpty()) {
            showImageQualityDialog(model, caps)
            return
        }

        val options = listOf("Default") + caps.resolutions
        val current = sharedPreferencesHelper.getOpenRouterImageResolution(model)
        var selected = current

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Resolution")
            .setSingleChoiceItems(
                options.toTypedArray(),
                options.indexOf(current).takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selected = if (which == 0) null else options[which]
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveOpenRouterImageResolution(model, selected)
                showImageQualityDialog(model, caps)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImageQualityDialog(model: String, caps: ChatViewModel.ImageGenCapabilities) {
        if (caps.qualities.isEmpty()) {
            showImageOutputFormatDialog(model, caps)
            return
        }

        val options = listOf("Default") + caps.qualities
        val current = sharedPreferencesHelper.getOpenRouterImageQuality(model)
        var selected = current

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Quality")
            .setSingleChoiceItems(
                options.toTypedArray(),
                options.indexOf(current).takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selected = if (which == 0) null else options[which]
            }
            .setPositiveButton("Next") { _, _ ->
                sharedPreferencesHelper.saveOpenRouterImageQuality(model, selected)
                showImageOutputFormatDialog(model, caps)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Mirrors the adapter's substitution exactly: only "pure" tool-call
// bubbles (blank text + toolCalls) render as "🔧 Tool Used: ..."
    private fun isToolCallBubble(m: FlexibleMessage): Boolean =
        m.role == "assistant" &&
                !m.toolCalls.isNullOrEmpty() &&
                viewModel.getMessageText(m.content).isBlank()

    // Focusable = real assistant text, not a placeholder, not a pure tool call
    private fun isFocusableAiMessage(m: FlexibleMessage): Boolean =
        m.role == "assistant" &&
                viewModel.getMessageText(m.content) != "working..." &&
                !isToolCallBubble(m)

    private fun findNearestAiBubble(fromExclusive: Int, forward: Boolean): Int? {
        val messages = viewModel.chatMessages.value ?: return null
        var i = if (forward) fromExclusive + 1 else fromExclusive - 1
        while (i in messages.indices) {
            if (isFocusableAiMessage(messages[i])) return i
            i = if (forward) i + 1 else i - 1
        }
        return null
    }

    private fun stepReaderFocus(forward: Boolean) {
        val current = readerFocusPosition ?: return
        val next = findNearestAiBubble(current, forward) ?: return
        chatRecyclerView.alpha = 0f
        readerFocusPosition = next
        chatAdapter.setReaderFocus(next)
        centerFocusedItem(next)
    }

    private fun jumpReaderFocus(toEnd: Boolean) {
        val messages = viewModel.chatMessages.value ?: return
        val indices = messages.indices.filter { isFocusableAiMessage(messages[it]) }
        if (indices.isEmpty()) return
        val target = if (toEnd) indices.last() else indices.first()
        chatRecyclerView.alpha = 0f
        readerFocusPosition = target
        chatAdapter.setReaderFocus(target)
        centerFocusedItem(target)
    }


    private fun showImageOutputFormatDialog(
        model: String,
        caps: ChatViewModel.ImageGenCapabilities
    ) {
        if (caps.outputFormats.isEmpty()) return

        val options = listOf("Default") + caps.outputFormats
        val current = sharedPreferencesHelper.getOpenRouterImageOutputFormat(model)
        var selected = current

        MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Output Format")
            .setSingleChoiceItems(
                options.toTypedArray(),
                options.indexOf(current).takeIf { it >= 0 } ?: 0
            ) { _, which ->
                selected = if (which == 0) null else options[which]
            }
            .setPositiveButton("Save") { _, _ ->
                sharedPreferencesHelper.saveOpenRouterImageOutputFormat(model, selected)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFontSizeControls() {
        hideMenu()
        fontSizeControlsContainer.visibility = View.VISIBLE
    }

    private fun showFontPickerDialog() {
        hideMenu()

        // Define font options (display name, font res ID or null for system default, style res ID)
        val fontOptions = listOf(
            Triple("System Default", null, R.style.Theme_Oxproxion),
            Triple("Alan Sans Regular", R.font.alansans_regular, R.style.Font_AlanSansRegular),
            Triple(
                "Atkinson Mono",
                R.font.atkinsonhyperlegiblemono_regular,
                R.style.Font_AtkinsonhyperlegiblemonoRegular
            ),
            Triple(
                "Atkinson Next",
                R.font.atkinsonhyperlegiblenext_regular,
                R.style.Font_AtkinsonhyperlegiblenextRegular
            ),
            Triple("Alexandria Regular", R.font.alexandria_regular, R.style.Font_AlexandriaRegular),
            Triple("Arone Sans Regular", R.font.aronesans_regular, R.style.Font_AroneSansRegular),
            Triple(
                "Funnel Display Regular",
                R.font.funneldisplay_regular,
                R.style.Font_FunnelDisplayRegular
            ),
            Triple("Geologica Light", R.font.geologica_light, R.style.Font_GeologicaLight),
            Triple(
                "Google Sans Flex Regular",
                R.font.googlesansflex_regular,
                R.style.Font_GoogleSansFlexRegular
            ),
            Triple(
                "Instrument Sans Regular",
                R.font.instrumentsans_regular,
                R.style.Font_InstrumentSansRegular
            ),
            Triple("Lexend Regular", R.font.lexend_regular, R.style.Font_LexendRegular),
            Triple(
                "Merriweather 24pt Regular",
                R.font.merriweather_24pt_regular,
                R.style.Font_Merriweather24ptRegular
            ),
            Triple(
                "Merriweather Sans Light",
                R.font.merriweathersans_light,
                R.style.Font_MerriweathersansLight
            ),
            Triple("M Plus 2 Regular", R.font.mplus2_regular, R.style.Font_MPlus2Regular),
            Triple("Nokora Regular", R.font.nokora_regular, R.style.Font_NokoraRegular),
            Triple("Noto Sans Regular", R.font.notosans_regular, R.style.Font_NotoSansRegular),
            Triple("Noto Serif", R.font.notoserif_regular, R.style.Font_NotoSerifRegular),
            Triple("Open Sans Regular", R.font.opensans_regular, R.style.Font_OpenSansRegular),
            Triple("Outfit Regular", R.font.outfit_regular, R.style.Font_OutfitRegular),
            Triple("Poppins Regular", R.font.poppins_regular, R.style.Font_PoppinsRegular),
            Triple("Readex Pro Regular", R.font.readexpro_regular, R.style.Font_ReadexProRegular),
            Triple("Roboto Regular", R.font.roboto_regular, R.style.Font_RobotoRegular),
            Triple(
                "Roboto Serif Regular",
                R.font.robotoserif_regular,
                R.style.Font_RobotoSerifRegular
            ),
            Triple(
                "Source Serif 4 Regular",
                R.font.sourceserif4_regular,
                R.style.Font_SourceSerif4Regular
            ),
            Triple(
                "Tasa Orbiter Regular",
                R.font.tasaorbiter_regular,
                R.style.Font_TasaOrbiterRegular
            ),
            Triple(
                "Ubuntu Sans Regular",
                R.font.ubuntusans_regular,
                R.style.Font_UbuntuSansRegular
            ),
            Triple("Vend Sans Regular", R.font.vendsans_regular, R.style.Font_VendSansRegular)
        )

        // Helper function: Maps fontResId to its string name (or "system_default" for null)
        fun getFontNameFromRes(fontResId: Int?): String = when (fontResId) {
            null -> "system_default"
            R.font.alansans_regular -> "alansans_regular"
            R.font.atkinsonhyperlegiblemono_regular -> "atkinsonhyperlegiblemono_regular"
            R.font.atkinsonhyperlegiblenext_regular -> "atkinsonhyperlegiblenext_regular"
            R.font.alexandria_regular -> "alexandria_regular"
            R.font.notoserif_regular -> "notoserif_regular"
            R.font.aronesans_regular -> "aronesans_regular"
            R.font.funneldisplay_regular -> "funneldisplay_regular"
            R.font.geologica_light -> "geologica_light"
            R.font.googlesansflex_regular -> "googlesansflex_regular"
            R.font.instrumentsans_regular -> "instrumentsans_regular"
            R.font.lexend_regular -> "lexend_regular"
            R.font.merriweather_24pt_regular -> "merriweather_24pt_regular"
            R.font.merriweathersans_light -> "merriweathersans_light"
            R.font.mplus2_regular -> "mplus2_regular"
            R.font.nokora_regular -> "nokora_regular"
            R.font.notosans_regular -> "notosans_regular"
            R.font.opensans_regular -> "opensans_regular"
            R.font.outfit_regular -> "outfit_regular"
            R.font.poppins_regular -> "poppins_regular"
            R.font.readexpro_regular -> "readexpro_regular"
            R.font.roboto_regular -> "roboto_regular"
            R.font.robotoserif_regular -> "robotoserif_regular"
            R.font.sourceserif4_regular -> "sourceserif4_regular"
            R.font.tasaorbiter_regular -> "tasaorbiter_regular"
            R.font.ubuntusans_regular -> "ubuntusans_regular"
            R.font.vendsans_regular -> "vendsans_regular"
            else -> "geologica_light"  // Fallback
        }

        // Create the dialog first (to make it accessible in the adapter)
        val dialog = MaterialAlertDialogBuilder(
            requireContext(),
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered
        )
            .setTitle("Select Font")
            .setNegativeButton("Cancel", null)
            .create()

        // Create a RecyclerView adapter for font previews
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int
            ): RecyclerView.ViewHolder {
                val textView = TextView(parent.context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setPadding(32, 16, 32, 16)  // Padding for touch targets
                    textSize = 18f
                    gravity = Gravity.CENTER
                    isClickable = true
                }
                return object : RecyclerView.ViewHolder(textView) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val [displayName, fontResId, styleResId] = fontOptions[position]
                val textView = holder.itemView as TextView
                textView.text = displayName
                // Apply the font for preview (use system default if fontResId is null)
                textView.typeface = if (fontResId != null) {
                    try {
                        ResourcesCompat.getFont(textView.context, fontResId)
                    } catch (e: Exception) {
                        ResourcesCompat.getFont(
                            textView.context,
                            R.font.geologica_light
                        )  // Fallback
                    }
                } else {
                    Typeface.DEFAULT  // System default font
                }

                // Highlight current font in #a0610a (using helper for isSelected)
                val currentFont = sharedPreferencesHelper.getSelectedFont()
                val fontName = getFontNameFromRes(fontResId)
                val isSelected = fontName == currentFont
                if (isSelected) {
                    textView.setTextColor("#a0610a".toColorInt())  // High contrast for readability
                } else {
                    textView.setTextColor(Color.WHITE)  // Default text color
                }

                // On tap: Save, apply, dismiss (using helper for fontName)
                textView.setOnClickListener {
                    val fontName = getFontNameFromRes(fontResId)
                    sharedPreferencesHelper.saveSelectedFont(fontName)

                    // Manual font update for static views (e.g., chatEditText)
                    val newTypeface = if (fontResId != null) {
                        try {
                            ResourcesCompat.getFont(requireContext(), fontResId)
                        } catch (e: Exception) {
                            ResourcesCompat.getFont(requireContext(), R.font.geologica_light)
                        }
                    } else {
                        Typeface.DEFAULT  // System default
                    }
                    // Apply to your static TextViews (add more as needed)
                    chatEditText.typeface = newTypeface
                    modelNameTextView.typeface = newTypeface
                    chatAdapter.updateFont(newTypeface)

                    dialog.dismiss()
                }
            }

            override fun getItemCount() = fontOptions.size
        }

        // Set up RecyclerView and show dialog
        val recyclerView = RecyclerView(requireContext()).apply {
            layoutManager = LinearLayoutManager(requireContext())
            this.adapter = adapter
        }
        dialog.window?.setDimAmount(0.8f)
        dialog.window?.setBackgroundDrawableResource(R.drawable.roundedbg_font)
        dialog.setView(recyclerView)
        dialog.show()

        // Force underline the title after showing
        val titleView = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)
        titleView?.paintFlags = titleView.paintFlags or Paint.UNDERLINE_TEXT_FLAG
    }

    private fun processVoiceRecording(file: File) {
        lifecycleScope.launch {
            try {
                val audioBytes = withContext(Dispatchers.IO) {
                    file.readBytes()
                }
                if (!fromWater) {
                    Toast.makeText(requireContext(), "Transcribing...", Toast.LENGTH_SHORT).show()
                }
                val transcribedText = viewModel.transcribeAudioForInput(
                    audioBytes = audioBytes,
                    audioFormat = "opus",
                    fileName = file.name
                )

                if (!transcribedText.isNullOrBlank()) {
                    /* if (fromWater) {
                         val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                         val clip = ClipData.newPlainText("Transcribed Text", transcribedText)
                         clipboard.setPrimaryClip(clip)
                     }*/
                    chatEditText.setText(transcribedText)
                    chatEditText.setSelection(transcribedText.length)
                    if (fromPtt || sharedPreferencesHelper.getConversationModeEnabled()){
                        hideTempCopyButton()
                        sendChatButton.performClick()   // ← PTT: transcribe then auto-send
                    } else {
                        showCopyButton(transcribedText)
                    }
                } else {
                    Toast.makeText(requireContext(), "Transcription failed", Toast.LENGTH_SHORT)
                        .show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    chatEditText.setText("Error: ${e.message}")
                }
                Toast.makeText(requireContext(), "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                // Guarantee file cleanup and state reset
                if (file.exists()) {
                    file.delete()
                }
                voiceRecordFile = null
                fromWater = false
                fromPtt = false
            }
        }
    }

    private fun substituteVariables(input: String): String {
        if (!input.contains("{{ox")) return input  // 🔥 EARLY EXIT: Instant if no vars (99% cases)

        val now = Date()
        return input.replace(Regex("""\{\{ox(\w+)\}\}""")) { match ->
            val varName = match.groupValues[1].lowercase()
            when (varName) {
                "date" -> dateFmt.format(now)
                "time" -> timeFmt.format(now)
                "datetime" -> datetimeFmt.format(now)
                "hdt" -> humanFmt.format(now)
                else -> match.value
            }
        }
    }

    fun captureViewToBitmapNow(view: View): Bitmap? {
        // If the view is already laid out, use its current size.
        if (view.width > 0 && view.height > 0) {
            val bitmap = createBitmap(view.width, view.height)
            val canvas = Canvas(bitmap)
            view.draw(canvas)
            return bitmap
        }

        // If not laid out, measure and layout manually.
        val widthSpec =
            View.MeasureSpec.makeMeasureSpec(view.layoutParams.width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        val measuredHeight = view.measuredHeight
        val heightSpecExact =
            View.MeasureSpec.makeMeasureSpec(measuredHeight, View.MeasureSpec.EXACTLY)
        view.measure(widthSpec, heightSpecExact)

        val bitmap = createBitmap(view.measuredWidth, view.measuredHeight)
        val canvas = Canvas(bitmap)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        view.draw(canvas)
        return bitmap
    }

    private fun printChatHtml(htmlContent: String) {
        val printManager = requireContext().getSystemService(Context.PRINT_SERVICE) as PrintManager
        val currentModel = viewModel._activeChatModel.value ?: "Unknown"
        val sdf = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.getDefault())
        val dateTime = sdf.format(Date())
        val adapterTitle = "${
            currentModel.replace(
                "/",
                "-"
            )
        }_$dateTime"  // ✅ "x-ai-grok-4.1-fast_2024-10-05_14-30.pdf"
        val jobName = "Chat History"

        val webView = WebView(requireContext()).apply {
            settings.apply {
                javaScriptEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                defaultTextEncodingName = "utf-8"
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.createPrintDocumentAdapter(adapterTitle)?.let { adapter ->
                        printManager.print(jobName, adapter, null)
                    }
                }
            }

            // ✅ FIXED: HR lines HIDDEN in print (no sep after user OR assistant). Spacers ONLY via margins: tiny after user (flush to assistant), 2em ONLY after assistant. Clean flow!
            val fullHtml = """
        <!DOCTYPE html>
        <html><head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Chat History</title>
            <style>
                * { box-sizing: border-box; }
                body { 
                    margin: 40px 20px;  
                    padding: 0;         
                    max-width: 100%;    
                    font-family: -apple-system,BlinkMacSystemFont,"Segoe UI",Helvetica,Arial,sans-serif,"Apple Color Emoji","Segoe UI Emoji";
                    font-size: 16px; line-height: 1.5; color: #24292f; background: white;
                }
                .markdown-body { font-size: 16px; line-height: 1.5; }
                h1 { 
                    color: #24292f !important; font-size: 2em !important; font-weight: 600 !important; 
                    text-decoration: underline !important;
                    border-bottom: none !important;
                    padding-bottom: .3em !important; margin: 0 0 1em 0 !important; 
                }
                a { color: #0366d6; text-decoration: none; }
                a:hover, a:focus { text-decoration: underline; }
                @media print { a { text-decoration: underline !important; color: #0366d6 !important; } }
                strong { font-weight: 600; }
                pre, code { font-family: 'SFMono-Regular',Consolas,'Liberation Mono',Menlo,monospace; font-size: 14px; }
                code { background: #f6f8fa; border-radius: 6px; padding: .2em .4em; }
                pre { background: #f6f8fa; border-radius: 6px; padding: 16px; overflow: auto; margin: 1em 0; }
                blockquote { border-left: 4px solid #dfe2e5; color: #6a737d; padding-left: 1em; margin: 1em 0; }
                table { border-collapse: collapse; width: 100%; margin: 1em 0; }
                th, td { border: 1px solid #d0d7de; padding: .75em; text-align: left; }
                th { background: #f6f8fa; font-weight: 600; }
                hr { border: none; border-top: 1px solid #eaecef; height: 0; margin: 1.5em 0; }
                ul, ol { padding-left: 2em; margin: 1em 0; }
                img { max-width: 100%; height: auto; }
                del { color: #bd2c00; }
                input[type="checkbox"] { margin: 0 .25em 0 0; vertical-align: middle; }
                
                /* Screen tweaks */
                h3[style*="28a745"] + div[style*="background"] {
                    background: #f8f9fa; border-left-color: #28a745;
                }
                
                /* ✅ PRINT: NO HR LINES. Margins ONLY for spacers */
                @media print {
                    body { 
                        margin: 0.5in 0.25in !important;  
                        padding: 0 !important;
                        max-width: none !important;
                        font-size: 12pt !important; line-height: 1.5 !important;
                    }
                    h1 { 
                        page-break-after: avoid; 
                        text-decoration: underline !important; 
                        border-bottom: none !important; 
                    }
                    
                    /* ✅ NO SEPARATOR LINES: Hide all HR */
                    hr { 
                        display: none !important;  /* ✅ GONE – no lines after user OR assistant */
                    }
                    
                    /* ✅ SPACERS VIA MARGINS ONLY: Tiny after USER (flush to assistant). 2em ONLY after ASSISTANT */
                    div[style*="margin-bottom: 2em"]:has(h3[style*="0366d6"]) {
                        margin-bottom: 0.25em !important;  /* ✅ User → assistant: tight */
                    }
                    div[style*="margin-bottom: 2em"]:has(h3[style*="28a745"]) {
                        margin-bottom: 2em !important;  /* ✅ Assistant → next user: spacer ONLY here */
                    }
                    
                    /* ✅ ASSISTANT: Plain text (no bg/border) */
                    h3[style*="28a745"] + div[style*="background: #f6f8fa"],
                    h3[style*="28a745"] + div {
                        background: none !important;
                        background-color: transparent !important;
                        border: none !important;
                        border-left: none !important;
                        border-left-color: transparent !important;
                        padding: 0.25em 0.5em !important;
                        border-radius: 0 !important;
                        margin: 0 !important;
                    }
                    
                    /* USER: Keep bg/border */
                    h3[style*="0366d6"] + div[style*="background: #f6f8fa"] {
    padding: 0.05em 0.5em !important;  /* ✅ Tight user bg in print */
}

                    
                    pre { white-space: pre-wrap; }
                    @page { margin: 0.5in; }
                }
            </style>
        </head><body>
            <div class="markdown-body">$htmlContent</div>
        </body></html>
        """.trimIndent()

            loadDataWithBaseURL(null, fullHtml, "text/html", "UTF-8", null)
        }
    }

    private fun liftHeaderAboveDim() {
        val root = view as? FrameLayout ?: return
        if (headerContainer.parent === root) return
        (headerContainer.parent as? ViewGroup)?.removeView(headerContainer)
        root.addView(
            headerContainer, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        headerContainer.elevation = 10f   // above the dim overlay (9f)
    }

    private fun returnHeaderToChatFrame() {
        val frame = chatFrameView as? FrameLayout ?: return
        if (headerContainer.parent === frame) return
        (headerContainer.parent as? ViewGroup)?.removeView(headerContainer)
        frame.addView(
            headerContainer, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        headerContainer.elevation = 0f
    }

    private fun isTouchInside(v: View, x: Float, y: Float): Boolean {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width &&
                y >= loc[1] && y <= loc[1] + v.height
    }

    // AMOLED: outline all header buttons; otherwise only the chat-memory button
    private fun applyHeaderButtonStrokes(amoled: Boolean) {
        val chestnut = ContextCompat.getColor(requireContext(), R.color.chestnut)
        val strokePx = (1 * resources.displayMetrics.density).toInt()  // 1dp

        fun walk(view: View) {
            when (view) {
                is MaterialButton -> {
                    if (amoled || view === chatMemoryMenuButton) {
                        view.strokeColor = ColorStateList.valueOf(chestnut)
                        view.strokeWidth = strokePx
                    } else {
                        view.strokeWidth = 0
                    }
                }

                is ViewGroup -> {
                    for (i in 0 until view.childCount) walk(view.getChildAt(i))
                }
            }
        }
        walk(headerContainer)
    }

    private fun buildMarkwon(): Markwon {

        val prism4j = Prism4j(ExampleGrammarLocator())
        val theme = Prism4jThemeDarkula.create()
        val syntaxHighlightPlugin = SyntaxHighlightPlugin.create(prism4j, theme)
        val aiBubble = sharedPreferencesHelper.getAiBubbleColor(requireContext())
            ?: if (sharedPreferencesHelper.isNightMode(requireContext())) 0xFF2C2C2C.toInt()
            else 0xFFFFFFFF.toInt()
        val darkBubble = luminance(aiBubble) < 128
        val expandLabelColor = if (darkBubble) "#A0A8B0".toColorInt() else "#555555".toColorInt()
        val codeBg = if (darkBubble) 0xFF22272E.toInt()      // your rgb(34,39,46)
        else Color.argb(128, 0, 0, 0)           // current day behavior
        val quoteColor = if (darkBubble) 0xFF22272E.toInt()
        else Color.BLACK
// ✅ CRITICAL: Custom table theme FIRST
        val customTableTheme = TableTheme.buildWithDefaults(requireContext())
            .tableBorderColor(Color.LTGRAY)
            .tableBorderWidth(2)
            .tableCellPadding(8)  // Increased for better readability
            .tableHeaderRowBackgroundColor("#121314".toColorInt())
            .build()
        return Markwon.builder(requireContext())
            .usePlugin(TablePlugin.create(customTableTheme))
            .usePlugin(HtmlPlugin.create())
            .usePlugin(LinkifyPlugin.create(Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(
                TaskListPlugin.create(
                    "#007541".toColorInt(),
                    "#007541".toColorInt(),
                    "#F8F8F8".toColorInt()
                )
            )
            .usePlugin(syntaxHighlightPlugin)
            .usePlugin(
                buildCodeBlockExpandPlugin(
                    labelColor = expandLabelColor,
                    onExpand = { code, lang -> openCodeBlockViewer(code, lang) },
                    onCopy = { code ->
                        val clipboard =
                            requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Code", code))
                        Toast.makeText(requireContext(), "Code copied", Toast.LENGTH_SHORT).show()
                    },
                    onOpenHtml = { html -> openHtmlArtifact(html) },
                    onSave = { code, lang -> showSaveFileDialog(code, langToExtension(lang)) } // <-- ADD
                )
            )


            .usePlugin(
                buildTableExpandPlugin(expandLabelColor
                    ,onCopy = { rows ->
                        val clipboard =
                            requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Table", formatTableAsMarkdown(rows)))
                        Toast.makeText(requireContext(), "Table copied", Toast.LENGTH_SHORT).show()
                    }
                ) { rows ->
                    parentFragmentManager.beginTransaction()
                        .hide(this)
                        .add(
                            R.id.fragment_container,
                            TableViewerFragment.newInstance(rows)
                        )
                        .addToBackStack(null)
                        .commit()
                }
            )
            // ✅ Images AFTER table/syntax
            .usePlugin(CoilImagesPlugin.create(requireContext()))
            //.usePlugin(MovementMethodPlugin.create())
            .usePlugin(MovementMethodPlugin.create(LinkMovementMethod.getInstance()))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.linkResolver(LinkResolverDef())
                }
            })
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder
                        .codeTextColor(Color.LTGRAY)
                        .codeBackgroundColor(codeBg)
                        .codeBlockBackgroundColor(codeBg)
                        .blockQuoteColor(quoteColor)
                        .isLinkUnderlined(true)
                }
            })
            .usePlugin(SoftBreakAddsNewLinePlugin.create())
            .usePlugin(SimpleExtPlugin.create { plugin ->
                plugin.addExtension(2, '=') { _, _ ->
                    val typedValue = TypedValue()
                    requireContext().theme.resolveAttribute(
                        android.R.attr.textColorHighlight, typedValue, true
                    )
                    BackgroundColorSpan(typedValue.data)
                }
            })
            .build()
    }

    private fun maybeShowLanTlsMigrationNotice() {
        // One-time notice for the v3.0 TLS change: https endpoint + insecure toggle off
        val endpoint = sharedPreferencesHelper.getLanEndpoint()?.trim() ?: return
        if (!endpoint.startsWith("https://", ignoreCase = true)) return
        if (sharedPreferencesHelper.getAllowInsecureLanTls()) return
        if (sharedPreferencesHelper.isLanTlsNoticeShown()) return

        sharedPreferencesHelper.saveLanTlsNoticeShown(true)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("LAN security change")
            .setMessage(
                "For better security, this version now validates HTTPS certificates when " +
                        "connecting to your LAN server.\n\n" +
                        "Your endpoint ($endpoint) uses HTTPS. If your server has a valid " +
                        "certificate, nothing changes. If it uses a self-signed certificate " +
                        "(typical for home servers), connections will fail until you enable " +
                        "\"Allow Insecure LAN Certificates\" in LAN settings."
            )
            .setPositiveButton("Open LAN Settings") { _, _ ->
                parentFragmentManager.beginTransaction()
                    .hide(this)
                    .add(R.id.fragment_container, LanSettingsFragment())
                    .addToBackStack(null)
                    .commit()
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun hasFolderPermission(): Boolean {
        val uriString = sharedPreferencesHelper.getSafFolderUri() ?: return false

        // Verify the permission is actually still held by the OS
        val treeUri = uriString.toUri()
        val persistedUriPermissions = requireContext().contentResolver.persistedUriPermissions
        return persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }
    }
    private fun applyAutoHideTopBar() {
        val isAutoHideEnabled = sharedPreferencesHelper.getAutoHideTopBarEnabled()

        if (isReadingMode || isDockHidden || isSearchActive) {
            topBarLayout.visibility = View.GONE
            headerContainer.setBackgroundResource(R.drawable.rounded_no_topbar)
        }
        else if (!isAutoHideEnabled) {
            topBarLayout.visibility = View.VISIBLE
            if (isAmoledActive()) {
                headerContainer.setBackgroundResource(R.drawable.rounded_no_topbar)
            } else {
                headerContainer.setBackgroundResource(R.drawable.rounded_dialog_bg)
            }
        } else {
            topBarLayout.visibility = if (headerContainer.isVisible) View.VISIBLE else View.GONE
            headerContainer.setBackgroundResource(R.drawable.rounded_no_topbar)
        }

        ViewCompat.requestApplyInsets(chatRecyclerView)
        ViewCompat.requestApplyInsets(chatInputContainer)
    }
    private fun openEasterEgg() {
        collapseExpandedInput()
        hideMenu()
        val html = try {
            requireContext().assets.open("easteregg.html")
                .bufferedReader()
                .use { it.readText() }
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Easter egg not found", Toast.LENGTH_SHORT).show()
            return
        }
        openHtmlArtifact(html, "Easter Egg")
    }
    private fun openMermaidArtifact(rawMermaid: String) {
        val escaped = rawMermaid
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        val wrappedHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes">
            <style>
                * { box-sizing: border-box; margin: 0; padding: 0; }
                html, body {
                    width: 100%;
                    min-height: 100%;
                    background: #18191A;
                    color: #E0E0E0;
                    font-family: -apple-system, sans-serif;
                }
                body {
                    display: flex;
                    align-items: center;
                    justify-content: center;
                    padding: 20px 16px 72px 16px;
                }
                body.bg-light {
                    background: #FFFFFF;
                    color: #1A1A1A;
                }
                #stage {
                    width: 100%;
                    display: flex;
                    align-items: center;
                    justify-content: center;
                    overflow: auto;
                }
                pre.mermaid {
                    background: transparent;
                    text-align: center;
                    white-space: pre;
                }
                .controls {
                    position: fixed;
                    bottom: 16px;
                    left: 50%;
                    transform: translateX(-50%);
                    display: flex;
                    gap: 8px;
                    background: rgba(18, 19, 20, 0.85);
                    padding: 6px;
                    border-radius: 24px;
                    border: 1px solid rgba(255, 255, 255, 0.12);
                }
                .controls button {
                    border: none;
                    border-radius: 16px;
                    padding: 6px 14px;
                    font-size: 13px;
                    color: #DDD;
                    background: transparent;
                    cursor: pointer;
                }
                .controls button.active {
                    background: #3A3D42;
                    color: #FFF;
                }
            </style>
            <script src="file:///android_asset/mermaid.min.js"></script>
        </head>
        <body>
            <div id="stage">
                <pre class="mermaid">$escaped</pre>
            </div>
            <div class="controls">
                <button class="active" onclick="setTheme('dark', this)">Dark</button>
                <button onclick="setTheme('default', this)">Light</button>
            </div>
            <script>
                const source = document.querySelector('#stage .mermaid').textContent;
                async function render(themeName) {
                    const stage = document.getElementById('stage');
                    stage.innerHTML = '';
                    mermaid.initialize({ startOnLoad: false, theme: themeName, securityLevel: 'loose' });
                    try {
                        const { svg } = await mermaid.render('diagram-' + Date.now(), source);
                        stage.innerHTML = svg;
                    } catch (e) {
                        stage.innerHTML = '<pre style="color:#ff6b6b;white-space:pre-wrap;font-size:13px;">' + e.message + '</pre>';
                    }
                }
                function setTheme(themeName, btn) {
                    document.body.className = themeName === 'default' ? 'bg-light' : '';
                    document.querySelectorAll('.controls button').forEach(b => b.classList.remove('active'));
                    btn.classList.add('active');
                    render(themeName);
                }
                render('dark');
            </script>
        </body>
        </html>
    """.trimIndent()

        openHtmlArtifact(wrappedHtml, "Mermaid Diagram")
    }
    private fun openSvgArtifact(rawSvg: String) {
        val wrappedHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes">
            <style>
                * { box-sizing: border-box; margin: 0; padding: 0; }
                html, body {
                    width: 100%;
                    height: 100%;
                    overflow: hidden;
                    font-family: -apple-system, sans-serif;
                }
                body {
                    display: flex;
                    align-items: center;
                    justify-content: center;
                    padding: 24px 24px 72px 24px;
                    background: #18191A;
                }
                body.bg-light {
                    background: #FFFFFF;
                }
                body.bg-checker {
                    background-color: #2A2A2A;
                    background-image:
                        linear-gradient(45deg, #3A3A3A 25%, transparent 25%),
                        linear-gradient(-45deg, #3A3A3A 25%, transparent 25%),
                        linear-gradient(45deg, transparent 75%, #3A3A3A 75%),
                        linear-gradient(-45deg, transparent 75%, #3A3A3A 75%);
                    background-size: 20px 20px;
                    background-position: 0 0, 0 10px, 10px -10px, -10px 0px;
                }
                #stage {
                    width: 100%;
                    height: 100%;
                    display: flex;
                    align-items: center;
                    justify-content: center;
                }
                #stage > svg {
                    width: 100%;
                    height: 100%;
                    max-width: 100%;
                    max-height: 100%;
                }
                .controls {
                    position: fixed;
                    bottom: 16px;
                    left: 50%;
                    transform: translateX(-50%);
                    display: flex;
                    gap: 8px;
                    background: rgba(18, 19, 20, 0.85);
                    padding: 6px;
                    border-radius: 24px;
                    border: 1px solid rgba(255, 255, 255, 0.12);
                }
                .controls button {
                    border: none;
                    border-radius: 16px;
                    padding: 6px 14px;
                    font-size: 13px;
                    color: #DDD;
                    background: transparent;
                    cursor: pointer;
                }
                .controls button.active {
                    background: #3A3D42;
                    color: #FFF;
                }
            </style>
        </head>
        <body>
            <div id="stage">$rawSvg</div>
            <div class="controls">
                <button class="active" onclick="setBg('', this)">Dark</button>
                <button onclick="setBg('bg-light', this)">Light</button>
                <button onclick="setBg('bg-checker', this)">Grid</button>
            </div>
            <script>
                function setBg(cls, btn) {
                    document.body.className = cls;
                    document.querySelectorAll('.controls button').forEach(b => b.classList.remove('active'));
                    btn.classList.add('active');
                }
            </script>
        </body>
        </html>
    """.trimIndent()

        openHtmlArtifact(wrappedHtml, "SVG Preview")
    }

    private fun openHtmlArtifact(html: String, title: String = "HTML Preview" ) {

        parentFragmentManager.beginTransaction()
            .hide(this)
            .add(
                R.id.fragment_container,
                HtmlArtifactFragment.newInstance(html, title)
            )
            .addToBackStack(null)
            .commit()
    }

    private fun openCodeBlockViewer(code: String, lang: String) {
        // Temporary test before dropping in KodeEditor:
        /*   Toast.makeText(
              requireContext(),
              "Expand [$lang]: ${code.length} chars",
              Toast.LENGTH_SHORT
          ).show() */

        // Later, swap the Toast for your read-only KodeEditor fragment:

        parentFragmentManager.beginTransaction()
            .hide(this)
            .add(
                R.id.fragment_container,
                CodeViewerFragment.newInstance(code, lang)
            )
            .addToBackStack(null)
            .commit()

    }
    fun formatTableAsMarkdown(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val header = rows.first()
        val separator = header.map { "---" }
        return buildString {
            appendLine("| ${header.joinToString(" | ")} |")
            appendLine("| ${separator.joinToString(" | ")} |")
            rows.drop(1).forEach { row ->
                appendLine("| ${row.joinToString(" | ")} |")
            }
        }.trimEnd()
    }

    private class TableExpandMarkerSpan(val rows: ArrayList<ArrayList<String>>)

    private fun buildTableExpandPlugin(
        labelColor: Int,
        onCopy: (rows: ArrayList<ArrayList<String>>) -> Unit,
        onExpand: (rows: ArrayList<ArrayList<String>>) -> Unit
    ): AbstractMarkwonPlugin = object : AbstractMarkwonPlugin() {

        override fun afterRender(node: Node, visitor: MarkwonVisitor) {
            val tables = mutableListOf<ArrayList<ArrayList<String>>>()
            node.accept(object : AbstractVisitor() {
                override fun visit(customBlock: CustomBlock) {
                    if (customBlock is TableBlock) {
                        tables.add(extractTableRows(customBlock))
                    } else {
                        super.visit(customBlock)
                    }
                }
            })
            if (tables.isEmpty()) return

            val builder = visitor.builder()
            val spans = builder.getSpans(0, builder.length)
                .filter { it.what is TableRowSpan }
                .sortedBy { it.start }

            // Group consecutive TableRowSpans into individual tables
            val tableRanges = mutableListOf<Pair<Int, Int>>()
            var currentStart = -1
            var currentEnd = -1
            for (span in spans) {
                if (currentEnd == -1) {
                    currentStart = span.start
                    currentEnd = span.end
                } else if (span.start <= currentEnd + 2) {
                    currentEnd = maxOf(currentEnd, span.end)
                } else {
                    tableRanges.add(currentStart to currentEnd)
                    currentStart = span.start
                    currentEnd = span.end
                }
            }
            if (currentEnd != -1) tableRanges.add(currentStart to currentEnd)

            val count = minOf(tables.size, tableRanges.size)
            for (i in 0 until count) {
                val [start, end] = tableRanges[i]
                builder.setSpan(TableExpandMarkerSpan(tables[i]), start, end)
            }
        }


        override fun beforeSetText(textView: TextView, markdown: Spanned) {
            val ssb = markdown as? android.text.SpannableStringBuilder ?: return
            val markers = ssb.getSpans(0, ssb.length, TableExpandMarkerSpan::class.java)
            if (markers.isEmpty()) return

            // Insert from the bottom up so earlier character offsets never shift
            markers.sortedByDescending { ssb.getSpanEnd(it) }.forEach { marker ->
                val insertAt = ssb.getSpanEnd(marker).coerceAtMost(ssb.length)
                ssb.removeSpan(marker)

                val label = "\n↗ Expand table"
                ssb.insert(insertAt, label)

                val spanStart = insertAt + 1 // skip '\n'
                val spanEnd = insertAt + label.length
                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) = onExpand(marker.rows)
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = labelColor
                            ds.isUnderlineText = false
                        }
                    },
                    spanStart,
                    spanEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(
                    RelativeSizeSpan(0.8f),
                    spanStart,
                    spanEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                // Add `onCopy: (rows: ArrayList<ArrayList<String>>) -> Unit` to buildTableExpandPlugin params

                val copyTapStart = ssb.length
                val copyInsert = "   \uFFFC  "
                val iconOffset = copyTapStart + 3
                ssb.insert(insertAt + label.length, copyInsert)

                val copyStart = insertAt + label.length
                val copyEnd = copyStart + copyInsert.length
                val iconStart = copyStart + 3
                val iconEnd = iconStart + 1

                val copyDrawable = ContextCompat.getDrawable(requireContext(), R.drawable.ic_copy)
                    ?.mutate()
                    ?.apply {
                        val sizePx = (16 * resources.displayMetrics.density).toInt()
                        setBounds(0, 0, sizePx, sizePx)
                        setTint(labelColor)
                    }

                if (copyDrawable != null) {
                    val align =
                        android.text.style.ImageSpan.ALIGN_CENTER
                    ssb.setSpan(
                        android.text.style.ImageSpan(copyDrawable, align),
                        iconStart,
                        iconEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }

                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) = onCopy(marker.rows)
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = labelColor
                            ds.isUnderlineText = false
                        }
                    },
                    copyStart,
                    copyEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )

            }
        }

        private fun extractTableRows(tableBlock: TableBlock): ArrayList<ArrayList<String>> {
            val rows = ArrayList<ArrayList<String>>()
            var child = tableBlock.firstChild
            while (child != null) {
                if (child is TableHead || child is TableBody) {
                    var rowNode = child.firstChild
                    while (rowNode != null) {
                        if (rowNode is TableRow) {
                            val cells = ArrayList<String>()
                            var cellNode = rowNode.firstChild
                            while (cellNode != null) {
                                if (cellNode is TableCell) {
                                    cells.add(extractPlainText(cellNode).trim())
                                }
                                cellNode = cellNode.next
                            }
                            if (cells.isNotEmpty()) rows.add(cells)
                        }
                        rowNode = rowNode.next
                    }
                }
                child = child.next
            }
            return rows
        }

        private fun extractPlainText(root: Node): String {
            val sb = StringBuilder()
            root.accept(object : AbstractVisitor() {
                override fun visit(text: Text) { sb.append(text.literal) }
                override fun visit(code: Code) { sb.append(code.literal) }
            })
            return sb.toString()
        }
    }



    private fun buildCodeBlockExpandPlugin(
        labelColor: Int,
        onExpand: (code: String, lang: String) -> Unit,
        onCopy: (code: String) -> Unit,
        onOpenHtml: (html: String) -> Unit, // <-- ADD
        onSave: (code: String, lang: String) -> Unit
    ): AbstractMarkwonPlugin = object : AbstractMarkwonPlugin() {

        override fun configureVisitor(builder: MarkwonVisitor.Builder) {
            builder.on(FencedCodeBlock::class.java) { visitor, node ->
                val info = node.info?.trim().orEmpty()
                val lang = info.substringBefore(' ').trim()
                val rawCode = node.literal.orEmpty()
                val displayCode = if (rawCode.endsWith("\n")) rawCode.dropLast(1) else rawCode

                // Detect HTML/SVG by fence tag, or by content if the fence has no language
                // Inside buildCodeBlockExpandPlugin -> builder.on(FencedCodeBlock::class.java)
                val trimmedStart = displayCode.trimStart()
                val isMermaid = hasMermaidAsset && lang.equals("mermaid", ignoreCase = true)
                val isSvg = lang.equals("svg", ignoreCase = true) ||
                        (lang.isEmpty() && trimmedStart.startsWith("<svg", ignoreCase = true))

                val isHtml = !isSvg && (
                        lang.equals("html", ignoreCase = true) ||
                                lang.equals("htm", ignoreCase = true) ||
                                (lang.isEmpty() && (
                                        trimmedStart.startsWith("<!DOCTYPE html", ignoreCase = true) ||
                                                trimmedStart.startsWith("<html", ignoreCase = true)
                                        ))
                        )
                val isJson = lang.equals("json", ignoreCase = true) ||
                        lang.equals("jsonc", ignoreCase = true)
                val isDiff = lang.equals("diff", ignoreCase = true) ||
                        lang.equals("patch", ignoreCase = true)


                visitor.blockStart(node)

                val codeStart = visitor.length()
                val highlighted = visitor.configuration()
                    .syntaxHighlight()
                    .highlight(info, displayCode)

                visitor.builder().append(highlighted)
                visitor.forceNewLine()

                CoreProps.CODE_BLOCK_INFO.set(visitor.renderProps(), info)
                visitor.setSpansForNodeOptional(node, codeStart)

                // --- Expand link ---
                val expandStart = visitor.length()
                val expandText = if (lang.isNotEmpty()) "$lang · ↗ Expand" else "↗ Expand"
                visitor.builder().append(expandText)
                val expandEnd = visitor.length()

                visitor.builder().setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) = onExpand(displayCode, lang)
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = labelColor
                            ds.isUnderlineText = false
                        }
                    },
                    expandStart,
                    expandEnd
                )
                visitor.builder().setSpan(RelativeSizeSpan(0.8f), expandStart, expandEnd)

                // --- Separator + Copy icon ---
                val copyTapStart = visitor.length()
                visitor.builder().append("   ")
                val iconStart = visitor.length()
                visitor.builder().append("\uFFFC")
                val iconEnd = visitor.length()
                visitor.builder().append("  ")
                val copyTapEnd = visitor.length()

                val copyDrawable = ContextCompat.getDrawable(requireContext(), R.drawable.ic_copy)
                    ?.mutate()
                    ?.apply {
                        val sizePx = (16 * resources.displayMetrics.density).toInt()
                        setBounds(0, 0, sizePx, sizePx)
                        setTint(labelColor)
                    }

                if (copyDrawable != null) {
                    visitor.builder().setSpan(
                        android.text.style.ImageSpan(
                            copyDrawable,
                            android.text.style.ImageSpan.ALIGN_CENTER
                        ),
                        iconStart,
                        iconEnd
                    )
                } else {
                    visitor.builder().append("Copy")
                }

                visitor.builder().setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) = onCopy(displayCode)
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = labelColor
                            ds.isUnderlineText = false
                        }
                    },
                    copyTapStart,
                    copyTapEnd
                )
                // --- Separator + Save icon ---
                val saveTapStart = visitor.length()
                visitor.builder().append("  ") // leading touch padding
                val saveIconStart = visitor.length()
                visitor.builder().append("\uFFFC")
                val saveIconEnd = visitor.length()
                visitor.builder().append("  ") // trailing touch padding
                val saveTapEnd = visitor.length()

                val saveDrawable = ContextCompat.getDrawable(requireContext(), R.drawable.ic_filesave)
                    ?.mutate()
                    ?.apply {
                        val sizePx = (16 * resources.displayMetrics.density).toInt()
                        setBounds(0, 0, sizePx, sizePx)
                        setTint(labelColor)
                    }

                if (saveDrawable != null) {
                    visitor.builder().setSpan(
                        android.text.style.ImageSpan(
                            saveDrawable,
                            android.text.style.ImageSpan.ALIGN_CENTER
                        ),
                        saveIconStart,
                        saveIconEnd
                    )
                } else {
                    visitor.builder().append("Save")
                }

                visitor.builder().setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) = onSave(displayCode, lang)
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = labelColor
                            ds.isUnderlineText = false
                        }
                    },
                    saveTapStart,
                    saveTapEnd
                )


                if (isHtml || isSvg || isMermaid || isJson || isDiff) {
                    val openStart = visitor.length()
                    val label = when {
                        isSvg -> " ·  ▶ SVG"
                        isMermaid -> " ·  ▶ Diagram"
                        isJson -> " ·  ▶ Tree"
                        isDiff -> " ·  ▶ Diff"
                        else -> " ·  ▶ Preview"
                    }
                    visitor.builder().append(label)
                    val openEnd = visitor.length()

                    visitor.builder().setSpan(
                        object : ClickableSpan() {
                            override fun onClick(widget: View) {
                                when {
                                    isSvg -> openSvgArtifact(displayCode)
                                    isMermaid -> openMermaidArtifact(displayCode)
                                    isJson -> openJsonArtifact(displayCode)
                                    isDiff -> openDiffArtifact(displayCode)
                                    else -> onOpenHtml(displayCode)
                                }
                            }
                            override fun updateDrawState(ds: TextPaint) {
                                ds.color = labelColor
                                ds.isUnderlineText = false
                            }
                        },
                        openStart,
                        openEnd
                    )
                    visitor.builder().setSpan(RelativeSizeSpan(0.8f), openStart, openEnd)
                }




                visitor.blockEnd(node)
            }
        }
    }

    private fun showOverlay() {
        overlayView?.visibility = View.VISIBLE
    }



    // --- IN-CHAT SEARCH ---

    private fun setupSearchBar() {
        ViewCompat.setOnApplyWindowInsetsListener(searchBarContainer) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            val base = (4 * v.resources.displayMetrics.density).toInt()
            v.setPadding(base, base, base, base + sys.bottom)
            insets
        }

        searchChatButton.setOnClickListener {
            hideMenu()
            openSearch()
        }

        searchCloseButton.setOnClickListener {
            closeSearch()
        }

        searchPrevButton.setOnClickListener {
            stepSearchMatch(forward = false)
        }

        searchNextButton.setOnClickListener {
            stepSearchMatch(forward = true)
        }

        searchQueryEditText.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || isEnter) {
                val query = searchQueryEditText.text?.toString().orEmpty().trim()
                if (query.isEmpty()) {
                    runChatSearch("")
                } else if (query.equals(currentSearchQuery, ignoreCase = true) && searchMatches.isNotEmpty()) {
                    stepSearchMatch(forward = true)
                } else {
                    searchDebounceJob?.cancel()
                    runChatSearch(query, autoJumpToFirst = true)
                }
                hideKeyboard()
                true
            } else {
                false
            }
        }

        searchQueryEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!isSearchActive) return
                val query = s?.toString().orEmpty().trim()
                searchDebounceJob?.cancel()
                searchDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(250.milliseconds)
                    runChatSearch(query, autoJumpToFirst = true)
                }
            }
        })

        updateSearchCounterUi()
    }

    private fun openSearch() {
        if (viewModel.chatMessages.value.isNullOrEmpty()) return
        isSearchActive = true
        dockHandleContainer.visibility = View.GONE
        chatInputContainer.visibility = View.GONE
        if (!sharedPreferencesHelper.getAutoHideTopBarEnabled()) {
            topBarLayout.visibility = View.GONE
            ViewCompat.requestApplyInsets(chatRecyclerView)
        }
        searchBarContainer.visibility = View.VISIBLE
        ViewCompat.requestApplyInsets(searchBarContainer)
        searchQueryEditText.requestFocus()
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchQueryEditText, InputMethodManager.SHOW_IMPLICIT)
        updateSearchCounterUi()
    }


    private fun closeSearch() {
        searchDebounceJob?.cancel()
        searchDebounceJob = null
        isSearchActive = false
        currentSearchQuery = ""
        searchMatches = emptyList()
        currentSearchMatchIndex = -1
        searchQueryEditText.text?.clear()
        searchBarContainer.visibility = View.GONE
        if (!isReadingMode) {
            if (isDockHidden) {
                dockHandleContainer.visibility = View.VISIBLE
            } else {
                chatInputContainer.visibility = View.VISIBLE
                if (!sharedPreferencesHelper.getAutoHideTopBarEnabled()) {
                    topBarLayout.visibility = View.VISIBLE
                    ViewCompat.requestApplyInsets(chatRecyclerView)
                    ViewCompat.requestApplyInsets(chatInputContainer)
                }
            }
        }
        hideKeyboard()
        chatAdapter.clearSearch()
        updateSearchCounterUi()
    }


    private fun runChatSearch(query: String, autoJumpToFirst: Boolean = true) {
        currentSearchQuery = query
        if (query.isBlank()) {
            searchMatches = emptyList()
            currentSearchMatchIndex = -1
            chatAdapter.clearSearch()
            updateSearchCounterUi()
            return
        }

        val includeReasoning = !(sharedPreferencesHelper.getAdvancedReasoningEnabled() &&
                sharedPreferencesHelper.getReasoningExclude())

        val snapshot = chatAdapter.getMessagesSnapshot()
        viewLifecycleOwner.lifecycleScope.launch {
            val matches = withContext(Dispatchers.Default) {
                chatAdapter.findSearchMatches(query, includeReasoning, snapshot)
            }
            if (!isSearchActive || currentSearchQuery != query) return@launch

            searchMatches = matches
            if (matches.isEmpty()) {
                currentSearchMatchIndex = -1
                chatAdapter.setSearchState(query, emptyList(), null)
            } else {
                currentSearchMatchIndex = if (autoJumpToFirst) 0 else currentSearchMatchIndex.coerceIn(0, matches.lastIndex)
                val active = matches[currentSearchMatchIndex]
                chatAdapter.setSearchState(query, matches, active)
                scrollToSearchMatch(active)
            }
            updateSearchCounterUi()
        }
    }

    private fun stepSearchMatch(forward: Boolean) {
        if (searchMatches.isEmpty() || currentSearchQuery.isBlank()) return
        currentSearchMatchIndex = if (forward) {
            (currentSearchMatchIndex + 1) % searchMatches.size
        } else {
            if (currentSearchMatchIndex - 1 < 0) searchMatches.lastIndex else currentSearchMatchIndex - 1
        }
        val active = searchMatches[currentSearchMatchIndex]
        chatAdapter.setSearchState(currentSearchQuery, searchMatches, active)
        scrollToSearchMatch(active)
        updateSearchCounterUi()
    }

    private fun updateSearchCounterUi() {
        val total = searchMatches.size
        val displayIndex = if (total > 0 && currentSearchMatchIndex >= 0) currentSearchMatchIndex + 1 else 0
        searchMatchCountTextView.text = "$displayIndex/$total"
        val hasMatches = total > 0
        searchPrevButton.isEnabled = hasMatches
        searchNextButton.isEnabled = hasMatches
        searchPrevButton.icon?.alpha = if (hasMatches) 255 else 102
        searchNextButton.icon?.alpha = if (hasMatches) 255 else 102
    }

    private fun scrollToSearchMatch(match: ChatAdapter.SearchMatch) {
        val query = currentSearchQuery
        if (query.isBlank()) return
        layoutManager.scrollToPositionWithOffset(match.messagePosition, 0)
        chatRecyclerView.post {
            chatRecyclerView.post {
                if (!isSearchActive || searchMatches.getOrNull(currentSearchMatchIndex) != match) {
                    return@post
                }
                val vh = chatRecyclerView.findViewHolderForAdapterPosition(match.messagePosition)
                    ?: return@post
                val offset = chatAdapter.computeMatchScrollOffset(vh, query, match)
                if (offset != null) {
                    layoutManager.scrollToPositionWithOffset(match.messagePosition, offset)
                }
            }
        }
    }
}
