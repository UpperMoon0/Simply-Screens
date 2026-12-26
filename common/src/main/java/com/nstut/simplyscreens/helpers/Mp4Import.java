package com.nstut.simplyscreens.helpers;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only invoked for an explicit local picker selection. Never launched for a download or a packet. */
public final class Mp4Import {
    private Mp4Import() {}
    private static final AtomicBoolean BUSY = new AtomicBoolean();

    public static Path prepare(Path source, int budget) throws IOException {
        return prepare(source, budget, null);
    }

    public static Path prepare(Path source, int budget, Path executable) throws IOException {
        if (!BUSY.compareAndSet(false, true)) throw new IOException("Another MP4 is being prepared.");
        try {
            if (!source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")
                    || source.toAbsolutePath().toString().startsWith("\\\\") || !Files.isRegularFile(source)
                    || Files.size(source) > 256L * 1024 * 1024) throw new IOException("Choose a local MP4 up to 256 MB.");
            try (DataInputStream input = new DataInputStream(Files.newInputStream(source))) {
                if (input.readInt() < 12 || input.readInt() != 0x66747970 || input.readInt() == 0x71742020)
                    throw new IOException("Choose a valid MP4 video.");
            }
            if (executable == null) executable = VideoTools.find(Paths.get("."));
            if (executable == null) throw new IOException("Enable MP4 support and try again.");
            int limit = Math.min(budget, VideoClip.LIMIT);
            byte[] encoded = encode(executable, source, limit, false);
            if (encoded == null) encoded = encode(executable, source, limit, true);
            if (encoded == null) {
                String size = limit < 1048576 ? (limit / 1024) + " KiB" : String.format(Locale.ROOT, "%.1f MiB", limit / 1048576.0);
                throw new IOException("Video exceeds " + size + " after compression. Trim the clip.");
            }
            Path file = Files.createTempFile("screens-", ".ssv");
            try { return Files.write(file, encoded); }
            catch (IOException failed) { Files.deleteIfExists(file); throw failed; }
        } finally { BUSY.set(false); }
    }

    private static byte[] encode(Path executable, Path source, int limit, boolean small) throws IOException {
        Path temp = Files.createTempDirectory("screens-video-");
        Path video = temp.resolve("frames.mjpg"), audio = temp.resolve("sound.raw");
        try {
            List<String> args = new ArrayList<>(Arrays.asList(executable.toString(), "-nostdin", "-loglevel", "error",
                    "-protocol_whitelist", "file", "-f", "mov", "-enable_drefs", "0", "-use_absolute_path", "0",
                    "-threads", "2", "-i", source.toAbsolutePath().toString(), "-map", "0:V:0", "-an",
                    "-vf", "fps=24,scale=" + (small ? "320:180" : "480:270")
                            + ":force_original_aspect_ratio=decrease:force_divisible_by=2,setsar=1",
                    "-frames:v", "1441", "-threads", "2", "-c:v", "mjpeg", "-pix_fmt", "yuvj420p",
                    "-q:v", small ? "11" : "6", "-fs", String.valueOf(limit), "-f", "mjpeg", video.toString()));
            // Optional audio via a second pass so silent MP4s require no special probe tool.
            run(args, false);
            if (Files.size(video) >= limit) return null;
            byte[] jpeg = Files.readAllBytes(video);
            int w, h;
            try (javax.imageio.stream.MemoryCacheImageInputStream stream =
                         new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(jpeg))) {
                javax.imageio.ImageReader reader = javax.imageio.ImageIO.getImageReadersByFormatName("jpeg").next();
                try {
                    reader.setInput(stream);
                    w = reader.getWidth(0);
                    h = reader.getHeight(0);
                } finally { reader.dispose(); }
            }
            int[] lengths = new int[VideoClip.MAX_FRAMES];
            int count = 0;
            for (int p = 0; p < jpeg.length;) {
                if (count == lengths.length) throw new IOException("Trim the MP4 to 60 seconds or less.");
                int next = VideoClip.end(jpeg, p, w, h);
                lengths[count++] = next - p;
                p = next;
            }
            args.subList(args.indexOf("-map"), args.size()).clear();
            Collections.addAll(args, "-map", "0:a:0", "-vn", "-t", "60", "-ac", "1", "-ar", "22050",
                    "-af", "aresample=async=1:first_pts=0", "-f", "s16le", audio.toString());
            run(args, true);
            byte[] pcm = Files.exists(audio) ? Files.readAllBytes(audio) : new byte[0];
            int total = 16 + count * 4 + jpeg.length + pcm.length;
            if (total > limit) return null;
            ByteBuffer out = ByteBuffer.allocate(total);
            out.putInt(VideoClip.MAGIC).putInt(count).putInt(w).putInt(h);
            for (int i = 0; i < count; ++i) out.putInt(lengths[i]);
            byte[] data = out.put(jpeg).put(pcm).array();
            VideoClip.read(data).image(0);
            return data;
        } finally {
            Files.deleteIfExists(video);
            Files.deleteIfExists(audio);
            Files.deleteIfExists(temp);
        }
    }

    private static void run(List<String> args, boolean optional) throws IOException {
        Process process;
        try {
            process = new ProcessBuilder(args).redirectErrorStream(true)
                    .redirectOutput(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null")).start();
        } catch (IOException missing) {
            throw new IOException("Cannot start FFmpeg. Check folder permissions and try again.", missing);
        }
        try {
            if (!process.waitFor(90, TimeUnit.SECONDS)) throw new IOException("MP4 preparation timed out. Try a shorter clip.");
            if (process.exitValue() != 0 && !optional) throw new IOException("Cannot read MP4. Try exporting as H.264.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("MP4 preparation cancelled.");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
