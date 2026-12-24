package ir.localcast.sender;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.Locale;

public final class MediaEntry {
    private static final String GENERAL = "عمومی";
    public final String id, uri, title, mimeType, folder, subtitleUri, subtitleName;
    public final long sizeBytes;
    public final boolean isAudio;

    public MediaEntry(String id, String uri, String title, String mimeType, long sizeBytes,
                      boolean isAudio, String folder, String subtitleUri, String subtitleName) {
        this.id = id; this.uri = uri; this.title = title; this.mimeType = mimeType;
        this.sizeBytes = sizeBytes; this.isAudio = isAudio; this.folder = folder;
        this.subtitleUri = subtitleUri; this.subtitleName = subtitleName;
    }

    public MediaEntry withSubtitle(String subUri, String subName) {
        return new MediaEntry(id, uri, title, mimeType, sizeBytes, isAudio, folder, subUri, subName);
    }

    public MediaEntry withFolder(String newFolder) {
        return new MediaEntry(id, uri, title, mimeType, sizeBytes, isAudio, newFolder, subtitleUri, subtitleName);
    }

    private static boolean blank(String s) { return s == null || s.trim().isEmpty(); }

    public JSONObject toJson() {
        try {
            return new JSONObject().put("id", id).put("uri", uri).put("title", title)
                    .put("mimeType", mimeType).put("sizeBytes", sizeBytes).put("isAudio", isAudio)
                    .put("folder", blank(folder) ? GENERAL : folder)
                    .put("subtitleUri", subtitleUri == null ? "" : subtitleUri)
                    .put("subtitleName", subtitleName == null ? "" : subtitleName);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    public JSONObject toPublicJson(boolean isActive) {
        try {
            return new JSONObject().put("id", id).put("videoId", id).put("title", title)
                    .put("mimeType", mimeType).put("size", sizeBytes).put("isAudio", isAudio)
                    .put("folder", blank(folder) ? GENERAL : folder)
                    .put("hasSubtitle", !blank(subtitleUri))
                    .put("subtitleName", subtitleName == null ? "" : subtitleName)
                    .put("subtitleMimeType", resolveSubtitleMime())
                    .put("active", isActive);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    public String resolveSubtitleMime() {
        String ext = "";
        if (subtitleName != null && subtitleName.lastIndexOf('.') >= 0) {
            ext = subtitleName.substring(subtitleName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        }
        if (ext.equals("vtt")) return "text/vtt";
        if (ext.equals("ass") || ext.equals("ssa")) return "text/x-ssa";
        return "application/x-subrip";
    }

    public static MediaEntry fromJson(JSONObject o) {
        String su = o.optString("subtitleUri"), sn = o.optString("subtitleName");
        String f = o.optString("folder", GENERAL);
        return new MediaEntry(o.optString("id"), o.optString("uri"), o.optString("title", "Media"),
                o.optString("mimeType", "video/mp4"), o.optLong("sizeBytes", 0L),
                o.optBoolean("isAudio", false), blank(f) ? GENERAL : f,
                blank(su) ? null : su, blank(sn) ? null : sn);
    }
}
