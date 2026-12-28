package ir.localcast.tv

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Playlist parsing and order, shared by the home screen and the player. */
internal object TvPlaylistSource {
    private val naturalRegex = Regex("(\\d+)|(\\D+)")

    fun naturalCompare(a: String, b: String): Int {
        val partsA = naturalRegex.findAll(a.lowercase(Locale.ROOT)).map { it.value }.toList()
        val partsB = naturalRegex.findAll(b.lowercase(Locale.ROOT)).map { it.value }.toList()
        val len = minOf(partsA.size, partsB.size)
        for (i in 0 until len) {
            val pa = partsA[i]
            val pb = partsB[i]
            val na = pa.toLongOrNull()
            val nb = pb.toLongOrNull()
            val cmp = if (na != null && nb != null) na.compareTo(nb) else pa.compareTo(pb)
            if (cmp != 0) return cmp
        }
        return partsA.size.compareTo(partsB.size)
    }

    fun parseItem(obj: JSONObject): TvMediaItem = TvMediaItem(
        obj.optString("id"),
        obj.optString("title", "Media"),
        obj.optLong("size", 0L),
        obj.optBoolean("isAudio", false),
        obj.optString("folder", "").let { if (it == "عمومی") "" else it },
        obj.optBoolean("hasSubtitle", false),
        obj.optString("subtitleMimeType", "application/x-subrip"),
        obj.optBoolean("active", false)
    )

    /** Blocking, so call it off the UI thread. Returns null when the phone cannot be reached. */
    fun fetchSorted(server: String): List<TvMediaItem>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (TvIdentity.open("http://$server/playlist") as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("items") ?: return null
            val items = mutableListOf<TvMediaItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                items.add(parseItem(obj))
            }
            items.sortedWith { x, y -> naturalCompare(x.title, y.title) }
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
