package com.nstut.simplyscreens.helpers;
import com.nstut.simplyscreens.*;
import com.nstut.simplyscreens.ScreenNetworkService.*;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
/** Actor-aware entry point for player and future automation adapters. Server thread only. */
public final class ScreenAccessService {
    private static final Map<UUID, Set<ScreenBlockEntity>> MEDIA = new HashMap<>();
    private static final Map<ScreenBlockEntity, UUID> INDEXED = new IdentityHashMap<>();
    private ScreenAccessService() { }
    public static boolean canImport(ServerPlayer player, boolean url) {
        if (player == null || (url ? Config.DISABLE_URL_DOWNLOAD : Config.DISABLE_UPLOAD)) return false;
        ImportPolicy policy = url ? Config.urlImportPolicy : Config.uploadPolicy;
        return policy == ImportPolicy.EVERYONE || policy == ImportPolicy.OPERATORS && actor(player).operator();
    }

    private static final Map<ServerPlayer, java.util.concurrent.atomic.AtomicBoolean> urlGrants = new WeakHashMap<>();

    public static java.util.function.BooleanSupplier urlGrant(ServerPlayer player) {
        java.util.concurrent.atomic.AtomicBoolean grant = urlGrants.computeIfAbsent(player,
                ignored -> new java.util.concurrent.atomic.AtomicBoolean(true));
        return grant::get;
    }

    private static final Map<ServerPlayer, Integer> capabilities = new WeakHashMap<>();
    public static void syncImports(net.minecraft.server.MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            boolean local = canImport(player, false);
            boolean remote = canImport(player, true);
            int flags = (local ? 1 : 0) | (remote ? 2 : 0);
            Integer old = capabilities.put(player, flags);
            if (old != null && old == flags) continue;
            if (!local) ServerImageManager.cancelUploads(player.getUUID());
            if (!remote && urlGrants.containsKey(player)) urlGrants.remove(player).set(false);
            com.nstut.simplyscreens.network.PacketRegistries.sendToPlayer(player,
                    new com.nstut.simplyscreens.network.ServerConfigSyncS2CPacket(!local, !remote, Config.MAX_UPLOAD_SIZE));
        }
    }

    public static Actor actor(ServerPlayer player) { return new Actor(player.getUUID(), player.level().getServer().getPlayerList().isOp(player.nameAndId())); }
    public static State state(ScreenBlockEntity screen) {
        return ScreenRegistry.networks().ensure(screen.accessKey(), screen.getImageId(), null);
    }
    public static boolean allowed(ServerPlayer player, ScreenBlockEntity screen, Permission permission) {
        return ScreenRegistry.networks().allowed(screen.accessKey(), actor(player), permission);
    }
    public static boolean select(ServerPlayer player, ScreenBlockEntity screen, UUID image) {
        if (!allowed(player, screen, Permission.CONTROL) || image != null && !library(player, image)) return false;
        if (screen.isLocalImageOverride()) { ScreenPlaylistRuntime.stop(screen.contentKey()); screen.setImageId(image); return true; }
        State s = state(screen);
        ScreenPlaylistRuntime.stop(screen.contentKey());
        if (!ScreenRegistry.networks().select(screen.accessKey(), actor(player), image, s.revision())) return false;
        screen.setImageId(image);
        return true;
    }
    public static boolean library(ServerPlayer player, UUID image) {
        ImageMetadata metadata = ServerImageManager.getImageMetadata(player.level().getServer(), image);
        return metadata != null && (actor(player).operator() || metadata.readable(player.getUUID().toString()));
    }
    public static boolean relink(ServerPlayer player, ScreenBlockEntity anchor, String id) {
        if (!allowed(player, anchor, Permission.MANAGE)) return false;
        if (id.equals(anchor.getScreenId())) return true;
        if (id.isEmpty()) {
            UUID image = anchor.getResolvedImageId();
            ScreenRegistry.detachDisplay(anchor.getDisplayId(), anchor.accessKey(), image);
            anchor.setScreenId("");
            anchor.setImageId(image);
            return true;
        }
        String key = ScreenNetworkService.network(id);
        State target = ScreenRegistry.networks().snapshot(key);
        if (target == null) {
            UUID image = anchor.getImageId();
            if (image != null && !library(player, image)) return false;
            if (!ScreenRegistry.networks().createOwned(key, player.getUUID(), image)) return false;
        } else if (!ScreenRegistry.networks().allowed(key, actor(player), Permission.MANAGE)) return false;
        anchor.setScreenId(id);
        if (!anchor.isLocalImageOverride()) anchor.setImageId(ScreenRegistry.networks().snapshot(key).image());
        return true;
    }
    public static ScreenBlockEntity loadedAnchor(UUID display) {
        for (ScreenBlockEntity tile : INDEXED.keySet())
            if (!tile.isRemoved() && tile.isAnchor() && display.equals(tile.getDisplayId())) return tile;
        return null;
    }

    public static boolean manageDisplay(Actor actor, UUID display, String action, String value) {
        String key = ScreenNetworkService.display(display);
        ScreenNetworkService networks = ScreenRegistry.networks();
        DisplayState saved = networks.displayState(display);
        if (saved == null || !actor.operator() || !networks.allowed(networks.accessKey(key), actor, Permission.MANAGE)) return false;
        if ("confirm-relink".equals(action)) {
            String target = ScreenNetworkService.network(value);
            if (networks.snapshot(target) == null || !networks.allowed(target, actor, Permission.MANAGE)) return false;
            ScreenRegistry.updateDisplay(display, target.substring("network/".length()), false, saved.aspect());
            for (ScreenBlockEntity tile : new ArrayList<>(INDEXED.keySet()))
                if (!tile.isRemoved() && display.equals(tile.getDisplayId())) tile.reloadDisplayLink();
            return true;
        }
        ScreenBlockEntity anchor = loadedAnchor(display);
        if (anchor == null) return false;
        if ("copy".equals(action)) {
            ScreenBlockEntity source = loadedAnchor(UUID.fromString(value));
            return source != null && networks.allowed(source.accessKey(), actor, Permission.MANAGE)
                    && anchor.configureLayout(source.displayLayout());
        }
        if ("format".equals(action)) {
            DisplayLayout old = anchor.displayLayout();
            if (old == null) old = DisplayLayout.DEFAULT;
            return anchor.configureLayout(old.format(value));
        }
        return false;
    }

    public static void refreshMedia(ScreenBlockEntity screen) {
        if (screen.getLevel() == null || screen.getLevel().isClientSide() || screen.isRemoved()) return;
        state(screen);
        UUID next = screen.getResolvedImageId();
        if (INDEXED.containsKey(screen) && Objects.equals(INDEXED.get(screen), next)) return;
        untrack(screen);
        // Blank displays must remain registered so a later selection can reach their loaded children.
        INDEXED.put(screen, next);
        if (next != null) MEDIA.computeIfAbsent(next, ignored -> Collections.newSetFromMap(new IdentityHashMap<>())).add(screen);
    }
    /** Event-driven content reconciliation, including loaded children whose anchor chunk is absent. */
    public static void refreshLoadedContent(String key) {
        for (ScreenBlockEntity screen : new ArrayList<>(INDEXED.keySet())) {
            if (screen.isRemoved() || !(screen.getLevel() instanceof ServerLevel level)) {
                untrack(screen);
                continue;
            }
            var pos = screen.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getBlockEntity(pos) != screen) {
                untrack(screen);
                continue;
            }
            if (key == null || key.equals(screen.contentKey())) screen.refreshAuthoritativeContent();
        }
    }
    /** Refresh only already-loaded tiles when a transient gate changes. */
    public static void refreshControllerOutput(String key) {
        for (ScreenBlockEntity screen : new ArrayList<>(INDEXED.keySet())) {
            if (screen.isRemoved() || !(screen.getLevel() instanceof ServerLevel level)) continue;
            var pos = screen.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && chunk.getBlockEntity(pos) == screen && key.equals(screen.contentKey()))
                screen.refreshControllerOutput();
        }
    }
    public static void clearLevel(net.minecraft.world.level.Level level) {
        for (ScreenBlockEntity screen : new ArrayList<>(INDEXED.keySet())) if (screen.getLevel() == level) untrack(screen);
    }
    public static void untrack(ScreenBlockEntity screen) {
        UUID previous = INDEXED.remove(screen);
        Set<ScreenBlockEntity> refs = MEDIA.get(previous);
        if (refs != null) { refs.remove(screen); if (refs.isEmpty()) MEDIA.remove(previous); }
    }
    public static boolean canReadImage(ServerPlayer player, UUID image) {
        if (player == null || player.level().getServer().getPlayerList().getPlayer(player.getUUID()) != player) return false;
        return canReadImage(player, image, ServerImageManager.getImageMetadata(player.level().getServer(), image));
    }
    /** Recheck live connection/display permissions without reading metadata for every 4 KiB chunk. */
    public static boolean canReadImage(ServerPlayer player, UUID image, ImageMetadata metadata) {
        if (player == null || player.level().getServer().getPlayerList().getPlayer(player.getUUID()) != player) return false;
        if (metadata != null && (actor(player).operator() || metadata.readable(player.getUUID().toString()))) return true;
        Set<ScreenBlockEntity> refs = MEDIA.get(image);
        if (refs == null) refs = Set.of();
        Set<ScreenBlockEntity> candidates = new HashSet<>(refs);
        for (ScreenBlockEntity tile : INDEXED.keySet()) if (ScreenPlaylistRuntime.upcoming(tile.contentKey(), image)) candidates.add(tile);
        for (ScreenBlockEntity tile : candidates) {
            if (tile.isRemoved() || tile.getLevel() != player.level() || !(image.equals(tile.getResolvedImageId()) || ScreenPlaylistRuntime.upcoming(tile.contentKey(), image))) continue;
            ServerLevel level = (ServerLevel) tile.getLevel();
            var pos = tile.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getBlockEntity(pos) != tile) continue;
            if (!level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4), false).contains(player)) continue;
            if (allowed(player, tile, Permission.VIEW)) return true;
        }
        return false;
    }
    /** At most two upcoming images per tracked viewer per batch; no names or library data. */
    public static void prefetch(net.minecraft.server.MinecraftServer server) {
        Map<ServerPlayer, Set<UUID>> sent = new IdentityHashMap<>();
        for (ScreenBlockEntity tile : new ArrayList<>(INDEXED.keySet())) {
            if (tile.isRemoved() || !(tile.getLevel() instanceof ServerLevel level)) continue;
            var pos = tile.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getBlockEntity(pos) != tile || ScreenPlaylistRuntime.service() == null) continue;
            var upcoming = ScreenPlaylistRuntime.service().snapshot(tile.contentKey()).upcomingImages();
            if (upcoming.isEmpty()) continue;
            for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4), false)) {
                if (!allowed(player, tile, Permission.VIEW)) continue;
                Set<UUID> budget = sent.computeIfAbsent(player, ignored -> new HashSet<>());
                List<String> ids = new ArrayList<>();
                for (UUID id : upcoming) {
                    if (budget.size() >= 2 || budget.contains(id)) continue;
                    var path = ServerImageManager.getImageFilePath(server, id);
                    try {
                        if (path == null || !java.nio.file.Files.isRegularFile(path) || java.nio.file.Files.size(path) > 8L * 1024 * 1024) continue;
                    } catch (java.io.IOException missing) { continue; }
                    budget.add(id); ids.add(id.toString());
                }
                if (!ids.isEmpty()) com.nstut.simplyscreens.network.PacketRegistries.sendToPlayer(player,
                        new com.nstut.simplyscreens.network.ScreenPrefetchS2CPacket(pos, String.join(",", ids)));
            }
        }
    }
    public static void access(ServerPlayer player, com.nstut.simplyscreens.network.ScreenAccessC2SPacket packet) {
        ScreenBlockEntity screen = ScreenPacketSecurity.nearby(player, packet.pos);
        if (packet.action.startsWith("TOOLS/")) {
            DisplayToolService.handle(player, screen, packet);
            return;
        }
        if (screen == null) return;
        State current = state(screen);
        boolean changed = false;
        if (!"GET".equals(packet.action) && screen.accessKey().equals(packet.key) && current.revision() == packet.revision) {
            if ("LINK".equals(packet.action)) {
                String normalized = ScreenRegistryHelper.normalizeScreenId(packet.value);
                if (packet.value.isBlank() || !normalized.isEmpty()) changed = relink(player, screen, normalized);
            } else if ("OVERRIDE".equals(packet.action) && allowed(player, screen, Permission.MANAGE) && ("true".equals(packet.value) || "false".equals(packet.value))) {
                screen.useLocalImage(Boolean.parseBoolean(packet.value)); changed = true;
            } else if (java.util.Set.of("TRUST", "UNTRUST", "TRANSFER").contains(packet.action)) {
                if (allowed(player, screen, Permission.MANAGE)) {
                    UUID target = ScreenPlayerInput.resolve(packet.value, name -> {
                        var online = player.level().getServer().getPlayerList().getPlayerByName(name);
                        return online == null ? null : online.getUUID();
                    });
                    if (target != null) {
                        // Discard private future media before ownership can change, including save failures.
                        if ("TRANSFER".equals(packet.action)) ScreenPlaylistRuntime.invalidateAccess(screen.accessKey());
                        changed = ScreenRegistry.networks().access(packet.key, actor(player), packet.revision, packet.action, target.toString());
                    }
                }
            } else changed = "CLAIM".equals(packet.action) ? ScreenRegistry.networks().claim(packet.key, actor(player))
                    : ScreenRegistry.networks().access(packet.key, actor(player), packet.revision, packet.action, packet.value);
        }
        boolean manage = allowed(player, screen, Permission.MANAGE);
        State next = state(screen);
        // Trusted-player UUIDs are management data, not a public roster.
        State safe = manage ? next : new State(next.owner(), Set.of(), next.view(), next.control(),
                null, next.mode(), next.slide(), next.offsetMillis(), next.revision());
        var names = new HashMap<UUID, String>();
        var visiblePlayers = new HashSet<>(safe.trusted());
        if (safe.owner() != null) visiblePlayers.add(safe.owner());
        for (UUID id : visiblePlayers) {
            var online = player.level().getServer().getPlayerList().getPlayer(id);
            if (online != null) names.put(id, online.getName().getString());
        }
        var response = new com.nstut.simplyscreens.ScreenAccessSnapshot(screen.accessKey(), safe, manage,
                "GET".equals(packet.action) || changed, screen.isLocalImageOverride(), names, packet.requestId);
        if ("LINK".equals(packet.action)) {
            // Restore authoritative display state even when the relink was rejected.
            com.nstut.simplyscreens.network.PacketRegistries.sendToPlayer(player,
                    new com.nstut.simplyscreens.network.UpdateScreenS2CPacket(packet.pos, screen.getBlockPos(),
                            screen.getEffectiveImageId(), screen.isMaintainAspectRatio(), screen.getScreenId(),
                            screen.getScreenWidth(), screen.getScreenHeight()));
        }
        com.nstut.simplyscreens.network.PacketRegistries.sendToPlayer(player,
                new com.nstut.simplyscreens.network.ScreenAccessS2CPacket(packet.pos, response.toJson()));
    }
    public static boolean canMerge(ScreenBlockEntity first, ScreenBlockEntity second) {
        State a = state(first), b = state(second);
        return Objects.equals(a.owner(), b.owner()) && a.view() == b.view() && a.control() == b.control() && a.trusted().equals(b.trusted());
    }
}
