package ir.localcast.tv;

public final class TvMediaItem {
    public final String id, title, folder, subtitleMimeType;
    public final long sizeBytes;
    public final boolean isAudio, hasSubtitle, active;

    public TvMediaItem(String id, String title, long sizeBytes, boolean isAudio, String folder,
                       boolean hasSubtitle, String subtitleMimeType, boolean active) {
        this.id = id; this.title = title; this.sizeBytes = sizeBytes; this.isAudio = isAudio;
        this.folder = folder; this.hasSubtitle = hasSubtitle;
        this.subtitleMimeType = subtitleMimeType; this.active = active;
    }
}
