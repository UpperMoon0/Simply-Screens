import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;

/** Standalone, synthetic cached MJPEG feasibility experiment. No shipped codecs or video endpoints. */
public final class VideoProbe {
    static final int W = 320, H = 180, FPS = 10, COUNT = 60;
    record Clock(long revision, long started, long offset, boolean running) {
        int frame(long now) {
            return (int)Math.floorMod((offset + (running ? now - started : 0)) / (1000 / FPS), COUNT);
        }
    }

    static final class Viewer implements AutoCloseable {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Map<Integer, BufferedImage> cache = new LinkedHashMap<>();
        final List<byte[]> media;
        final List<Long> durations = new ArrayList<>();
        Clock clock;
        Viewer(List<byte[]> media) { this.media = media; }
        void receive(Clock next) { if (clock == null || next.revision > clock.revision) clock = next; }
        Future<Integer> sample(long now, int displays) {
            int frame = clock.frame(now);
            return worker.submit(() -> {
                BufferedImage image = cache.get(frame);
                if (image == null) {
                    long start = System.nanoTime();
                    image = ImageIO.read(new ByteArrayInputStream(media.get(frame)));
                    if (image == null || image.getWidth() != W || image.getHeight() != H) throw new IOException();
                    durations.add(System.nanoTime() - start);
                    if (cache.size() >= 4) cache.remove(cache.keySet().iterator().next());
                    cache.put(frame, image);
                }
                for (int i = 0; i < displays; i++) if (cache.get(frame) != image) throw new AssertionError();
                return frame;
            });
        }
        public void close() { worker.shutdownNow(); }
    }

    public static void main(String[] args) throws Exception {
        List<byte[]> clip = new ArrayList<>();
        Random random = new Random(42);
        for (int frame = 0; frame < COUNT; frame++) {
            BufferedImage image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) image.setRGB(x, y, random.nextInt());
            Graphics2D g = image.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(frame * 4, 50, 60, 80);
            g.dispose();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "jpeg", bytes);
            clip.add(bytes.toByteArray());
        }
        System.out.println("Cached bytes per viewer: " + clip.stream().mapToLong(b -> b.length).sum());
        for (int displays : new int[]{1, 36}) {
            try (Viewer a = new Viewer(clip); Viewer b = new Viewer(clip)) {
                Clock start = new Clock(1, 0, 0, true);
                a.receive(start);
                int checked = 0;
                for (int tick = 0; tick < 200; tick++) {
                    long now = tick * 50L;
                    if (tick == 7) b.receive(start);
                    if (tick == 40 || tick == 60 || tick == 80) {
                        Clock next = new Clock(tick, now, tick == 40 ? 2000 : 4500, tick == 80);
                        a.receive(next);
                        b.receive(next);
                        b.receive(start);
                    }
                    Future<Integer> first = a.sample(now, displays);
                    if (tick < 7) { first.get(); continue; }
                    Future<Integer> second = b.sample(now, displays);
                    int expected = tick < 40 ? tick / 2 : tick < 60 ? 20 : tick < 80 ? 45 : (45 + (tick - 80) / 2) % COUNT;
                    if (first.get() != expected || second.get() != expected) throw new AssertionError(tick);
                    checked++;
                }
                List<Long> times = new ArrayList<>(a.durations);
                times.addAll(b.durations);
                times.sort(Long::compare);
                System.out.printf(Locale.ROOT, "%d displays, %d paired checks, %d decodes, median %.2f ms, p95 %.2f ms, max %.2f ms%n",
                        displays, checked, times.size(), times.get(times.size()/2)/1e6,
                        times.get(times.size()*95/100)/1e6, times.get(times.size()-1)/1e6);
            }
        }
    }
}
