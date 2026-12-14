package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors

class BotModelAdapter(
    private var models: MutableList<LlmModel>,
    private var currentModelId: String?,
    private val onItemClicked: (LlmModel) -> Unit,
    private val onItemEdit: (LlmModel) -> Unit,
    private val onItemDelete: (LlmModel) -> Unit
) : RecyclerView.Adapter<BotModelAdapter.ModelViewHolder>() {

    fun updateCurrentModel(newModelId: String?) {
        currentModelId = newModelId
        notifyDataSetChanged()
    }

    class ModelViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val modelName: TextView = view.findViewById(R.id.textModelName)
        val modelIcon: ImageView = view.findViewById(R.id.iconModelType)
        val sourceIcon: ImageView = view.findViewById(R.id.iconModelSource)
        val editIcon: ImageView = view.findViewById(R.id.iconEdit)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ModelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.list_item_model, parent, false)
        return ModelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ModelViewHolder, position: Int) {
        val model = models[position]
        holder.modelName.text = model.displayName

        if (model.apiIdentifier == currentModelId) {
            val orangeColor = ContextCompat.getColor(holder.itemView.context, R.color.ora)
            holder.modelName.setTextColor(orangeColor)
        } else {
            val defaultColor = MaterialColors.getColor(holder.itemView, android.R.attr.textColorPrimary)
            holder.modelName.setTextColor(defaultColor)
        }

        val iconRes = when {
            model.isTranscription -> R.drawable.ic_mic
            model.isImageGenerationCapable -> R.drawable.ic_palette
            model.isVisionCapable -> R.drawable.ic_vision
            else -> R.drawable.ic_person
        }
        holder.modelIcon.setImageResource(iconRes)

        val sourceIconRes = if (model.isLANModel) {
            R.drawable.ic_lan2
        } else {
            R.drawable.ic_cloudnew2
        }
        holder.sourceIcon.setImageResource(sourceIconRes)

        holder.itemView.setOnClickListener {
            onItemClicked(model)
        }

        holder.itemView.setOnLongClickListener {
            val apiIdentifier = model.apiIdentifier
            if (apiIdentifier.startsWith("@preset")) {
                Toast.makeText(holder.itemView.context, "Model is preset, not copied", Toast.LENGTH_SHORT).show()
            } else {
                val clipboard = holder.itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("API Identifier", apiIdentifier)
                clipboard.setPrimaryClip(clip)

                // System shows its own confirmation toast on API 33+
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(holder.itemView.context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }

        holder.editIcon.setOnClickListener {
            if (model.apiIdentifier == "openrouter/free") {
                Toast.makeText(holder.itemView.context, "This is the permanent default model and cannot be edited or deleted.", Toast.LENGTH_SHORT).show()
            } else {
                showModelPopupWindow(holder.editIcon, model)
            }
        }
    }

    override fun getItemCount() = models.size

    private fun showModelPopupWindow(anchorView: View, model: LlmModel) {
        val inflater = LayoutInflater.from(anchorView.context)
        val menuView = inflater.inflate(R.layout.menu_popup_layout, null)

        val popupWindow = PopupWindow(
            menuView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )

        popupWindow.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        popupWindow.isOutsideTouchable = true

        val context = anchorView.context
        val rootView = (context as android.app.Activity).window.decorView.findViewById<ViewGroup>(android.R.id.content)
        val dimView = View(context).apply {
            setBackgroundColor(Color.argb(204, 0, 0, 0))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        rootView.addView(dimView)

        popupWindow.setOnDismissListener {
            rootView.removeView(dimView)
        }

        val editItem = menuView.findViewById<TextView>(R.id.menu_edit)
        val deleteItem = menuView.findViewById<TextView>(R.id.menu_delete)

        editItem.setOnClickListener {
            popupWindow.dismiss()
            onItemEdit(model)
        }

        deleteItem.setOnClickListener {
            popupWindow.dismiss()
            onItemDelete(model)
        }

        menuView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupHeight = menuView.measuredHeight

        val location = IntArray(2)
        anchorView.getLocationOnScreen(location)
        val anchorY = location[1]
        val anchorHeight = anchorView.height

        val wm = context.getSystemService(WindowManager::class.java)
        val screenHeight = wm.maximumWindowMetrics.bounds.height()

        val spaceBelow = screenHeight - anchorY - anchorHeight
        val showAbove = popupHeight in (spaceBelow + 1)..anchorY

        if (showAbove) {
            popupWindow.showAsDropDown(anchorView, 0, -anchorHeight - popupHeight)
        } else {
            popupWindow.showAsDropDown(anchorView)
        }
    }

    fun updateModels(newModels: MutableList<LlmModel>) {
        models = newModels
        notifyDataSetChanged()
    }
}
