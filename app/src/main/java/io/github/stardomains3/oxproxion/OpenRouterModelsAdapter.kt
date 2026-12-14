package io.github.stardomains3.oxproxion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.recyclerview.widget.RecyclerView

class OpenRouterModelsAdapter(
    private var models: List<LlmModel>,
    private val onItemClicked: (LlmModel) -> Unit
) : RecyclerView.Adapter<OpenRouterModelsAdapter.ModelViewHolder>() {

    fun updateModels(newModels: List<LlmModel>) {
        models = newModels
        notifyDataSetChanged()
    }

    class ModelViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val modelId: TextView = view.findViewById(R.id.textModelName)
        val modelName: TextView = view.findViewById(R.id.textModelDisplayName)
        val modelIcon: ImageView = view.findViewById(R.id.iconModelType)
        val openIcon: ImageView = view.findViewById(R.id.iconORweb)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ModelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.list_item_open_router_model, parent, false)
        return ModelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ModelViewHolder, position: Int) {
        val model = models[position]
        holder.modelId.text = model.apiIdentifier
        holder.modelName.text = model.displayName

        val iconRes = when {
            model.isTranscription -> R.drawable.ic_mic
            model.isImageGenerationCapable -> R.drawable.ic_palette
            model.isVisionCapable -> R.drawable.ic_vision
            else -> R.drawable.ic_person
        }
        holder.modelIcon.setImageResource(iconRes)

        holder.itemView.setOnClickListener {
            onItemClicked(model)
        }

        holder.openIcon.setOnClickListener {
            val url = "https://openrouter.ai/${model.apiIdentifier}"
            val intent = Intent(Intent.ACTION_VIEW).setData(url.toUri())
            try {
                holder.itemView.context.startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(holder.itemView.context, "Could not open browser.", Toast.LENGTH_SHORT).show()
            }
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