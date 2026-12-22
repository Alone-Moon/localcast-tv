package ir.localcast.sender

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class PlaylistAdapter(
    private val items: MutableList<MediaEntry>,
    private var activeId: String?,
    private val onSelect: (MediaEntry) -> Unit,
    private val onPickSubtitle: (MediaEntry) -> Unit,
    private val onRemove: (MediaEntry) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.rootItem)
        val iconBox: FrameLayout = view.findViewById(R.id.iconBox)
        val ivTypeIcon: ImageView = view.findViewById(R.id.ivTypeIcon)
        val tvTitle: TextView = view.findViewById(R.id.tvItemTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvItemMeta)
        val tvSubtitle: TextView = view.findViewById(R.id.tvItemSubtitle)
        val btnRemove: ImageButton = view.findViewById(R.id.btnRemoveItem)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val isActive = item.id == activeId

        holder.root.setBackgroundResource(if (isActive) R.drawable.bg_item_active else R.drawable.bg_item_normal)
        holder.iconBox.setBackgroundResource(if (item.isAudio) R.drawable.bg_icon_audio else R.drawable.bg_icon_video)
        holder.ivTypeIcon.setImageResource(if (item.isAudio) R.drawable.ic_music else R.drawable.ic_video)

        holder.tvTitle.text = item.title
        val typeLabel = if (item.isAudio) "آهنگ" else "ویدیو"
        val activePrefix = if (isActive) "● فعال  •  " else ""
        holder.tvMeta.text = "$activePrefix${formatSize(item.sizeBytes)} • $typeLabel"

        if (item.isAudio) {
            holder.tvSubtitle.visibility = View.GONE
        } else {
            holder.tvSubtitle.visibility = View.VISIBLE
            holder.tvSubtitle.text = if (!item.subtitleName.isNullOrBlank()) {
                "زیرنویس: ${item.subtitleName}"
            } else {
                "+ اتصال زیرنویس"
            }
            holder.tvSubtitle.setOnClickListener { onPickSubtitle(item) }
        }

        holder.root.setOnClickListener { onSelect(item) }
        holder.btnRemove.setOnClickListener { onRemove(item) }
    }

    override fun getItemCount(): Int = items.size

    fun updateData(newItems: List<MediaEntry>, newActiveId: String?) {
        items.clear()
        items.addAll(newItems)
        activeId = newActiveId
        notifyDataSetChanged()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "حجم نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
