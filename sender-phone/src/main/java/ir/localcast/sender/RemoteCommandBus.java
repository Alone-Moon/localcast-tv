package ir.localcast.sender;

import java.util.concurrent.ConcurrentLinkedQueue;

public final class RemoteCommandBus {
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();

    private static volatile String statusTitle = "";
    private static volatile long statusPosMs = 0L;
    private static volatile long statusDurMs = 0L;
    private static volatile boolean statusPlaying = false;
    private static volatile boolean statusParticles = true;
    private static volatile long statusUpdatedAt = 0L;

    public static void push(String cmd) {
        if (QUEUE.size() > 16) QUEUE.poll();
        QUEUE.offer(cmd);
    }

    public static String poll() { return QUEUE.poll(); }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing) {
        updateStatus(title, posMs, durMs, playing, statusParticles);
    }

    public static void updateStatus(String title, long posMs, long durMs, boolean playing, boolean particles) {
        statusTitle = title != null ? title : "";
        statusPosMs = Math.max(0L, posMs);
        statusDurMs = Math.max(0L, durMs);
        statusPlaying = playing;
        statusParticles = particles;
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
}
