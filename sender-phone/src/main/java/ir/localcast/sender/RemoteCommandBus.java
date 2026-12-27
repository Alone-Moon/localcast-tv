package ir.localcast.sender;

import java.util.concurrent.ConcurrentLinkedQueue;

public final class RemoteCommandBus {
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();

    private static volatile String statusTitle = "";
    private static volatile long statusPosMs = 0L;
    private static volatile long statusDurMs = 0L;
    private static volatile boolean statusPlaying = false;
    private static volatile boolean statusParticles = true;
    private static volatile boolean statusIsAudio = false;
    private static volatile String statusAudioTracks = "[]";
    private static volatile String statusSubTracks = "[]";
    private static volatile long statusUpdatedAt = 0L;

    private static volatile long lastPollAt = 0L;
    public static volatile String statusSettings = "";

    public static boolean isTvConnected() { return System.currentTimeMillis() - lastPollAt < 6000L; }

    public static void push(String cmd) {
        // Never queue commands for a TV that is not there; they would all run later
        if (!isTvConnected()) { QUEUE.clear(); return; }
        if (QUEUE.size() > 16) QUEUE.poll();
        QUEUE.offer(cmd);
    }

    public static String poll() { lastPollAt = System.currentTimeMillis(); return QUEUE.poll(); }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing) {
        updateStatus(title, posMs, durMs, playing, statusParticles);
    }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing, boolean particles) {
        updateStatus(title, posMs, durMs, playing, particles, statusIsAudio);
    }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing, boolean particles, boolean isAudio) {
        updateStatus(title, posMs, durMs, playing, particles, isAudio, statusAudioTracks, statusSubTracks);
    }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing, boolean particles, boolean isAudio,
                                    String audioTracksJson, String subTracksJson) {
        statusTitle = title != null ? title : "";
        statusPosMs = Math.max(0L, posMs);
        statusDurMs = Math.max(0L, durMs);
        statusPlaying = playing;
        statusParticles = particles;
        statusIsAudio = isAudio;
        statusAudioTracks = (audioTracksJson != null && !audioTracksJson.isEmpty()) ? audioTracksJson : "[]";
        statusSubTracks = (subTracksJson != null && !subTracksJson.isEmpty()) ? subTracksJson : "[]";
        statusUpdatedAt = System.currentTimeMillis();
    }

    public static boolean isStatusFresh() {
        return (System.currentTimeMillis() - statusUpdatedAt) < 5000L;
    }

    public static String getStatusTitle() { return statusTitle; }
    public static long getStatusPosMs() { return statusPosMs; }
    public static long getStatusDurMs() { return statusDurMs; }
    public static boolean isStatusPlaying() { return statusPlaying; }
    public static boolean isStatusParticles() { return statusParticles; }
    public static boolean isStatusIsAudio() { return statusIsAudio; }
    public static String getStatusAudioTracks() { return statusAudioTracks; }
    public static String getStatusSubTracks() { return statusSubTracks; }
}
