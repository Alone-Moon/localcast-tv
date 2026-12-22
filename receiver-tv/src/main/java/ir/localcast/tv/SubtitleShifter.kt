package ir.localcast.tv

import java.util.Locale
import java.util.regex.Pattern

/**
 * Lightweight SRT / VTT timestamp shifter so users can fix out-of-sync subtitles
 * by ±0.5s directly from the TV remote without relying on private ExoPlayer APIs.
 */
object SubtitleShifter {
    private val SRT_PATTERN = Pattern.compile("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})")

    fun shift(content: String, offsetMs: Long): String {
        if (offsetMs == 0L) return content
        val matcher = SRT_PATTERN.matcher(content)
        val sb = StringBuffer()
        while (matcher.find()) {
            val h = matcher.group(1)?.toLongOrNull() ?: 0L
            val m = matcher.group(2)?.toLongOrNull() ?: 0L
            val s = matcher.group(3)?.toLongOrNull() ?: 0L
            val sep = matcher.group(4) ?: ","
            val ms = matcher.group(5)?.toLongOrNull() ?: 0L

            val total = (h * 3600_000L + m * 60_000L + s * 1000L + ms + offsetMs).coerceAtLeast(0L)
            val nh = total / 3600_000L
            val nm = (total % 3600_000L) / 60_000L
            val ns = (total % 60_000L) / 1000L
            val nms = total % 1000L

            val replacement = String.format(Locale.US, "%02d:%02d:%02d%s%03d", nh, nm, ns, sep, nms)
            matcher.appendReplacement(sb, replacement)
        }
        matcher.appendTail(sb)
        return sb.toString()
    }
}
