package io.github.stardomains3.oxproxion

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Color.luminance
import android.graphics.Typeface
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.LinkResolverDef
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.SoftBreakAddsNewLinePlugin
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableTheme
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.coil.CoilImagesPlugin
import io.noties.markwon.linkify.LinkifyPlugin
import io.noties.markwon.movement.MovementMethodPlugin
import io.noties.markwon.syntax.Prism4jThemeDarkula
import io.noties.markwon.syntax.SyntaxHighlightPlugin
import io.noties.prism4j.Prism4j
import kotlin.math.abs

class ReaderFragment : Fragment(R.layout.fragment_reader), OnKeyboardShortcutListener {

    companion object {
        const val TAG = "ReaderFragment"
    }

    private val viewModel: ChatViewModel by activityViewModels()
    private lateinit var prefs: SharedPreferencesHelper
    private lateinit var rootView: FrameLayout
    private lateinit var readerRecyclerView: RecyclerView
    private lateinit var readerFloatingButton: MaterialButton
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var readerAdapter: ChatAdapter

    // Frozen snapshot captured on entry — never observes live chat updates
    private var snapshotMessages: List<FlexibleMessage> = emptyList()
    private var isSingular: Boolean = false
    private var currentIndex: Int = 0
    private var doVolScroll: Boolean = false
    private var useImmersive: Boolean = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        prefs = SharedPreferencesHelper(requireContext())

        useImmersive = prefs.getReaderImmersiveEnabled()
        doVolScroll = viewModel.isVolumeScrollEnabled.value ?: false
        viewModel.isVolumeScrollEnabled.observe(viewLifecycleOwner) { enabled ->
            doVolScroll = enabled
        }

        rootView = view.findViewById(R.id.readerRoot)
        readerRecyclerView = view.findViewById(R.id.readerRecyclerView)
        readerFloatingButton = view.findViewById(R.id.readerFloatingButton)

        // Capture the frozen snapshot once (survives view recreation if needed)
        if (snapshotMessages.isEmpty() && viewModel.readerSnapshotMessages.isNotEmpty()) {
            snapshotMessages = viewModel.readerSnapshotMessages.toList()
            isSingular = viewModel.readerSnapshotIsSingular
            currentIndex = viewModel.readerSnapshotInitialPosition
                .coerceIn(0, snapshotMessages.lastIndex)
            viewModel.readerSnapshotMessages = emptyList()
        }

        if (snapshotMessages.isEmpty()) {
            parentFragmentManager.popBackStack()
            return
        }

        // System bars / cutout handling based on "Immersive for Reader Mode" setting
        if (useImmersive) {
            applyImmersiveSystemBars(enabled = true)
        } else {
            applyImmersiveSystemBars(enabled = false)
            ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
                val safe = insets.getInsets(
                    WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
                )
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
            ViewCompat.requestApplyInsets(rootView)
        }


        // Center vertically when in singular mode (short messages centered, tall messages scroll)
        if (isSingular) {
            readerRecyclerView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL
            )
        }

        val markwon = buildReadOnlyMarkwon()
        layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = false
        }

        readerAdapter = ChatAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            markwon = markwon,
            onSpeakText = { _, _ -> },
            onSynthesizeToWavFile = { _, _ -> },
            ttsAvailable = false,
            onEditMessage = { _, _ -> },
            onRedoMessage = { _, _ -> },
            onDeleteMessage = { },
            onEditAssistantMessage = { _, _ -> },
            onSaveMarkdown = { _, _ -> },
            onCaptureItemToBitmap = { _, _ -> },
            onShowMarkdown = { },
            onSaveHtml = { },
            onSaveText = { _, _ -> },
            onCollapse = { },
            onSaveAsFile = { },
            onReadingMode = { },
            onOpenFolder = { },
            onToolCallClick = { },
            isReaderMode = true
        )

        readerAdapter.updateFont(resolveSelectedTypeface())
        readerAdapter.updateFontSize(prefs.getFontSizeCh())

        readerRecyclerView.layoutManager = layoutManager
        readerRecyclerView.adapter = readerAdapter

        if (isSingular) {
            showSingularMessage(currentIndex)
            installTapOutsideToExit()
        } else {
            readerAdapter.setMessages(snapshotMessages)
            if (currentIndex in snapshotMessages.indices && currentIndex > 0) {
                layoutManager.scrollToPositionWithOffset(currentIndex, 0)
            }
        }

        setupFloatingButton()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveSystemBars(enabled = useImmersive)

    }

    override fun onDestroyView() {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
        readerAdapter.clearCache()
        super.onDestroyView()
    }


    override fun handleKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!doVolScroll || snapshotMessages.isEmpty()) return false

        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (isSingular) {
                    if (snapshotMessages.size > 1) {
                        when {
                            event?.isLongPress == true -> showSingularMessage(0)
                            event?.repeatCount == 0 -> showSingularMessage(currentIndex - 1)
                        }
                    } else if (event?.isLongPress == true) {
                        scrollToTop()
                    } else if (event?.repeatCount == 0) {
                        scrollByPage(forward = false)
                    }
                    return true
                } else {
                    when {
                        event?.isLongPress == true -> {
                            scrollToTop()
                            scrollByPage(forward = false)
                        }
                        event?.repeatCount == 0 -> scrollByPage(forward = false)
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (isSingular) {
                    if (snapshotMessages.size > 1) {
                        when {
                            event?.isLongPress == true -> showSingularMessage(snapshotMessages.lastIndex)
                            event?.repeatCount == 0 -> showSingularMessage(currentIndex + 1)
                        }
                    } else if (event?.isLongPress == true) {
                        scrollToBottom()
                    } else if (event?.repeatCount == 0) {
                        scrollByPage(forward = true)
                    }
                    return true
                } else {
                    when {
                        event?.isLongPress == true -> {
                            scrollToBottom()
                            scrollByPage(forward = true)
                        }
                        event?.repeatCount == 0 -> scrollByPage(forward = true)
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun showSingularMessage(index: Int) {
        if (snapshotMessages.isEmpty()) return
        val clamped = index.coerceIn(0, snapshotMessages.lastIndex)
        if (clamped == currentIndex && readerAdapter.itemCount == 1) return
        currentIndex = clamped
        readerAdapter.replaceAllMessages(listOf(snapshotMessages[currentIndex]))
        readerRecyclerView.scrollToPosition(0)
    }

    private fun scrollByPage(forward: Boolean) {
        readerRecyclerView.post {
            val page = readerRecyclerView.height -
                    readerRecyclerView.paddingTop - readerRecyclerView.paddingBottom
            if (page > 0) {
                readerRecyclerView.smoothScrollBy(0, if (forward) page else -page)
            }
        }
    }

    private fun scrollToTop() {
        readerRecyclerView.post {
            readerRecyclerView.scrollToPosition(0)
        }
    }

    private fun scrollToBottom() {
        readerRecyclerView.post {
            val lastIndex = readerAdapter.itemCount - 1
            if (lastIndex >= 0) {
                layoutManager.scrollToPositionWithOffset(lastIndex, -1_000_000)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installTapOutsideToExit() {
        val touchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var downOutside = false

        readerRootTouchIntercept(
            isOutside = { x, y ->
                val itemView = readerRecyclerView.findViewHolderForAdapterPosition(0)?.itemView
                    ?: return@readerRootTouchIntercept false
                val loc = IntArray(2)
                itemView.getLocationOnScreen(loc)
                y < loc[1] || y > loc[1] + itemView.height || x < loc[0] || x > loc[0] + itemView.width
            },
            touchSlop = touchSlop,
            onDown = { x, y, outside ->
                downX = x
                downY = y
                downOutside = outside
            },
            onUp = { x, y ->
                if (downOutside && abs(x - downX) < touchSlop && abs(y - downY) < touchSlop) {
                    parentFragmentManager.popBackStack()
                    true
                } else {
                    false
                }
            }
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun readerRootTouchIntercept(
        isOutside: (rawX: Float, rawY: Float) -> Boolean,
        touchSlop: Int,
        onDown: (Float, Float, Boolean) -> Unit,
        onUp: (Float, Float) -> Boolean
    ) {
        rootView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val outside = isOutside(event.rawX, event.rawY)
                    onDown(event.rawX, event.rawY, outside)
                    outside
                }
                MotionEvent.ACTION_UP -> onUp(event.rawX, event.rawY)
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingButton() {
        if (!prefs.getFloatingTranscribeEnabled()) {
            readerFloatingButton.visibility = View.GONE
            return
        }

        // Apply same icon dim percent as ChatFragment
        val percent = prefs.getIconDimPercent()
        val alpha = (percent / 100f * 255).toInt().coerceIn(0, 255)
        val baseColor = MaterialColors.getColor(
            requireContext(),
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.GRAY
        )
        readerFloatingButton.iconTint =
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(baseColor, alpha))

        readerFloatingButton.visibility = View.VISIBLE

        val [savedX, savedY] = prefs.getFloatingTranscribePos()
        if (savedX >= 0 && savedY >= 0) {
            readerFloatingButton.post {
                val lp = readerFloatingButton.layoutParams as FrameLayout.LayoutParams
                lp.leftMargin = savedX
                lp.topMargin = savedY
                lp.gravity = Gravity.TOP or Gravity.START
                readerFloatingButton.layoutParams = lp
            }
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        readerFloatingButton.setOnTouchListener { v, event ->
            val lp = v.layoutParams as FrameLayout.LayoutParams

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val parent = v.parent as View
                    val parentLoc = IntArray(2)
                    val viewLoc = IntArray(2)
                    parent.getLocationOnScreen(parentLoc)
                    v.getLocationOnScreen(viewLoc)

                    initialX = viewLoc[0] - parentLoc[0] - parent.paddingLeft
                    initialY = viewLoc[1] - parentLoc[1] - parent.paddingTop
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
                        lp.gravity = Gravity.TOP or Gravity.START
                        lp.leftMargin = initialX
                        lp.topMargin = initialY
                    }

                    if (isDragging) {
                        val parent = v.parent as View
                        val maxLeft = (parent.width - parent.paddingLeft - parent.paddingRight - v.width)
                            .coerceAtLeast(0)
                        val maxTop = (parent.height - parent.paddingTop - parent.paddingBottom - v.height)
                            .coerceAtLeast(0)

                        lp.leftMargin = (initialX + dx.toInt()).coerceIn(0, maxLeft)
                        lp.topMargin = (initialY + dy.toInt()).coerceIn(0, maxTop)
                        v.layoutParams = lp
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        prefs.saveFloatingTranscribePos(lp.leftMargin, lp.topMargin)
                    } else if (event.action == MotionEvent.ACTION_UP) {
                        parentFragmentManager.popBackStack()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun applyImmersiveSystemBars(enabled: Boolean) {
        val window = activity?.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            // Hide only the status bar, keep the navigation bar visible
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }


    private fun buildReadOnlyMarkwon(): Markwon {
        val prism4j = Prism4j(ExampleGrammarLocator())
        val theme = Prism4jThemeDarkula.create()
        val syntaxHighlightPlugin = SyntaxHighlightPlugin.create(prism4j, theme)
        val aiBubble = prefs.getAiBubbleColor(requireContext())
            ?: if (prefs.isNightMode(requireContext())) 0xFF2C2C2C.toInt()
            else 0xFFFFFFFF.toInt()
        val darkBubble = luminance(aiBubble) < 0.5f

        val codeBg = if (darkBubble) 0xFF22272E.toInt() else Color.argb(128, 0, 0, 0)
        val quoteColor = if (darkBubble) 0xFF22272E.toInt() else Color.BLACK


        val customTableTheme = TableTheme.buildWithDefaults(requireContext())
            .tableBorderColor(Color.LTGRAY)
            .tableBorderWidth(2)
            .tableCellPadding(8)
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
            .usePlugin(CoilImagesPlugin.create(requireContext()))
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

            .build()
    }

    private fun resolveSelectedTypeface(): Typeface {
        val selectedFontName = prefs.getSelectedFont()
        val fontRes = when (selectedFontName) {
            "system_default" -> return Typeface.DEFAULT
            "alansans_regular" -> R.font.alansans_regular
            "atkinsonhyperlegiblemono_regular" -> R.font.atkinsonhyperlegiblemono_regular
            "atkinsonhyperlegiblenext_regular" -> R.font.atkinsonhyperlegiblenext_regular
            "notoserif_regular" -> R.font.notoserif_regular
            "alexandria_regular" -> R.font.alexandria_regular
            "aronesans_regular" -> R.font.aronesans_regular
            "funneldisplay_regular" -> R.font.funneldisplay_regular
            "geologica_light" -> R.font.geologica_light
            "googlesansflex_regular" -> R.font.googlesansflex_regular
            "instrumentsans_regular" -> R.font.instrumentsans_regular
            "lexend_regular" -> R.font.lexend_regular
            "merriweather_24pt_regular" -> R.font.merriweather_24pt_regular
            "merriweathersans_light" -> R.font.merriweathersans_light
            "mplus2_regular" -> R.font.mplus2_regular
            "nokora_regular" -> R.font.nokora_regular
            "notosans_regular" -> R.font.notosans_regular
            "opensans_regular" -> R.font.opensans_regular
            "outfit_regular" -> R.font.outfit_regular
            "poppins_regular" -> R.font.poppins_regular
            "readexpro_regular" -> R.font.readexpro_regular
            "roboto_regular" -> R.font.roboto_regular
            "robotoserif_regular" -> R.font.robotoserif_regular
            "sourceserif4_regular" -> R.font.sourceserif4_regular
            "tasaorbiter_regular" -> R.font.tasaorbiter_regular
            "ubuntusans_regular" -> R.font.ubuntusans_regular
            "vendsans_regular" -> R.font.vendsans_regular
            else -> R.font.geologica_light
        }
        return try {
            ResourcesCompat.getFont(requireContext(), fontRes) ?: Typeface.DEFAULT
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }
}