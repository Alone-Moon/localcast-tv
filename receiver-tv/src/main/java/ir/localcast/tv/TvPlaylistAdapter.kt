package ir.localcast.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class TvPlaylistAdapter(
    private val items: MutableList<TvMediaItem>,
    private val onClick: (TvMediaItem) -> Unit
) : RecyclerView.Adapter<TvPlaylistAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.cardMediaRoot)
        val thumbBox: FrameLayout = view.findViewById(R.id.thumbBox)
        val ivThumb: ImageView = view.findViewById(R.id.ivThumbIcon)
        val tvSubBadge: TextView = view.findViewById(R.id.tvSubBadge)
        val tvTitle: TextView = view.findViewById(R.id.tvCardTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvCardMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_tv_media, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.thumbBox.setBackgroundResource(if (item.isAudio) R.drawable.tv_thumb_audio else R.drawable.tv_thumb_video)
        holder.ivThumb.setImageResource(if (item.isAudio) R.drawable.ic_music_note else R.drawable.ic_video)
        holder.tvSubBadge.visibility = if (item.hasSubtitle && !item.isAudio) View.VISIBLE else View.GONE
        holder.tvTitle.text = item.title
        val type = if (item.isAudio) "آهنگ" else "ویدیو"
        holder.tvMeta.text = "${formatSize(item.sizeBytes)} • $type"

        holder.root.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.06f else 1.0f
            v.animate().scaleX(scale).scaleY(scale).setDuration(140).start()
            v.elevation = if (hasFocus) 16f else 0f
        }
        holder.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<TvMediaItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
