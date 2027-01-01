package com.nstut.simplyscreens.helpers;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.atomic.AtomicInteger;

/** CPU stage only. Drive the shipped importer, clock and rolling buffers at 60 polls/s. */
public final class DisplayLoad {
    static final AtomicInteger live = new AtomicInteger();
    record Frame(int index, BufferedImage pixels) implements AutoCloseable {
        Frame { live.incrementAndGet(); }
        public void close() { pixels.flush(); live.decrementAndGet(); }
    }
    static double percentile(List<Long> values, double p) {
        Collections.sort(values);
        return values.get((int)Math.ceil(values.size()*p)-1)/1e6;
    }
    static long heap() {
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
    public static void main(String[] args) throws Exception {
        List<VideoClip> clips = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            Path file = Mp4Import.prepare(Path.of(args[i]), VideoClip.LIMIT, Path.of(args[0]));
            try { clips.add(VideoClip.read(Files.readAllBytes(file))); }
            finally { Files.deleteIfExists(file); }
        }
        if (clips.size() != 32) throw new IllegalArgumentException("Provide 32 clips");
        System.out.println("requested,mode,admitted,p50_ms,p95_ms,p99_ms,max_queue,missed,requests,peak_heap_MiB,rgba_MiB,max_lag_ms,live_after");
        for (int count : new int[]{1,8,32}) for (boolean distinct : new boolean[]{false,true})
            run(clips, count, distinct);
    }

    static void run(List<VideoClip> clips, int count, boolean distinct) throws Exception {
        List<VideoBuffer<Frame>> buffers = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        int duration = clips.get(0).duration();
        int n = Math.min(count, VideoBuffer.MAX_ACTIVE);
        for (int i = 0; i < n; i++) {
            VideoClip clip = clips.get(distinct ? i : 0);
            if (duration != clip.duration()) throw new IllegalArgumentException();
            boolean large = i == 0;
            buffers.add(new VideoBuffer<>(clip.frames, index -> {
                BufferedImage source = clip.image(index);
                return new Frame(index, large ? DisplayLayout.DEFAULT.compose(source, 6, 4, null, 480) : source);
            }));
        }
        int[] shown = new int[n];
        Arrays.fill(shown, -1);
        int peak = 0, missed = 0, requests = 0, previous = -1, lag = 0;
        long memory = 0, bytes = 0;
        VideoClock clock = new VideoClock(0);
        long start = System.nanoTime();
        for (int poll = 0; poll < 480; poll++) {
            LockSupport.parkNanos(start + poll * 1_000_000_000L / 60 - System.nanoTime());
            long before = System.nanoTime();
            if (poll == 240) clock = clock.change("seek=500", 80, duration);
            int frame = clock.position(poll / 3.0, duration) * VideoClip.FPS / 1000;
            for (int i = 0; i < n; i++) {
                if (previous != frame && previous >= 0) {
                    requests++;
                    if (shown[i] != previous) missed++;
                }
                try (Frame ready = buffers.get(i).take(frame)) {
                    if (ready != null) {
                        shown[i] = ready.index;
                        bytes += (long)ready.pixels.getWidth()*ready.pixels.getHeight()*4;
                    }
                }
                if (shown[i] >= 0) {
                    int diff = Math.abs(frame - shown[i]);
                    lag = Math.max(lag, Math.min(diff, clips.get(0).frames-diff)*1000/VideoClip.FPS);
                }
            }
            times.add(System.nanoTime()-before);
            previous = frame;
            peak = Math.max(peak, VideoBuffer.queueDepth());
            memory = Math.max(memory, heap());
        }
        buffers.forEach(VideoBuffer::close);
        Thread.sleep(1000);
        System.out.printf(Locale.ROOT,"%d,%s,%d,%.4f,%.4f,%.4f,%d,%d,%d,%d,%.1f,%d,%d%n",
                count, distinct ? "distinct" : "shared", n, percentile(times,.5), percentile(times,.95),
                percentile(times,.99), peak, missed, requests, memory>>20, bytes/1048576.0, lag, live.get());
        if (live.get() != 0) throw new AssertionError("Frames retained");
    }
}
