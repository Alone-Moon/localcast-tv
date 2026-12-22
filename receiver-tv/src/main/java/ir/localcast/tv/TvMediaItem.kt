package ir.localcast.tv

data class TvMediaItem(
    val id: String,
    val title: String,
    val sizeBytes: Long,
    val isAudio: Boolean,
    val hasSubtitle: Boolean,
    val subtitleMimeType: String,
    val active: Boolean
)
