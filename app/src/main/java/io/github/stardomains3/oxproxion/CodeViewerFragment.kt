package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import io.noties.markwon.syntax.Prism4jSyntaxHighlight
import io.noties.markwon.syntax.Prism4jThemeDarkula
import io.noties.prism4j.Prism4j

class CodeViewerFragment : Fragment(R.layout.fragment_code_viewer) {

    companion object {
        private const val ARG_CODE = "arg_code"
        private const val ARG_LANG = "arg_lang"

        fun newInstance(code: String, lang: String): CodeViewerFragment =
            CodeViewerFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_CODE, code)
                    putString(ARG_LANG, lang)
                }
            }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val code = arguments?.getString(ARG_CODE).orEmpty()
        val lang = arguments?.getString(ARG_LANG).orEmpty().trim()

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        val btnCopy = view.findViewById<MaterialButton>(R.id.btnCopyCode)
        val tvCode = view.findViewById<TextView>(R.id.tvCode)

        toolbar.title = if (lang.isNotEmpty()) lang else "Code"
        toolbar.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        btnCopy.setOnClickListener {
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Code", code))
            Toast.makeText(requireContext(), "Code copied", Toast.LENGTH_SHORT).show()
        }

        val highlighted: CharSequence = if (lang.isNotEmpty()) {
            try {
                val prism4j = Prism4j(ExampleGrammarLocator())
                val theme = Prism4jThemeDarkula.create()
                Prism4jSyntaxHighlight.create(prism4j, theme).highlight(lang, code)
            } catch (_: RuntimeException) {
                code
            }
        } else {
            code
        }

        tvCode.text = highlighted
    }
}
