package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.toColorInt
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton

class TableViewerFragment : Fragment(R.layout.fragment_table_viewer) {

    companion object {
        private const val ARG_ROWS = "arg_rows"

        fun newInstance(rows: ArrayList<ArrayList<String>>): TableViewerFragment =
            TableViewerFragment().apply {
                arguments = Bundle().apply {
                    putSerializable(ARG_ROWS, rows)
                }
            }
    }

    @Suppress("UNCHECKED_CAST")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        val tableLayout = view.findViewById<TableLayout>(R.id.tableLayout)

        toolbar.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        val rows: List<List<String>> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments?.getSerializable(ARG_ROWS, ArrayList::class.java) as? List<List<String>>
        } else {
            @Suppress("DEPRECATION")
            arguments?.getSerializable(ARG_ROWS) as? List<List<String>>
        }.orEmpty()

        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()

        val headerBg = "#121314".toColorInt()
        val stripeBg = "#2A3038".toColorInt()
        val dividerColor = "#3A4048".toColorInt()

        rows.forEachIndexed { rowIndex, cells ->
            val tableRow = TableRow(requireContext()).apply {
                setBackgroundColor(
                    when {
                        rowIndex == 0 -> headerBg
                        rowIndex % 2 == 0 -> stripeBg
                        else -> Color.TRANSPARENT
                    }
                )
            }

            cells.forEach { cellText ->
                val tv = TextView(requireContext()).apply {
                    text = cellText
                    textSize = 14f
                    setPadding(padH, padV, padH, padV)
                    setTextColor(if (rowIndex == 0) Color.WHITE else "#E6E6E6".toColorInt())
                    if (rowIndex == 0) setTypeface(null, Typeface.BOLD)
                    setTextIsSelectable(true)
                }
                tableRow.addView(tv)
            }

            tableLayout.addView(tableRow)

            // Thin horizontal divider between rows
            if (rowIndex < rows.lastIndex) {
                val divider = View(requireContext()).apply {
                    layoutParams = TableLayout.LayoutParams(
                        TableLayout.LayoutParams.MATCH_PARENT,
                        (1 * density).toInt().coerceAtLeast(1)
                    )
                    setBackgroundColor(dividerColor)
                }
                tableLayout.addView(divider)
            }
        }
        view.findViewById<MaterialButton>(R.id.btnCopyTable).setOnClickListener {
            val clipboard =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Table", formatTableAsMarkdown(rows)))
            Toast.makeText(requireContext(), "Table copied", Toast.LENGTH_SHORT).show()
        }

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

}
