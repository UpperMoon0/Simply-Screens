package com.nstut.simplyscreens.helpers;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Internal transfer format. Indexed baseline JPEG frames followed by optional 16-bit mono PCM. */
public final class VideoClip {
    static final int MAGIC = 0x53535631;
    public static final int FPS = 24, RATE = 22050, MAX_FRAMES = FPS * 60, LIMIT = 16 * 1024 * 1024;
    private final byte[] bytes;
    private final int[] offsets;
    public final int frames, width, height;

    private VideoClip(byte[] data) throws IOException {
        bytes = data;
        require(bytes.length >= 16 && bytes.length <= LIMIT);
        ByteBuffer input = ByteBuffer.wrap(bytes);
        require(input.getInt() == MAGIC);
        frames = input.getInt();
        width = input.getInt();
        height = input.getInt();
        require(frames > 0 && frames <= MAX_FRAMES && width > 0 && width <= 480 && height > 0 && height <= 270);
        offsets = new int[frames + 1];
        int cursor = 16 + frames * 4;
        require(cursor < bytes.length);
        for (int i = 0; i < frames; i++) {
            int size = input.getInt();
            require(size > 0 && size <= 512 * 1024 && size <= bytes.length - cursor);
            offsets[i] = cursor;
            require(end(bytes, cursor, width, height) == cursor + size);
            cursor += size;
        }
        offsets[frames] = cursor;
        require((bytes.length - cursor) % 2 == 0 && bytes.length - cursor <= 120 * RATE);
    }

    public static VideoClip read(byte[] data) throws IOException { return new VideoClip(data); }
    public static boolean valid(byte[] data) {
        try { read(data); return true; }
        catch (IOException invalid) { return false; }
    }
    public int size() { return bytes.length; }
    public int duration() { return (frames * 1000 + FPS - 1) / FPS; }
    public boolean sound() { return offsets[frames] < bytes.length; }
    /** One mono buffer, padded or trimmed to the video duration so loops stay aligned. */
    public ByteBuffer audioBuffer() {
        int size = (int)((long) duration() * RATE / 1000) * 2;
        ByteBuffer pcm = ByteBuffer.allocateDirect(size);
        pcm.put(bytes, offsets[frames], Math.min(size, bytes.length - offsets[frames]));
        pcm.rewind();
        return pcm;
    }

    int sample(int index) {
        int p = offsets[frames] + index * 2;
        return p + 1 < bytes.length ? (bytes[p] & 255) | (bytes[p + 1] << 8) : 0;
    }
    public BufferedImage image(int index) throws IOException {
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(
                bytes, offsets[index], offsets[index + 1] - offsets[index]))) {
            javax.imageio.ImageReader reader = ImageIO.getImageReadersByFormatName("jpeg").next();
            try {
                reader.setInput(input, true, true);
                require(reader.getWidth(0) == width && reader.getHeight(0) == height);
                return reader.read(0);
            } finally { reader.dispose(); }
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid screen video");
    }
    private static int word(byte[] data, int i) {
        return (data[i] & 255) * 256 + (data[i + 1] & 255);
    }

    // Restrict even untrusted peers to one small baseline scan. Never trust the index for dimensions.
    static int end(byte[] data, int p, int width, int height) throws IOException {
        require(p + 2 <= data.length && word(data, p) == 0xffd8);
        p += 2;
        boolean dimensions = false;
        while (p + 4 <= data.length) {
            int marker = word(data, p);
            p += 2;
            int length = word(data, p);
            require(length >= 2 && length <= data.length - p);
            if (marker == 0xffc0) {
                require(!dimensions && length == 17 && data[p + 2] == 8 && word(data, p + 3) == height
                        && word(data, p + 5) == width && data[p + 7] == 3);
                dimensions = true;
            } else if (marker == 0xffda) {
                require(dimensions);
                p += length;
                while (p + 1 < data.length) {
                    if (data[p++] != -1) continue;
                    int code = data[p++] & 255;
                    if (code == 217) return p;
                    require(code == 0 || (code >= 208 && code <= 215));
                }
                break;
            } else require(marker == 0xffdb || marker == 0xffc4 || marker == 0xfffe || marker == 0xffe0 || marker == 0xffdd);
            p += length;
        }
        throw new IOException("Incomplete JPEG frame");
    }
}
