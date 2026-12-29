package com.tara.assistant

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChatAdapter(
    private val items: MutableList<ChatMessage>,
    private val onSpeak: (String) -> Unit
) : RecyclerView.Adapter<ChatAdapter.VH>() {

    companion object {
        private const val TYPE_USER = 1
        private const val TYPE_AI = 2
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvMsg: TextView = view.findViewById(R.id.tvMsg)
    }

    override fun getItemViewType(position: Int): Int =
        if (items[position].role == "user") TYPE_USER else TYPE_AI

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val layout = if (viewType == TYPE_USER) R.layout.item_chat_user else R.layout.item_chat_ai
        val v = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val msg = items[position]
        holder.tvMsg.text = msg.text
        if (msg.role != "user") {
            holder.tvMsg.setOnClickListener { onSpeak(msg.text) }
        } else {
            holder.tvMsg.setOnClickListener(null)
        }
    }

    override fun getItemCount(): Int = items.size
}
