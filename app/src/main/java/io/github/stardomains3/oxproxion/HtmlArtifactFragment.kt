package io.github.stardomains3.oxproxion

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import androidx.core.graphics.toColorInt

class HtmlArtifactFragment : Fragment() {

    private var webView: WebView? = null

    companion object {
        private const val ARG_HTML = "arg_html"
        private const val ARG_TITLE = "arg_title"

        fun newInstance(html: String, title: String = "HTML Preview"): HtmlArtifactFragment =
            HtmlArtifactFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_HTML, html)
                    putString(ARG_TITLE, title) // <-- ADD
                }
            }
    }

    private fun createStyledIconButton(
        ctx: Context,
        @DrawableRes iconRes: Int,
        contentDesc: String,
        onClick: () -> Unit
    ): MaterialButton {
        val density = resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        val iconSizePx = (28 * density).toInt()
        val radiusPx = (24 * density).toInt()

        // Resolve ?attr/colorOnSurfaceVariant
        val tv = TypedValue()
        ctx.theme.resolveAttribute(
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            tv,
            true
        )
        val tintColor = if (tv.resourceId != 0) {
            ContextCompat.getColorStateList(ctx, tv.resourceId)
        } else {
            ColorStateList.valueOf(tv.data)
        }

        val styledCtx = ContextThemeWrapper(
            ctx,
            com.google.android.material.R.style.Widget_Material3_Button_IconButton_Filled
        )

        return MaterialButton(styledCtx).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            setIconResource(iconRes)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconSize = iconSizePx
            iconPadding = 0
            cornerRadius = radiusPx
            insetTop = 0
            insetBottom = 0
            insetLeft = 0
            insetRight = 0
            iconTint = tintColor
            backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.button_background_col)
            contentDescription = contentDesc
            text = null
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val html = arguments?.getString(ARG_HTML).orEmpty()
        val previewTitle = arguments?.getString(ARG_TITLE) ?: "HTML Preview" // <-- ADD


        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor("#18191A".toColorInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top bar
        val hPad = (12 * resources.displayMetrics.density).toInt()
        val vPad = (6 * resources.displayMetrics.density).toInt()
        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor("#121314".toColorInt())
            setPadding(hPad, vPad, hPad, vPad)
        }

        val closeBtn = createStyledIconButton(
            ctx = ctx,
            iconRes = R.drawable.ic_clearchat,
            contentDesc = "Close preview",
            onClick = { parentFragmentManager.popBackStack() }
        )

        val title = TextView(ctx).apply {
            text = previewTitle
            setTextColor(Color.LTGRAY)
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val reloadBtn = createStyledIconButton(
            ctx = ctx,
            iconRes = R.drawable.ic_refresh,
            contentDesc = "Reload preview",
            onClick = { webView?.reload() }
        )

        topBar.addView(closeBtn)
        topBar.addView(title)
        topBar.addView(reloadBtn)

        // Respect status bar insets without wiping out top/bottom bar padding
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(hPad, bars.top + vPad, hPad, vPad)
            insets
        }

        // WebView
        val wv = WebView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                displayZoomControls = false
                defaultTextEncodingName = "utf-8"
                allowFileAccess = false
                allowContentAccess = false
            }
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)

        }
        webView = wv

        root.addView(topBar)
        root.addView(wv)
        return root
    }

    override fun onDestroyView() {
        webView?.apply {
            stopLoading()
            destroy()
        }
        webView = null
        super.onDestroyView()
    }
}

