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
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import java.io.File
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
    private val memCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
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
        // A recycled card must not keep the zoom of its previous focus
        holder.root.animate().cancel()
        val zoom = if (holder.root.isFocused) 1.05f else 1.0f
        holder.root.scaleX = zoom
        holder.root.scaleY = zoom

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
        holder.thumbBox.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        holder.thumbBox.clipToOutline = true
        holder.ivThumbIcon.setImageResource(if (item.isAudio) R.drawable.ic_music_note else R.drawable.ic_video)
        holder.tvSubBadge.visibility = if (item.hasSubtitle && !item.isAudio) View.VISIBLE else View.GONE
        holder.tvTitle.text = formatDisplayTitle(item.title)
        val type = if (item.isAudio) "موزیک" else "ویدیو"
        holder.tvMeta.text = "${formatSize(item.sizeBytes)} · $type"

        val isFolder = item.id.startsWith("dir:")
        if (isFolder) {
            holder.tvTitle.text = item.title
            holder.tvMeta.text = "پوشه · ${item.sizeBytes} مورد"
            holder.ivThumbIcon.setImageResource(R.drawable.ic_folder_tv)
        }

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
        holder.ivTvThumb.scaleType = if (item.isAudio) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        holder.ivTvThumb.setImageDrawable(null)
        holder.ivTvThumb.visibility = View.GONE
        holder.ivTvThumb.tag = item.id
        val cached = memCache.get(item.id)
        if (cached != null && !cached.isRecycled) {
            holder.ivTvThumb.setImageBitmap(cached)
            holder.ivTvThumb.visibility = View.VISIBLE
            if (item.isAudio) applyMusicThumbTint(holder.thumbBox, cached)
        } else if (!executor.isShutdown && !isFolder) {
            val appCtx = holder.itemView.context.applicationContext
            val urlStr = if (serverAddress.isNotBlank()) "http://$serverAddress/thumb?id=${item.id}" else ""
            executor.execute {
                val bmp = loadFromDiskCache(appCtx, item.id)
                    ?: if (urlStr.isNotBlank()) downloadAndCacheBitmap(appCtx, item.id, urlStr) else null
                if (bmp != null) {
                    memCache.put(item.id, bmp)
                    mainHandler.post {
                        if (holder.ivTvThumb.tag == item.id) {
                            holder.ivTvThumb.setImageBitmap(bmp)
                            holder.ivTvThumb.visibility = View.VISIBLE
                            if (item.isAudio) applyMusicThumbTint(holder.thumbBox, bmp)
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
        val serverChanged = (serverAddress != newServer)
        if (serverChanged) {
            memCache.evictAll()
        }
        serverAddress = newServer
        val oldCopy = items.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldCopy.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldCopy[oldPos].id == newItems[newPos].id
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean {
                val o = oldCopy[oldPos]
                val n = newItems[newPos]
                return !serverChanged &&
                    o.title == n.title &&
                    o.sizeBytes == n.sizeBytes &&
                    o.isAudio == n.isAudio &&
                    o.hasSubtitle == n.hasSubtitle &&
                    o.folder == n.folder
            }
        })
        items.clear()
        items.addAll(newItems)
        diff.dispatchUpdatesTo(this)
    }

    fun shutdown() {
        try { executor.shutdownNow() } catch (_: Exception) {}
        memCache.evictAll()
    }

    private fun applyMusicThumbTint(box: FrameLayout, bmp: Bitmap) {
        val avg = extractAmbientColor(bmp)
        val tint = if (isLightTheme) {
            Color.rgb(
                ((Color.red(avg) * 0.25f) + 232f * 0.75f).toInt().coerceIn(0, 255),
                ((Color.green(avg) * 0.25f) + 232f * 0.75f).toInt().coerceIn(0, 255),
                ((Color.blue(avg) * 0.25f) + 236f * 0.75f).toInt().coerceIn(0, 255)
            )
        } else {
            Color.rgb(
                (Color.red(avg) * 0.34f + 14f).toInt().coerceIn(0, 255),
                (Color.green(avg) * 0.34f + 14f).toInt().coerceIn(0, 255),
                (Color.blue(avg) * 0.34f + 18f).toInt().coerceIn(0, 255)
            )
        }
        val gd = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 12f * box.resources.displayMetrics.density
            setColor(tint)
        }
        box.background = gd
    }

    companion object {
        fun formatDisplayTitle(raw: String): String {
            var t = raw.trim()
            t = t.replace(Regex("\\.(mp3|m4a|flac|wav|ogg|aac|mkv|mp4|avi|mov|webm)$", RegexOption.IGNORE_CASE), "")
            if (Regex("^(audio|video)[-_]+", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                t = t.replaceFirst(Regex("^(audio|video)[-_]+", RegexOption.IGNORE_CASE), "")
            }
            if (!t.contains(' ') && (t.contains('-') || t.contains('_'))) {
                t = t.replace(Regex("[-_]+"), " ").trim()
                t = t.split(Regex("\\s+")).joinToString(" ") { w ->
                    if (w.isNotEmpty() && w[0] in 'a'..'z') w.replaceFirstChar { it.uppercaseChar() } else w
                }
            }
            return t.ifBlank { raw }
        }

        fun extractAmbientColor(bmp: Bitmap): Int {
            return try {
                val tiny = Bitmap.createScaledBitmap(bmp, 12, 12, true)
                var r = 0L; var g = 0L; var b = 0L; var c = 0L
                for (y in 0 until tiny.height) {
                    for (x in 0 until tiny.width) {
                        val px = tiny.getPixel(x, y)
                        r += Color.red(px); g += Color.green(px); b += Color.blue(px); c++
                    }
                }
                if (tiny !== bmp) try { tiny.recycle() } catch (_: Exception) {}
                if (c > 0L) Color.rgb((r / c).toInt(), (g / c).toInt(), (b / c).toInt()) else Color.parseColor("#1C1C21")
            } catch (_: Exception) {
                Color.parseColor("#1C1C21")
            }
        }
        fun decodeSampledBitmap(bytes: ByteArray, reqWidth: Int = 854, reqHeight: Int = 480): Bitmap? {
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

    private fun getDiskCacheDir(context: Context): File {
        return File(context.cacheDir, "tv_thumbs_v2").apply { if (!exists()) mkdirs() }
    }

    private fun safeCacheFile(context: Context, id: String): File {
        val safe = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(getDiskCacheDir(context), "$safe.jpg")
    }

    private fun loadFromDiskCache(context: Context, id: String): Bitmap? {
        return try {
            val f = safeCacheFile(context, id)
            if (!f.exists() || f.length() <= 100L) return null
            val bytes = f.readBytes()
            decodeSampledBitmap(bytes)
        } catch (_: Exception) {
            null
        }
    }

    private fun trimDiskCacheIfNeeded(dir: File, maxBytes: Long = 30L * 1024L * 1024L) {
        try {
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxBytes) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= maxBytes * 3 / 4) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        } catch (_: Exception) {}
    }

    private fun downloadAndCacheBitmap(context: Context, id: String, urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (TvIdentity.open(urlStr) as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            if (conn.responseCode == 200) {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size > 100) {
                    val dir = getDiskCacheDir(context)
                    val target = safeCacheFile(context, id)
                    val tmp = File(dir, "${target.name}.${Thread.currentThread().id}.tmp")
                    try {
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(target)) tmp.delete()
                        trimDiskCacheIfNeeded(dir)
                    } catch (_: Exception) {
                        try { tmp.delete() } catch (_: Exception) {}
                    }
                }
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
