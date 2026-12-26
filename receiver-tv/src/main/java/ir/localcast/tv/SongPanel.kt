package ir.localcast.tv

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.URL
import java.util.concurrent.Executors

/** Slide-in song list on the left side of the music player. */
class SongPanel(private val activity: Activity, private val onPick: (Int) -> Unit) {
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val width = dp(360)
    private val executor = Executors.newFixedThreadPool(2)
    private val thumbs = LruCache<String, android.graphics.Bitmap>(60)

    private var songs: List<Int> = emptyList()
    private var ids: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var server = ""
    private var current = -1

    private val list = ListView(activity)
    private val root = LinearLayout(activity)

    val isOpen get() = root.visibility == View.VISIBLE

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 12 * d
    }

    private fun focusBg() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.parseColor("#55FFFFFF")))
        addState(intArrayOf(), rounded(Color.TRANSPARENT))
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(position: Int) = songs[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                addView(ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    LinearLayout.LayoutParams(dp(52), dp(52)))
                addView(TextView(activity).apply {
                    textSize = 15f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(12), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            val index = songs[position]
            val image = row.getChildAt(0) as ImageView
            val text = row.getChildAt(1) as TextView
            val playing = index == current
            text.text = (if (playing) "▶  " else "") + titles.getOrElse(index) { "" }
            text.setTextColor(if (playing) Color.parseColor("#FDE68A") else Color.WHITE)
            loadThumb(image, ids.getOrElse(index) { "" })
            return row
        }
    }

    private fun loadThumb(image: ImageView, id: String) {
        image.tag = id
        image.setBackgroundColor(Color.parseColor("#22FFFFFF"))
        image.setImageBitmap(thumbs.get(id))
        if (thumbs.get(id) != null || server.isBlank() || executor.isShutdown) return
        val url = "http://$server/thumb?id=$id"
        executor.execute {
            try {
                val conn = URL(url).openConnection()
                conn.connectTimeout = 3000
                conn.readTimeout = 4000
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                val bmp = conn.getInputStream().use { BitmapFactory.decodeStream(it, null, opts) }
                if (bmp != null) {
                    thumbs.put(id, bmp)
                    image.post { if (image.tag == id) image.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {
            }
        }
    }

    init {
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_LTR
        root.setBackgroundColor(Color.parseColor("#EE0B0B0F"))
        root.setPadding(dp(14), dp(20), dp(14), dp(14))
        root.visibility = View.GONE

        val header = LinearLayout(activity)
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(TextView(activity).apply {
            this.text = "انتخاب آهنگ"
            textSize = 18f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(activity).apply {
            this.text = "✕"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = focusBg()
            isFocusable = true
            isClickable = true
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        list.divider = null
        list.selector = ColorDrawable(Color.parseColor("#44FFFFFF"))
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val index = songs[position]
            close()
            if (index != current) onPick(index)
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        activity.addContentView(root, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT))
    }

    fun open(ids: List<String>, titles: List<String>, isAudio: BooleanArray, current: Int, server: String) {
        this.ids = ids
        this.titles = titles
        this.server = server
        this.current = current
        songs = ids.indices.filter { it < isAudio.size && isAudio[it] }
        adapter.notifyDataSetChanged()
        root.animate().cancel()
        root.visibility = View.VISIBLE
        root.bringToFront()
        root.translationX = -width.toFloat()
        root.animate().translationX(0f).setDuration(220).start()
        list.requestFocus()
        list.setSelection(songs.indexOf(current).coerceAtLeast(0))
    }

    fun setCurrent(index: Int) {
        current = index
        adapter.notifyDataSetChanged()
    }

    fun close() {
        root.animate().cancel()
        root.visibility = View.GONE
    }

    fun release() {
        executor.shutdownNow()
    }
}
