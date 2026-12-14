package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView

class LanModelsAdapter(
    private var models: List<LlmModel>,
    private val supportsLoadUnload: Boolean,
    private val showStatusIcons: Boolean,
    private val onItemClicked: (LlmModel) -> Unit,
    private val onEjectClicked: ((LlmModel) -> Unit)? = null,
    private val onLoadClicked: ((LlmModel) -> Unit)? = null,
    private val onStatusLoadClicked: ((LlmModel) -> Unit)? = null
) : RecyclerView.Adapter<LanModelsAdapter.ModelViewHolder>() {

    // Track models that are currently loading or unloading
    private val loadingModels = mutableSetOf<String>()

    fun updateModels(newModels: List<LlmModel>) {
        models = newModels
        notifyDataSetChanged()
    }

    // New function to toggle loading state
    fun setLoadingState(modelId: String, isLoading: Boolean) {
        if (isLoading) {
            loadingModels.add(modelId)
        } else {
            loadingModels.remove(modelId)
        }
        notifyDataSetChanged()
    }

    class ModelViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val modelId: TextView = view.findViewById(R.id.textModelName)
        val modelName: TextView = view.findViewById(R.id.textModelDisplayName)
        val modelIcon: ImageView = view.findViewById(R.id.iconModelType)
        val statusIcon: ImageView = view.findViewById(R.id.iconLoadStatus)

        val ejectButton: ImageButton = view.findViewById(R.id.btnEject)
        val loadButton: ImageButton = view.findViewById(R.id.btnLoad)
        val progressBar: ProgressBar = view.findViewById(R.id.progressLoading)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ModelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.list_item_lan_model, parent, false)
        return ModelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ModelViewHolder, position: Int) {
        val model = models[position]
        holder.modelId.text = model.apiIdentifier
        holder.modelName.text = model.displayName

        holder.modelIcon.setImageResource(R.drawable.ic_lan)

        // Check if this specific model is loading
        val isActivelyLoading = loadingModels.contains(model.apiIdentifier)

        // Show progress bar if loading; otherwise, hide it
        holder.progressBar.isVisible = isActivelyLoading
        holder.statusIcon.isVisible = showStatusIcons
        if (showStatusIcons) {
            holder.statusIcon.setImageResource(
                if (model.isLoaded) R.drawable.ic_loadedmodel else R.drawable.ic_unloadedmodel
            )
            holder.statusIcon.isClickable = true
            holder.statusIcon.setOnClickListener {
                if (!model.isLoaded && !isActivelyLoading) {
                    onStatusLoadClicked?.invoke(model)
                }
            }
        }

        // Hide both action buttons if it is actively loading
        holder.ejectButton.isVisible = supportsLoadUnload && model.isLoaded && !isActivelyLoading && onEjectClicked != null
        holder.loadButton.isVisible = supportsLoadUnload && !model.isLoaded && !isActivelyLoading && onLoadClicked != null

        holder.ejectButton.setOnClickListener {
            onEjectClicked?.invoke(model)
        }

        holder.loadButton.setOnClickListener {
            onLoadClicked?.invoke(model)
        }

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
    }

    override fun getItemCount() = models.size
}
