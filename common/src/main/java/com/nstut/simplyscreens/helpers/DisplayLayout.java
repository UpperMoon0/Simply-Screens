package com.nstut.simplyscreens.helpers;

import java.awt.*;
import java.awt.image.BufferedImage;

/** An immutable, bounded display template. Values are literal text, never markup. */
public final class DisplayLayout {
    public final String spec, caption, title, panel, status;
    public final int light, alpha, zoom, horizontal, vertical;
    public final boolean paused, mirrorX, mirrorY;
    public final int turns;
    public final String overlay;
    public final java.util.UUID overlayId;
    private final int[] bounds = new int[5];
    public final String fit;

    /** One edit, even when the caption changes during a slider drag. */
    public String editValue() { return spec + "\n" + caption; }

    public DisplayLayout applyEdit(String value) {
        int split = value == null ? -1 : value.indexOf('\n');
        if (split < 0) throw new IllegalArgumentException();
        return new DisplayLayout(value.substring(0, split), value.substring(split + 1), title, panel, status, overlay);
    }
    public static final DisplayLayout DEFAULT = new DisplayLayout("contain 100 100 100 50 50", "");

    public DisplayLayout(String spec, String caption) {
        this(spec, caption, "");
    }

    public DisplayLayout(String spec, String caption, String title) {
        this(spec, caption, title, "", "");
    }

    private DisplayLayout(String spec, String caption, String title, String panel, String status) {
        this(spec, caption, title, panel, status, "");
    }

    private DisplayLayout(String spec, String caption, String title, String panel, String status, String overlay) {
        if (overlay == null || overlay.length() > 64) throw new IllegalArgumentException();
        this.overlay = overlay;
        if (overlay.isEmpty()) overlayId = null;
        else {
            String[] parts = overlay.split(" ", -1);
            if (parts.length != 6) throw new IllegalArgumentException();
            overlayId = java.util.UUID.fromString(parts[0]);
            if (!overlayId.toString().equals(parts[0])) throw new IllegalArgumentException();
            for (int i = 0; i < bounds.length; i++) bounds[i] = percent(parts[i+1]);
            if (bounds[2] == 0 || bounds[3] == 0 || bounds[4] == 0 ||
                    bounds[0] + bounds[2] > 100 || bounds[1] + bounds[3] > 100)
                throw new IllegalArgumentException();
        }
        if (panel == null || status == null || title == null || caption == null || spec == null
                || panel.length() > 32 || (!panel.isEmpty() && !panel.matches("(left|right) [0-9a-fA-F]{6} [0-9a-fA-F]{6} (mono|sans)"))
                || status.length() > 48 || status.codePoints().anyMatch(Character::isISOControl) || status.indexOf('§') >= 0)
            throw new IllegalArgumentException();
        this.panel = panel;
        this.status = status;
        if (title.length() > 64 || title.codePoints().anyMatch(Character::isISOControl) || title.indexOf('§') >= 0)
            throw new IllegalArgumentException();
        this.title = title;
        if (spec.length() > 64 || caption.length() > 96 || caption.codePoints().anyMatch(Character::isISOControl)
                || caption.indexOf('§') >= 0) throw new IllegalArgumentException();
        String[] fields = spec.split(" ");
        int end = fields.length;
        paused = end > 6 && "pause".equals(fields[end - 1]);
        if (paused) end--;
        if (end != 6 && (end != 7 || !fields[6].matches("r[0-3]x?y?"))) throw new IllegalArgumentException();
        String orientation = end == 7 ? fields[6] : "r0";
        turns = orientation.charAt(1) - '0';
        mirrorX = orientation.contains("x");
        mirrorY = orientation.contains("y");
        fit = fields[0];
        if (!fit.matches("contain|cover|stretch")) throw new IllegalArgumentException();
        light = percent(fields[1]);
        alpha = percent(fields[2]);
        zoom = Integer.parseInt(fields[3]);
        if (zoom < 100 || zoom > 400) throw new IllegalArgumentException();
        horizontal = percent(fields[4]);
        vertical = percent(fields[5]);
        this.spec = spec;
        this.caption = caption;
    }

    private static int percent(String field) {
        int value = Integer.parseInt(field);
        if (value < 0 || value > 100) throw new IllegalArgumentException();
        return value;
    }

    public DisplayLayout withOverlay(String value) {
        return new DisplayLayout(spec, caption, title, panel, status, value);
    }

    public DisplayLayout field(String name, String text) {
        if ("overlay".equals(name)) return withOverlay(text);
        if ("title".equals(name)) return new DisplayLayout(spec, caption, text, panel, status, overlay);
        if ("caption".equals(name)) return new DisplayLayout(spec, text, title, panel, status, overlay);
        if ("status".equals(name)) return new DisplayLayout(spec, caption, title, panel, text, overlay);
        if ("panel".equals(name)) return new DisplayLayout(spec, caption, title, text, status, overlay);
        throw new IllegalArgumentException();
    }

    public static DisplayLayout restore(String spec, String caption) {
        return restore(spec, caption, "");
    }

    public static DisplayLayout restore(String spec, String caption, String title) {
        return restore(spec, caption, title, "", "");
    }

    public DisplayLayout format(String value) {
        return new DisplayLayout(value, caption, title, panel, status, overlay);
    }

    public String cacheKey() {
        return String.join("\n", spec, title, caption, panel, status, overlay);
    }

    public static DisplayLayout restore(String spec, String caption, String title, String panel, String status) {
        return restore(spec, caption, title, panel, status, "");
    }

    public static DisplayLayout restore(String spec, String caption, String title, String panel, String status, String overlay) {
        try { return spec == null || spec.isEmpty() ? null : new DisplayLayout(spec, caption, title, panel, status, overlay); }
        catch (IllegalArgumentException badData) { return null; }
    }

    public BufferedImage compose(BufferedImage source, int columns, int rows) {
        return compose(source, columns, rows, null);
    }

    public BufferedImage compose(BufferedImage source, int columns, int rows, BufferedImage layer) {
        return compose(source, columns, rows, layer, 1024);
    }

    public BufferedImage compose(BufferedImage source, int columns, int rows, BufferedImage layer, int resolution) {
        int longest = Math.max(1, Math.max(columns, rows));
        int w = Math.max(1, (int)((long)resolution * columns / longest));
        int h = Math.max(1, (int)((long)resolution * rows / longest));
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            int sw = turns % 2 == 0 ? source.getWidth() : source.getHeight();
            int sh = turns % 2 == 0 ? source.getHeight() : source.getWidth();
            double sx = (double)w / sw, sy = (double)h / sh;
            if (!fit.equals("stretch")) sx = sy = fit.equals("cover") ? Math.max(sx, sy) : Math.min(sx, sy);
            int dw = Math.max(1, (int)Math.round(sw * sx * zoom / 100));
            int dh = Math.max(1, (int)Math.round(sh * sy * zoom / 100));
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            java.awt.geom.AffineTransform transform = new java.awt.geom.AffineTransform();
            transform.translate((long)(w - dw) * horizontal / 100 + dw / 2.0,
                    (long)(h - dh) * vertical / 100 + dh / 2.0);
            transform.scale((mirrorX ? -dw : dw) / (double)sw, (mirrorY ? -dh : dh) / (double)sh);
            transform.quadrantRotate(turns);
            transform.translate(-source.getWidth() / 2.0, -source.getHeight() / 2.0);
            g.drawImage(source, transform, null);
            if (layer != null && overlayId != null) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, bounds[4] / 100f));
                g.drawImage(layer, w * bounds[0] / 100, h * bounds[1] / 100,
                        Math.max(1, w * bounds[2] / 100), Math.max(1, h * bounds[3] / 100), null);
                g.setComposite(AlphaComposite.SrcOver);
            }
            if (!panel.isEmpty()) {
                // Paint the text panel last so that images cannot obscure the labels.
                String[] parts = panel.split(" ");
                int width = Math.max(1, w / 2), left = "left".equals(parts[0]) ? 0 : w - width;
                g.setColor(new Color(Integer.parseInt(parts[1], 16)));
                g.fillRect(left, 0, width, h);
                g.setColor(new Color(Integer.parseInt(parts[2], 16)));
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                String face = "mono".equals(parts[3]) ? Font.MONOSPACED : Font.SANS_SERIF;
                int margin = width / 16;
                String[] lines = {title, status, caption};
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i];
                    if (line.isEmpty()) continue;
                    Font font = new Font(face, i == 1 ? Font.BOLD : Font.PLAIN, 100);
                    int size = Math.min(h / (i == 1 ? 5 : 7),
                            (width - 2 * margin) * 100 / Math.max(1, g.getFontMetrics(font).stringWidth(line)));
                    g.setFont(font.deriveFont((float)Math.max(1, size)));
                    var metrics = g.getFontMetrics();
                    int x = left == 0 ? margin : w - margin - metrics.stringWidth(line);
                    g.drawString(line, x, h * (i + 1) / 4 + (metrics.getAscent() - metrics.getDescent()) / 2);
                }
                g.fillRect(left + margin, h / 3, width - margin * 2, Math.max(1, h / 200));
            } else {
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
