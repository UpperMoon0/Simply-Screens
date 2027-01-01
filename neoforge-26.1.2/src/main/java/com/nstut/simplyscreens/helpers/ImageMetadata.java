package com.nstut.simplyscreens.helpers;

import net.minecraft.network.RegistryFriendlyByteBuf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class ImageMetadata {
    // Gallery writes run on the server thread. Readers sample this before asynchronous preparation.
    private static volatile long revision;
    static void changed() { revision++; }
    public static long revision() { return revision; }

    private final String name;
    private final String id;
    private final String extension;
    int videoMillis;
    public int videoMillis() { return videoMillis; }
    private final String ownerUUID;
    private String category = "", tags = "", share = "", source = "legacy";
    private long created;

    public boolean readable(String viewer) {
        return ownerUUID == null || ownerUUID.equals(viewer) || "public".equals(share)
                || DisplayLibrary.includes(ownerUUID, share, viewer);
    }

    String[] grants() { return share.isEmpty() || "public".equals(share) ? new String[0] : share.split(","); }
    public String access() { return DisplayLibrary.access(ownerUUID, share); }

    public String description() {
        return name + (category.isEmpty() ? "" : " [" + category + "]") + (tags.isEmpty() ? "" : " #" + tags);
    }

    public String category() { return category; }
    public long created() { return created; }
    public String source() { return source; }

    private static String clean(String value) {
        return value != null && value.length() <= 64 && !value.matches("(?s).*[\\p{Cntrl}§].*") ? value.trim() : "";
    }

    public ImageMetadata edit(String field, String value) {
        if (clean(value).isEmpty()) throw new IllegalArgumentException();
        ImageMetadata next = new ImageMetadata("name".equals(field) ? value : name, id, extension, ownerUUID);
        next.tags = tags;
        next.category = category;
        next.share = share;
        next.created = created;
        next.source = source;
        switch (field) {
            case "name": break;
            case "tags": next.tags = value; break;
            case "category": next.category = value; break;
            case "share":
            case "revoke":
                next.share = DisplayLibrary.change(ownerUUID, share, value, "revoke".equals(field));
                break;
            default: throw new IllegalArgumentException();
        }
        next.videoMillis = videoMillis;
        return next;
    }

    void imported(String origin) {
        created = System.currentTimeMillis();
        source = origin;
    }

    private static final Set<String> VALID_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp", "ssv");

    public ImageMetadata(String name, String id, String extension) {
        this(name, id, extension, null);
    }

    public ImageMetadata(String name, String id, String extension, String ownerUUID) {
        this.name = com.nstut.simplyscreens.ImageNameSanitizer.sanitize(name);
        this.id = id;
        this.extension = extension;
        this.ownerUUID = ownerUUID;
    }

    /**
     * Validates and normalizes metadata loaded from disk. Gson can instantiate
     * ImageMetadata without invoking the sanitizing constructor, so pre-0.8.4
     * data with oversized names/ids or corrupt fields must be reconciled here.
     * Returns null when the entry is unusable or its backing image file is missing.
     */
    public static ImageMetadata validateAndNormalize(ImageMetadata raw, Path imagesDir) {
        return validateAndNormalize(raw, imagesDir, null);
    }

    public static ImageMetadata validateAndNormalize(ImageMetadata raw, Path imagesDir, String expectedImageId) {
        if (raw == null) return null;
        String name = com.nstut.simplyscreens.ImageNameSanitizer.sanitize(raw.name);
        if (!isValidUuid(raw.id)) return null;
        if (expectedImageId != null && !expectedImageId.equals(raw.id)) return null;
        String extension = normalizeExtension(raw.extension);
        if (extension == null) return null;
        if (raw.ownerUUID != null && !isValidUuid(raw.ownerUUID)) return null;
        String ownerUUID = raw.ownerUUID;
        if (imagesDir != null) {
            Path primary = imagesDir.resolve(raw.id + "." + extension);
            if (!Files.exists(primary)) {
                String alt = "jpeg".equals(extension) ? "jpg" : extension;
                if (alt.equals(extension) || !Files.exists(imagesDir.resolve(raw.id + "." + alt))) {
                    return null;
                }
                extension = alt;
            }
        }
        ImageMetadata item = new ImageMetadata(name, raw.id, extension, ownerUUID);
        item.category = clean(raw.category);
        item.tags = clean(raw.tags);
        item.share = DisplayLibrary.normalize(raw.share);
        item.source = clean(raw.source);
        item.created = Math.max(0, raw.created);
        item.videoMillis = raw.videoMillis;
        return item;
    }

    private static boolean isValidUuid(String value) {
        if (value == null || value.length() > 36) return false;
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String normalizeExtension(String value) {
        if (value == null) return null;
        String lower = value.toLowerCase(Locale.ROOT);
        return VALID_EXTENSIONS.contains(lower) ? lower : null;
    }

    public ImageMetadata(RegistryFriendlyByteBuf buf) {
        this.name = buf.readUtf(com.nstut.simplyscreens.ImageNameSanitizer.MAX_LENGTH);
        this.id = buf.readUtf(36);
        this.extension = buf.readUtf(8);
        this.ownerUUID = buf.readBoolean() ? buf.readUtf(36) : null;
        category = buf.readUtf(64);
        tags = buf.readUtf(64);
        if (buf.readBoolean()) share = "public";
        created = buf.readLong();
        source = buf.readUtf(64);
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(name, com.nstut.simplyscreens.ImageNameSanitizer.MAX_LENGTH);
        buf.writeUtf(id, 36);
        buf.writeUtf(extension, 8);
        buf.writeBoolean(ownerUUID != null);
        if (ownerUUID != null) {
            buf.writeUtf(ownerUUID, 36);
        }
        buf.writeUtf(category, 64);
        buf.writeUtf(tags, 64);
        buf.writeBoolean(readable(null)); // Never send private recipients.
        buf.writeLong(created);
        buf.writeUtf(source, 64);
    }

    public String getName() {
        return name;
    }

    public String getId() {
        return id;
    }

    public String getExtension() {
        return extension;
    }

    public String getOwnerUUID() {
        return ownerUUID;
    }
}

