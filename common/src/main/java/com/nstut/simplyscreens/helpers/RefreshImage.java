package com.nstut.simplyscreens.helpers;

import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;

/** Convert dimension-checked still responses on the refresh worker, keeping the existing file type. */
public final class RefreshImage {
    private RefreshImage() {}

    public static boolean supported(String extension) {
        return "png".equals(extension) || "jpg".equals(extension) || "jpeg".equals(extension);
    }

    public static byte[] convert(byte[] data, String target, int limit) throws IOException {
        if (!supported(target) || data.length < 4 || data.length > limit) throw new IOException();
        boolean png = data[0] == (byte)137 && data[1] == 80 && data[2] == 78 && data[3] == 71;
        boolean jpeg = data[0] == -1 && data[1] == -40 && data[2] == -1;
        // ImageIO can return a partially decoded image after a truncated response.
        if (jpeg && (data[data.length - 2] != -1 || data[data.length - 1] != -39)) throw new IOException();
        if (png && (data.length < 12 || java.nio.ByteBuffer.wrap(data).getInt(data.length - 8) != 0x49454e44))
            throw new IOException();
        if ((!png && !jpeg) || (png && Frames.decode(data) != null)) throw new IOException();
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
        if (image == null) throw new IOException();
        if (png == "png".equals(target)) return data;
        if (png) {
            BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D graphics = rgb.createGraphics();
            try { graphics.drawImage(image, 0, 0, null); }
            finally { graphics.dispose(); }
            image = rgb;
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, png ? "jpg" : "png", output) || output.size() > limit) throw new IOException();
        return output.toByteArray();
    }
}
