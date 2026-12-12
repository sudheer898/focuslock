package com.sudheer.focuslock

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

data class AppItem(val pkg: String, val label: String, val icon: Drawable)

class AppAdapter(private val onClick: (AppItem) -> Unit) : RecyclerView.Adapter<AppAdapter.VH>() {

    private var items: List<AppItem> = emptyList()

    fun submit(list: List<AppItem>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.imgIcon)
        val name: TextView = v.findViewById(R.id.txtName)
        val status: TextView = v.findViewById(R.id.txtStatus)
        val action: TextView = v.findViewById(R.id.txtAction)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val item = items[position]
        val c = h.itemView.context
        h.icon.setImageDrawable(item.icon)
        h.name.text = item.label

        val limit = Store.limitMin(c, item.pkg)
        when {
            Store.isLocked(c, item.pkg) -> {
                h.status.text = "🔒 Locked until " + Store.formatTime(Store.lockedUntil(c, item.pkg))
                h.status.setTextColor(ContextCompat.getColor(c, R.color.danger))
                h.action.text = "Locked"
            }
            limit > 0 -> {
                val usedMin = Store.usedMs(c, item.pkg) / 60_000L
                h.status.text = "⏱ $usedMin / $limit min used today"
                h.status.setTextColor(ContextCompat.getColor(c, R.color.brand))
                h.action.text = "Edit"
            }
            else -> {
                h.status.text = "No timer"
                h.status.setTextColor(ContextCompat.getColor(c, R.color.muted))
                h.action.text = "Set"
            }
        }
        h.itemView.setOnClickListener { onClick(item) }
    }
}
