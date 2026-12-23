package ir.localcast.sender;

import java.util.concurrent.ConcurrentLinkedQueue;

public final class RemoteCommandBus {
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();

    public static void push(String cmd) {
        if (QUEUE.size() > 16) QUEUE.poll();
        QUEUE.offer(cmd);
    }

    public static String poll() { return QUEUE.poll(); }
}
