package ir.localcast.sender

import org.json.JSONObject

data class MediaEntry(
    val id: String,
    val uri: String,
    val title: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isAudio: Boolean,
    val subtitleUri: String? = null,
    val subtitleName: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("uri", uri)
        put("title", title)
        put("mimeType", mimeType)
        put("sizeBytes", sizeBytes)
        put("isAudio", isAudio)
        put("subtitleUri", subtitleUri ?: "")
        put("subtitleName", subtitleName ?: "")
    }

    fun toPublicJson(isActive: Boolean): JSONObject = JSONObject().apply {
        put("id", id)
        put("videoId", id)
        put("title", title)
        put("mimeType", mimeType)
        put("size", sizeBytes)
        put("isAudio", isAudio)
        put("hasSubtitle", !subtitleUri.isNullOrBlank())
        put("subtitleName", subtitleName ?: "")
        put("subtitleMimeType", resolveSubtitleMime())
        put("active", isActive)
    }

    fun resolveSubtitleMime(): String {
        val ext = subtitleName?.substringAfterLast('.', "")?.lowercase() ?: ""
        return when (ext) {
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/x-ssa"
            else -> "application/x-subrip"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): MediaEntry {
            val subUri = obj.optString("subtitleUri").ifBlank { null }
            val subName = obj.optString("subtitleName").ifBlank { null }
            return MediaEntry(
                id = obj.optString("id"),
                uri = obj.optString("uri"),
                title = obj.optString("title", "Media"),
                mimeType = obj.optString("mimeType", "video/mp4"),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                isAudio = obj.optBoolean("isAudio", false),
                subtitleUri = subUri,
                subtitleName = subName
            )
        }
    }
}
