package com.nstut.simplyscreens.helpers;

import com.mojang.blaze3d.platform.NativeImage;
import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.network.PacketRegistries;
import com.nstut.simplyscreens.network.RequestImageDownloadC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;


import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ClientImageManager {
    // Slideshow browsing must not retain one GPU allocation per slide indefinitely.
    private static final long MAX_TEXTURE_BYTES = 128L * 1024 * 1024;
    private static final int MAX_TEXTURES = 32;
    private static final java.util.LinkedHashMap<UUID, Long> TEXTURE_BUDGET = new java.util.LinkedHashMap<>(32, .75f, true);
    private static final Map<UUID, String> CACHED_EXTENSIONS = new ConcurrentHashMap<>();
    private static long prefetchWindow;
    private static int prefetchRequests;
    public static void prefetch(UUID image) {
        if (image == null || IN_MEMORY_CACHE.containsKey(image) || FAILED_IMAGES.contains(image)) return;
        long now = System.nanoTime();
        if (now - prefetchWindow >= 2_000_000_000L) { prefetchWindow = now; prefetchRequests = 0; }
        if (prefetchRequests >= 2) return;
        prefetchRequests++;
        getImageTexture(image);
    }
    private static void cacheTexture(UUID id, DynamicTexture texture) {
        var pixels = texture.getPixels();
        long bytes = pixels == null ? 0 : (long)pixels.getWidth()*pixels.getHeight()*4;
        if (IN_MEMORY_CACHE.containsKey(id)) evictTexture(id);
        while (!TEXTURE_BUDGET.isEmpty() && (TEXTURE_BUDGET.size() >= MAX_TEXTURES
                || TEXTURE_BUDGET.values().stream().mapToLong(Long::longValue).sum()+bytes > MAX_TEXTURE_BYTES))
            evictTexture(TEXTURE_BUDGET.keySet().iterator().next());
        IN_MEMORY_CACHE.put(id,texture); TEXTURE_BUDGET.put(id,bytes);
    }
    private static void evictTexture(UUID id) {
        variants.remove(id); overlaySources.remove(id);
        animations.remove(id);
        forgetVideo(id);
        TEXTURE_BUDGET.remove(id);
        var location = TEXTURE_LOCATIONS.remove(id);
        var texture = IN_MEMORY_CACHE.remove(id);
        if (location != null) Minecraft.getInstance().getTextureManager().release(location);
        else if (texture != null) texture.close();
    }

    private static Path cacheDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("simply_screens_cache");
    }
    private static final Map<UUID, DynamicTexture> IN_MEMORY_CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Identifier> TEXTURE_LOCATIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, ImageMetadata> METADATA_CACHE = new ConcurrentHashMap<>();
    private static final MediaDownloadReceiver DOWNLOADS = new MediaDownloadReceiver();
    private static final MediaDownloadRequests REQUEST_IDS = new MediaDownloadRequests();
    private static final Map<UUID, Object> CACHE_LOADS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService CACHE_IO = MediaExecutors.newDaemonBoundedThreadPool(2, 32, "Simply Screens Cache IO");
    // Shared with invalidation, peer resets and cache clear; disk staging never holds this lock.
    private static final Object CACHE_PUBLICATION_LOCK = new Object();
    private static volatile long cacheEpoch;
    private static Object transferPeer;
    private static final Set<UUID> FAILED_IMAGES = ConcurrentHashMap.newKeySet();
    private static final TransferRequestCoordinator<UUID> PENDING_DOWNLOADS =
            new TransferRequestCoordinator<>(Duration.ofSeconds(30));
    // A failed request must release the in-flight timer, but should not retry every render frame.
    private static final ExpiringRequestSet<UUID> RETRY_BACKOFF =
            new ExpiringRequestSet<>(Duration.ofSeconds(2));
    private static DynamicTexture errorTexture;
    private static Identifier errorTextureLocation;

    private static final Map<UUID, Integer> videoDownloads = new ConcurrentHashMap<>();
    public static int videoProgress(UUID id) { return videoDownloads.getOrDefault(id, 0); }
    public static void handleImageChunk(UUID imageId, UUID transferId, int chunkIndex, int totalChunks, byte[] data, String extension) {
        if (!REQUEST_IDS.touch(imageId, transferId)) return;
        Object peer = Minecraft.getInstance().getConnection();
        long epoch = cacheEpoch;
        if (chunkIndex == -1 && data.length == 0) { failDownload(imageId, transferId); return; }
        long credit = DOWNLOADS.admit(imageId, transferId, chunkIndex, totalChunks, data, extension);
        if (credit >= 0 && totalChunks > 0 && ("ssv".equals(extension) || videoDownloads.containsKey(imageId)))
            videoDownloads.put(imageId, (chunkIndex + 1) * 100 / totalChunks);
        if (credit != 0) {
            if (credit < 0) failDownload(imageId, transferId);
            PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ImageTransferReceiptC2SPacket(transferId, credit));
            return;
        }
        try {
            CACHE_IO.execute(() -> {
                if (epoch != cacheEpoch || !transferId.equals(REQUEST_IDS.get(imageId))) return;
                MediaDownloadReceiver.Download download = DOWNLOADS.finish(imageId, transferId);
                boolean accepted = download != null && saveImageToCache(imageId, download.extension(),
                        download.bytes(), epoch, transferId, peer);
                long receipt = accepted ? download.bytes().length : -1;
                Minecraft.getInstance().execute(() -> {
                    if (epoch != cacheEpoch || peer != Minecraft.getInstance().getConnection()
                            || !transferId.equals(REQUEST_IDS.get(imageId))) return;
                    PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ImageTransferReceiptC2SPacket(transferId, receipt));
                    if (!accepted) failDownload(imageId, transferId);
                    else if (REQUEST_IDS.remove(imageId, transferId)) {
                        PENDING_DOWNLOADS.release(imageId);
                        RETRY_BACKOFF.release(imageId);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            failDownload(imageId, transferId);
            PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ImageTransferReceiptC2SPacket(transferId, -1));
        }
    }

    private static void failDownload(UUID imageId, UUID transferId) {
        // Ignore stale worker completions: they must not cancel a newer retry.
        synchronized (CACHE_PUBLICATION_LOCK) {
            if (!REQUEST_IDS.remove(imageId, transferId)) return;
        }
        videoDownloads.remove(imageId);
        DOWNLOADS.cancel(imageId);
        PENDING_DOWNLOADS.release(imageId);
        RETRY_BACKOFF.tryAcquire(imageId);
    }

    public static void invalidateImage(UUID imageId) {
        if (imageId == null) return;
        for (UUID key : new java.util.ArrayList<>(variants.keySet()))
            if (imageId.equals(variants.get(key)) || imageId.equals(overlaySources.get(key))) evictTexture(key);
        animations.remove(imageId);
        forgetVideo(imageId);
        TEXTURE_BUDGET.remove(imageId); CACHED_EXTENSIONS.remove(imageId); CACHE_LOADS.remove(imageId);
        DynamicTexture texture = IN_MEMORY_CACHE.remove(imageId);
        Identifier location = TEXTURE_LOCATIONS.remove(imageId);
        if (location != null) {
            Minecraft.getInstance().getTextureManager().release(location);
        } else if (texture != null) {
            texture.close();
        }
        METADATA_CACHE.remove(imageId);
        synchronized (CACHE_PUBLICATION_LOCK) {
            REQUEST_IDS.remove(imageId);
            try {
                for (String ext : List.of("png", "jpg", "jpeg", "gif", "ssv")) {
                    Files.deleteIfExists(getImagePath(imageId, ext));
                }
            } catch (IOException error) {
                SimplyScreens.LOGGER.warn("Could not remove invalidated cached image {}", imageId, error);
            }
        }
        videoDownloads.remove(imageId);
        DOWNLOADS.cancel(imageId);
        FAILED_IMAGES.remove(imageId);
        PENDING_DOWNLOADS.release(imageId);
        RETRY_BACKOFF.release(imageId);
    }

    public static void updateImageCache(List<ImageMetadata> images) {
        Set<UUID> freshIds = new java.util.HashSet<>();
        if (images != null) {
            for (ImageMetadata image : images) {
                try {
                    freshIds.add(UUID.fromString(image.getId()));
                } catch (Exception ignored) {}
            }
        }
        for (UUID cachedId : Set.copyOf(METADATA_CACHE.keySet())) {
            if (!freshIds.contains(cachedId)) {
                invalidateImage(cachedId);
            }
        }
        METADATA_CACHE.clear();
        if (images != null) {
            for (ImageMetadata image : images) {
                try {
                    METADATA_CACHE.put(UUID.fromString(image.getId()), image);
                } catch (Exception ignored) {}
            }
        }
    }

    public static java.util.function.BooleanSupplier dashboardKey = () -> false;
    public static void initialize() {
        dev.architectury.event.events.client.ClientTickEvent.CLIENT_POST.register(client -> {
            if (dashboardKey.getAsBoolean()) com.nstut.simplyscreens.client.screens.ImageLoadScreen.dashboard();
            VideoAudio.tick(client);
            Object currentPeer = Minecraft.getInstance().getConnection();
            if (currentPeer != transferPeer) {
                if (transferPeer != null) com.nstut.packetweave.api.OutboundTransfers.shared().cancelPeer(transferPeer);
                synchronized (CACHE_PUBLICATION_LOCK) {
                    cacheEpoch++; REQUEST_IDS.clear();
                    transferPeer = currentPeer;
                }
                CACHE_LOADS.clear(); DOWNLOADS.clear(); PENDING_DOWNLOADS.clear(); RETRY_BACKOFF.clear();
            }
            synchronized (CACHE_PUBLICATION_LOCK) {
                for (UUID expired : DOWNLOADS.reapExpired()) { REQUEST_IDS.remove(expired); PENDING_DOWNLOADS.release(expired); }
                for (UUID expired : REQUEST_IDS.reapExpired()) { DOWNLOADS.cancel(expired); PENDING_DOWNLOADS.release(expired); }
            }
        });
        try {
            Files.createDirectories(cacheDirectory());
        } catch (IOException e) {
            SimplyScreens.LOGGER.error("Failed to create cache directory", e);
        }
    }

    public static DynamicTexture getImageTexture(UUID imageId) {
        if (FAILED_IMAGES.contains(imageId)) {
            return getOrCreateErrorTexture();
        }

        if (IN_MEMORY_CACHE.containsKey(imageId)) {
            TEXTURE_BUDGET.get(imageId);
            return IN_MEMORY_CACHE.get(imageId);
        }

        ImageMetadata metadata = METADATA_CACHE.get(imageId);
        if (metadata == null && CACHED_EXTENSIONS.containsKey(imageId))
            metadata = new ImageMetadata(imageId.toString(), imageId.toString(), CACHED_EXTENSIONS.get(imageId));
        if (metadata != null && MediaFiles.isImageExtension(metadata.getExtension())) {
            if (CACHE_LOADS.containsKey(imageId)) return null;
            Path imagePath = getImagePath(imageId, metadata.getExtension());
            if (Files.exists(imagePath)) {
                queueCachedImage(imageId, imagePath, metadata.getExtension());
                return null;
            }
        }

        if (RETRY_BACKOFF.isPending(imageId)) return null;
        DOWNLOADS.requestIfIdle(imageId, PENDING_DOWNLOADS,
                () -> {
                    UUID request = REQUEST_IDS.begin(imageId);
                    if (request == null) { PENDING_DOWNLOADS.release(imageId); return; }
                    DOWNLOADS.expect(imageId, request);
                    PacketRegistries.sendToServer(new RequestImageDownloadC2SPacket(imageId, request));
                });
        return null;
    }

    private static void queueCachedImage(UUID imageId, Path path, String extension) {
        Object token = new Object();
        if (CACHE_LOADS.putIfAbsent(imageId, token) != null) return;
        long epoch = cacheEpoch;
        try {
            CACHE_IO.execute(() -> {
                try (InputStream input = Files.newInputStream(path)) {
                    byte[] raw = MediaFiles.readBounded(input, com.nstut.simplyscreens.Config.MAX_UPLOAD_SIZE_LIMIT);
                    VideoClip clip = "ssv".equals(extension) ? VideoClip.read(raw) : null;
                    Frames frames = clip == null ? Frames.decode(raw) : null;
                    NativeImage image = clip != null ? toNative(clip.image(0)) : loadImage(new ByteArrayInputStream(raw), extension);
                    Minecraft.getInstance().execute(() -> {
                        if (epoch != cacheEpoch || !CACHE_LOADS.remove(imageId, token)) { image.close(); return; }
                        cacheTexture(imageId, new DynamicTexture(() -> "Simply Screens image " + imageId, image));
                        CACHED_EXTENSIONS.putIfAbsent(imageId, extension);
                        remember(imageId, frames, clip);
                    });
                } catch (IOException | RuntimeException error) {
                    Minecraft.getInstance().execute(() -> {
                        if (epoch == cacheEpoch && CACHE_LOADS.remove(imageId, token)) FAILED_IMAGES.add(imageId);
                    });
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) { CACHE_LOADS.remove(imageId, token); }
    }

    public static void saveImageToCache(UUID imageId, String extension, byte[] imageData) {
        saveImageToCache(imageId, extension, imageData, cacheEpoch, REQUEST_IDS.get(imageId),
                Minecraft.getInstance().getConnection());
    }

    private static boolean saveImageToCache(UUID imageId, String extension, byte[] imageData,
                                            long epoch, UUID request, Object peer) {
        if (!MediaFiles.isImageExtension(extension) || request == null || epoch != cacheEpoch
                || !request.equals(REQUEST_IDS.get(imageId)) || peer != Minecraft.getInstance().getConnection()) return false;
        Path imagePath = getImagePath(imageId, extension);
        try {
            VideoClip clip = "ssv".equals(extension) ? VideoClip.read(imageData) : null;
            Frames frames = clip == null ? Frames.decode(imageData) : null;
            NativeImage nativeImage = MediaFiles.decodeAndWriteAtomically(imagePath, imageData,
                    bytes -> clip != null ? toNative(clip.image(0)) : loadImage(new ByteArrayInputStream(bytes), extension),
                    CACHE_PUBLICATION_LOCK,
                    () -> epoch == cacheEpoch && request.equals(REQUEST_IDS.get(imageId))
                            && peer == Minecraft.getInstance().getConnection());
            if (nativeImage == null) return false;
            Minecraft.getInstance().execute(() -> {
                if (epoch != cacheEpoch || !request.equals(REQUEST_IDS.get(imageId))
                        || peer != Minecraft.getInstance().getConnection()) { nativeImage.close(); return; }
                CACHED_EXTENSIONS.put(imageId, extension);
                cacheTexture(imageId, new DynamicTexture(() -> "Simply Screens image " + imageId, nativeImage));
                remember(imageId, frames, clip);
            });
            return true;
        } catch (IOException | RuntimeException error) {
            SimplyScreens.LOGGER.error("Failed saving image cache", error);
            return false;
        }
    }

    public static Identifier getTextureLocation(UUID imageId) {
        Identifier existing = TEXTURE_LOCATIONS.get(imageId);
        if (existing != null) { TEXTURE_BUDGET.get(imageId); return existing; }

        DynamicTexture texture = getImageTexture(imageId);
        if (texture != null) {
            Identifier location = Identifier.fromNamespaceAndPath(SimplyScreens.MOD_ID, "dynamic/" + imageId);
            Minecraft.getInstance().getTextureManager().register(location, texture);
            TEXTURE_LOCATIONS.put(imageId, location);
            return location;
        }
        return null;
    }

    public static void renderThumbnail(GuiGraphicsExtractor graphics, UUID imageId, int size) {
        Identifier location = getTextureLocation(imageId);
        DynamicTexture texture = IN_MEMORY_CACHE.get(imageId);
        NativeImage pixels = texture != null ? texture.getPixels() : null;
        if (location == null || pixels == null) return;
        int imageWidth = pixels.getWidth();
        int imageHeight = pixels.getHeight();
        if (imageWidth <= 0 || imageHeight <= 0 || size <= 0) return;

        float scale = Math.min((float) size / imageWidth, (float) size / imageHeight);
        int drawWidth = Math.max(1, Math.round(imageWidth * scale));
        int drawHeight = Math.max(1, Math.round(imageHeight * scale));
        int offsetX = (size - drawWidth) / 2;
        int offsetY = (size - drawHeight) / 2;

        graphics.pose().pushMatrix();
        graphics.pose().translate(offsetX, offsetY);
        graphics.pose().scale(scale, scale);
        graphics.blit(RenderPipelines.GUI_TEXTURED, location, 0, 0,
                0, 0, imageWidth, imageHeight, imageWidth, imageHeight);
        graphics.pose().popMatrix();
    }

    private static NativeImage loadImage(InputStream inputStream, String extension) throws IOException {
        int limit = com.nstut.simplyscreens.Config.MAX_UPLOAD_SIZE_LIMIT;
        byte[] encoded = MediaFiles.readBounded(inputStream, limit);
        try (var imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(encoded))) {
            var readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) throw new IOException("Unsupported image encoding");
            var reader = readers.next();
            try {
                reader.setInput(imageInput);
                long pixels = (long)reader.getWidth(0)*reader.getHeight(0);
                if (pixels <= 0 || pixels > 16L*1024*1024) throw new IOException("Image exceeds 16 megapixel decode budget");
            } finally { reader.dispose(); }
        }
        inputStream = new ByteArrayInputStream(encoded);
        if ("png".equals(extension)) {
            return NativeImage.read(inputStream);
        }
        BufferedImage bi = ImageIO.read(inputStream);
        if (bi == null) {
            throw new IOException("Failed to decode image");
        }
        return toNative(bi);
    }

    private static final Map<UUID, UUID> variants = new java.util.HashMap<>();
    private static final Map<UUID, UUID> overlaySources = new java.util.HashMap<>();
    private static final Map<UUID, Frames> animations = new java.util.LinkedHashMap<>();
    private static final Map<UUID, VideoClip> videos = new java.util.LinkedHashMap<>();
    private static final Map<UUID, VideoBuffer<NativeImage>> buffers = new java.util.LinkedHashMap<>();

    public static VideoClip video(UUID id) { return videos.get(id); }
    private static void forgetVideo(UUID key) {
        VideoBuffer<NativeImage> buffer = buffers.remove(key);
        if (buffer != null) buffer.close();
        VideoClip clip = videos.remove(key);
        if (clip != null) {
            VideoAudio.forget(clip);
            for (UUID child : new java.util.ArrayList<>(buffers.keySet()))
                if (key.equals(variants.get(child))) evictTexture(child);
        }
    }
    private static void remember(UUID id, Frames frames, VideoClip clip) {
        if (clip != null) {
            while (videos.values().stream().mapToLong(VideoClip::size).sum() + clip.size() > 48L * 1024 * 1024)
                evictTexture(videos.keySet().iterator().next());
            videoDownloads.remove(id);
            videos.put(id, clip);
        }
        if (frames == null || frames.count() < 2) return;
        while (animations.values().stream().mapToLong(Frames::bytes).sum() + frames.bytes() > 33554432L)
            animations.remove(animations.keySet().iterator().next());
        animations.put(id, frames);
    }

    public static UUID display(UUID id, DisplayLayout layout, int width, int height, long tick,
                               float partial, VideoClock clock, long anchor) {
        VideoClip clip = videos.get(id);
        if (clip == null) return variant(id, layout, width, height, tick);
        if (layout != null && (layout.light == 0 || layout.alpha == 0)) return null;
        TEXTURE_BUDGET.get(id);
        UUID overlay = layout == null ? null : layout.overlayId;
        boolean ready = overlay != null && getImageTexture(overlay) != null && !FAILED_IMAGES.contains(overlay);
        Path layer = ready ? getImagePath(overlay, CACHED_EXTENSIONS.getOrDefault(overlay, "png")) : null;
        String spec = layout == null ? "" : layout.cacheKey() + ":" + width + ":" + height + ":" + ready;
        UUID key = UUID.nameUUIDFromBytes((id + ":video:" + anchor + ":" + spec)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        VideoBuffer<NativeImage> buffer = buffers.get(key);
        if (buffer == null) {
            if (buffers.size() >= VideoBuffer.MAX_ACTIVE) {
                UUID idle = null;
                for (UUID candidate : buffers.keySet()) {
                    if (buffers.get(candidate).idle()) { idle = candidate; break; }
                }
                if (idle == null) return id;
                evictTexture(idle);
            }
            buffer = new VideoBuffer<>(clip.frames, new VideoBuffer.Decode<NativeImage>() {
                private BufferedImage overlayImage;
                public NativeImage frame(int index) throws IOException {
                    BufferedImage source = clip.image(index);
                    if (layer != null && overlayImage == null) overlayImage = ImageIO.read(layer.toFile());
                    return toNative(layout == null ? source : layout.compose(source, width, height, overlayImage, 480));
                }
            });
            buffers.put(key, buffer);
            variants.put(key, id);
            if (ready) overlaySources.put(key, overlay);
        }
        boolean frozen = layout != null && layout.paused;
        int ms = frozen ? 0 : clock.position(tick + (double)partial, clip.duration());
        NativeImage pixels = buffer.take(Math.min(clip.frames - 1, ms * VideoClip.FPS / 1000));
        DynamicTexture current = IN_MEMORY_CACHE.get(key);
        if (pixels != null) {
            if (current == null) {
                cacheTexture(key, new DynamicTexture(() -> "Screen video " + key, pixels));
            } else {
                try {
                    current.getPixels().copyFrom(pixels);
                    current.upload();
                } finally { pixels.close(); }
            }
        }
        return IN_MEMORY_CACHE.containsKey(key) ? key : id;
    }

    /** Called only for rendered displays. Never publish a stale variant after base eviction. */
    public static UUID variant(UUID id, DisplayLayout layout, int width, int height, long tick) {
        if (id == null) return null;
        if (layout != null && (layout.light == 0 || layout.alpha == 0)) return null;
        DynamicTexture original = getImageTexture(id);
        Frames frames = animations.get(id);
        if (original == null || FAILED_IMAGES.contains(id) || (frames == null && layout == null)) return id;
        int index = frames == null || layout != null && layout.paused ? 0 : frames.index(tick * 50L);
        UUID overlayId = layout == null ? null : layout.overlayId;
        DynamicTexture layer = overlayId == null ? null : getImageTexture(overlayId);
        boolean ready = layer != null && !FAILED_IMAGES.contains(overlayId);
        Path overlayPath = ready ? getImagePath(overlayId, CACHED_EXTENSIONS.getOrDefault(overlayId, "png")) : null;
        String spec = layout == null ? "" : layout.cacheKey() + ":" + ready;
        UUID key = UUID.nameUUIDFromBytes((id + ":" + width + ":" + height + ":" + index + ":" + spec)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (IN_MEMORY_CACHE.containsKey(key)) return key;
        Object token = new Object();
        if (CACHE_LOADS.putIfAbsent(key, token) != null) return layout == null ? id : null;
        String extension = CACHED_EXTENSIONS.getOrDefault(id, "png");
        Path path = getImagePath(id, extension);
        try {
            CACHE_IO.execute(() -> {
                try {
                    BufferedImage source = frames == null ? ImageIO.read(path.toFile()) : frames.image(index);
                    if (source == null) throw new IOException("Missing source");
                    NativeImage pixels = toNative(layout == null ? source : layout.compose(source, width, height,
                            overlayPath == null ? null : ImageIO.read(overlayPath.toFile())));
                    Minecraft.getInstance().execute(() -> {
                        if (!CACHE_LOADS.remove(key, token) || IN_MEMORY_CACHE.get(id) != original
                                || ready && IN_MEMORY_CACHE.get(overlayId) != layer) { pixels.close(); return; }
                        cacheTexture(key, new DynamicTexture(() -> "Screen layout " + key, pixels));
                        variants.put(key, id);
                        if (ready) overlaySources.put(key, overlayId);
                    });
                } catch (IOException | RuntimeException invalid) { CACHE_LOADS.remove(key, token); }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) { CACHE_LOADS.remove(key, token); }
        return layout == null ? id : null;
    }

    private static NativeImage toNative(BufferedImage bi) {
        int width = bi.getWidth();
        int height = bi.getHeight();
        NativeImage ni = new NativeImage(width, height, false);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            bi.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                int rgb = row[x];
                int a = rgb >> 24 & 0xFF;
                int r = rgb >> 16 & 0xFF;
                int g = rgb >> 8 & 0xFF;
                int b = rgb & 0xFF;
                int color = (a << 24) | (b << 16) | (g << 8) | r;
                ni.setPixelABGR(x, y, color);
            }
        }
        return ni;
    }

    private static DynamicTexture getOrCreateErrorTexture() {
        if (errorTexture != null) {
            return errorTexture;
        }

        BufferedImage bi = new BufferedImage(256, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = bi.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(32, 32, 32, 200));
        g.fillRect(0, 0, 256, 64);
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        FontMetrics fm = g.getFontMetrics();
        String msg = "Something is wrong with the image";
        int x = (256 - fm.stringWidth(msg)) / 2;
        int y = (64 - fm.getHeight()) / 2 + fm.getAscent();
        g.drawString(msg, x, y);
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            ImageIO.write(bi, "png", baos);
            NativeImage image = NativeImage.read(new ByteArrayInputStream(baos.toByteArray()));
            errorTexture = new DynamicTexture(() -> "Simply Screens error texture", image);
            UUID errorId = UUID.nameUUIDFromBytes("error".getBytes());
            errorTextureLocation = Identifier.fromNamespaceAndPath(SimplyScreens.MOD_ID, "dynamic/error");
            Minecraft.getInstance().getTextureManager().register(errorTextureLocation, errorTexture);
            return errorTexture;
        } catch (IOException e) {
            SimplyScreens.LOGGER.error("Failed to create error texture", e);
            return null;
        }
    }

    private static Path getImagePath(UUID imageId, String extension) {
        return cacheDirectory().resolve(imageId + "." + extension);
    }

    public static String diagnostics(UUID image) {
        String state = image == null ? "BLANK" : FAILED_IMAGES.contains(image) ? "DECODE_FAILED"
                : IN_MEMORY_CACHE.containsKey(image) ? "READY" : CACHE_LOADS.containsKey(image) ? "DECODING"
                : REQUEST_IDS.get(image) != null ? "RECEIVING" : "NOT_CACHED";
        long bytes = TEXTURE_BUDGET.values().stream().mapToLong(Long::longValue).sum();
        return state + "  •  " + TEXTURE_BUDGET.size() + "/" + MAX_TEXTURES + " textures  •  "
                + bytes / 1048576 + "/" + MAX_TEXTURE_BYTES / 1048576 + " MiB  •  queue " + CACHE_LOADS.size();
    }

    public static void clearCache() {
        synchronized (CACHE_PUBLICATION_LOCK) { cacheEpoch++; REQUEST_IDS.clear(); }
        CACHE_LOADS.clear();
        variants.clear(); overlaySources.clear();
        animations.clear();
        buffers.values().forEach(VideoBuffer::close);
        buffers.clear();
        videos.clear();
        videoDownloads.clear();
        VideoAudio.clear();
        TEXTURE_BUDGET.clear(); CACHED_EXTENSIONS.clear(); prefetchWindow = 0; prefetchRequests = 0;
        DOWNLOADS.clear();
        PENDING_DOWNLOADS.clear();
        RETRY_BACKOFF.clear();
        METADATA_CACHE.clear();
        FAILED_IMAGES.clear();
        for (Map.Entry<UUID, Identifier> entry : TEXTURE_LOCATIONS.entrySet()) {
            Minecraft.getInstance().getTextureManager().release(entry.getValue());
            IN_MEMORY_CACHE.remove(entry.getKey());
        }
        TEXTURE_LOCATIONS.clear();
        IN_MEMORY_CACHE.values().forEach(DynamicTexture::close);
        IN_MEMORY_CACHE.clear();
    }
}
