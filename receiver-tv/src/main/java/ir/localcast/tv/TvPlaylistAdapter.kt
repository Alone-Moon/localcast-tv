package ir.localcast.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class TvPlaylistAdapter(
    private val items: MutableList<TvMediaItem>,
    private var serverAddress: String,
    private val onFocusItem: (TvMediaItem, Int) -> Unit = { _, _ -> },
    private val onClick: (TvMediaItem, Int) -> Unit
) : RecyclerView.Adapter<TvPlaylistAdapter.VH>() {

    // 4 MB RGB_565 LRU cache keeps low-RAM Android TV 11 fast and light
    private val memCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isLightTheme: Boolean = false

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.cardMediaRoot)
        val thumbBox: FrameLayout = view.findViewById(R.id.thumbBox)
        val ivThumbIcon: ImageView = view.findViewById(R.id.ivThumbIcon)
        val ivTvThumb: ImageView = view.findViewById(R.id.ivTvThumb)
        val tvSubBadge: TextView = view.findViewById(R.id.tvSubBadge)
        val tvWatchedBadge: TextView = view.findViewById(R.id.tvWatchedBadge)
        val pbProgress: ProgressBar = view.findViewById(R.id.pbCardProgress)
        val tvTitle: TextView = view.findViewById(R.id.tvCardTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvCardMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_tv_media, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]

        if (isLightTheme) {
            holder.root.setBackgroundResource(R.drawable.tv_media_card_bg_light)
            holder.tvTitle.setTextColor(Color.parseColor("#111113"))
            holder.tvMeta.setTextColor(Color.parseColor("#585862"))
        } else {
            holder.root.setBackgroundResource(R.drawable.tv_media_card_bg)
            holder.tvTitle.setTextColor(Color.parseColor("#F4F4F5"))
            holder.tvMeta.setTextColor(Color.parseColor("#A1A1AA"))
        }

        holder.thumbBox.setBackgroundResource(if (item.isAudio) R.drawable.tv_thumb_audio else R.drawable.tv_thumb_video)
        holder.ivThumbIcon.setImageResource(if (item.isAudio) R.drawable.ic_music_note else R.drawable.ic_video)
        holder.tvSubBadge.visibility = if (item.hasSubtitle && !item.isAudio) View.VISIBLE else View.GONE
        holder.tvTitle.text = item.title
        val type = if (item.isAudio) "موزیک" else "ویدیو"
        holder.tvMeta.text = "${formatSize(item.sizeBytes)} · $type"

        // Watched progress bar & checkmark
        val prefs = holder.itemView.context.getSharedPreferences("localcast_positions", Context.MODE_PRIVATE)
        val savedPos = prefs.getLong(item.id, 0L)
        val duration = prefs.getLong("dur_${item.id}", 0L)
        val watched = prefs.getBoolean("done_${item.id}", false)
        if (watched) {
            holder.tvWatchedBadge.visibility = View.VISIBLE
            holder.pbProgress.visibility = View.GONE
        } else if (savedPos > 10_000L && duration > 0L) {
            val pct = ((savedPos * 100L) / duration).toInt().coerceIn(2, 99)
            holder.tvWatchedBadge.visibility = View.GONE
            holder.pbProgress.progress = pct
            holder.pbProgress.visibility = View.VISIBLE
        } else {
            holder.tvWatchedBadge.visibility = View.GONE
            holder.pbProgress.visibility = View.GONE
        }

        // Load thumbnail from shared LRU cache or phone server (/thumb?id=<id>)
        holder.ivTvThumb.visibility = View.GONE
        holder.ivTvThumb.tag = item.id
        val cached = memCache.get(item.id)
        if (cached != null && !cached.isRecycled) {
            holder.ivTvThumb.setImageBitmap(cached)
            holder.ivTvThumb.visibility = View.VISIBLE
        } else if (serverAddress.isNotBlank() && !executor.isShutdown) {
            val urlStr = "http://$serverAddress/thumb?id=${item.id}"
            executor.execute {
                val bmp = downloadBitmap(urlStr)
                if (bmp != null) {
                    memCache.put(item.id, bmp)
                    mainHandler.post {
                        if (holder.ivTvThumb.tag == item.id) {
                            holder.ivTvThumb.setImageBitmap(bmp)
                            holder.ivTvThumb.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }

        holder.root.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.05f else 1.0f
            v.animate().scaleX(scale).scaleY(scale).setDuration(130).start()
            v.elevation = if (hasFocus) 16f else 0f
            v.translationZ = if (hasFocus) 16f else 0f
            if (hasFocus) {
                val pos = holder.bindingAdapterPosition
                if (pos in items.indices) onFocusItem(items[pos], pos)
            }
        }
        holder.root.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos in items.indices) onClick(items[pos], pos)
        }
    }

    override fun getItemCount(): Int = items.size

    fun getCachedBitmap(id: String): Bitmap? = memCache.get(id)?.takeIf { !it.isRecycled }

    fun putCachedBitmap(id: String, bmp: Bitmap) {
        memCache.put(id, bmp)
    }

    fun setLightTheme(light: Boolean) {
        if (isLightTheme != light) {
            isLightTheme = light
            notifyDataSetChanged()
        }
    }

    fun update(newItems: List<TvMediaItem>, newServer: String) {
        if (serverAddress != newServer) {
            memCache.evictAll()
        }
        serverAddress = newServer
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun shutdown() {
        try { executor.shutdownNow() } catch (_: Exception) {}
        memCache.evictAll()
    }

    companion object {
        fun decodeSampledBitmap(bytes: ByteArray, reqWidth: Int = 480, reqHeight: Int = 270): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var inSampleSize = 1
                if (bounds.outHeight > reqHeight || bounds.outWidth > reqWidth) {
                    val halfH = bounds.outHeight / 2
                    val halfW = bounds.outWidth / 2
                    while ((halfH / inSampleSize) >= reqHeight && (halfW / inSampleSize) >= reqWidth) {
                        inSampleSize *= 2
                    }
                }
                val opts = BitmapFactory.Options().apply {
                    this.inSampleSize = inSampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun downloadBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            if (conn.responseCode == 200) {
                val bytes = conn.inputStream.use { it.readBytes() }
                decodeSampledBitmap(bytes)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }
}
