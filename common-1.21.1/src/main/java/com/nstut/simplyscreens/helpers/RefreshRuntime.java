package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.Config;
import com.nstut.simplyscreens.network.InvalidateImageS2CPacket;
import com.nstut.simplyscreens.network.PacketRegistries;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** World-scoped and mutated on the server thread. Only the fetch and decode run on a worker. */
public final class RefreshRuntime {
    private static final ExecutorService workers = MediaExecutors.newDaemonBoundedThreadPool(2, 4, "Screen refresh");
    private static final Map<UUID, Source> sources = new LinkedHashMap<>();
    private static Path file;
    private static int cursor;

    private static final class Source {
        final UUID owner;
        final int seconds;
        final String address;
        long due, lastSuccess, manual;
        String failure = "";
        int failures;
        boolean pending;
        String tag = "";
        Source(String value) {
            String[] fields = value.split(" ", 3);
            if (fields.length != 3) throw new IllegalArgumentException();
            owner = UUID.fromString(fields[0]);
            seconds = Integer.parseInt(fields[1]);
            if (seconds < 300 || seconds > 86400) throw new IllegalArgumentException();
            address = PublicRefresh.validate(fields[2]).toASCIIString();
        }
    }

    public static void init(Path root) {
        sources.clear();
        file = root.resolve("screen-refresh.properties");
        if (!Files.exists(file)) return;
        try (InputStream in = Files.newInputStream(file)) {
            if (Files.size(file) > 131072) throw new IOException();
            Properties props = new Properties();
            props.load(in);
            if (props.size() > 64) throw new IOException();
            for (String id : props.stringPropertyNames()) sources.put(UUID.fromString(id), new Source(props.getProperty(id)));
        } catch (IOException | IllegalArgumentException invalid) {
            sources.clear();
            file = null;
            com.nstut.simplyscreens.SimplyScreens.LOGGER.warn("Invalid screen refresh configuration");
        }
    }

    private static boolean save() {
        if (file == null) return false;
        Properties props = new Properties();
        sources.forEach((id, s) -> props.setProperty(id.toString(), s.owner + " " + s.seconds + " " + s.address));
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            props.store(out, "Public image refresh");
            MediaFiles.writeAtomically(file, out.toByteArray());
            return true;
        } catch (IOException failure) { return false; }
    }

    static void remove(UUID id) { if (sources.remove(id) != null) save(); }

    public static boolean configure(MinecraftServer server, ServerPlayer player, UUID id, String value) {
        ImageMetadata image = ServerImageManager.getImageMetadata(server, id);
        if (image == null || !player.getUUID().toString().equals(image.getOwnerUUID()) || !RefreshImage.supported(image.getExtension())) return false;
        Source previous = sources.get(id);
        if ("off".equals(value)) sources.remove(id);
        else {
            if (!ScreenAccessService.canImport(player, true) || previous == null && (sources.size() >= 64
                    || sources.values().stream().filter(s -> s.owner.equals(player.getUUID())).count() >= 4)) return false;
            sources.put(id, new Source(player.getUUID() + " " + value));
        }
        if (save()) return true;
        if (previous == null) sources.remove(id); else sources.put(id, previous);
        return false;
    }

    static void describe(UUID owner, UUID image, DisplayToolView view) {
        Source source = sources.get(image);
        if (source != null && source.owner.equals(owner)) {
            view.url = source.address;
            view.interval = Integer.toString(source.seconds);
            view.failed = source.failures > 0;
            view.failure = source.failure;
            view.pending = source.pending;
            view.lastSuccess = source.lastSuccess;
        }
    }

    static boolean requestNow(MinecraftServer server, UUID owner, UUID image) {
        Source s = sources.get(image);
        long now = System.currentTimeMillis();
        if (s == null || !s.owner.equals(owner) || s.pending || now - s.manual < 30000 || !allowed(server, image, s)) return false;
        s.manual = now;
        s.due = 0;
        return true;
    }

    static String health() {
        return "sources=" + sources.size() + " failed=" + sources.values().stream().filter(s -> s.failures > 0).count();
    }

    private static boolean allowed(MinecraftServer server, UUID id, Source s) {
        if (sources.get(id) != s || Config.DISABLE_URL_DOWNLOAD) return false;
        ServerPlayer online = server.getPlayerList().getPlayer(s.owner);
        if (Config.urlImportPolicy != com.nstut.simplyscreens.ImportPolicy.EVERYONE
                && !ScreenAccessService.canImport(online, true)) return false;
        ImageMetadata image = ServerImageManager.getImageMetadata(server, id);
        return image != null && s.owner.toString().equals(image.getOwnerUUID()) && RefreshImage.supported(image.getExtension());
    }

    public static void tick(MinecraftServer server) {
        if (sources.isEmpty() || server.getTickCount() % 10 != 0) return;
        cursor %= sources.size();
        UUID id = new ArrayList<>(sources.keySet()).get(cursor++);
        Source s = sources.get(id);
        if (s.pending || s.due > System.currentTimeMillis() || !allowed(server, id, s)) return;
        String extension = ServerImageManager.getImageMetadata(server, id).getExtension();
        Path path = ServerImageManager.getImagesDir(server).resolve(id + "." + extension);
        s.pending = true;
        try {
            workers.execute(() -> {
                boolean downloaded = false;
                try {
                    PublicRefresh response = PublicRefresh.get(s.address, s.tag, Config.MAX_URL_DOWNLOAD_SIZE);
                    downloaded = true;
                    if (response.body != null && !ServerImageManager.validateImageDimensions(response.body, "refresh"))
                        throw new IOException();
                    byte[] normalized = response.body == null ? null :
                            RefreshImage.convert(response.body, extension, Config.MAX_URL_DOWNLOAD_SIZE);
                    boolean changed = normalized != null && (Files.size(path) != normalized.length || !Arrays.equals(normalized, Files.readAllBytes(path)));
                    Path staged = changed ? MediaFiles.stage(path, normalized) : null;
                    try {
                        server.execute(() -> {
                            try {
                                if (!allowed(server, id, s) || !extension.equals(ServerImageManager.getImageMetadata(server, id).getExtension())) { finish(s, false); return; }
                                if (changed) {
                                    if (!ServerImageManager.fits(server, s.owner.toString(), normalized.length, id.toString())) throw new IOException();
                                    MediaFiles.publish(staged, path);
                                    ImageMetadata item = ServerImageManager.getImageMetadata(server, id);
                                    for (ServerPlayer viewer : server.getPlayerList().getPlayers())
                                        if (ScreenAccessService.canReadImage(viewer, id, item))
                                            PacketRegistries.sendToPlayer(viewer, new InvalidateImageS2CPacket(id));
                                }
                                s.tag = response.tag;
                                finish(s, true);
                            } catch (IOException | RuntimeException failed) { finish(s, false); }
                            finally { MediaFiles.discard(staged); }
                        });
                    } catch (RuntimeException stopped) {
                        MediaFiles.discard(staged);
                        throw stopped;
                    }
                } catch (IOException | RuntimeException failed) {
                    String reason = downloaded ? "imageError" : "httpError";
                    server.execute(() -> { finish(s, false); s.failure = reason; });
                }
            });
        } catch (RejectedExecutionException busy) { finish(s, false); }
    }

    private static void finish(Source s, boolean ok) {
        s.pending = false;
        s.failure = ok ? "" : "publishError";
        if (ok) s.lastSuccess = System.currentTimeMillis();
        s.failures = ok ? 0 : Math.min(6, s.failures + 1);
        s.due = System.currentTimeMillis() + Math.min(86400L, (long)s.seconds << s.failures) * 1000
                + ThreadLocalRandom.current().nextInt(15000);
    }
}
