package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.ScreenNetworkService.Permission;
import com.nstut.simplyscreens.ScreenPlayerInput;
import com.nstut.simplyscreens.api.ScreenApi;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.network.*;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import java.io.IOException;

/** The access handler resolves the nearby anchor. No command dispatcher or client-supplied actor. */
final class DisplayToolService {
    private static final Map<ServerPlayer, long[]> windows = new WeakHashMap<>();

    static void handle(ServerPlayer player, ScreenBlockEntity tile, ScreenAccessC2SPacket packet) {
        if (player == null || player.level().getServer() == null) return;
        long now = System.nanoTime();
        long[] limit = windows.computeIfAbsent(player, ignored -> new long[]{now, 0});
        if (now - limit[0] >= 1000000000L) { limit[0] = now; limit[1] = 0; }
        if (++limit[1] > 12) return;
        DisplayToolView result = new DisplayToolView();
        try {
            if (tile == null || !tile.accessKey().equals(packet.key)) result.error = "nearby";
            else run(player, tile, packet.action.substring(6), packet.value, result);
        } catch (IOException | IllegalArgumentException invalid) {
            result.error = "invalid";
        }
        result.request = packet.requestId;
        String response = result.encode();
        if (response.length() > 8192) {
            result = new DisplayToolView();
            result.request = packet.requestId;
            result.error = "limit";
            response = result.encode();
        }
        PacketRegistries.sendToPlayer(player, new ScreenAccessS2CPacket(packet.pos, response));
    }

    private static void run(ServerPlayer player, ScreenBlockEntity tile, String action, String raw,
                            DisplayToolView view) throws IOException {
        UUID owner = player.getUUID();
        var server = player.level().getServer();
        String key = tile.accessKey();
        if ("organize".equals(action)) {
            String[] parts = DisplayToolView.arguments(raw, 3);
            if (!"category".equals(parts[0]) && !"tags".equals(parts[0])) throw new IllegalArgumentException();
            Set<UUID> ids = new LinkedHashSet<>();
            for (String id : parts[2].split(",")) ids.add(UUID.fromString(id));
            if (ids.isEmpty() || ids.size() > 16) throw new IllegalArgumentException();
            int changed = 0;
            for (UUID id : ids) if (ServerImageManager.editMetadata(server, player, id, parts[0], parts[1])) changed++;
            view.status = changed + "/" + ids.size();
            return;
        }
        if ("program".equals(action)) {
            if (!key.startsWith("network/") || ScreenApi.programStatus(player, key) == null) {
                view.error = "network";
                return;
            }
            if (!raw.isEmpty() && !ScreenApi.program(player, key, raw)) {
                view.error = "badSchedule";
                return;
            }
            view.program = ScreenApi.programSettings(player, key);
            view.status = ScreenApi.programStatus(player, key);
            return;
        }
        if ("access".equals(action) || "refresh".equals(action)) {
            String[] args = DisplayToolView.arguments(raw, 5);
            UUID id = UUID.fromString(args[0]);
            ImageMetadata item = ServerImageManager.getImageMetadata(server, id);
            if (item == null || !owner.toString().equals(item.getOwnerUUID())) {
                view.error = "owner";
                return;
            }
            if ("refresh".equals(action)) {
                view.still = RefreshImage.supported(item.getExtension());
                if (!args[1].isEmpty()) {
                    String value = "off".equals(args[1]) ? "off" : args[2] + " " + args[3];
                    if (args[3].length() > 1024 || !RefreshRuntime.configure(server, player, id, value)) {
                        view.error = "source";
                        return;
                    }
                }
                RefreshRuntime.describe(owner, id, view);
                return;
            }
            String group = args[4];
            if (!group.isEmpty() && !group.matches("[a-zA-Z0-9_-]{1,24}")) throw new IllegalArgumentException();
            if (!args[1].isEmpty()) {
                String recipient = args[2];
                if (!recipient.startsWith("@") && !"private".equals(recipient) && !"public".equals(recipient)) {
                    UUID resolved = ScreenPlayerInput.resolve(recipient, name -> {
                        var online = server.getPlayerList().getPlayerByName(name);
                        return online == null ? null : online.getUUID();
                    });
                    if (resolved == null) { view.error = "badPlayer"; return; }
                    recipient = resolved.toString();
                }
                if ("add".equals(args[1]) || "remove".equals(args[1])) {
                    ServerImageManager.group(server, owner, group, args[1] + " " + recipient);
                } else if (!("share".equals(args[1]) || "revoke".equals(args[1]))
                        || !ServerImageManager.editMetadata(server, player, id, args[1], recipient)) {
                    view.error = "recipients";
                    return;
                }
                item = ServerImageManager.getImageMetadata(server, id);
                if (item == null) throw new IllegalArgumentException();
            }
            view.shared = item.readable(null);
            view.grants = item.grants();
            view.names = DisplayLibrary.get().names(owner, true);
            if (!group.isEmpty()) view.members = DisplayLibrary.get().members(owner, group);
            view.players = server.getPlayerList().getPlayers().stream().filter(p -> p != player).limit(48)
                    .map(p -> p.getUUID() + " " + p.getName().getString()).toArray(String[]::new);
            return;
        }
        if (!ScreenAccessService.allowed(player, tile, Permission.CONTROL)) { view.error = "denied"; return; }
        if ("layers".equals(action)) {
            DisplayLayout old = current(tile);
            if (!raw.isEmpty()) {
                String[] fields = DisplayToolView.arguments(raw, 5);
                if (!fields[0].equals(fingerprint(tile, old))) { view.error = "stale"; return; }
                DisplayLayout next = old.field("title", fields[1]).field("status", fields[2])
                        .field("panel", fields[3]).withOverlay(fields[4]);
                if (!tile.configureLayout(next)) { view.error = "badLayer"; return; }
            }
            view.layout = current(tile).cacheKey();
            view.token = fingerprint(tile, current(tile));
            return;
        }
        DisplayLibrary library = DisplayLibrary.get();
        String[] parts = DisplayToolView.arguments(raw, 2);
        String name = parts[0];
        switch (action) {
            case "list": break;
            case "save":
            case "overwrite": library.save(owner, name, current(tile), "overwrite".equals(action)); break;
            case "rename": library.rename(owner, name, parts[1]); break;
            case "delete": library.rename(owner, name, null); break;
            case "preview":
            case "apply":
                DisplayLayout layout = library.template(owner, name);
                String token = DisplayToolView.confirmation(owner, tile.getDisplayId(), name, current(tile), layout);
                if ("preview".equals(action)) {
                    view.token = token;
                    view.layout = layout.cacheKey();
                } else if (!token.equals(parts[1])) view.error = "stale";
                else if (!tile.configureLayout(layout)) view.error = "badLayer";
                break;
            default: throw new IllegalArgumentException();
        }
        view.names = library.names(owner, false);
    }

    private static DisplayLayout current(ScreenBlockEntity tile) {
        if (tile.displayLayout() != null) return tile.displayLayout();
        return tile.isMaintainAspectRatio() ? DisplayLayout.DEFAULT : new DisplayLayout("stretch 100 100 100 50 50", "");
    }

    private static String fingerprint(ScreenBlockEntity tile, DisplayLayout layout) {
        return UUID.nameUUIDFromBytes((tile.getDisplayId() + "\n" + layout.cacheKey())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
}
