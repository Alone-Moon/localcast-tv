package ir.localcast.sender

import android.content.Context
import org.json.JSONArray

/**
 * Persistent playlist store backed by SharedPreferences JSON.
 * Keeps added videos, songs, attached subtitles, and the active item across app restarts.
 */
object PlaylistStore {
    private const val PREFS = "localcast_playlist_v2"
    private const val KEY_ITEMS = "items_json"
    private const val KEY_ACTIVE_ID = "active_id"

    fun loadItems(context: Context): MutableList<MediaEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, "[]") ?: "[]"
        val result = mutableListOf<MediaEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val entry = MediaEntry.fromJson(obj)
                if (entry.id.isNotBlank() && entry.uri.isNotBlank()) {
                    result.add(entry)
                }
            }
        } catch (_: Exception) {}
        return result
    }

    fun saveItems(context: Context, items: List<MediaEntry>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }

    fun getActiveId(context: Context): String? {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_ID, null)
        return if (id.isNullOrBlank()) null else id
    }

    fun setActiveId(context: Context, id: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_ID, id ?: "")
            .apply()
    }

    fun findById(context: Context, id: String?): MediaEntry? {
        val items = loadItems(context)
        if (items.isEmpty()) return null
        if (!id.isNullOrBlank()) {
            items.firstOrNull { it.id == id }?.let { return it }
        }
        val activeId = getActiveId(context)
        if (!activeId.isNullOrBlank()) {
            items.firstOrNull { it.id == activeId }?.let { return it }
        }
        return items.first()
    }
}
