package com.nstut.simplyscreens.helpers;

import java.awt.*;
import java.awt.image.BufferedImage;

/** An immutable, bounded display template. Values are literal text, never markup. */
public final class DisplayLayout {
    public final String spec, caption, title;
    public final int light, alpha, zoom, horizontal, vertical;
    public final boolean paused;
    private final String fit;
    public static final DisplayLayout DEFAULT = new DisplayLayout("contain 100 100 100 50 50", "");

    public DisplayLayout(String spec, String caption) {
        this(spec, caption, "");
    }

    public DisplayLayout(String spec, String caption, String title) {
        if (title.length() > 64 || title.codePoints().anyMatch(Character::isISOControl) || title.indexOf('§') >= 0)
            throw new IllegalArgumentException();
        this.title = title;
        if (spec.length() > 64 || caption.length() > 96 || caption.codePoints().anyMatch(Character::isISOControl)
                || caption.indexOf('§') >= 0) throw new IllegalArgumentException();
        String[] fields = spec.split(" ");
        if (fields.length != 6 && (fields.length != 7 || !"pause".equals(fields[6]))) throw new IllegalArgumentException();
        fit = fields[0];
        if (!fit.matches("contain|cover|stretch")) throw new IllegalArgumentException();
        light = percent(fields[1]);
        alpha = percent(fields[2]);
        zoom = Integer.parseInt(fields[3]);
        if (zoom < 100 || zoom > 400) throw new IllegalArgumentException();
        horizontal = percent(fields[4]);
        vertical = percent(fields[5]);
        paused = fields.length == 7;
        this.spec = spec;
        this.caption = caption;
    }

    private static int percent(String field) {
        int value = Integer.parseInt(field);
        if (value < 0 || value > 100) throw new IllegalArgumentException();
        return value;
    }

    public DisplayLayout field(String name, String text) {
        if ("title".equals(name)) return new DisplayLayout(spec, caption, text);
        if ("caption".equals(name)) return new DisplayLayout(spec, text, title);
        throw new IllegalArgumentException();
    }

    public static DisplayLayout restore(String spec, String caption) {
        return restore(spec, caption, "");
    }

    public static DisplayLayout restore(String spec, String caption, String title) {
        try { return spec.isEmpty() ? null : new DisplayLayout(spec, caption, title); }
        catch (IllegalArgumentException badData) { return null; }
    }

    public BufferedImage compose(BufferedImage source, int columns, int rows) {
        int longest = Math.max(1, Math.max(columns, rows));
        int w = Math.max(1, (int)(1024L * columns / longest));
        int h = Math.max(1, (int)(1024L * rows / longest));
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            double sx = (double)w / source.getWidth(), sy = (double)h / source.getHeight();
            if (!fit.equals("stretch")) sx = sy = fit.equals("cover") ? Math.max(sx, sy) : Math.min(sx, sy);
            int dw = Math.max(1, (int)Math.round(source.getWidth() * sx * zoom / 100));
            int dh = Math.max(1, (int)Math.round(source.getHeight() * sy * zoom / 100));
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, (int)((long)(w - dw) * horizontal / 100), (int)((long)(h - dh) * vertical / 100), dw, dh, null);
            if (!title.isEmpty()) {
                int size = Math.max(1, Math.min(h / 5, 84));
                Font font = new Font(Font.SANS_SERIF, Font.BOLD, size);
                size = Math.max(1, Math.min(size, size * w / (g.getFontMetrics(font).stringWidth(title) + 16)));
                g.setFont(font.deriveFont((float)size));
                g.setColor(new Color(12, 24, 45, 224));
                g.fillRect(0, 0, w, size * 2);
                g.setColor(Color.WHITE);
                g.drawString(title, (w - g.getFontMetrics().stringWidth(title)) / 2, size * 4 / 3);
            }
            if (!caption.isEmpty()) {
                int size = Math.max(1, Math.min(h / 5, 96));
                Font font = new Font(Font.SANS_SERIF, Font.BOLD, size);
                size = Math.max(1, Math.min(size, size * w / (g.getFontMetrics(font).stringWidth(caption) + 16)));
                g.setFont(font.deriveFont((float)size));
                g.setColor(new Color(0, 0, 0, 190));
                g.fillRect(0, h - 2 * size, w, 2 * size);
                g.setColor(Color.WHITE);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.drawString(caption, (w - g.getFontMetrics().stringWidth(caption)) / 2, h - size * 2 / 3);
            }
        } finally { g.dispose(); }
        if (alpha != 100 || light != 100) {
            int[] pixels = ((java.awt.image.DataBufferInt)canvas.getRaster().getDataBuffer()).getData();
            for (int i = 0; i < pixels.length; i++) {
                int rgb = pixels[i];
                pixels[i] = ((rgb >>> 24) * alpha / 100 << 24) | (((rgb >> 16) & 255) * light / 100 << 16)
                        | (((rgb >> 8) & 255) * light / 100 << 8) | (rgb & 255) * light / 100;
            }
        }
        return canvas;
    }
}
