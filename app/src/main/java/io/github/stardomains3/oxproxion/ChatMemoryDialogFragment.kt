package io.github.stardomains3.oxproxion

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class ChatMemoryDialogFragment : DialogFragment() {
    var onMemoryChanged: ((Int) -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val prefs = SharedPreferencesHelper(requireContext())
        val currentCount = prefs.getChatMemoryCount()

        val options = arrayOf(
            "2 messages", "4 messages", "6 messages", "8 messages",
            "10 messages", "12 messages", "16 messages", "20 messages", "All messages"
        )

        val checkedItem = when (currentCount) {
            Int.MAX_VALUE -> 8
            else -> {
                val index = options.indexOfFirst {
                    it.startsWith(currentCount.toString()) &&
                            (it.length == currentCount.toString().length || it[currentCount.toString().length] == ' ')
                }
                if (index >= 0) index else 3
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.CustomMaterialAlertDialogTheme)
            .setTitle("Chat Memory")
            .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                val selectedText = options[which]
                val count = if (selectedText == "All messages") {
                    Int.MAX_VALUE
                } else {
                    selectedText.split(" ")[0].toInt()
                }

                prefs.saveChatMemoryCount(count)
                onMemoryChanged?.invoke(count)

                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .apply {
                window?.setBackgroundDrawableResource(R.drawable.rounded_dialog_bg)
            }

        return dialog
    }
}
