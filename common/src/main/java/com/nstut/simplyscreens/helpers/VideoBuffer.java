package com.nstut.simplyscreens.helpers;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Small rolling window. A slow decoder follows the newest request, never a backlog of stale work. */
public final class VideoBuffer<T extends AutoCloseable> implements AutoCloseable {
    public static final int MAX_ACTIVE = 8;

    static int queueDepth() { return ((ThreadPoolExecutor)WORKERS).getQueue().size(); }

    public interface Decode<T> { T frame(int index) throws IOException; }
    private static final ExecutorService WORKERS =
            MediaExecutors.newDaemonBoundedThreadPool(2, 16, "Simply Screens video");

    private final Map<Integer,T> ready = new HashMap<>();
    private final Decode<T> decoder;
    private final int count;
    private int target, shown = -1;
    private long lastUse;
    public boolean idle() { return System.nanoTime() - lastUse > 500000000L; }
    private boolean busy, closed;
    public VideoBuffer(int frames, Decode<T> decoder) {
        this.count = frames;
        this.decoder = decoder;
    }
    public synchronized T take(int index) {
        if (closed) return null;
        lastUse = System.nanoTime();
        target = index;
        T result = ready.remove(index);
        if (result != null) shown = index;
        ready.entrySet().removeIf(entry -> {
            if ((entry.getKey() + count - index) % count < 4) return false;
            release(entry.getValue());
            return true;
        });
        if (!busy && next() >= 0) {
            busy = true;
            try { WORKERS.execute(this::fill); }
            catch (RejectedExecutionException saturated) { busy = false; }
        }
        return result;
    }
    private int next() {
        for (int i = 0; i < Math.min(4, count); i++) {
            int index = (target + i) % count;
            if (shown != index && !ready.containsKey(index)) return index;
        }
        return -1;
    }
    private void fill() {
        while (true) {
            int index;
            synchronized (this) {
                index = next();
                if (closed || index < 0) { busy = false; return; }
            }
            try {
                T frame = decoder.frame(index);
                synchronized (this) {
                    if (closed || (index + count - target) % count >= 4) release(frame);
                    else ready.put(index, frame);
                }
            } catch (IOException | RuntimeException invalid) { close(); return; }
        }
    }
    private static void release(AutoCloseable value) {
        try { value.close(); } catch (Exception ignored) {}
    }
    public synchronized void close() {
        closed = true;
        ready.values().forEach(VideoBuffer::release);
        ready.clear();
    }
}
