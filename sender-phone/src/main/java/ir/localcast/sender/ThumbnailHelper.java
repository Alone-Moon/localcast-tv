package ir.localcast.sender;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;

public final class ThumbnailHelper {
    private static final int MAX_WIDTH = 320;
    private static final Object LOCK = new Object();

    private static boolean ready(File f) { return f.exists() && f.length() > 100; }

    public static File getOrCreateThumbnailFile(Context context, MediaEntry entry) {
        File dir = new File(context.getCacheDir(), "thumbs");
        dir.mkdirs();
        File target = new File(dir, entry.id + ".jpg");
        if (ready(target)) return target;
        File temp = new File(dir, entry.id + "." + Thread.currentThread().getId() + ".tmp");
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(context, Uri.parse(entry.uri));
            Bitmap raw = null;
            if (entry.isAudio) {
                byte[] art = r.getEmbeddedPicture();
                if (art != null && art.length > 0) raw = BitmapFactory.decodeByteArray(art, 0, art.length);
            } else {
                long ms = 0;
                String durStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (durStr != null) {
                    try { ms = Long.parseLong(durStr); } catch (NumberFormatException ignored) {}
                }
                long us = ms > 60000 ? 15000000L : ms > 5000 ? ms / 4 * 1000 : 1000000L;
                raw = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (raw == null) raw = r.getFrameAtTime();
            }
            if (raw == null) return null;
            Bitmap scaled = raw;
            if (raw.getWidth() > MAX_WIDTH) {
                int h = Math.max(1, (int) (raw.getHeight() * (MAX_WIDTH / (float) raw.getWidth())));
                scaled = Bitmap.createScaledBitmap(raw, MAX_WIDTH, h, true);
            }
            try (FileOutputStream out = new FileOutputStream(temp)) {
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out);
            }
            if (scaled != raw) raw.recycle();
            scaled.recycle();
            synchronized (LOCK) {
                if (!ready(target) && ready(temp)) temp.renameTo(target);
                temp.delete();
                return ready(target) ? target : null;
            }
        } catch (Exception e) {
            temp.delete();
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }
}
