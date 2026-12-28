package ir.localcast.tv

import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.net.HttpURLConnection
import java.util.concurrent.Executors

/** Full-screen folder explorer and music list, laid over the home screen. */
class BrowserModes(
    private val activity: AppCompatActivity,
    private val items: List<TvMediaItem>,
    private val folders: List<String>,
    private val server: () -> String,
    private val cache: TvPlaylistAdapter,
    private val play: (List<TvMediaItem>, Int) -> Unit,
    private val openMenu: () -> Unit
) {
    enum class Mode { HOME, FOLDER, MUSIC }

    var mode = Mode.HOME
        private set
    private var path = ""
    private var rows = listOf<TvMediaItem>()
    private var playingId: String? = null
    private val io = Executors.newFixedThreadPool(2)
    private val metaIo = Executors.newSingleThreadExecutor()
    private val meta = java.util.concurrent.ConcurrentHashMap<String, Array<String>>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val particles = MusicParticlesView(activity)
    private val title = TextView(activity).apply { textSize = 22f; setTextColor(Color.WHITE); maxLines = 1 }
    private val list = RecyclerView(activity)
    private val adapter = Rows()
    private val root = LinearLayout(activity)
    private val menu = button("☰") { openMenu() }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    init {
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_LTR
        root.setBackgroundColor(Color.parseColor("#0E0E12"))
        root.setPadding(dp(24), dp(20), dp(24), 0)
        val top = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(menu)
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
        root.addView(top)
        list.layoutManager = LinearLayoutManager(activity)
        adapter.setHasStableIds(true)
        list.adapter = adapter
        list.itemAnimator = null
        list.clipChildren = false
        list.clipToPadding = false
        list.setPadding(dp(32), dp(12), dp(32), dp(40))
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.visibility = View.GONE
        activity.findViewById<ViewGroup>(R.id.tvMainFrame).addView(root, -1, -1)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(activity).apply {
        text = label
        setTextColor(Color.WHITE)
        setBackgroundResource(R.drawable.tv_chip_bg)
        setOnClickListener { onClick() }
        setOnFocusChangeListener { v, f -> v.scaleX = if (f) 1.12f else 1f; v.scaleY = v.scaleX }
    }

    fun show(m: Mode) {
        mode = m
        path = ""
        root.visibility = if (m == Mode.HOME) View.GONE else View.VISIBLE
        activity.findViewById<View>(R.id.rootTvScroll).visibility = if (m == Mode.HOME) View.VISIBLE else View.GONE
        if (m == Mode.HOME) { stop(); return }
        refresh()
        list.scrollToPosition(0)
        focusFirst()
        start()
    }

    fun focusFirst() {
        list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.let { it.requestFocus() } ?: menu.requestFocus() }
    }

    fun handleBack(): Boolean {
        if (mode == Mode.HOME) return false
        if (mode == Mode.FOLDER && path.isNotEmpty()) {
            path = path.substringBeforeLast('/', "")
            refresh()
            focusFirst()
        } else show(Mode.HOME)
        return true
    }

    fun refresh() {
        if (mode == Mode.HOME) return
        val byTitle = Comparator<TvMediaItem> { a, b -> TvPlaylistSource.naturalCompare(a.title, b.title) }
        rows = if (mode == Mode.MUSIC) {
            title.text = "موزیک‌ها"
            items.filter { it.isAudio }.sortedWith(byTitle)
        } else {
            title.text = "خانه" + if (path.isEmpty()) "" else "  ›  " + path.replace("/", "  ›  ")
            val dirs = folders.filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == path }.sorted().map { d ->
                val n = items.count { it.folder == d }
                TvMediaItem("dir:$d", d.substringAfterLast('/'), n.toLong(), false, path, false, "", false)
            }
            dirs + items.filter { it.folder == path }.sortedWith(byTitle)
        }
        if (rows.isEmpty()) title.append("  (خالی)")
        playingId = TvBackgroundAudio.currentId
        adapter.notifyDataSetChanged()
    }

    private val tick = object : Runnable {
        override fun run() {
            val id = TvBackgroundAudio.currentId
            if (id != playingId) {
                val old = rows.indexOfFirst { it.id == playingId }
                playingId = id
                val new = rows.indexOfFirst { it.id == id }
                if (old >= 0) adapter.notifyItemChanged(old)
                if (new >= 0) adapter.notifyItemChanged(new)
            }
            for (i in 0 until list.childCount) (list.getChildViewHolder(list.getChildAt(i)) as Row).progress()
            handler.postDelayed(this, 500)
        }
    }

    fun start() { stop(); if (mode != Mode.HOME) handler.post(tick) }
    fun stop() { handler.removeCallbacks(tick); particles.releaseVisualizer() }
    fun destroy() { stop(); io.shutdownNow(); metaIo.shutdownNow() }

    private fun activate(item: TvMediaItem) {
        if (item.id.startsWith("dir:")) {
            path = item.id.removePrefix("dir:")
            refresh()
            list.scrollToPosition(0)
            focusFirst()
            return
        }
        val queue = rows.filter { !it.id.startsWith("dir:") }
        play(queue, queue.indexOfFirst { it.id == item.id })
    }

    private fun options(item: TvMediaItem) {
        AlertDialog.Builder(activity, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(item.title)
            .setItems(arrayOf("پخش", "حذف از لیست (فایل روی گوشی می‌ماند)")) { _, w ->
                if (w == 0) activate(item) else delete(item)
            }.show()
    }

    private fun delete(item: TvMediaItem) {
        val url = "http://${server()}/delete?id=${item.id}"
        io.execute {
            val ok = try {
                val c = TvIdentity.open(url) as HttpURLConnection
                c.connectTimeout = 3000
                c.readTimeout = 3000
                (c.responseCode == 200).also { c.disconnect() }
            } catch (_: Exception) { false }
            activity.runOnUiThread {
                // The list itself updates on the next automatic refresh
                Toast.makeText(activity, if (ok) "حذف شد" else "حذف نشد؛ اتصال گوشی را بررسی کنید", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private inner class Rows : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = rows.size
        override fun getItemId(i: Int) = rows[i].id.hashCode().toLong()
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = Row(FrameLayout(activity))
        override fun onBindViewHolder(h: Row, i: Int) = h.bind(rows[i])
    }

    private inner class Row(val box: FrameLayout) : RecyclerView.ViewHolder(box) {
        private val head = LinearLayout(activity)
        private val art = FrameLayout(activity)
        private val glow = View(activity)
        private val cover = ImageView(activity)
        private val icon = TextView(activity)
        private val name = TextView(activity)
        private val sub = TextView(activity)
        private val bar = LinearLayout(activity)
        private val album = TextView(activity)
        private val time = TextView(activity)
        private val toggle = button("⏸") { TvBackgroundAudio.toggle(); progress() }
        private val halt = button("■") { TvBackgroundAudio.stopAndRelease() }
        private val seek = SeekBar(activity)
        private var color = Color.parseColor("#3A3A48")
        private var id = ""

        init {
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
            head.gravity = Gravity.CENTER_VERTICAL
            head.clipChildren = false
            head.isFocusable = true
            head.isClickable = true
            head.setPadding(dp(16), 0, dp(20), 0)
            art.clipChildren = false
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
            cover.clipToOutline = true
            cover.background = GradientDrawable().apply { setColor(Color.parseColor("#22222A")); cornerRadius = dp(14).toFloat() }
            icon.gravity = Gravity.CENTER
            icon.textSize = 26f
            art.addView(glow)
            art.addView(cover, -1, -1)
            art.addView(icon, -1, -1)
            head.addView(art)
            val text = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            name.textSize = 19f
            name.typeface = Typeface.DEFAULT_BOLD
            name.setTextColor(Color.WHITE)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            sub.textSize = 14f
            sub.setTextColor(Color.parseColor("#C4C4CC"))
            sub.maxLines = 1
            text.addView(name)
            text.addView(sub)
            album.textSize = 13f
            album.setTextColor(Color.parseColor("#9A9AA4"))
            album.maxLines = 1
            text.addView(album)
            head.addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(20) })
            time.textSize = 15f
            time.setTextColor(Color.parseColor("#C4C4CC"))
            head.addView(time)
            bar.gravity = Gravity.CENTER_VERTICAL
            bar.setPadding(dp(16), 0, dp(16), 0)
            bar.addView(toggle, dp(56), dp(44))
            bar.addView(halt, LinearLayout.LayoutParams(dp(56), dp(44)).apply { leftMargin = dp(12) })
            bar.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                    if (user) TvBackgroundAudio.exo?.seekTo(v * 1000L)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            column.addView(head, -1, dp(100))
            column.addView(bar, -1, dp(60))
            box.addView(column, -1, -1)
            listOf<View>(head, toggle, halt, seek).forEach { v ->
                v.setOnFocusChangeListener { _, f ->
                    if (v === toggle || v === halt) { v.scaleX = if (f) 1.12f else 1f; v.scaleY = v.scaleX }
                    box.post { lift() }
                }
            }
        }

        private fun lift() {
            val f = box.hasFocus()
            box.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(160).start()
            box.translationZ = if (f) dp(12).toFloat() else 0f
            paint()
        }

        fun bind(item: TvMediaItem) {
            id = item.id
            val dir = id.startsWith("dir:")
            val playing = mode == Mode.MUSIC && id == playingId
            box.layoutParams = RecyclerView.LayoutParams(-1, dp(if (playing) 176 else if (mode == Mode.MUSIC) 100 else 76))
                .apply { bottomMargin = dp(10) }
            head.layoutParams.height = dp(if (playing) 116 else if (mode == Mode.MUSIC) 100 else 76)
            val size = dp(if (playing) 92 else if (mode == Mode.MUSIC) 76 else 52)
            art.layoutParams = LinearLayout.LayoutParams(size, size)
            glow.layoutParams = FrameLayout.LayoutParams(size + dp(144), size + dp(144), Gravity.CENTER)
            bar.visibility = if (playing) View.VISIBLE else View.GONE
            val shown = if (dir) item.title else TvPlaylistAdapter.formatDisplayTitle(item.title)
            val parts = shown.split(" - ", limit = 2)
            name.text = if (!dir && parts.size == 2) parts[1] else shown
            sub.text = when {
                dir -> "پوشه • ${item.sizeBytes} فایل"
                else -> (if (parts.size == 2) parts[0] + "  •  " else "") + String.format("%.1f MB", item.sizeBytes / 1048576.0)
            }
            icon.text = if (dir) "📁" else if (item.isAudio) "♪" else "🎬"
            icon.setTextColor(Color.WHITE)
            cover.setImageDrawable(null)
            color = Color.parseColor("#3A3A48")
            val cached = cache.getCachedBitmap(id)
            if (cached != null) art(cached) else if (!dir) load(id)
            album.text = ""
            time.text = ""
            if (!dir && item.isAudio) info(id)
            head.setOnClickListener { activate(item) }
            head.setOnLongClickListener { if (!dir) options(item); true }
            (particles.parent as? ViewGroup)?.takeIf { it === box && !playing }?.let {
                particles.setEffectEnabled(false)
                it.removeView(particles)
            }
            if (playing && particles.parent !== box) {
                (particles.parent as? ViewGroup)?.removeView(particles)
                box.addView(particles, 0, FrameLayout.LayoutParams(-1, -1))
                particles.setEffectEnabled(true)
            }
            lift()
            progress()
        }

        private fun show(m: Array<String>) {
            if (m[0].isNotEmpty()) sub.text = m[0]
            album.text = m[1]
            time.text = m[2]
        }

        private fun info(wanted: String) {
            meta[wanted]?.let { show(it); return }
            val url = "http://${server()}/video?id=$wanted"
            metaIo.execute {
                if (id != wanted) return@execute
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(url, TvIdentity.headers())
                    fun get(k: Int) = r.extractMetadata(k) ?: ""
                    val sec = (get(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0L) / 1000
                    val m = arrayOf(
                        get(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST),
                        get(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                        if (sec > 0) String.format("%02d:%02d", sec / 60, sec % 60) else ""
                    )
                    meta[wanted] = m
                    activity.runOnUiThread { if (id == wanted) show(m) }
                } catch (_: Exception) {
                } finally {
                    try { r.release() } catch (_: Exception) {}
                }
            }
        }

        private fun art(bmp: Bitmap) {
            cover.setImageBitmap(bmp)
            icon.text = ""
            color = TvPlaylistAdapter.extractAmbientColor(bmp)
            paint()
        }

        private fun load(wanted: String) {
            val url = "http://${server()}/thumb?id=$wanted"
            io.execute {
                try {
                    val c = TvIdentity.open(url) as HttpURLConnection
                    c.connectTimeout = 2500
                    c.readTimeout = 2500
                    if (c.responseCode == 200) {
                        val bytes = c.inputStream.use { it.readBytes() }
                        TvPlaylistAdapter.decodeSampledBitmap(bytes, 320, 320)?.let { bmp ->
                            cache.putCachedBitmap(wanted, bmp)
                            activity.runOnUiThread { if (id == wanted) art(bmp) }
                        }
                    }
                    c.disconnect()
                } catch (_: Exception) {}
            }
        }

        /** Card colour follows the cover while focused or playing. */
        private fun paint() {
            val playing = mode == Mode.MUSIC && id == playingId
            val lit = box.hasFocus() || playing
            val deep = Color.rgb(Color.red(color) * 2 / 3, Color.green(color) * 2 / 3, Color.blue(color) * 2 / 3)
            box.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (lit) intArrayOf(deep, Color.parseColor("#1A1A21")) else intArrayOf(Color.parseColor("#17171D"), Color.parseColor("#17171D"))
            ).apply {
                cornerRadius = dp(20).toFloat()
                if (box.hasFocus()) setStroke(dp(2), Color.WHITE)
            }
            glow.background = if (playing) CoverGlowDrawable(color, activity.resources.displayMetrics.density) else null
            if (playing) particles.setAccentColor(color)
        }

        fun progress() {
            if (mode != Mode.MUSIC || id != playingId) return
            val p = TvBackgroundAudio.exo ?: return
            seek.max = (p.duration.coerceAtLeast(0L) / 1000).toInt()
            seek.keyProgressIncrement = 10
            seek.progress = (p.currentPosition / 1000).toInt()
            toggle.text = if (p.playWhenReady) "⏸" else "▶"
            particles.setPlaying(p.isPlaying)
            particles.attachAudioSession(p.audioSessionId)
        }
    }
}
