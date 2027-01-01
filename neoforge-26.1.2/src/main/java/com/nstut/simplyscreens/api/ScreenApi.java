package com.nstut.simplyscreens.api;

import com.nstut.simplyscreens.ScreenNetworkService;
import com.nstut.simplyscreens.ScreenNetworkService.Actor;
import com.nstut.simplyscreens.ScreenRegistry;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.helpers.ImageMetadata;
import com.nstut.simplyscreens.helpers.ScreenAccessService;
import com.nstut.simplyscreens.helpers.ScreenPlaylistRuntime;
import com.nstut.simplyscreens.helpers.ServerImageManager;
import com.nstut.simplyscreens.playlist.PlaybackSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Supported integration entry point for server-side mods.
 *
 * All methods are synchronous and must be invoked on the actual Minecraft server thread.
 * Null player means anonymous automation: it can only control PUBLIC networks, and may
 * never read private media. Pass a real online ServerPlayer for actor-aware access.
 * Missing, unloaded or inaccessible targets fail closed; no method force-loads chunks.
 */
public final class ScreenApi {
    public record ImageInfo(UUID id, String displayName) { }
    public record DisplayInfo(String dimension, BlockPos position, String key, UUID displayId,
                              UUID selectedImage, int width, int height, boolean localOverride) { }
    private ScreenApi() { }

    private static PresentationClock programs;
    public static void loadPrograms(java.nio.file.Path root) {
        try { com.nstut.simplyscreens.helpers.DisplayLibrary.load(root); }
        catch (java.io.IOException | IllegalArgumentException invalid) {
            com.nstut.simplyscreens.SimplyScreens.LOGGER.warn("Cannot load display library");
        }
        programs = null;
        try { programs = new PresentationClock(root); }
        catch (java.io.IOException | IllegalArgumentException invalid) {
            com.nstut.simplyscreens.SimplyScreens.LOGGER.warn("Cannot load screen programs");
        }
    }

    private static boolean scheduler(ServerPlayer player, String key) {
        return player != null && key.startsWith("network/") && ScreenRegistry.networks().allowed(key,
                new Actor(player.getUUID(), false), com.nstut.simplyscreens.ScreenNetworkService.Permission.SCHEDULE);
    }

    public static boolean otherAuthor(ServerPlayer player, String key) {
        return programs != null && scheduler(player, key) && programs.otherAuthor(player.getUUID(), key);
    }

    public static String programToken(String key) {
        return programs == null ? "" : programs.token(key);
    }

    public static String programSettings(ServerPlayer player, String key) {
        if (programs == null || player == null) return "";
        var state = ScreenRegistry.networks().snapshot(key);
        return state != null && scheduler(player, key) ? programs.program(player.getUUID(), key) : "";
    }

    public static String programStatus(ServerPlayer player, String key) {
        if (programs == null || player == null) return null;
        var state = ScreenRegistry.networks().snapshot(key);
        if (state == null || !scheduler(player, key)) return null;
        var world = player.level().getServer().overworld();
        return programs.status(key, player.getUUID(), world.getOverworldClockTime(), world.getGameTime());
    }

    public static boolean program(ServerPlayer player, String key, String settings) {
        if (programs == null || player == null || !key.startsWith("network/")) return false;
        var state = ScreenRegistry.networks().snapshot(key);
        if (state == null || !scheduler(player, key)) return false;
        try {
            programs.configure(key, player.getUUID(), settings, player.level().getGameTime());
            return true;
        } catch (java.io.IOException | IllegalArgumentException invalid) { return false; }
    }

    public static void tickPrograms(MinecraftServer server) {
        if (programs == null || programs.isEmpty() || server.overworld() == null || server.getTickCount() % 10 != 0) return;
        programs.tick(server.overworld().getOverworldClockTime(), server.overworld().getGameTime(), (key, owner, media) -> {
            var state = ScreenRegistry.networks().snapshot(key);
            if (state == null || !ScreenRegistry.networks().allowed(key, new Actor(owner, false),
                    com.nstut.simplyscreens.ScreenNetworkService.Permission.SCHEDULE)) return false;
            Actor caller = new Actor(owner, false);
            boolean playlist = media.startsWith("playlist/");
            boolean ok = playlist
                    ? control().play(caller, key, owner, UUID.fromString(media.substring(9)), id -> canUseImage(server, caller, id))
                    : control().select(caller, key, "blank".equals(media) ? null : UUID.fromString(media), id -> canUseImage(server, caller, id));
            if (ok) {
                if (playlist) ScreenPlaylistRuntime.reconcile(key);
                else ScreenAccessService.refreshLoadedContent(key);
            }
            return ok;
        });
    }

    public static boolean configureDisplay(ServerPlayer player, net.minecraft.core.BlockPos pos, String operation, String value) {
        if (player == null || !player.level().getServer().isSameThread()) return false;
        ScreenBlockEntity screen = com.nstut.simplyscreens.helpers.ScreenPacketSecurity.nearby(player, pos);
        if (screen == null || !ScreenAccessService.allowed(player, screen,
                "video".equals(operation) ? com.nstut.simplyscreens.ScreenNetworkService.Permission.CONTROL
                        : com.nstut.simplyscreens.ScreenNetworkService.Permission.EDIT)) return false;
        com.nstut.simplyscreens.helpers.DisplayLayout old = screen.displayLayout();
        if (old == null) old = com.nstut.simplyscreens.helpers.DisplayLayout.DEFAULT;
        try {
            if ("video".equals(operation)) {
                java.util.UUID media = screen.getResolvedImageId();
                if (media == null || value == null || !value.startsWith(media.toString() + ":")) return false;
                var info = com.nstut.simplyscreens.helpers.ServerImageManager.getImageMetadata(player.level().getServer(), media);
                return info != null && "ssv".equals(info.getExtension()) && screen.controlVideo(value.substring(37), info.videoMillis());
            }
            if ("edit".equals(operation)) {
                var next = old.applyEdit(value);
                // Recheck distance and permissions if a final edit arrives during the cooldown.
                return screen.editLayout(next, () -> {
                    if (com.nstut.simplyscreens.helpers.ScreenPacketSecurity.nearby(player, pos) == screen)
                        configureDisplay(player, pos, operation, value);
                });
            }
            if ("reset".equals(operation)) return screen.configureLayout(null);
            if ("overlay".equals(operation) && value != null) {
                return screen.configureLayout(old.withOverlay("-".equals(value) ? "" : value));
            }
            if ("caption".equals(operation) || "title".equals(operation) || "panel".equals(operation) || "status".equals(operation))
                return screen.configureLayout(old.field(operation, "-".equals(value) ? "" : value));
            if ("format".equals(operation)) return screen.configureLayout(old.format(value));
        } catch (IllegalArgumentException invalid) { return false; }
        return false;
    }

    public static String networkKey(String id) {
        return ScreenNetworkService.network(id);
    }

    private static boolean ready(MinecraftServer server) {
        return server != null && server.isSameThread() && ScreenRegistry.isInitialized()
                && ScreenPlaylistRuntime.service() != null;
    }

    private static boolean validCaller(MinecraftServer server, ServerPlayer player) {
        return player == null || player.level().getServer() == server
                && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    static Actor actor(ServerPlayer player) {
        return player == null ? Actor.automation() : ScreenAccessService.actor(player);
    }

    static ScreenControlService control() {
        return new ScreenControlService(ScreenRegistry.networks(), ScreenPlaylistRuntime.service());
    }

    private static boolean canReadMetadata(Actor caller, ImageMetadata image) {
        return image != null && caller != null && (caller.operator() || image.getOwnerUUID() == null
                || caller.id() != null && image.readable(caller.id().toString()));
    }

    static boolean canUseImage(MinecraftServer server, Actor caller, UUID id) {
        return id == null || canReadMetadata(caller, ServerImageManager.getImageMetadata(server, id));
    }

    public static List<ScreenControlService.Status> listNetworks(MinecraftServer server, ServerPlayer player) {
        if (!ready(server) || !validCaller(server, player)) return List.of();
        return control().list(actor(player));
    }

    public static ScreenControlService.Status status(MinecraftServer server, ServerPlayer player, String key) {
        if (!ready(server) || !validCaller(server, player)) return null;
        return control().status(key, actor(player));
    }

    /** Null image clears the network. Ownership and library reads are validated independently. */
    public static boolean selectImage(MinecraftServer server, ServerPlayer player, String key, UUID image) {
        if (!ready(server) || !validCaller(server, player)) return false;
        Actor caller = actor(player);
        if (!control().select(caller, key, image, id -> canUseImage(server, caller, id))) return false;
        ScreenAccessService.refreshLoadedContent(key);
        return true;
    }

    /** Play a saved, owner-authorized playlist as a synchronized network session. */
    public static boolean play(MinecraftServer server, ServerPlayer player, String key,
                               UUID playlistOwner, UUID playlistId) {
        if (!ready(server) || !validCaller(server, player)) return false;
        Actor caller = actor(player);
        if (!control().play(caller, key, playlistOwner, playlistId,
                id -> canUseImage(server, caller, id))) return false;
        reconcile(key);
        return true;
    }

    /** Supported actions: PAUSE, RESUME, STOP, NEXT, PREVIOUS, RESTART. */
    public static boolean transport(MinecraftServer server, ServerPlayer player, String key, String action) {
        if (!ready(server) || !validCaller(server, player)) return false;
        if (!control().transport(actor(player), key, action)) return false;
        reconcile(key);
        return true;
    }

    private static void reconcile(String key) {
        ScreenPlaylistRuntime.reconcile(key);
    }

    /** Only owned and legacy public images are returned, with bounded immutable metadata. */
    public static List<ImageInfo> listImages(MinecraftServer server, ServerPlayer player) {
        if (!ready(server) || !validCaller(server, player) || player == null) return List.of();
        Actor caller = actor(player);
        List<ImageInfo> allowed = new ArrayList<>();
        for (ImageMetadata media : ServerImageManager.getImageList(server)) {
            UUID id;
            try { id = UUID.fromString(media.getId()); } catch (RuntimeException invalid) { continue; }
            if (canReadMetadata(caller, media))
                allowed.add(new ImageInfo(id, media.getName()));
        }
        allowed.sort(Comparator.comparing(ImageInfo::displayName).thenComparing(ImageInfo::id));
        return List.copyOf(allowed.subList(0, Math.min(allowed.size(), 512)));
    }

    /** Internal native controller adapter: UUID comes only from an authorized, server-owned block entity. */
    public static boolean controllerAllowed(MinecraftServer server, UUID actorId, String key) {
        return ready(server) && control().controllerAllowed(actorId, key);
    }

    public static boolean controllerConfigAllowed(MinecraftServer server, UUID actorId,
                                                  com.nstut.simplyscreens.control.ControllerConfig config) {
        if (!ready(server) || actorId == null) return false;
        var actor = new Actor(actorId, false);
        return control().controllerConfigAllowed(actorId, config, id -> canUseImage(server, actor, id));
    }

    public static boolean controllerAction(MinecraftServer server, UUID actorId,
                                           com.nstut.simplyscreens.control.ControllerConfig config, int signal) {
        if (!ready(server) || actorId == null) return false;
        var actor = new Actor(actorId, false);
        if (!control().controllerAction(actorId, config, signal, id -> canUseImage(server, actor, id))) return false;
        reconcile(config.target());
        ScreenAccessService.refreshLoadedContent(config.target());
        return true;
    }

    /** Anonymous computers can list only legacy public assets, never an owner's gallery. */
    public static List<ImageInfo> automationLibrary(MinecraftServer server, String key) {
        if (!ready(server)) return List.of();
        var status = control().status(key, Actor.automation());
        if (status == null || !status.canControl() || status.viewPolicy() != ScreenNetworkService.Policy.PUBLIC)
            return List.of();
        List<ImageInfo> allowed = new ArrayList<>();
        for (ImageMetadata media : ServerImageManager.getImageList(server)) {
            UUID id;
            try { id = UUID.fromString(media.getId()); } catch (RuntimeException invalid) { continue; }
            if (canReadMetadata(Actor.automation(), media))
                allowed.add(new ImageInfo(id, media.getName()));
        }
        allowed.sort(Comparator.comparing(ImageInfo::displayName).thenComparing(ImageInfo::id));
        return List.copyOf(allowed.subList(0, Math.min(allowed.size(), 512)));
    }

    public static List<ScreenControlService.AutomationSlide> automationPlaylist(MinecraftServer server, String key) {
        if (!ready(server)) return List.of();
        return control().automationPlaylist(key, id -> canUseImage(server, Actor.automation(), id));
    }

    /** Inspect only an already-loaded block entity in a named dimension; never load a chunk. */
    public static DisplayInfo display(MinecraftServer server, ServerPlayer player,
                                      String dimension, BlockPos pos) {
        if (!ready(server) || !validCaller(server, player) || dimension == null || pos == null) return null;
        for (ServerLevel level : server.getAllLevels()) {
            if (!level.dimension().identifier().toString().equals(dimension)) continue;
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !(chunk.getBlockEntity(pos) instanceof ScreenBlockEntity display)) return null;
            String key = display.contentKey();
            var visible = control().status(key, actor(player));
            if (visible == null) return null;
            return new DisplayInfo(dimension, pos.immutable(), key, display.getDisplayId(),
                    visible.image(), display.getScreenWidth(), display.getScreenHeight(),
                    display.isLocalImageOverride());
        }
        return null;
    }
}
