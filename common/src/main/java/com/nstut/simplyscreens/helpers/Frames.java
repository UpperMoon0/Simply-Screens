package com.nstut.simplyscreens.helpers;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import org.w3c.dom.Node;

/** Worker-only compositor. No native libraries or network access. */
public final class Frames {
    private final List<BufferedImage> images = new ArrayList<>();
    private final List<Integer> ends = new ArrayList<>();
    private int duration;
    private final int width, height;

    private Frames(int w, int h) throws IOException {
        require(w > 0 && h > 0 && w <= 1024 && h <= 1024);
        width = w;
        height = h;
    }

    private static void require(boolean condition) throws IOException {
        if (!condition) throw new IOException("Invalid or oversized animation");
    }

    public int count() { return images.size(); }
    public long bytes() { return 4L * width * height * count(); }
    public BufferedImage image(int index) { return images.get(index); }
    public int index(long millis) {
        long offset = Math.floorMod(millis, (long) duration);
        for (int i = 0; i < ends.size(); i++) if (offset < ends.get(i)) return i;
        return 0;
    }

    private void check(int x, int y, int w, int h) throws IOException {
        require(w > 0 && h > 0 && x >= 0 && y >= 0 && x <= width - w && y <= height - h);
        require(count() < 120 && (count() + 1L) * width * height <= 4194304L);
    }

    private BufferedImage append(BufferedImage base, BufferedImage part, int x, int y,
            int delay, int disposal, boolean replace) throws IOException {
        require(part != null && disposal >= 0 && disposal <= 2);
        check(x, y, part.getWidth(), part.getHeight());
        BufferedImage frame = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = frame.createGraphics();
        try {
            g.drawImage(base, 0, 0, null);
            if (replace) g.setComposite(AlphaComposite.Src);
            g.drawImage(part, x, y, null);
        } finally { g.dispose(); }
        images.add(frame);
        duration += Math.max(100, Math.min(60000, delay));
        ends.add(duration);
        if (disposal == 0) return frame;
        if (disposal == 2) return base;
        BufferedImage next = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        g = next.createGraphics();
        try {
            g.drawImage(frame, 0, 0, null);
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(x, y, part.getWidth(), part.getHeight());
        } finally { g.dispose(); }
        return next;
    }

    private static String attribute(Node node, String key) {
        return node.getAttributes().getNamedItem(key).getNodeValue();
    }

    private static Frames gif(byte[] data) throws IOException {
        require(data.length >= 13);
        ByteBuffer header = ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        Frames frames = new Frames(header.getShort(6) & 65535, header.getShort(8) & 65535);
        ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (javax.imageio.stream.ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in);
            BufferedImage base = null;
            for (int i = 0; i <= 120; i++) {
                int w;
                try { w = reader.getWidth(i); } catch (IndexOutOfBoundsException end) { break; }
                int h = reader.getHeight(i);
                Node root = reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                int x = 0, y = 0, delay = 100, disposal = 0;
                for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
                    if ("ImageDescriptor".equals(node.getNodeName())) {
                        x = Integer.parseInt(attribute(node, "imageLeftPosition"));
                        y = Integer.parseInt(attribute(node, "imageTopPosition"));
                    } else if ("GraphicControlExtension".equals(node.getNodeName())) {
                        delay = Integer.parseInt(attribute(node, "delayTime")) * 10;
                        String mode = attribute(node, "disposalMethod");
                        if ("restoreToBackgroundColor".equals(mode)) disposal = 1;
                        if ("restoreToPrevious".equals(mode)) disposal = 2;
                    }
                }
                frames.check(x, y, w, h);
                base = frames.append(base, reader.read(i), x, y, delay, disposal, false);
            }
        } finally { reader.dispose(); }
        require(frames.count() > 0);
        return frames;
    }

    private static void chunk(DataOutputStream out, int type, byte[] data, int start, int length) throws IOException {
        out.writeInt(length);
        out.writeInt(type);
        out.write(data, start, length);
        CRC32 crc = new CRC32();
        crc.update(ByteBuffer.allocate(4).putInt(type).array());
        crc.update(data, start, length);
        out.writeInt((int)crc.getValue());
    }

    /** Returns null for still images. Decode RGB/RGBA APNG subframes using the JRE PNG codec. */
    public static Frames decode(byte[] data) throws IOException {
        if (data.length >= 3 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F') return gif(data);
        ByteBuffer in = ByteBuffer.wrap(data);
        if (data.length < 33 || in.getLong() != 0x89504e470d0a1a0aL) return null;
        Frames frames = null;
        int declared = 0, sequence = 0, x = 0, y = 0, delay = 0, disposal = 0, blend = 0;
        BufferedImage base = null;
        ByteArrayOutputStream bytes = null;
        DataOutputStream out = null;
        for (int n = 0; in.remaining() >= 12 && n < 8192; n++) {
            int length = in.getInt(), type = in.getInt(), start = in.position();
            require(length >= 0 && length <= in.remaining() - 4);
            if (type == 0x6163544c) { // acTL
                require(frames == null && length == 8 && data[24] == 8 && (data[25] == 2 || data[25] == 6));
                frames = new Frames(in.getInt(16), in.getInt(20));
                declared = in.getInt(start);
                require(declared > 0 && declared <= 120);
            }
            if (frames != null) {
                CRC32 crc = new CRC32();
                crc.update(data, start - 4, length + 4);
                require((int)crc.getValue() == in.getInt(start + length));
                if (type == 0x6663544c || type == 0x49454e44) {
                    if (out != null) {
                        chunk(out, 0x49454e44, data, 0, 0);
                        BufferedImage part = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
                        base = frames.append(base, part, x, y, delay, disposal, blend == 0);
                    }
                    if (type == 0x49454e44) {
                        require(frames.count() == declared);
                        return frames;
                    }
                    require(length == 26 && in.getInt() == sequence++);
                    int w = in.getInt(), h = in.getInt();
                    x = in.getInt();
                    y = in.getInt();
                    frames.check(x, y, w, h);
                    int num = in.getShort() & 65535, den = in.getShort() & 65535;
                    delay = num * 1000 / (den == 0 ? 100 : den);
                    disposal = in.get();
                    blend = in.get();
                    require(blend == 0 || blend == 1);
                    bytes = new ByteArrayOutputStream();
                    out = new DataOutputStream(bytes);
                    out.write(data, 0, 8);
                    byte[] header = java.util.Arrays.copyOfRange(data, 16, 29);
                    ByteBuffer.wrap(header).putInt(w).putInt(h);
                    chunk(out, 0x49484452, header, 0, 13);
                } else if (out != null && type == 0x49444154) {
                    chunk(out, type, data, start, length);
                } else if (type == 0x66644154) {
                    require(out != null && length > 4 && in.getInt() == sequence++);
                    chunk(out, 0x49444154, data, start + 4, length - 4);
                }
            } else if (type == 0x49444154) return null;
            in.position(start + length + 4);
        }
        require(frames == null);
        return null;
    }
}
