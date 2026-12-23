package io.github.stardomains3.oxproxion

import android.animation.ObjectAnimator
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.StrictMode
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.request.ImageRequest
import com.google.android.material.snackbar.Snackbar
import io.noties.markwon.Markwon
import io.noties.markwon.utils.NoCopySpannableFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

class ChatAdapter(
    private val scope: CoroutineScope, // <--- 1. REQUIRED: Pass viewLifecycleOwner.lifecycleScope here
    private val markwon: Markwon,
    private val onSpeakText: (String, Int) -> Unit,
    private val onSynthesizeToWavFile: (String, Int) -> Unit,
    private val ttsAvailable: Boolean,
    private val onEditMessage: (Int, String) -> Unit,
    private val onRedoMessage: (Int, JsonElement) -> Unit,
    private val onDeleteMessage: (Int) -> Unit,
    private val onEditAssistantMessage: (Int, String) -> Unit,
    private val onSaveMarkdown: (Int, String) -> Unit,
    private val onCaptureItemToBitmap: (Int, String) -> Unit,
    private val onShowMarkdown: (String) -> Unit,
    private val onSaveHtml: (String) -> Unit,
    private val onSaveText: (Int, String) -> Unit,
    private val onCollapse: () -> Unit,
    private val onSaveAsFile: (String) -> Unit,
    private val onReadingMode: (Int) -> Unit





) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var isReaderMode = false
    private var highlightedTableView: java.lang.ref.WeakReference<TextView>? = null
    private var highlightedTableDrawable: GradientDrawable? = null
    private var tableHighlightAnimator: ObjectAnimator? = null

    private var focusedPosition: Int? = null
    private var searchQuery: String = ""
    private var activeMatchMessagePos: Int = -1
    private var activeMatchTarget: SearchTarget = SearchTarget.CONTENT
    private var activeMatchOccurrence: Int = -1
    private var matchingMessagePositions: Set<Int> = emptySet()
    private var matchingReasoningPositions: Set<Int> = emptySet()
    private var customAiColor: Int? = null
    private var customUserColor: Int? = null
    private var bubbleColorsLoaded = false
    private var isMinimalButtons = false
    private var suppressReasoning = false

    private var customAiTextColor: Int? = null
    private var customUserTextColor: Int? = null

    private val collapsedStates = mutableMapOf<String, Boolean>()
    private data class CachedRender(
        val textSizePx: Float,
        val textColor: Int,
        val maxWidthPx: Int,
        val content: Spanned
    )

    private val renderCache = HashMap<String, CachedRender>()

    private val noCopyFactory = NoCopySpannableFactory.getInstance()
    var isSpeaking = false
    var currentSpeakingPosition = -1
    private var currentTypeface: Typeface = Typeface.DEFAULT
    private val messages = mutableListOf<FlexibleMessage>()
    private var isUserApplyingEdit: Boolean = false
    private var editTargetPosition: Int = -1
    private var currentFontScale: Int = 100

    // 2. OPTIMIZATION: Conflated Channel for throttling
    private val updateChannel = Channel<FlexibleMessage>(Channel.CONFLATED)

    fun setReaderModeUi(enabled: Boolean) {
        if (isReaderMode == enabled) return
        isReaderMode = enabled
        notifyDataSetChanged()   // rebind everything so buttons hide/show
    }
    fun setReaderFocus(position: Int?) {
        if (focusedPosition == position) return
        focusedPosition = position
        notifyDataSetChanged()   // rebind so alphas update
    }


    init {
        // 3. OPTIMIZATION: Consumer loop
        scope.launch(Dispatchers.Main) {
            for (newMessage in updateChannel) {
                if (messages.isNotEmpty()) {
                    messages[messages.size - 1] = newMessage
                    // Send "STREAMING" payload to avoid full re-bind
                    notifyItemChanged(messages.size - 1, "STREAMING")
                }
                // Throttle updates to ~20fps
                delay(50.milliseconds)
            }
        }
    }

    companion object {
        const val VIEW_TYPE_USER = 1
        const val VIEW_TYPE_ASSISTANT = 2
        const val VIEW_TYPE_THINKING = 3
        const val VIEW_TYPE_HIDDEN = 4
        private const val PAYLOAD_SEARCH = "SEARCH_HIGHLIGHT"
        private val COLOR_ACTIVE_MATCH = 0xFFFF9800.toInt()
        private val COLOR_OTHER_MATCH = 0x66FFEB3B.toInt()
        private val TABLE_SEP_REGEX =
            Regex("""^\s*\|?(?:\s*:?-+:?\s*\|)+(?:\s*:?-+:?\s*)?\|?\s*$""")
    }

    enum class SearchTarget {
        CONTENT,
        TABLE,
        REASONING
    }

    data class SearchMatch(
        val messagePosition: Int,
        val target: SearchTarget,
        val occurrenceIndex: Int,
        val tableIndex: Int = -1,
        val tableRowIndex: Int = -1
    )

    fun getMessagesSnapshot(): List<FlexibleMessage> = messages.toList()

    // --- DATA HELPERS ---
    fun flagEditUpdate(position: Int) {
        isUserApplyingEdit = true
        editTargetPosition = position
    }
    fun updateFontSize(scalePercent: Int) {
        currentFontScale = scalePercent.coerceIn(50, 200) // clamp 50%-200%
        notifyDataSetChanged()
    }
    private fun getMessageText(content: JsonElement): String {
        if (content is JsonPrimitive) return content.content
        if (content is JsonArray) {
            return content.firstNotNullOfOrNull { item ->
                (item as? JsonObject)?.takeIf { it["type"]?.jsonPrimitive?.contentOrNull == "text" }?.get("text")?.jsonPrimitive?.content
            } ?: ""
        }
        return ""
    }
    private fun getImageDataUrls(content: JsonElement): List<String> {
        if (content is JsonArray) {
            return content.mapNotNull { item ->
                (item as? JsonObject)?.takeIf { it["type"]?.jsonPrimitive?.contentOrNull == "image_url" }
                    ?.get("image_url")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            }
        }
        return emptyList()
    }

    private fun getImageBase64s(content: JsonElement): List<String> {
        return getImageDataUrls(content).map { it.substringAfter(",") }
    }
    private fun renderMarkdown(
        rawText: String,
        textView: TextView
    ): Spanned {
        return try {
            LatexPreprocessor.render(markwon, rawText, textView)
        } catch (e: RuntimeException) {
            if (e.message?.contains("Prism4j") == true ||
                e.message?.contains("entry nodes") == true
            ) {
                SpannableString(rawText)
            } else {
                throw e
            }
        }
    }

    private fun setRenderedMarkdown(
        textView: TextView,
        rawText: String
    ) {
        markwon.setParsedMarkdown(
            textView,
            renderMarkdown(rawText, textView)
        )
    }

    private fun getPreRenderedContent(
        message: FlexibleMessage,
        textView: TextView
    ): Spanned {
        val style = LatexPreprocessor.styleFor(textView)

        renderCache[message.localId]?.let { cached ->
            if (cached.textSizePx == style.textSizePx &&
                cached.textColor == style.textColor &&
                cached.maxWidthPx == style.maxWidthPx
            ) {
                return cached.content
            }
        }

        val text =
            if (message.role == "assistant" &&
                message.toolCalls != null &&
                getMessageText(message.content).isBlank()
            ) {
                "🔧 **Tool Used:** ${
                    message.toolCalls
                        .map { it.function.name }
                        .distinct()
                        .joinToString()
                }"
            } else {
                getMessageText(message.content)
            }

        val rendered = renderMarkdown(text, textView)

        renderCache[message.localId] = CachedRender(
            textSizePx = style.textSizePx,
            textColor = style.textColor,
            maxWidthPx = style.maxWidthPx,
            content = rendered
        )

        return rendered
    }



    /*private fun ensureTableSpacing(md: String): String {
        val pattern = Regex(
            """(^[\t >]*([-+*]|\d+\.)\s+(?:\\\$\\\[?[ xX]?\\]\\\s+)?[^\n]*)\n(?=\|)""",
            RegexOption.MULTILINE
        )
        return md.replace(pattern) { "${it.value}\n\n" }
    }*/
    fun clearCache() {
        renderCache.clear()
        collapsedStates.clear()
    }
    fun getLatestPlainText(): String? {
        return messages.lastOrNull()?.let { getMessageText(it.content) }
    }

    /*  ANDROID STUDIO gives issues with this but never had prob. grok 4.1 said above it good private fun ensureTableSpacing(md: String): String {
         // Detect any list marker (unordered, ordered, task) followed by a table start
         val pattern = Regex("""(^[\t >]*([-+*]|\d+\.)\s+(?:$$[ xX]$$\s+)?[^\n]*)\n(?=\|)""")
         return md.replace(pattern) { matchResult ->
             "${matchResult.value}\n\n"
         }
     }*/

    /* old works keep lumo gave above as improvement private fun ensureTableSpacing(markdown: String): String {
        val pattern = Regex("([^\\n])\\n(\\s*\\|.*\\|\\n)(\\s*\\|[\\s:-]+\\|)")
        return markdown.replace(pattern, "$1\n\n$2$3")
    }*/

    // --- PUBLIC METHODS ---

    fun updateTtsState(speaking: Boolean, position: Int) {
        isSpeaking = speaking
        currentSpeakingPosition = position
    }

    fun updateFont(newTypeface: Typeface?) {
        currentTypeface = newTypeface ?: Typeface.DEFAULT
        notifyDataSetChanged()
    }

    fun finalizeStreaming() {
        scope.launch(Dispatchers.Main) {
            delay(100.milliseconds)

            if (messages.isNotEmpty()) {
                // The full bind performs and caches the final Markdown/LaTeX render.
                notifyItemChanged(messages.lastIndex)
            }
        }
    }

    fun setMessages(newMessages: List<FlexibleMessage>) {
        if (isUserApplyingEdit) {
            applyEditUpdate(newMessages)
            return // Stop here, don't run the rest
        }
        if (newMessages.isEmpty() || (messages.isEmpty() && newMessages.isNotEmpty())) {
            renderCache.clear()
        }

        if (newMessages.isEmpty()) {
            messages.clear()
            collapsedStates.clear()
            notifyDataSetChanged()
            return
        }

        // Case 1: PERFECT - Only 1 new message added
        if (messages.size == newMessages.size - 1 &&
            messages == newMessages.dropLast(1)) {
            addMessage(newMessages.last())
            return
        }

        // Case 2: STREAMING - Same size, only last message content changed
        if (messages.size == newMessages.size &&
            messages.dropLast(1) == newMessages.dropLast(1)) {
            val last = newMessages.last()
            if (!last.toolCalls.isNullOrEmpty()) {
                val lastIndex = messages.lastIndex
                renderCache.remove(messages[lastIndex].localId)
                messages[lastIndex] = last
                notifyItemChanged(lastIndex)
            } else {
                updateLastMessage(last)
            }
            return
        }


        // Fallback: Full refresh
        messages.clear()
        messages.addAll(newMessages)
        notifyDataSetChanged()
    }

    fun addMessage(message: FlexibleMessage) {
        messages.add(message)
        notifyItemInserted(messages.size - 1)
    }
    private fun applyEditUpdate(newMessages: List<FlexibleMessage>) {
        // 3. Use the stored position directly (Fast!)
        val index = editTargetPosition

        // Safety check: ensure index is valid
        if (index != -1 && index < messages.size && index < newMessages.size) {
            val oldMsg = messages[index]

            // 4. Clear cache
            renderCache.remove(oldMsg.localId)

            // 5. Update list
            messages[index] = newMessages[index]

            // 6. Notify
            notifyItemChanged(index)
        }

        // 4. Reset the flag
        isUserApplyingEdit = false
        editTargetPosition = -1
    }
    fun removeLastMessage() {
        if (messages.isNotEmpty()) {
            val lastIndex = messages.size - 1
            messages.removeAt(lastIndex)
            notifyItemRemoved(lastIndex)
        }
    }

    // 4. OPTIMIZATION: Send to channel instead of direct update
    fun updateLastMessage(newMessage: FlexibleMessage) {
        if (messages.isNotEmpty()) {
            val oldMessage = messages.last()
            renderCache.remove(oldMessage.localId)
        }
        updateChannel.trySend(newMessage)

    }

    // --- VIEW HOLDER LOGIC ---

    /*override fun getItemViewType(position: Int): Int {
        val message = messages[position]
        return when (message.role) {
            "user" -> VIEW_TYPE_USER
            "assistant" -> {
                val content = (message.content as? JsonPrimitive)?.content ?: ""
                if (content == "working...") VIEW_TYPE_THINKING else VIEW_TYPE_ASSISTANT
            }
            else -> VIEW_TYPE_ASSISTANT
        }
    }*/
    override fun getItemViewType(position: Int): Int {
        val message = messages[position]

        // 1. ONLY hide the raw tool results (the giant data dump)
        if (message.role == "tool") return VIEW_TYPE_HIDDEN

        // 2. Do NOT hide the assistant's tool calls anymore.
        val contentText = getMessageText(message.content)

        return when (message.role) {
            "user" -> VIEW_TYPE_USER
            "assistant" -> {
                if (contentText == "working...") VIEW_TYPE_THINKING else VIEW_TYPE_ASSISTANT
            }
            else -> VIEW_TYPE_ASSISTANT
        }
    }


    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HIDDEN -> { // <--- ADD THIS BLOCK
                val emptyView = View(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(0, 0)
                    visibility = View.GONE
                }
                HiddenViewHolder(emptyView)
            }
            VIEW_TYPE_USER -> {
                val view = inflater.inflate(R.layout.item_message_user, parent, false)
                view.findViewById<TextView>(R.id.messageTextView)
                    .setSpannableFactory(noCopyFactory)
                UserViewHolder(view, markwon)
                //UserViewHolder(view, markwon)
            }
            else -> {
                val view = inflater.inflate(R.layout.item_message_ai, parent, false)
                // AssistantViewHolder(view, markwon, onSpeakText, onSynthesizeToWavFile)
                view.findViewById<TextView>(R.id.messageTextView)
                    .setSpannableFactory(noCopyFactory)
                AssistantViewHolder(view, markwon, onSpeakText, onSynthesizeToWavFile)
            }
        }
    }

    // 5. OPTIMIZATION: Intercept Payloads for partial updates
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            // If we are just streaming text, perform a lightweight update
            if (payloads.first() == "STREAMING" && holder is AssistantViewHolder) {
                holder.bindTextOnly(messages[position])
                return
            }
        }
        // Otherwise do the heavy lifting
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        holder.itemView.alpha = if (focusedPosition == null || focusedPosition == position) 1f else 0.0f

        val message = messages[position]
        var contentText = getMessageText(message.content)

        if (message.role == "assistant" && message.toolCalls != null && contentText.isBlank()) {
            contentText = "🔧 **Tool Used:**  ${message.toolCalls.map { it.function.name }.distinct().joinToString()}"
        }

        when (holder) {
            is UserViewHolder -> holder.bind(message)
            is AssistantViewHolder -> holder.bind(message, position, isSpeaking, currentSpeakingPosition)
        }
    }

    override fun getItemCount(): Int = messages.size

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder.itemView.findViewById<TextView>(R.id.messageTextView) === highlightedTableView?.get()) {
            clearTableRowHighlight()
        }

        holder.itemView.alpha = 1f
        if (holder is AssistantViewHolder) holder.stopPulse()
    }

    // --- VIEW HOLDERS ---

    inner class UserViewHolder(itemView: View, private val markwon: Markwon) : RecyclerView.ViewHolder(itemView) {
        private val messageTextView: TextView = itemView.findViewById(R.id.messageTextView)
        private val copyButtonuser: ImageButton = itemView.findViewById(R.id.copyButtonuser)
        private val readingModeButton: ImageButton = itemView.findViewById(R.id.readingModeButton)
        private val buttonScrollView: HorizontalScrollView = itemView.findViewById(R.id.buttonScrollView)
        private val resendButton: ImageButton = itemView.findViewById(R.id.resendButton)
        val bubbleContainer: ConstraintLayout = itemView.findViewById(R.id.messageContainer)
        private val editButton: ImageButton = itemView.findViewById(R.id.editButton)
        private val imageView: ImageView = itemView.findViewById(R.id.userImageView)
        private val deleteButton: ImageButton = itemView.findViewById(R.id.deleteButton)
        private val collapseToggleButton: ImageButton = itemView.findViewById(R.id.collapseToggleButton)
        private var multiImageRow: LinearLayout? = null
        private var multiImageScrollView: HorizontalScrollView? = null

        private fun ensureMultiImageStrip(): HorizontalScrollView? {
            multiImageScrollView?.let { return it }
            val parent = imageView.parent as? ViewGroup ?: return null
            val ctx = itemView.context
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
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
            val lp = imageView.layoutParams
            if (lp is ConstraintLayout.LayoutParams) {
                val copy = ConstraintLayout.LayoutParams(lp).apply {
                    width = ConstraintLayout.LayoutParams.WRAP_CONTENT
                    height = ConstraintLayout.LayoutParams.WRAP_CONTENT
                    constrainedWidth = true
                }
                parent.addView(scroll, copy)
            } else {
                val idx = parent.indexOfChild(imageView)
                parent.addView(
                    scroll,
                    idx + 1,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            multiImageRow = row
            multiImageScrollView = scroll
            return scroll
        }


        fun bind(message: FlexibleMessage) {
            ensureBubbleColors(itemView.context)
            messageTextView.setTextColor(customUserTextColor ?: resolveTextColorPrimary(itemView.context))
            buttonScrollView.visibility = if (isReaderMode) View.GONE else View.VISIBLE
            messageTextView.textSize = 16f * currentFontScale / 100f
            messageTextView.typeface = currentTypeface

            val rawUserContent = getMessageText(message.content)

            val pos = bindingAdapterPosition
            collapseToggleButton.visibility = View.GONE

            if (pos >= 0 && message.role == "user") {
                val c = customUserColor
                if (c != null) bubbleContainer.background = bubbleDrawable(itemView.context, c)
                else bubbleContainer.setBackgroundResource(R.drawable.bg_user_message)
                val displayMetrics = itemView.resources.displayMetrics
                val screenWidthDp = displayMetrics.widthPixels / displayMetrics.density
                val isTablet = screenWidthDp >= 600
                val MAX_CHARS_THRESHOLD = if (isTablet) 300 else 150
                val MAX_LINES_THRESHOLD = 2

                val rawLines = rawUserContent.lines().size
                val charLength = rawUserContent.length
                val isLongMessage = rawLines > MAX_LINES_THRESHOLD || charLength > MAX_CHARS_THRESHOLD

                if (isLongMessage) {
                    val msgKey = message.localId
                    val isActiveSearchContent = searchQuery.isNotBlank() &&
                            pos == activeMatchMessagePos &&
                            activeMatchTarget != SearchTarget.REASONING
                    if (isActiveSearchContent) {
                        collapsedStates[msgKey] = false
                    }
                    val isCollapsed = if (isActiveSearchContent) false else collapsedStates.getOrDefault(msgKey, true)  // User: collapsed
                    // Hard visual cap when collapsed; unlimited when expanded
                    messageTextView.maxLines = if (isCollapsed) MAX_LINES_THRESHOLD else Int.MAX_VALUE
                    messageTextView.ellipsize =
                        if (isCollapsed) android.text.TextUtils.TruncateAt.END else null

                    val displayContent = if (isCollapsed) {
                        // 1. Line-truncate first
                        var cut = rawUserContent.lines().take(MAX_LINES_THRESHOLD).joinToString("\n")
                        // 2. Then char-cap the result (word-break at last space)
                        if (cut.length > MAX_CHARS_THRESHOLD) {
                            val cutOffIndex = cut.take(MAX_CHARS_THRESHOLD).lastIndexOf(' ')
                            val safeIndex = if (cutOffIndex > 0) cutOffIndex else MAX_CHARS_THRESHOLD
                            cut = cut.take(safeIndex)
                        }
                        cut
                    } else {
                        rawUserContent
                    }

                    // YOUR original try-catch (Prism4j-safe!)
                    setRenderedMarkdownWithSearch(messageTextView, displayContent, pos)


                    collapseToggleButton.visibility = View.VISIBLE
                    collapseToggleButton.setImageResource(
                        if (isCollapsed) R.drawable.ic_expand_more else R.drawable.ic_expand_less2
                    )
                    collapseToggleButton.setOnClickListener {
                        collapsedStates[msgKey] = !isCollapsed
                        this@ChatAdapter.notifyItemChanged(bindingAdapterPosition)
                        onCollapse()
                    }
                } else {
                    // Short: full Markwon
                    messageTextView.maxLines = Int.MAX_VALUE
                    messageTextView.ellipsize = null
                    setRenderedMarkdownWithSearch(messageTextView, rawUserContent, pos)

                }
            } else {
                // Non-user: full
                setRenderedMarkdownWithSearch(messageTextView, rawUserContent, pos)

            }

            bindUserImages(message)


            copyButtonuser.setOnClickListener { //rawUserContent
                val clipboard = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Copied Text", rawUserContent)
                clipboard.setPrimaryClip(clip)
            }
            copyButtonuser.setOnLongClickListener {
                val clipboard = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Copied Markdown", rawUserContent)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(itemView.context, "Raw Markdown copied to clipboard", Toast.LENGTH_SHORT).show()
                true
            }
            readingModeButton.setOnClickListener { onReadingMode(bindingAdapterPosition) }



            editButton.setOnClickListener {
                if (rawUserContent.isNotBlank()) {
                    onEditMessage(bindingAdapterPosition, rawUserContent)
                }
            }
            resendButton.setOnClickListener {
                onRedoMessage(bindingAdapterPosition, message.content)
            }
            deleteButton.setOnClickListener {
                onDeleteMessage(bindingAdapterPosition)
            }
            val extraVisibility = if (isMinimalButtons) View.GONE else View.VISIBLE
            readingModeButton.visibility = extraVisibility
            resendButton.visibility = extraVisibility
            deleteButton.visibility = extraVisibility
            editButton.visibility = extraVisibility

            copyButtonuser.setImageResource(
                if (isMinimalButtons) R.drawable.ic_copy else R.drawable.ic_person
            )

        }

        private fun retargetImageAnchor(targetId: Int) {
            val scroll = multiImageScrollView ?: return
            val parent = imageView.parent as? ConstraintLayout ?: return
            val fromId = if (targetId == R.id.userImageView) scroll.id else R.id.userImageView
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                if (child === imageView || child === scroll) continue
                val lp = child.layoutParams as? ConstraintLayout.LayoutParams ?: continue
                var changed = false
                if (lp.topToBottom == fromId) { lp.topToBottom = targetId; changed = true }
                if (lp.topToTop == fromId) { lp.topToTop = targetId; changed = true }
                if (lp.bottomToTop == fromId) { lp.bottomToTop = targetId; changed = true }
                if (lp.bottomToBottom == fromId) { lp.bottomToBottom = targetId; changed = true }
                if (changed) child.layoutParams = lp
            }
        }

        private fun bindUserImages(message: FlexibleMessage) {
            val dataUrls = getImageDataUrls(message.content)
            val uris = message.imageUris.ifEmpty { listOfNotNull(message.imageUri) }
            val imageCount = maxOf(uris.size, dataUrls.size)

            when {
                imageCount == 0 -> {
                    imageView.visibility = View.GONE
                    multiImageScrollView?.visibility = View.GONE
                    multiImageRow?.removeAllViews()
                    retargetImageAnchor(R.id.userImageView)
                }
                imageCount == 1 -> {
                    multiImageScrollView?.visibility = View.GONE
                    multiImageRow?.removeAllViews()
                    retargetImageAnchor(R.id.userImageView)

                    // Cap a single sent image to ~60% of the screen width (keeps aspect ratio;
                    // small images are not upscaled since width stays wrap_content).
                    val maxImageWidth =
                        (itemView.resources.displayMetrics.widthPixels * 0.6f).toInt()
                    if (imageView.maxWidth != maxImageWidth) {
                        imageView.maxWidth = maxImageWidth
                        imageView.requestLayout()
                    }

                    val uriStr = uris.firstOrNull()
                    val dataUrl = dataUrls.firstOrNull()
                    if (!uriStr.isNullOrEmpty()) {
                        try {
                            val request = ImageRequest.Builder(itemView.context)
                                .data(uriStr.toUri())
                                .target(imageView)
                                .build()
                            ImageLoader(itemView.context).enqueue(request)
                            imageView.visibility = View.VISIBLE
                        } catch (e: Exception) {
                            showImageFromBase64(dataUrl, imageView)
                        }
                    } else {
                        showImageFromBase64(dataUrl, imageView)
                    }
                    imageView.setOnClickListener { openImageInExternalViewer(dataUrl) }
                }
                else -> {
                    val scroll = ensureMultiImageStrip() ?: return
                    val row = multiImageRow ?: return
                    imageView.visibility = View.GONE
                    retargetImageAnchor(scroll.id)
                    scroll.visibility = View.VISIBLE
                    row.removeAllViews()

                    val ctx = itemView.context
                    val density = ctx.resources.displayMetrics.density
                    val thumbSize = (110 * density).toInt()
                    val gap = (8 * density).toInt()
                    val imageLoader = ImageLoader(ctx)

                    for (i in 0 until imageCount) {
                        val uriStr = uris.getOrNull(i)
                        val dataUrl = dataUrls.getOrNull(i)
                        val thumb = ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                                if (i < imageCount - 1) marginEnd = gap
                            }
                        }

                        if (!uriStr.isNullOrEmpty()) {
                            try {
                                val request = ImageRequest.Builder(ctx)
                                    .data(uriStr.toUri())
                                    .target(thumb)
                                    .build()
                                imageLoader.enqueue(request)
                            } catch (e: Exception) {
                                showImageFromBase64(dataUrl, thumb)
                            }
                        } else {
                            showImageFromBase64(dataUrl, thumb)
                        }

                        thumb.setOnClickListener { openImageInExternalViewer(dataUrl) }
                        row.addView(thumb)
                    }
                }
            }
        }

        private fun openImageInExternalViewer(dataUrl: String?) {
            try {
                if (dataUrl.isNullOrEmpty()) return
                val mime = dataUrl.substringAfter("data:")
                    .substringBefore(";")
                    .ifBlank { "image/png" }
                val base64 = dataUrl.substringAfter(",")
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)

                val ext = when (mime) {
                    "image/jpeg" -> "jpg"
                    "image/webp" -> "webp"
                    "image/gif" -> "gif"
                    else -> "png"
                }
                val file = File(itemView.context.cacheDir, "view_${System.currentTimeMillis()}.$ext")
                file.writeBytes(bytes)

                val fileUri = FileProvider.getUriForFile(
                    itemView.context,
                    "${itemView.context.packageName}.fileprovider",
                    file
                )

                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(fileUri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                itemView.context.startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(itemView.context, "Could not open image", Toast.LENGTH_SHORT).show()
            }
        }



        private fun showImageFromBase64(dataUrl: String?, target: ImageView) {
            val base64 = dataUrl?.substringAfter(",")
            if (!base64.isNullOrEmpty()) {
                try {
                    val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    target.setImageBitmap(bitmap)
                    target.visibility = View.VISIBLE
                } catch (e: Exception) {
                    target.visibility = View.GONE
                }
            } else {
                target.visibility = View.GONE
            }
        }

    }


    inner class AssistantViewHolder(
        itemView: View,
        private val markwon: Markwon,
        private val onSpeakText: (String, Int) -> Unit,
        private val onSynthesizeToWavFile: (String, Int) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private val readingModeButton: ImageButton = itemView.findViewById(R.id.readingModeButton)
        private val buttonScrollView: HorizontalScrollView = itemView.findViewById(R.id.buttonScrollView)
        private val reasoningContainer: ConstraintLayout = itemView.findViewById(R.id.reasoningContainer)
        private val reasoningTextView: TextView = itemView.findViewById(R.id.reasoningTextView)
        private val reasoningToggleButton: ImageButton = itemView.findViewById(R.id.reasoningToggleButton)
        private val reasoningCopyButton: ImageButton = itemView.findViewById(R.id.reasoningCopyButton)
        private val reasoningHeader: TextView = itemView.findViewById(R.id.reasoningHeader)

        private val messageTextView: TextView = itemView.findViewById(R.id.messageTextView)
        private val copyButton: ImageButton = itemView.findViewById(R.id.copyButton)
        private val aipdfButton: ImageButton = itemView.findViewById(R.id.aipdfButton)
        private val shareButton: ImageButton = itemView.findViewById(R.id.shareButton)
        private val markdownButton: ImageButton = itemView.findViewById(R.id.markdownButton)
        private val pngButton: ImageButton = itemView.findViewById(R.id.pngButton)
        val ttsButton: ImageButton = itemView.findViewById(R.id.ttsButton)
        private val generatedImageView: ImageView = itemView.findViewById(R.id.generatedImageView)
        val messageContainer: ConstraintLayout = itemView.findViewById(R.id.messageContainer)
        private var pulseAnimator: ObjectAnimator? = null
        private var bgColorAnimator: ObjectAnimator? = null
        private val htmlButton: ImageButton = itemView.findViewById(R.id.htmlButton)
        private val collapseToggleButton: ImageButton = itemView.findViewById(R.id.collapseToggleButton)
        private val saveFileButton: ImageButton = itemView.findViewById(R.id.saveFileButton)
        private val editButton: ImageButton = itemView.findViewById(R.id.editButton)
        private val CHAR_THRESHOLD = 350
        // 6. OPTIMIZATION: Lightweight bind for streaming
        fun bindTextOnly(message: FlexibleMessage) {
            /*un rleaiable text only
               val text = if (message.role == "assistant" && message.toolCalls != null && getMessageText(message.content).isBlank()) {
                   "Tool Call: ${message.toolCalls.map { it.function.name }.distinct().joinToString()}"
               } else {
                   getMessageText(message.content)
               }

               val reasoningText = message.reasoning?.let { "\n\n$it" } ?: ""
               val rawText = reasoningText + text
               val fullText = ensureTableSpacing(rawText)

               try {
                   markwon.setMarkdown(messageTextView, fullText)
               } catch (e: RuntimeException) {
                   if (e.message?.contains("Prism4j") == true || e.message?.contains("entry nodes") == true) {
                       messageTextView.text = fullText
                   }
               }
                */
            /*val text = getMessageText(message.content)
            val reasoning = message.reasoning
            // Logic: Only add newlines if we actually have reasoning text
            val displayText = if (!reasoning.isNullOrBlank()) {
                "$reasoning\n\n$text"
            } else {
                text
            }
            messageTextView.text = displayText*/
            val contentText = getMessageText(message.content)
            messageTextView.text = if (
                message.role == "assistant" &&
                !message.toolCalls.isNullOrEmpty() &&
                contentText.isBlank()
            ) {
                "🔧 Tool Used: ${
                    message.toolCalls
                        .map { it.function.name }
                        .distinct()
                        .joinToString()
                }"
            } else {
                contentText
            }
            bindReasoning(message)


        }

        fun bind(message: FlexibleMessage, position: Int, isSpeaking: Boolean, currentPosition: Int) {
            ensureBubbleColors(itemView.context)
            messageTextView.setTextColor(customAiTextColor ?: resolveTextColorPrimary(itemView.context))
            buttonScrollView.visibility = if (isReaderMode) View.GONE else View.VISIBLE
            bindReasoning(message, position)
            messageTextView.textSize = 16f * currentFontScale / 100f
            messageTextView.typeface = currentTypeface

            // 1. DISPLAY TEXT (Optimized: Uses Cache; copies Spanned only when highlighting search)
            val finalContent = getPreRenderedContent(message, messageTextView)
            val displaySpanned = if (searchQuery.isNotBlank() && position in matchingMessagePositions) {
                applySearchHighlights(
                    source = finalContent,
                    query = searchQuery,
                    isTargetBlock = position == activeMatchMessagePos && activeMatchTarget == SearchTarget.CONTENT,
                    targetOccurrence = activeMatchOccurrence
                )
            } else {
                finalContent
            }
            markwon.setParsedMarkdown(messageTextView, displaySpanned)

            // 2. LOGIC TEXT (Fast extraction)
            val text = if (message.role == "assistant" && message.toolCalls != null && getMessageText(message.content).isBlank()) {
                "Tool Call: ${message.toolCalls.map { it.function.name }.distinct().joinToString()}"
            } else {
                getMessageText(message.content)
            }

            // --- NEW COLLAPSE LOGIC (INSTANT, NO POST DELAY) ---
            // We use the raw text length to decide if it's collapsible.
            // This is O(1) speed (instant), vs waiting for layout.
            if (text.length > CHAR_THRESHOLD) {
                // Use a stable key for the map
                val msgKey = message.localId
                val isActiveSearchContent = searchQuery.isNotBlank() &&
                        position == activeMatchMessagePos &&
                        activeMatchTarget != SearchTarget.REASONING
                if (isActiveSearchContent) {
                    collapsedStates[msgKey] = false
                }

                // Default to FALSE (Expanded) for AI, or TRUE (Collapsed) if you prefer.
                // Your previous code suggested AI starts expanded (false).
                val isCollapsed = if (isActiveSearchContent) false else (!isReaderMode && collapsedStates.getOrDefault(msgKey, false))

                // Apply state immediately
                applyCollapseState(isCollapsed)

                collapseToggleButton.visibility = View.VISIBLE
                collapseToggleButton.setImageResource(
                    if (isCollapsed) R.drawable.ic_expand_more else R.drawable.ic_expand_less2
                )

                collapseToggleButton.setOnClickListener {
                    val newState = !collapsedStates.getOrDefault(msgKey, false)
                    collapsedStates[msgKey] = newState

                    // Apply change immediately to the view
                    applyCollapseState(newState)
                    collapseToggleButton.setImageResource(
                        if (newState) R.drawable.ic_expand_more else R.drawable.ic_expand_less2
                    )
                    onCollapse()
                    // Note: We do NOT call notifyItemChanged here.
                    // Changing maxLines directly is smoother and doesn't re-trigger Markdown parsing.
                }
            } else {
                // Short message: Always expanded, hide button
                messageTextView.maxLines = Int.MAX_VALUE
                messageTextView.ellipsize = null
                collapseToggleButton.visibility = View.GONE
                collapseToggleButton.setOnClickListener(null)
            }
            // ---------------------------------------------------

            val cleanReasoning = getCleanReasoning(message)
            val reasoningText = cleanReasoning.takeIf { it.isNotBlank() }
                ?.let { "```\n$it\n```\n\n---\n\n" }
                ?: ""
            val fullRawMarkdown = reasoningText + text



            // 3. UI STATE LOGIC
            ttsButton.visibility = if (ttsAvailable) View.VISIBLE else View.GONE

            val isError = message.role == "assistant" && text.startsWith("**Error:**")
            val isThinking = text == "working..."
            val hasActiveTools = message.toolCalls != null && message.toolCalls.isNotEmpty()

            when {
                isError -> messageContainer.setBackgroundResource(R.drawable.bg_error_message)
                hasActiveTools -> {
                    val c = customAiColor
                    if (c != null) messageContainer.background = bubbleDrawable(itemView.context, c, strokeWidthDp = 1)
                    else messageContainer.setBackgroundResource(R.drawable.bg_ai_message_outlined)
                }

                else -> {
                    val c = customAiColor
                    if (c != null) messageContainer.background = bubbleDrawable(itemView.context, c)
                    else messageContainer.setBackgroundResource(R.drawable.bg_ai_message)
                }
            }


            // 4. ANIMATIONS
            pulseAnimator?.cancel()
            bgColorAnimator?.cancel()
            pulseAnimator = null
            bgColorAnimator = null
            if (isThinking) {
                val baseColor = customAiColor ?: 0xFF2C2C2C.toInt()
                val darkColor = darken(baseColor, 0.75f)

                val animatedDrawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(baseColor)
                    cornerRadius = 16f * itemView.resources.displayMetrics.density
                }

                messageContainer.background = animatedDrawable

                // 1. Alpha pulse: fades the WHOLE container (bubble + text) in and out.
                //    This always runs — it's the primary "thinking" signal.
                val alphaAnimator = ObjectAnimator.ofFloat(messageContainer, "alpha", 0.2f, 1f).apply {
                    duration = 4000
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                }
                alphaAnimator.start()
                pulseAnimator = alphaAnimator

                // 2. Color pulse: background-only bonus. Skip it if the two endpoints
                //    are identical (e.g. pure black) — it would be invisible anyway.
                if (darkColor != baseColor) {
                    val colorAnimator = ObjectAnimator.ofArgb(
                        animatedDrawable,
                        "color",
                        darkColor,
                        baseColor
                    ).apply {
                        duration = 2000
                        repeatCount = ObjectAnimator.INFINITE
                        repeatMode = ObjectAnimator.REVERSE
                    }
                    colorAnimator.start()
                    bgColorAnimator = colorAnimator
                } else {
                    bgColorAnimator = null   // nothing running; stopPulse() null-checks this
                }
            }
            else {
                messageContainer.alpha = 1f
            }

            // 5. IMAGE LOADING
            val generatedUriStr = message.imageUri
            if (!generatedUriStr.isNullOrEmpty()) {
                try {
                    val generatedUri = generatedUriStr.toUri()
                    val request = ImageRequest.Builder(itemView.context)
                        .data(generatedUri)
                        .target(generatedImageView)
                        .build()
                    ImageLoader(itemView.context).enqueue(request)
                    generatedImageView.visibility = View.VISIBLE

                    generatedImageView.setOnClickListener {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(generatedUri, "image/*")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            itemView.context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(itemView.context, "Could not open image", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    generatedImageView.visibility = View.GONE
                }
            } else {
                generatedImageView.visibility = View.GONE
            }
            readingModeButton.setOnClickListener { onReadingMode(bindingAdapterPosition) }


            // 6. BUTTON LISTENERS (Lazy Calculation)
            htmlButton.setOnClickListener {
                // val fullRawMarkdown = ensureTableSpacing(reasoningText + text)


                if (fullRawMarkdown.isNotBlank()) {
                    onShowMarkdown.invoke(fullRawMarkdown)
                }
            }
            htmlButton.setOnLongClickListener {
                // val fullRawMarkdown = ensureTableSpacing(reasoningText + text)


                if (fullRawMarkdown.isNotBlank()) {
                    onSaveHtml.invoke(fullRawMarkdown)
                    true // Consume long press
                } else false
            }

            copyButton.setOnClickListener {
                val clipboard = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Copied Text", text)
                clipboard.setPrimaryClip(clip)
            }
            editButton.setOnClickListener {
                // Pass the position and the raw text to the fragment
                //  val fullRawMarkdown = ensureTableSpacing(reasoningText + text)
                val fullRawMarkdown =  text
                onEditAssistantMessage(bindingAdapterPosition, fullRawMarkdown)
            }

            copyButton.setOnLongClickListener {
                // val fullRawMarkdown = ensureTableSpacing(reasoningText + text)


                val clipboard = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Copied Markdown", fullRawMarkdown)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(itemView.context, "Raw Markdown copied to clipboard", Toast.LENGTH_SHORT).show()
                true
            }

            shareButton.setOnClickListener {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                    putExtra(Intent.EXTRA_SUBJECT, "AI Assistant Message")
                }
                itemView.context.startActivity(Intent.createChooser(shareIntent, "Share message via"))
            }

            shareButton.setOnLongClickListener {
                //val fullRawMarkdown = ensureTableSpacing(reasoningText + text)


                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, fullRawMarkdown)
                    putExtra(Intent.EXTRA_SUBJECT, "AI Assistant Raw Markdown")
                }
                itemView.context.startActivity(Intent.createChooser(shareIntent, "Share raw markdown via"))
                Toast.makeText(itemView.context, "Sharing raw markdown", Toast.LENGTH_SHORT).show()
                true
            }

            val iconRes = if (isSpeaking && position == currentPosition) {
                R.drawable.ic_stop_circle
            } else {
                R.drawable.ic_volume_up
            }
            ttsButton.setImageResource(iconRes)

            ttsButton.setOnClickListener {
                val textToSpeak = text

                if (textToSpeak.isNotEmpty()) {
                    ForegroundService.stopTtsSpeaking()
                    onSpeakText(textToSpeak, position)
                } else {
                    Toast.makeText(itemView.context, "No text to speak", Toast.LENGTH_SHORT).show()
                }
            }

            ttsButton.setOnLongClickListener {
                val textToSpeak = text

                if (textToSpeak.isNotEmpty()) {
                    ForegroundService.stopTtsSpeaking()
                    onSynthesizeToWavFile(textToSpeak, position)
                } else {
                    Toast.makeText(itemView.context, "No text to save", Toast.LENGTH_SHORT).show()
                }
                true
            }

            aipdfButton.setOnClickListener {
                CoroutineScope(Dispatchers.Main).launch {
                    val pdfUri = withContext(Dispatchers.IO) {
                        try {
                            val generator = PdfGenerator(itemView.context)
                            val imageUriStr = message.imageUri
                            val imageUri = imageUriStr?.toUri()
                            if (imageUri != null) {
                                generator.generateMarkdownPdfWithImage(fullRawMarkdown, imageUri.toString())
                            } else {
                                generator.generateMarkdownPdf(fullRawMarkdown)
                            }
                        } catch (e: Exception) {
                            null
                        }
                    }

                    if (pdfUri != null) {
                        val context = itemView.context

                        Snackbar.make(itemView, "PDF saved to Downloads", Snackbar.LENGTH_LONG)
                            .setAction("Open Folder") {
                                val path = File(
                                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                    "oxproxion"
                                )

                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.fromFile(path), "resource/folder")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                }

                                // StrictMode hack for the file:// folder URI (same as before)
                                try {
                                    val m = StrictMode::class.java.getMethod("disableDeathOnFileUriExposure")
                                    m.invoke(null)
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }

                                // ✅ No setPackage(): system chooser offers ALL file managers
                                try {
                                    context.startActivity(Intent.createChooser(intent, "Open folder with"))
                                } catch (e: ActivityNotFoundException) {
                                    Toast.makeText(context, "No file manager found", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .show()
                    } else {
                        Toast.makeText(itemView.context, "Failed to save PDF", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            pngButton.setOnClickListener {
                onCaptureItemToBitmap(bindingAdapterPosition, "png")
            }

            pngButton.setOnLongClickListener {
                onCaptureItemToBitmap(bindingAdapterPosition, "webp")
                true
            }

            aipdfButton.setOnLongClickListener {
                onCaptureItemToBitmap(bindingAdapterPosition, "jpg")
                true
            }

            markdownButton.setOnClickListener {
                //    val fullRawMarkdown = ensureTableSpacing(reasoningText + text)


                onSaveMarkdown(bindingAdapterPosition, fullRawMarkdown)
            }

            markdownButton.setOnLongClickListener {
                onSaveText(bindingAdapterPosition, text)
                true
            }

            saveFileButton.setOnClickListener {
                //  onSaveAsFile.invoke(messageTextView.text.toString())
                onSaveAsFile.invoke(text)
            }
            val extraVisibility = if (isMinimalButtons) View.GONE else View.VISIBLE
            editButton.visibility = extraVisibility
            aipdfButton.visibility = extraVisibility
            markdownButton.visibility = extraVisibility
            pngButton.visibility = extraVisibility
            htmlButton.visibility = extraVisibility
            readingModeButton.visibility = extraVisibility
            saveFileButton.visibility = extraVisibility

            copyButton.setImageResource(
                if (isMinimalButtons) R.drawable.ic_copy else R.drawable.ic_tune // or your robot drawable
            )

        }

        internal fun stopPulse() {
            pulseAnimator?.cancel()
            bgColorAnimator?.cancel()
            pulseAnimator = null
            bgColorAnimator = null
            messageContainer.alpha = 1f
            messageContainer.clearAnimation()

            val c = customAiColor
            messageContainer.background =
                if (c != null) bubbleDrawable(itemView.context,c )
                else ContextCompat.getDrawable(itemView.context, R.drawable.bg_ai_message)
        }

        private fun applyCollapseState(isCollapsed: Boolean) {
            messageTextView.maxLines = if (isCollapsed) 2 else Int.MAX_VALUE
            messageTextView.ellipsize = if (isCollapsed) android.text.TextUtils.TruncateAt.END else null
        }
        private fun bindReasoning(message: FlexibleMessage, position: Int = bindingAdapterPosition) {
            val reasoning = getCleanReasoning(message)
            if (reasoning.isBlank() || suppressReasoning) {
                reasoningContainer.visibility = View.GONE
                return
            }
            reasoningContainer.visibility = View.VISIBLE
            val isTargetReasoning = searchQuery.isNotBlank() &&
                    position == activeMatchMessagePos &&
                    activeMatchTarget == SearchTarget.REASONING
            reasoningTextView.text = if (searchQuery.isNotBlank() && position in matchingReasoningPositions) {
                applySearchHighlights(
                    source = SpannableString(reasoning),
                    query = searchQuery,
                    isTargetBlock = isTargetReasoning,
                    targetOccurrence = activeMatchOccurrence
                )
            } else {
                reasoning
            }
            reasoningTextView.textSize = 13f * currentFontScale / 100f
            reasoningTextView.typeface = Typeface.create(currentTypeface, Typeface.ITALIC)


            val msgKey = "reasoning_${reasoning.hashCode()}"
            if (isTargetReasoning) {
                collapsedStates[msgKey] = false
            }
            val isCollapsed = if (isTargetReasoning) false else collapsedStates.getOrDefault(msgKey, true) // default COLLAPSED

            applyReasoningCollapse(isCollapsed)
            reasoningToggleButton.setImageResource(
                if (isCollapsed) R.drawable.ic_expand_more else R.drawable.ic_expand_less2
            )

            val toggle = {
                val newState = !collapsedStates.getOrDefault(msgKey, true)
                collapsedStates[msgKey] = newState
                applyReasoningCollapse(newState)
                reasoningToggleButton.setImageResource(
                    if (newState) R.drawable.ic_expand_more else R.drawable.ic_expand_less2
                )
            }
            reasoningToggleButton.setOnClickListener { toggle() }
            reasoningHeader.setOnClickListener { toggle() }  // tap the header too

            reasoningCopyButton.setOnClickListener {
                val clipboard = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Copied Reasoning", reasoning))
            }
        }

        private fun applyReasoningCollapse(collapsed: Boolean) {
            reasoningTextView.maxLines = if (collapsed) 2 else Int.MAX_VALUE
            reasoningTextView.ellipsize = if (collapsed) android.text.TextUtils.TruncateAt.END else null
        }

    }

    private fun getCleanReasoning(message: FlexibleMessage): String {
        var r = message.reasoning ?: return ""
        r = r.trim()
        if (r.startsWith("```")) {           // legacy format only
            r = r.removePrefix("```").trim()
            val fence = r.lastIndexOf("```")
            if (fence != -1) r = r.substring(0, fence)
        }
        // raw format (new): untouched, internal backticks preserved
        return r.replace(Regex("\\n*-{3,}\\s*$"), "").trim()
    }

    private fun setRenderedMarkdownWithSearch(
        textView: TextView,
        rawText: String,
        position: Int
    ) {
        val rendered = renderMarkdown(rawText, textView)
        val display = if (searchQuery.isNotBlank() && position in matchingMessagePositions) {
            applySearchHighlights(
                source = rendered,
                query = searchQuery,
                isTargetBlock = position == activeMatchMessagePos && activeMatchTarget == SearchTarget.CONTENT,
                targetOccurrence = activeMatchOccurrence
            )
        } else {
            rendered
        }
        markwon.setParsedMarkdown(textView, display)
    }

    private fun applySearchHighlights(
        source: Spanned,
        query: String,
        isTargetBlock: Boolean,
        targetOccurrence: Int
    ): Spanned {
        if (query.isBlank()) return source
        val text = source.toString()
        var startIndex = text.indexOf(query, ignoreCase = true)
        if (startIndex < 0) return source

        val spannable = SpannableString(source)
        var occurrence = 0
        while (startIndex >= 0) {
            val endIndex = startIndex + query.length
            val isActive = isTargetBlock && occurrence == targetOccurrence
            val bgColor = if (isActive) {
                COLOR_ACTIVE_MATCH // Bright orange for active match
            } else {
                COLOR_OTHER_MATCH // Translucent yellow for other matches
            }
            spannable.setSpan(
                BackgroundColorSpan(bgColor),
                startIndex,
                endIndex,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (isActive) {
                spannable.setSpan(
                    ForegroundColorSpan(Color.BLACK),
                    startIndex,
                    endIndex,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            occurrence++
            startIndex = text.indexOf(query, startIndex + query.length, ignoreCase = true)
        }
        return spannable
    }

    private fun findNthOccurrence(text: String, query: String, targetOccurrence: Int): Int {
        if (query.isBlank() || targetOccurrence < 0) return -1
        var index = text.indexOf(query, ignoreCase = true)
        var count = 0
        while (index >= 0) {
            if (count == targetOccurrence) return index
            count++
            index = text.indexOf(query, index + query.length, ignoreCase = true)
        }
        return -1
    }
    private fun clearTableRowHighlight() {
        tableHighlightAnimator?.cancel()
        tableHighlightAnimator = null
        val tv = highlightedTableView?.get()
        val drawable = highlightedTableDrawable
        if (tv != null && drawable != null) {
            tv.overlay.remove(drawable)
        }
        highlightedTableView = null
        highlightedTableDrawable = null
    }

    private fun showTableRowHighlight(
        tv: TextView,
        layout: android.text.Layout,
        lineIndex: Int
    ) {
        clearTableRowHighlight()

        val density = tv.resources.displayMetrics.density
        val left = tv.totalPaddingLeft
        val right = (tv.width - tv.totalPaddingRight).coerceAtLeast(left)
        val top = tv.totalPaddingTop + layout.getLineTop(lineIndex)
        val bottom = tv.totalPaddingTop + layout.getLineBottom(lineIndex)
        if (right <= left || bottom <= top) return

        val highlight = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(0x45FF9800.toInt()) // Translucent orange fill; keeps text readable on dark/light/header rows
            setStroke((1.5f * density).toInt().coerceAtLeast(1), COLOR_ACTIVE_MATCH)
            cornerRadius = 4f * density
            setBounds(left, top, right, bottom)
        }

        tv.overlay.add(highlight)
        highlightedTableView = java.lang.ref.WeakReference(tv)
        highlightedTableDrawable = highlight

        // Quick pulse on jump, then stays softly lit until the next step or search closes
        tableHighlightAnimator = ObjectAnimator.ofInt(highlight, "alpha", 255, 175).apply {
            duration = 450
            start()
        }
    }

    fun findSearchMatches(
        query: String,
        includeReasoning: Boolean,
        snapshot: List<FlexibleMessage> = messages.toList()
    ): List<SearchMatch> {
        if (query.isBlank()) return emptyList()
        val matches = mutableListOf<SearchMatch>()

        for (pos in snapshot.indices) {
            val msg = snapshot[pos]
            if (msg.role == "tool") continue
            val contentText = getMessageText(msg.content)
            if (msg.role == "assistant" && contentText == "working...") continue

            if (includeReasoning && msg.role == "assistant") {
                val reasoning = getCleanReasoning(msg)
                if (reasoning.isNotBlank()) {
                    var idx = reasoning.indexOf(query, ignoreCase = true)
                    var occ = 0
                    while (idx >= 0) {
                        matches.add(SearchMatch(pos, SearchTarget.REASONING, occ++))
                        idx = reasoning.indexOf(query, idx + query.length, ignoreCase = true)
                    }
                }
            }

            if (contentText.isBlank()) continue

            // Fast path: no pipes means no tables in this message
            if (!contentText.contains('|')) {
                var idx = contentText.indexOf(query, ignoreCase = true)
                var occ = 0
                while (idx >= 0) {
                    matches.add(SearchMatch(pos, SearchTarget.CONTENT, occ++))
                    idx = contentText.indexOf(query, idx + query.length, ignoreCase = true)
                }
                continue
            }

            // Mixed prose + GFM table scan
            val lines = contentText.split('\n')
            var i = 0
            var inFence = false
            var proseOcc = 0
            var tableIndex = 0

            while (i < lines.size) {
                val line = lines[i]
                val trimmed = line.trimStart()
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    inFence = !inFence
                }

                val isTableHeader = !inFence &&
                        line.contains('|') &&
                        i + 1 < lines.size &&
                        TABLE_SEP_REGEX.matches(lines[i + 1])

                if (isTableHeader) {
                    // Header row = row 0
                    var rowIdx = 0
                    var idx = line.indexOf(query, ignoreCase = true)
                    while (idx >= 0) {
                        matches.add(SearchMatch(pos, SearchTarget.TABLE, 0, tableIndex, rowIdx))
                        idx = line.indexOf(query, idx + query.length, ignoreCase = true)
                    }
                    i += 2 // skip header + separator line
                    rowIdx = 1

                    // Body rows
                    while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
                        val bodyLine = lines[i]
                        var bIdx = bodyLine.indexOf(query, ignoreCase = true)
                        while (bIdx >= 0) {
                            matches.add(SearchMatch(pos, SearchTarget.TABLE, 0, tableIndex, rowIdx))
                            bIdx = bodyLine.indexOf(query, bIdx + query.length, ignoreCase = true)
                        }
                        rowIdx++
                        i++
                    }
                    tableIndex++
                } else {
                    var idx = line.indexOf(query, ignoreCase = true)
                    while (idx >= 0) {
                        matches.add(SearchMatch(pos, SearchTarget.CONTENT, proseOcc++))
                        idx = line.indexOf(query, idx + query.length, ignoreCase = true)
                    }
                    i++
                }
            }
        }
        return matches
    }

    fun setSearchState(
        query: String,
        matches: List<SearchMatch>,
        activeMatch: SearchMatch?
    ) {
        clearTableRowHighlight()

        val queryChanged = !query.equals(searchQuery, ignoreCase = false)
        val prevActivePos = activeMatchMessagePos
        val prevAffected = matchingMessagePositions + matchingReasoningPositions

        searchQuery = query
        matchingMessagePositions = matches
            .filter { it.target == SearchTarget.CONTENT }
            .map { it.messagePosition }
            .toSet()
        matchingReasoningPositions = matches
            .filter { it.target == SearchTarget.REASONING }
            .map { it.messagePosition }
            .toSet()
        activeMatchMessagePos = activeMatch?.messagePosition ?: -1
        activeMatchTarget = activeMatch?.target ?: SearchTarget.CONTENT
        activeMatchOccurrence = activeMatch?.occurrenceIndex ?: -1

        val positionsToUpdate = if (queryChanged) {
            prevAffected + matchingMessagePositions + matchingReasoningPositions +
                    setOfNotNull(
                        prevActivePos.takeIf { it >= 0 },
                        activeMatchMessagePos.takeIf { it >= 0 }
                    )
        } else {
            // Same query (Next/Prev step): only the old and new active bubbles changed
            setOfNotNull(
                prevActivePos.takeIf { it >= 0 },
                activeMatchMessagePos.takeIf { it >= 0 }
            )
        }

        for (pos in positionsToUpdate) {
            if (pos in messages.indices) {
                notifyItemChanged(pos, PAYLOAD_SEARCH)
            }
        }
    }

    fun clearSearch() {
        clearTableRowHighlight()

        val positionsToClear = matchingMessagePositions + matchingReasoningPositions +
                setOfNotNull(activeMatchMessagePos.takeIf { it >= 0 })
        if (searchQuery.isEmpty() && positionsToClear.isEmpty()) return

        searchQuery = ""
        activeMatchMessagePos = -1
        activeMatchTarget = SearchTarget.CONTENT
        activeMatchOccurrence = -1
        matchingMessagePositions = emptySet()
        matchingReasoningPositions = emptySet()

        for (pos in positionsToClear) {
            if (pos in messages.indices) {
                notifyItemChanged(pos, PAYLOAD_SEARCH)
            }
        }
    }

    /**
     * Returns the RecyclerView scroll offset (for scrollToPositionWithOffset) that brings
     * the target match's visual line near the top of the viewport.
     */
    fun computeMatchScrollOffset(
        viewHolder: RecyclerView.ViewHolder,
        query: String,
        match: SearchMatch
    ): Int? {
        val targetViewId = if (match.target == SearchTarget.REASONING) {
            R.id.reasoningTextView
        } else {
            R.id.messageTextView
        }
        val tv = viewHolder.itemView.findViewById<TextView>(targetViewId) ?: return null
        val layout = tv.layout ?: return null
        val rawTvText = tv.text.toString()

        val matchOffset = if (match.target == SearchTarget.TABLE) {
            val spanned = tv.text as? Spanned ?: return null
            val rowSpans = spanned.getSpans(
                0,
                spanned.length,
                io.noties.markwon.ext.tables.TableRowSpan::class.java
            ).sortedBy { spanned.getSpanStart(it) }

            if (rowSpans.isEmpty()) return null

            // Group consecutive TableRowSpans into tables (mirrors your TableExpandPlugin)
            val tables = mutableListOf<MutableList<io.noties.markwon.ext.tables.TableRowSpan>>()
            var currentEnd = -1
            for (span in rowSpans) {
                val start = spanned.getSpanStart(span)
                val end = spanned.getSpanEnd(span)
                if (tables.isEmpty() || start > currentEnd + 2) {
                    tables.add(mutableListOf(span))
                } else {
                    tables.last().add(span)
                }
                currentEnd = maxOf(currentEnd, end)
            }

            val targetTable = tables.getOrNull(match.tableIndex) ?: tables.last()
            val targetRow = targetTable.getOrNull(match.tableRowIndex) ?: targetTable.first()
            spanned.getSpanStart(targetRow)
        } else {
            findNthOccurrence(rawTvText, query, match.occurrenceIndex)
        }

        if (matchOffset < 0) return null

        val lineIndex = layout.getLineForOffset(matchOffset.coerceAtMost(rawTvText.length))
        val lineTopY = layout.getLineTop(lineIndex)
        if (match.target == SearchTarget.TABLE) {
            showTableRowHighlight(tv, layout, lineIndex)
        }


        var offsetInItem = tv.paddingTop
        var current: View = tv
        while (current !== viewHolder.itemView) {
            offsetInItem += current.top
            val parent = current.parent as? View ?: break
            current = parent
        }
        val comfortMarginPx = (24 * viewHolder.itemView.resources.displayMetrics.density).toInt()
        return -(offsetInItem + lineTopY - comfortMarginPx)
    }


    private fun ensureBubbleColors(context: Context) {
        if (bubbleColorsLoaded) return
        bubbleColorsLoaded = true
        val prefs = SharedPreferencesHelper(context)
        customAiColor = prefs.getAiBubbleColor(context)
        customUserColor = prefs.getUserBubbleColor(context)
        customAiTextColor = prefs.getAiTextColor(context)
        customUserTextColor = prefs.getUserTextColor(context)
        isMinimalButtons = prefs.getMinimalItemButtons()
        suppressReasoning = prefs.getAdvancedReasoningEnabled() && prefs.getReasoningExclude()
    }


    /** Call from ChatFragment.onResume() so returning from settings updates without recreate. */
    fun refreshBubbleColors() {
        bubbleColorsLoaded = false
        notifyDataSetChanged()
    }

    private fun bubbleDrawable(
        context: Context,
        color: Int,
        strokeWidthDp: Int = 0,
        strokeColor: Int = 0xFFA0610A.toInt()   // your existing outline color
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = 16f * context.resources.displayMetrics.density
        if (strokeWidthDp > 0) {
            setStroke(
                strokeWidthDp * context.resources.displayMetrics.density.toInt(),
                strokeColor
            )
        }
    }
    private fun darken(color: Int, factor: Float): Int {
        val r = (color shr 16 and 0xFF)
        val g = (color shr 8 and 0xFF)
        val b = (color and 0xFF)
        return (color and 0xFF000000.toInt()) or
                ((r * factor).toInt() shl 16) or
                ((g * factor).toInt() shl 8) or
                (b * factor).toInt()
    }
    fun lastAssistantPosition(): Int? =
        messages.indexOfLast { it.role == "assistant" }.takeIf { it >= 0 }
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
    fun toggleCollapseAll(includeUser: Boolean = false): Boolean {
        val anyExpanded = messages.any { msg ->
            val text = getMessageText(msg.content)
            when (msg.role) {
                "assistant" -> text.length > 350 && !collapsedStates.getOrDefault(msg.localId, false)
                "user" -> includeUser &&
                        (text.lines().size > 2 || text.length > 150) &&
                        !collapsedStates.getOrDefault(msg.localId, true)
                else -> false
            }
        }

        val targetCollapsed = anyExpanded
        for (msg in messages) {
            if (msg.role == "assistant" || (includeUser && msg.role == "user")) {
                collapsedStates[msg.localId] = targetCollapsed
            }
        }
        notifyDataSetChanged()
        return targetCollapsed
    }



    inner class HiddenViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

}
