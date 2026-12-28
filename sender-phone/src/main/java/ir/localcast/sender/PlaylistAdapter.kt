package ir.localcast.sender

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.Executors

class PlaylistAdapter(
    private val items: MutableList<MediaEntry>,
    private var activeId: String?,
    private val onSelect: (MediaEntry) -> Unit,
    private val onPickSubtitle: (MediaEntry) -> Unit,
    private val onPickFolder: (MediaEntry) -> Unit,
    private val onMore: (MediaEntry) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.VH>() {

    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isLightTheme: Boolean = false

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.rootItem)
        val iconBox: FrameLayout = view.findViewById(R.id.iconBox)
        val ivTypeIcon: ImageView = view.findViewById(R.id.ivTypeIcon)
        val ivThumb: ImageView = view.findViewById(R.id.ivThumb)
        val tvTitle: TextView = view.findViewById(R.id.tvItemTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvItemMeta)
        val tvFolder: TextView = view.findViewById(R.id.tvItemFolder)
        val tvSubtitle: TextView = view.findViewById(R.id.tvItemSubtitle)
        val btnMore: ImageButton = view.findViewById(R.id.btnMoreItem)
        val rowDivider: View = view.findViewById(R.id.rowDivider)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val isActive = item.id == activeId
        val density = holder.itemView.resources.displayMetrics.density

        // 16:9 thumbnail for video, 1:1 square for audio
        val thumbW = ((if (item.isAudio) 56 else 96) * density).toInt()
        val thumbH = (56 * density).toInt()
        val boxLp = holder.iconBox.layoutParams
        boxLp.width = thumbW
        boxLp.height = thumbH
        holder.iconBox.layoutParams = boxLp

        val divLp = holder.rowDivider.layoutParams as ViewGroup.MarginLayoutParams
        divLp.marginStart = ((if (item.isAudio) 72 else 112) * density).toInt()
        holder.rowDivider.layoutParams = divLp
        holder.rowDivider.visibility = if (position == items.lastIndex) View.GONE else View.VISIBLE

        if (isLightTheme) {
            holder.root.setBackgroundResource(if (isActive) R.drawable.bg_item_active_light else R.drawable.bg_item_normal_light)
            holder.tvTitle.setTextColor(Color.parseColor("#111113"))
            holder.tvMeta.setTextColor(Color.parseColor("#5A5A64"))
            holder.tvFolder.setBackgroundResource(R.drawable.bg_pill_subtle_light)
            holder.tvFolder.setTextColor(Color.parseColor("#666670"))
            holder.tvSubtitle.setBackgroundResource(R.drawable.bg_pill_subtle_light)
            holder.tvSubtitle.setTextColor(if (!item.subtitleName.isNullOrBlank()) Color.parseColor("#111113") else Color.parseColor("#666670"))
            holder.btnMore.setColorFilter(Color.parseColor("#8A8A95"))
            holder.rowDivider.setBackgroundColor(Color.parseColor("#14111113"))
        } else {
            holder.root.setBackgroundResource(if (isActive) R.drawable.bg_item_active else R.drawable.bg_item_normal)
            holder.tvTitle.setTextColor(Color.parseColor("#F4F4F5"))
            holder.tvMeta.setTextColor(Color.parseColor("#9B9BA4"))
            holder.tvFolder.setBackgroundResource(R.drawable.bg_pill_subtle)
            holder.tvFolder.setTextColor(Color.parseColor("#64646D"))
            holder.tvSubtitle.setBackgroundResource(R.drawable.bg_pill_subtle)
            holder.tvSubtitle.setTextColor(if (!item.subtitleName.isNullOrBlank()) Color.parseColor("#F4F4F5") else Color.parseColor("#9B9BA4"))
            holder.btnMore.setColorFilter(Color.parseColor("#64646D"))
            holder.rowDivider.setBackgroundColor(Color.parseColor("#14FFFFFF"))
        }

        holder.iconBox.setBackgroundResource(if (item.isAudio) R.drawable.bg_icon_audio else R.drawable.bg_icon_video)
        holder.ivTypeIcon.setImageResource(if (item.isAudio) R.drawable.ic_music else R.drawable.ic_video)
        holder.ivThumb.visibility = View.GONE
        holder.ivThumb.tag = item.id

        val ctx = holder.itemView.context.applicationContext
        if (!thumbExecutor.isShutdown && item.mimeType != "folder") {
            thumbExecutor.execute {
                val file = ThumbnailHelper.getOrCreateThumbnailFile(ctx, item)
                if (file != null && file.exists()) {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        mainHandler.post {
                            if (holder.ivThumb.tag == item.id) {
                                holder.ivThumb.setImageBitmap(bmp)
                                holder.ivThumb.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }
        }

        holder.tvTitle.text = item.displayTitle()
        val typeLabel = if (item.isAudio) "موزیک" else "ویدیو"
        val activePrefix = if (isActive) "فعال · " else ""
        holder.tvMeta.text = "$activePrefix${formatSize(item.sizeBytes)} · $typeLabel"

        if (item.mimeType == "folder") {
            holder.ivThumb.tag = item.id
            holder.ivTypeIcon.setImageResource(R.drawable.ic_folder)
            holder.tvTitle.text = item.title
            holder.tvMeta.text = "پوشه · ${item.uri} مورد"
            holder.tvFolder.visibility = View.GONE
            holder.tvSubtitle.visibility = View.GONE
            holder.root.setOnClickListener { onSelect(item) }
            holder.btnMore.setOnClickListener { onMore(item) }
            return
        }
        holder.tvFolder.visibility = View.VISIBLE
        holder.tvFolder.text = "انتقال"
        holder.tvFolder.setOnClickListener { onPickFolder(item) }

        if (item.isAudio) {
            holder.tvSubtitle.visibility = View.GONE
        } else {
            holder.tvSubtitle.visibility = View.VISIBLE
            holder.tvSubtitle.text = if (!item.subtitleName.isNullOrBlank()) "زیرنویس فعال" else "+ زیرنویس"
            holder.tvSubtitle.setOnClickListener { onPickSubtitle(item) }
        }

        holder.root.setOnClickListener { onSelect(item) }
        holder.btnMore.setOnClickListener { onMore(item) }
    }

    override fun getItemCount(): Int = items.size

    fun setLightTheme(light: Boolean) {
        if (isLightTheme != light) {
            isLightTheme = light
            notifyDataSetChanged()
        }
    }

    fun updateData(newItems: List<MediaEntry>, newActiveId: String?) {
        items.clear()
        items.addAll(newItems)
        activeId = newActiveId
        notifyDataSetChanged()
    }

    fun shutdown() {
        try { thumbExecutor.shutdownNow() } catch (_: Exception) {}
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }
}
