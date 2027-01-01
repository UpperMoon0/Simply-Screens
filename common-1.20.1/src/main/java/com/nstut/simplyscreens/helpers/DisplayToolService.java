package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.ScreenNetworkService.Permission;
import com.nstut.simplyscreens.ScreenPlayerInput;
import com.nstut.simplyscreens.ScreenRegistry;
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
            String action = packet.action.substring(6);
            if (action.startsWith("remote.")) {
                action = action.substring(7);
                if (Set.of("desk", "list", "rename", "delete", "access", "groups", "organize", "refresh").contains(action)
                        || "program".equals(action) && target(player, packet.key))
                    run(player, null, packet.key, action, packet.value, result);
                else result.error = "denied";
            } else if (tile == null || !tile.accessKey().equals(packet.key)) result.error = "nearby";
            else run(player, tile, packet.key, action, packet.value, result);
        } catch (IOException | IllegalArgumentException invalid) {
            result.error = "invalid";
        }
        result.request = packet.requestId;
        String response = result.encode();
        if (response.length() > 32767) {
            result = new DisplayToolView();
            result.request = packet.requestId;
            result.error = "limit";
            response = result.encode();
        }
        PacketRegistries.sendToPlayer(player, new ScreenAccessS2CPacket(packet.pos, response));
    }

    static boolean target(ServerPlayer player, String key) {
        var networks = ScreenRegistry.networks();
        var state = networks.snapshot(key);
        if (state == null || !key.equals(networks.accessKey(key))) return false;
        UUID id = player.getUUID();
        if (id.equals(state.owner()) || state.trusted().contains(id) || state.roles().containsKey(id.toString())) return true;
        for (String subject : state.roles().keySet()) if (subject.startsWith("@") && state.owner() != null
                && DisplayLibrary.includes(state.owner().toString(), subject, id.toString())) return true;
        return false;
    }

    private static void run(ServerPlayer player, ScreenBlockEntity tile, String key, String action, String raw,
                            DisplayToolView view) throws IOException {
        UUID owner = player.getUUID();
        var server = player.level().getServer();
        if ("desk".equals(action) || "program".equals(action)) {
            var library = ScreenPlaylistRuntime.service();
            if (library != null) view.playlists = library.library(owner).playlists().stream()
                    .map(p -> p.id() + " " + p.name()).toArray(count -> new String[count]);
        }
        if ("desk".equals(action)) {
            var networks = ScreenRegistry.networks();
            String[] fields = DisplayToolView.arguments(raw, 2);
            String op = fields[0], value = fields[1];
            if (!op.isEmpty()) {
                if (!target(player, key)) { view.error = "denied"; return; }
                boolean ok = switch (op) {
                    case "select" -> value.startsWith("playlist/")
                            ? ScreenApi.play(server, player, key, owner, UUID.fromString(value.substring(9)))
                            : ScreenApi.selectImage(server, player, key, "blank".equals(value) ? null : UUID.fromString(value));
                    case "PAUSE", "RESUME", "NEXT", "PREVIOUS", "RESTART", "STOP" -> ScreenApi.transport(server, player, key, op);
                    default -> false;
                };
                if (!ok) { view.error = "denied"; return; }
            }
            var locations = new HashMap<String, String>();
            networks.registeredAnchors().forEach((pos, id) -> locations.putIfAbsent("display/" + id, pos));
            view.targets = networks.keys().stream().filter(k -> target(player, k))
                    .filter(k -> k.startsWith("network/") || locations.containsKey(k))
                    .sorted(Comparator.comparing((String k) -> !k.startsWith("network/")).thenComparing(k -> k))
                    .map(k -> k + "\n" + locations.getOrDefault(k, "")).toArray(count -> new String[count]);
            if (target(player, key)) {
                view.target = key;
                var status = ScreenApi.status(server, player, key);
                if (status != null) {
                    view.control = status.canControl();
                    view.status = status.playbackStatus().name();
                    view.layout = status.image() == null ? "" : status.image().toString();
                }
                view.schedule = key.startsWith("network/") && ScreenApi.programStatus(player, key) != null;
            }
            return;
        }
        if ("organize".equals(action)) {
            String[] parts = DisplayToolView.arguments(raw, 3);
            if (!Set.of("category", "tags", "name", "share", "revoke", "visibility").contains(parts[0])) throw new IllegalArgumentException();
            Set<UUID> ids = new LinkedHashSet<>();
            for (String id : parts[2].split(",")) ids.add(UUID.fromString(id));
            if (ids.isEmpty() || ids.size() > 16) throw new IllegalArgumentException();
            if ("visibility".equals(parts[0])) {
                if (!Set.of("public", "private").contains(parts[1])) throw new IllegalArgumentException();
                parts[0] = "share";
            } else if (Set.of("share", "revoke").contains(parts[0]) && !parts[1].startsWith("@")) {
                UUID resolved = ScreenPlayerInput.resolve(parts[1], name -> {
                    var online = server.getPlayerList().getPlayerByName(name);
                    return online == null ? TeamDirectory.lookup(name) : online.getUUID();
                });
                if (resolved == null) { view.error = "badPlayer"; return; }
                parts[1] = resolved.toString();
            }
            int changed = 0;
            for (UUID id : ids) if (ServerImageManager.editMetadata(server, player, id, parts[0], parts[1])) changed++;
            view.status = changed + "/" + ids.size();
            view.names = DisplayLibrary.get().names(owner, true);
            view.players = server.getPlayerList().getPlayers().stream().limit(100)
                    .map(online -> online.getUUID() + " " + online.getName().getString()).toArray(count -> new String[count]);
            return;
        }
        if ("program".equals(action)) {
            if (!key.startsWith("network/") || ScreenApi.programStatus(player, key) == null) {
                view.error = "network";
                return;
            }
            if (!raw.isEmpty()) {
                String[] change = DisplayToolView.arguments(raw, 2);
                if (!ScreenApi.programToken(key).equals(change[0])) view.error = "scheduleChanged";
                else if (!ScreenApi.program(player, key, change[1])) {
                    view.error = "badSchedule";
                    return;
                }
            }
            view.token = ScreenApi.programToken(key);
            view.otherAuthor = ScreenApi.otherAuthor(player, key);
            view.program = ScreenApi.programSettings(player, key);
            view.status = ScreenApi.programStatus(player, key);
            return;
        }
        if ("access".equals(action) || "groups".equals(action) || "refresh".equals(action)) {
            String[] args = DisplayToolView.arguments(raw, 5);
            boolean groups = "groups".equals(action);
            UUID id = groups ? null : UUID.fromString(args[0]);
            ImageMetadata item = groups ? null : ServerImageManager.getImageMetadata(server, id);
            if (!groups && (item == null || !owner.toString().equals(item.getOwnerUUID()))) {
                view.error = "owner";
                return;
            }
            if ("refresh".equals(action)) {
                view.still = RefreshImage.supported(item.getExtension());
                if ("now".equals(args[1])) {
                    if (!RefreshRuntime.requestNow(server, owner, id)) { view.error = "waitRefresh"; return; }
                } else if (!args[1].isEmpty()) {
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
            var teams = new ArrayList<String>();
            if (player.getTeam() != null) teams.add("Minecraft/" + player.getTeam().getName());
            String party = TeamDirectory.partyId(owner);
            if (!party.isEmpty()) {
                teams.add(party);
                view.partyName = FtbParties.name(party);
            }
            view.teams = teams.toArray(String[]::new);
            if ("bind".equals(args[1]) && groups && teams.contains(args[2])) {
                DisplayLibrary.get().bind(owner, group, args[2]);
            } else if ("unlink".equals(args[1]) && groups) {
                DisplayLibrary.get().unlink(owner, group, args[2]);
            } else if (!args[1].isEmpty()) {
                String recipient = args[2];
                if ("visibility".equals(args[1])) {
                    if (!Set.of("public", "private").contains(recipient)) throw new IllegalArgumentException();
                    args[1] = "share";
                } else if (!recipient.startsWith("@")) {
                    UUID resolved = ScreenPlayerInput.resolve(recipient, name -> {
                        var online = server.getPlayerList().getPlayerByName(name);
                        return online == null ? TeamDirectory.lookup(name) : online.getUUID();
                    });
                    if (resolved == null) { view.error = "badPlayer"; return; }
                    recipient = resolved.toString();
                }
                if ("add".equals(args[1]) || "remove".equals(args[1])) {
                    ServerImageManager.group(server, owner, group, args[1] + " " + recipient);
                } else if (groups || !("share".equals(args[1]) || "revoke".equals(args[1]))
                        || !ServerImageManager.editMetadata(server, player, id, args[1], recipient)) {
                    view.error = "recipients";
                    return;
                }
                if (!groups) item = ServerImageManager.getImageMetadata(server, id);
            }
            if (!groups) {
                if (item == null) throw new IllegalArgumentException();
                view.shared = item.readable(null);
                view.grants = item.grants();
                Set<String> effective = new TreeSet<>();
                for (String grant : view.grants) {
                    if (grant.startsWith("@")) effective.addAll(Arrays.asList(DisplayLibrary.get().members(owner, grant.substring(1))));
                    else effective.add(grant);
                }
                view.effective = effective.toArray(String[]::new);
            }
            view.names = DisplayLibrary.get().names(owner, true);
            if (!group.isEmpty() && groups) {
                view.members = DisplayLibrary.get().members(owner, group);
                view.team = DisplayLibrary.get().team(owner, group);
                view.linkedName = FtbParties.name(view.team);
            }
            var known = new LinkedHashSet<String>();
            for (String idText : view.members) known.add(idText);
            for (String idText : view.effective) known.add(idText);
            for (var online : server.getPlayerList().getPlayers()) known.add(online.getUUID().toString());
            view.players = known.stream().map(k -> {
                UUID who = UUID.fromString(k);
                String name = TeamDirectory.name(who);
                return k.equals(name) ? "" : k + " " + name;
            }).filter(name -> !name.isEmpty()).limit(100).toArray(count -> new String[count]);
            return;
        }
        if (Set.of("list", "rename", "delete").contains(action)) {
            var library = DisplayLibrary.get();
            String[] parts = DisplayToolView.arguments(raw, 2);
            if (!"list".equals(action)) library.rename(owner, parts[0], "rename".equals(action) ? parts[1] : null);
            view.names = library.names(owner, false);
            view.control = tile != null && ScreenAccessService.allowed(player, tile, Permission.EDIT);
            return;
        }
        if (tile == null || !ScreenAccessService.allowed(player, tile, Permission.EDIT)) { view.error = "denied"; return; }
        view.control = true;
        if ("reset".equals(action)) {
            if (!tile.configureLayout(null)) view.error = "stale";
            return;
        }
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
            case "save":
            case "overwrite": library.save(owner, name, current(tile), "overwrite".equals(action)); break;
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
