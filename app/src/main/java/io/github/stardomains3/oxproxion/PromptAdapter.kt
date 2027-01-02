package io.github.stardomains3.oxproxion

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView

class PromptAdapter(
    private val prompts: MutableList<Prompt>,
    private val onItemClick: (Prompt) -> Unit,
    private val onSendClick: (Prompt) -> Unit,
    private val onCopyClick: (Prompt) -> Unit,
    private val onMenuClick: (View, Prompt) -> Unit,
    private val onExpandToggle: (Int) -> Unit = {}
) : RecyclerView.Adapter<PromptAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.list_item_prompt, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val prompt = prompts[position]
        holder.title.text = prompt.title
        holder.promptText.text = prompt.prompt

        holder.promptText.visibility = if (prompt.isExpanded) View.VISIBLE else View.GONE
        holder.expandIcon.rotation = if (prompt.isExpanded) 180f else 0f

        holder.expandIcon.setOnClickListener {
            val currentPos = holder.bindingAdapterPosition
            if (currentPos != RecyclerView.NO_POSITION) {
                prompt.isExpanded = !prompt.isExpanded
                notifyItemChanged(currentPos)
                if (prompt.isExpanded) {
                    onExpandToggle(currentPos)
                }
            }
        }

        // Title and prompt text click - send to chat
        holder.title.setOnClickListener { onItemClick(prompt) }
        holder.promptText.setOnClickListener { onItemClick(prompt) }

        // Send button - auto-sends the message
        holder.sendButton.setOnClickListener { onSendClick(prompt) }

        // Copy button - copy to clipboard and dismiss
        holder.copyButton.setOnClickListener { onCopyClick(prompt) }
        holder.cardArea.setOnClickListener { onItemClick(prompt) }

        // Menu button - show edit/delete menu
        holder.menuButton.setOnClickListener { onMenuClick(holder.menuButton, prompt) }
    }

    override fun getItemCount() = prompts.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.prompt_title)
        val promptText: TextView = view.findViewById(R.id.prompt_prompt)
        val sendButton: ImageView = view.findViewById(R.id.send_button)
        val menuButton: ImageView = view.findViewById(R.id.menu_button)
        val copyButton: ImageView = view.findViewById(R.id.copy_button)
        val expandIcon: ImageView = view.findViewById(R.id.expand_icon)
        val cardArea: CardView = view.findViewById(R.id.card_area)
    }
}
