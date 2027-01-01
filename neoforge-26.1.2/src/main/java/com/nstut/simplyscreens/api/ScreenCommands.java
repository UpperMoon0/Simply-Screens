package com.nstut.simplyscreens.api;
import com.nstut.simplyscreens.Config;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.nstut.simplyscreens.ScreenNetworkService;
import com.nstut.simplyscreens.ScreenNetworkService.Actor;
import com.nstut.simplyscreens.ScreenRegistry;
import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.helpers.ImageMetadata;
import com.nstut.simplyscreens.helpers.ScreenAccessService;
import com.nstut.simplyscreens.helpers.ScreenPlaylistRuntime;
import com.nstut.simplyscreens.helpers.ServerImageManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Operator-only admin entry point. Every mutation uses the same actor-aware control service. */
public final class ScreenCommands {
    private static final int PAGE_SIZE = 10;
    private ScreenCommands() { }

    private static int imports(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
                               boolean reload, net.minecraft.server.level.ServerPlayer player) {
        if (reload) {
            boolean valid = Config.reloadImports();
            ScreenAccessService.syncImports(ctx.getSource().getServer());
            if (!valid) {
                ctx.getSource().sendFailure(Component.literal("Invalid import settings. " + Config.importSummary()));
                return 0;
            }
        }
        String line = Config.importSummary();
        if (player != null) {
            line += " | " + player.getScoreboardName() + " files=" + ScreenAccessService.canImport(player, false)
                    + " URLs=" + ScreenAccessService.canImport(player, true);
        }
        return success(ctx, line);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("screentemplate")
                .then(Commands.argument("template", StringArgumentType.greedyString()).executes(ScreenCommands::template)));
        dispatcher.register(Commands.literal("screenprogram").then(networkArg()
                .then(Commands.argument("program", StringArgumentType.greedyString()).executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    ServerPlayer player = source.getPlayer();
                    String target = network(ctx);
                    if (target != null && "status".equals(StringArgumentType.getString(ctx, "program"))) {
                        String status = ScreenApi.programStatus(player, target);
                        if (status != null) return success(ctx, status);
                    }
                    if (target != null && ScreenApi.program(player, target, StringArgumentType.getString(ctx, "program")))
                        return success(ctx, "Program updated");
                    source.sendFailure(Component.literal("Check ownership and program arguments."));
                    return 0;
                }))));
        dispatcher.register(Commands.literal("screenstyle")
                .then(Commands.argument("settings", StringArgumentType.greedyString()).executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    ServerPlayer player = source.getPlayer();
                    String[] args = StringArgumentType.getString(ctx, "settings").trim().split(" +", 5);
                    try {
                        if (args.length >= 4 && ScreenApi.configureDisplay(player, new BlockPos(Integer.parseInt(args[0]),
                                Integer.parseInt(args[1]), Integer.parseInt(args[2])), args[3], args.length == 5 ? args[4] : ""))
                            return success(ctx, "Display updated");
                    } catch (NumberFormatException invalid) { /* show usage */ }
                    source.sendFailure(Component.literal("Check display access, range and settings. /screenstyle x y z format cover 100 100 100 50 50"));
                    return 0;
                })));
        dispatcher.register(Commands.literal("screenlibrary")
                .then(Commands.argument("operation", StringArgumentType.greedyString()).executes(ScreenCommands::library)));
        dispatcher.register(Commands.literal("simplyscreens").requires(ScreenCommands::admin)
            .executes(ctx -> success(ctx, "Use /screens imports, list, info, set, clear, play, pause, resume, stop, next, previous, restart, media, display or reconcile."))
            .then(Commands.literal("list").executes(ctx -> list(ctx, 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1, 10000))
                    .executes(ctx -> list(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
            .then(Commands.literal("anchors").then(Commands.argument("filter", StringArgumentType.greedyString()).executes(ScreenCommands::anchors)))
            .then(Commands.literal("imports")
                    .executes(ctx -> imports(ctx, false, null))
                    .then(Commands.literal("reload").executes(ctx -> imports(ctx, true, null)))
                    .then(Commands.literal("check").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                            .executes(ctx -> imports(ctx, false, net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player"))))))
            .then(Commands.literal("health").executes(ctx -> success(ctx, ServerImageManager.health())))
            .then(Commands.literal("bulk").then(Commands.argument("batch", StringArgumentType.greedyString()).executes(ScreenCommands::bulk)))
            .then(Commands.literal("info").then(networkArg().executes(ScreenCommands::info)))
            .then(Commands.literal("status").then(networkArg().executes(ScreenCommands::info)))
            .then(Commands.literal("set").then(networkArg()
                .then(Commands.argument("uuid", StringArgumentType.word()).executes(ScreenCommands::set))))
            .then(Commands.literal("clear").then(networkArg().executes(ctx -> setImage(ctx, null))))
            .then(Commands.literal("play").then(networkArg()
                .then(Commands.argument("owner", StringArgumentType.word())
                    .then(Commands.argument("playlist", StringArgumentType.word())
                        .executes(ScreenCommands::play)))))
            .then(Commands.literal("pause").then(networkArg().executes(ctx -> transport(ctx, "PAUSE"))))
            .then(Commands.literal("resume").then(networkArg().executes(ctx -> transport(ctx, "RESUME"))))
            .then(Commands.literal("stop").then(networkArg().executes(ctx -> transport(ctx, "STOP"))))
            .then(Commands.literal("next").then(networkArg().executes(ctx -> transport(ctx, "NEXT"))))
            .then(Commands.literal("previous").then(networkArg().executes(ctx -> transport(ctx, "PREVIOUS"))))
            .then(Commands.literal("restart").then(networkArg().executes(ctx -> transport(ctx, "RESTART"))))
            .then(Commands.literal("reconcile").then(networkArg().executes(ScreenCommands::reconcile)))
            .then(Commands.literal("media").executes(ctx -> media(ctx, 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1, 10000))
                    .executes(ctx -> media(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
            .then(Commands.literal("display")
                .then(Commands.argument("dimension", net.minecraft.commands.arguments.IdentifierArgument.id())
                    .suggests((ctx, builder) -> {
                        for (var level : ctx.getSource().getServer().getAllLevels())
                            builder.suggest(level.dimension().identifier().toString());
                        return builder.buildFuture();
                    })
                    .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                            .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                .executes(ctx -> display(ctx, false))
                                .then(Commands.literal("confirm-forget").then(Commands.argument("expected", StringArgumentType.word())
                                    .executes(ctx -> display(ctx, true))))))))));
        dispatcher.register(Commands.literal("screens").requires(ScreenCommands::admin)
                .redirect(dispatcher.getRoot().getChild("simplyscreens")));
    }

    private static int template(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        String[] args = StringArgumentType.getString(ctx, "template").trim().split(" +");
        UUID owner = player.getUUID();
        try {
            var library = com.nstut.simplyscreens.helpers.DisplayLibrary.get();
            if (args.length == 1 && "list".equals(args[0])) return success(ctx, library.templates(owner));
            if (args.length == 3 && "rename".equals(args[0])) {
                library.rename(owner, args[1], args[2]);
                return success(ctx, "Template renamed");
            }
            if (args.length == 2 && "delete".equals(args[0])) {
                library.rename(owner, args[1], null);
                return success(ctx, "Template deleted");
            }
            if (args.length < 5 || args.length > 6) throw new IllegalArgumentException();
            BlockPos pos = new BlockPos(Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            ScreenBlockEntity tile = com.nstut.simplyscreens.helpers.ScreenPacketSecurity.nearby(player, pos);
            if (tile == null || !ScreenAccessService.allowed(player, tile, ScreenNetworkService.Permission.EDIT))
                throw new IllegalArgumentException();
            var current = tile.displayLayout();
            if (current == null) current = new com.nstut.simplyscreens.helpers.DisplayLayout(
                    (tile.isMaintainAspectRatio() ? "contain" : "stretch") + " 100 100 100 50 50", "");
            if ("save".equals(args[0])) {
                library.save(owner, args[1], current, args.length == 6 && "overwrite".equals(args[5]));
                return success(ctx, "Template saved");
            }
            var layout = library.template(owner, args[1]);
            String confirmation = com.nstut.simplyscreens.helpers.DisplayToolView.confirmation(
                    owner, tile.getDisplayId(), args[1], current, layout);
            if ("preview".equals(args[0])) {
                success(ctx, "Layout " + layout.spec + ", title " + layout.title + ", caption " + layout.caption
                        + ", panel " + layout.panel + ", status " + layout.status + ", overlay " + layout.overlay);
                return success(ctx, "Overwrite layout only with /screentemplate apply " + args[1] + " "
                        + args[2] + " " + args[3] + " " + args[4] + " " + confirmation);
            }
            if ("apply".equals(args[0]) && args.length == 6 && confirmation.equals(args[5])
                    && tile.configureLayout(layout)) return success(ctx, "Layout applied");
        } catch (java.io.IOException | IllegalArgumentException invalid) { /* Show usage below. */ }
        ctx.getSource().sendFailure(Component.literal("Check name, access and layer. Preview again before applying. "
                + "Use save NAME X Y Z overwrite to replace a saved template."));
        return 0;
    }

    private static int library(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) return 0;
        String[] words = StringArgumentType.getString(ctx, "operation").trim().split(" +", 3);
        try {
            if (words.length == 3 && "group".equals(words[0]))
                return success(ctx, ServerImageManager.group(source.getServer(), player.getUUID(), words[1], words[2]));
            if (words.length == 2 && "access".equals(words[0])) {
                ImageMetadata item = ServerImageManager.getImageMetadata(source.getServer(), UUID.fromString(words[1]));
                if (item != null && player.getUUID().toString().equals(item.getOwnerUUID()))
                    return success(ctx, item.access());
                return 0;
            }
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            source.sendFailure(Component.literal("Check group, player UUID and library limits."));
            return 0;
        }
        if ("find".equals(words[0])) {
            List<ImageMetadata> items = new ArrayList<>(ServerImageManager.getImageListForPlayer(source.getServer(), player.getUUID().toString()));
            String sort = words.length > 1 ? words[1] : "name";
            String query = words.length > 2 ? words[2].toLowerCase(java.util.Locale.ROOT) : "";
            if ("date".equals(sort)) items.sort(Comparator.comparingLong(ImageMetadata::created).reversed());
            else if ("category".equals(sort)) items.sort(Comparator.comparing(ImageMetadata::category));
            else if ("owner".equals(sort)) items.sort(Comparator.comparing(i -> String.valueOf(i.getOwnerUUID())));
            else items.sort(Comparator.comparing(ImageMetadata::getName));
            int count = 0;
            for (ImageMetadata item : items) {
                String line = item.getId() + " " + item.description() + " " + item.getOwnerUUID() + " " + item.source();
                if (line.toLowerCase(java.util.Locale.ROOT).contains(query)) {
                    success(ctx, line);
                    if (++count == 20) break;
                }
            }
            return count;
        }
        if (words.length != 3) return 0;
        if ("refresh".equals(words[0])) {
            try {
                if (com.nstut.simplyscreens.helpers.RefreshRuntime.configure(source.getServer(), player, UUID.fromString(words[1]), words[2]))
                    return success(ctx, "Refresh settings saved");
            } catch (IllegalArgumentException invalid) { /* Report without echoing URLs. */ }
            source.sendFailure(Component.literal("Check ownership, HTTPS source, interval and URL policy."));
            return 0;
        }
        String[] ids = words[1].split(",");
        if (ids.length > 16 || ids.length > 1 && !words[0].startsWith("confirm-")) return 0;
        int changed = 0;
        for (String id : ids) {
            try {
                if (ServerImageManager.editMetadata(source.getServer(), player, UUID.fromString(id),
                        words[0].replaceFirst("^confirm-", ""), words[2])) changed++;
            } catch (IllegalArgumentException invalid) { /* Report aggregate below. */ }
        }
        success(ctx, "Updated " + changed + "/" + ids.length + " owned images. Reopen the gallery to refresh.");
        return changed;
    }

    private static int anchors(CommandContext<CommandSourceStack> ctx) {
        String[] args = StringArgumentType.getString(ctx, "filter").split(" +", 2);
        int page;
        try { page = Integer.parseInt(args[0]); } catch (NumberFormatException invalid) { return 0; }
        if (page < 1 || page > 10000) return 0;
        int found = 0;
        for (var entry : ScreenRegistry.networks().registeredAnchors().entrySet()) {
            UUID id = entry.getValue();
            String key = ScreenRegistry.networks().accessKey(ScreenNetworkService.display(id));
            var state = ScreenRegistry.networks().snapshot(key);
            String line = entry.getKey() + " " + id + " " + key
                    + (ScreenAccessService.loadedAnchor(id) == null ? " offline" : " active")
                    + (state == null ? " STALE" : " owner=" + state.owner() + " media=" + state.image());
            if (args.length > 1 && !line.contains(args[1])) continue;
            if (++found <= (page - 1) * PAGE_SIZE) continue;
            success(ctx, line);
            if (found >= page * PAGE_SIZE) break;
        }
        return found;
    }

    private static int bulk(CommandContext<CommandSourceStack> ctx) {
        String[] words = StringArgumentType.getString(ctx, "batch").trim().split(" +", 3);
        if (words.length < 2) return 0;
        String[] ids = words[1].split(",");
        if (ids.length > 16) return 0;
        Actor actor = acting(ctx.getSource());
        int changed = 0;
        for (String id : ids) {
            try {
                if (words.length == 3 && ("copy".equals(words[0]) || "format".equals(words[0]) || "confirm-relink".equals(words[0]))) {
                    UUID display = UUID.fromString(id);
                    boolean updated = ScreenAccessService.manageDisplay(actor, display, words[0], words[2]);
                    changed += mutation(ctx, id, words[0], updated);
                    if (!updated) success(ctx, "Rejected display " + id);
                    continue;
                }
                String key = ScreenTarget.parse(id);
                if (ScreenRegistry.networks().snapshot(key) == null) throw new IllegalArgumentException();
                boolean ok;
                if ("pause".equals(words[0]) || "resume".equals(words[0])) {
                    ok = ScreenApi.control().transport(actor, key, words[0].toUpperCase(java.util.Locale.ROOT));
                    if (ok) refreshPlayback(key);
                } else if ("play".equals(words[0]) && words.length == 3) {
                    String[] pair = words[2].split(",");
                    if (pair.length != 2) throw new IllegalArgumentException();
                    ok = ScreenApi.control().play(actor, key, UUID.fromString(pair[0]), UUID.fromString(pair[1]),
                            image -> ScreenApi.canUseImage(ctx.getSource().getServer(), actor, image));
                    if (ok) refreshPlayback(key);
                } else {
                    UUID image;
                    if ("confirm-clear".equals(words[0])) image = null;
                    else if ("set".equals(words[0]) && words.length == 3) image = UUID.fromString(words[2]);
                    else throw new IllegalArgumentException();
                    ok = ScreenApi.control().select(actor, key, image,
                            asset -> ScreenApi.canUseImage(ctx.getSource().getServer(), actor, asset));
                    if (ok) ScreenAccessService.refreshLoadedContent(key);
                }
                changed += mutation(ctx, key, words[0], ok);
                if (!ok) success(ctx, "Rejected " + id);
            } catch (IllegalArgumentException invalid) { success(ctx, "Invalid target or arguments for " + id); }
        }
        return changed;
    }

    private static boolean admin(CommandSourceStack source) {
        if (source.getServer() == null) return false;
        return source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    private static Actor acting(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player == null ? new Actor(null, true) : ScreenAccessService.actor(player);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> networkArg() {
        return Commands.argument("network", StringArgumentType.string()).suggests((ctx, builder) -> {
            for (String key : ScreenRegistry.networks().keys())
                builder.suggest(StringArgumentType.escapeIfRequired(key.startsWith("network/") ? key.substring("network/".length()) : key));
            return builder.buildFuture();
        });
    }

    private static String network(CommandContext<CommandSourceStack> ctx) {
        try {
            String key = ScreenTarget.parse(StringArgumentType.getString(ctx, "network"));
            if (ScreenRegistry.networks().snapshot(key) != null) return key;
        } catch (RuntimeException invalid) { /* Empty or invalid identifier. */ }
        ctx.getSource().sendFailure(Component.literal("Unknown Screen ID. Use /screens list."));
        return null;
    }

    private static int success(CommandContext<CommandSourceStack> ctx, String line) {
        ctx.getSource().sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    private static int mutation(CommandContext<CommandSourceStack> ctx, String key, String action, boolean done) {
        if (!done) {
            ctx.getSource().sendFailure(Component.literal("Screen operation rejected. Check the ID, permission, media ownership and current playback state."));
            return 0;
        }
        String report = action + " " + key;
        SimplyScreens.LOGGER.info("Screen admin operation by {}: {}", ctx.getSource().getDisplayName().getString(), report);
        return success(ctx, report);
    }

    private static int list(CommandContext<CommandSourceStack> ctx, int page) {
        var all = ScreenApi.control().list(acting(ctx.getSource()));
        long start = (long) (page - 1) * PAGE_SIZE;
        if (start >= all.size() && !all.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Page out of range; " + all.size() + " registered states."));
            return 0;
        }
        success(ctx, "Screen networks/displays (" + all.size() + " total), page " + page + ":");
        for (int i = (int) start; i < Math.min(all.size(), start + PAGE_SIZE); i++) {
            var s = all.get(i);
            success(ctx, "  " + s.key() + " — " + s.playbackStatus() + ", image=" + s.image());
        }
        return all.size();
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        String key = network(ctx);
        if (key == null) return 0;
        var s = ScreenApi.control().status(key, acting(ctx.getSource()));
        if (s == null) {
            ctx.getSource().sendFailure(Component.literal("Screen state unavailable."));
            return 0;
        }
        return success(ctx, key + "\n  owner=" + s.owner() + ", image=" + s.image()
            + "\n  health=" + (s.image() == null ? "BLANK" :
                    ServerImageManager.getImageMetadata(ctx.getSource().getServer(), s.image()) == null ? "MISSING_ASSET" : "OK")
            + "\n  view=" + s.viewPolicy() + ", control=" + s.controlPolicy()
            + "\n  network revision=" + s.networkRevision() + ", playback=" + s.playbackStatus()
            + "\n  slide=" + s.slideIndex() + ", elapsed=" + s.offsetMillis()
            + "ms, playback revision=" + s.playbackRevision());
    }

    private static int set(CommandContext<CommandSourceStack> ctx) {
        try { return setImage(ctx, UUID.fromString(StringArgumentType.getString(ctx, "uuid"))); }
        catch (IllegalArgumentException invalid) {
            ctx.getSource().sendFailure(Component.literal("Invalid image UUID."));
            return 0;
        }
    }

    private static int setImage(CommandContext<CommandSourceStack> ctx, UUID id) {
        String key = network(ctx);
        if (key == null) return 0;
        Actor actor = acting(ctx.getSource());
        boolean ok = ScreenApi.control().select(actor, key, id,
                image -> ScreenApi.canUseImage(ctx.getSource().getServer(), actor, image));
        if (ok) ScreenAccessService.refreshLoadedContent(key);
        return mutation(ctx, key, id == null ? "Clear image" : "Set image " + id, ok);
    }

    private static int play(CommandContext<CommandSourceStack> ctx) {
        String key = network(ctx);
        if (key == null) return 0;
        UUID owner, playlist;
        try {
            owner = UUID.fromString(StringArgumentType.getString(ctx, "owner"));
            playlist = UUID.fromString(StringArgumentType.getString(ctx, "playlist"));
        } catch (IllegalArgumentException invalid) {
            ctx.getSource().sendFailure(Component.literal("Use UUIDs for owner and playlist."));
            return 0;
        }
        Actor actor = acting(ctx.getSource());
        boolean ok = ScreenApi.control().play(actor, key, owner, playlist,
                image -> ScreenApi.canUseImage(ctx.getSource().getServer(), actor, image));
        if (ok) refreshPlayback(key);
        return mutation(ctx, key, "Play " + playlist, ok);
    }

    private static int transport(CommandContext<CommandSourceStack> ctx, String action) {
        String key = network(ctx);
        if (key == null) return 0;
        boolean ok = ScreenApi.control().transport(acting(ctx.getSource()), key, action);
        if (ok) refreshPlayback(key);
        return mutation(ctx, key, action, ok);
    }

    private static void refreshPlayback(String key) {
        var service = ScreenPlaylistRuntime.service();
        if (service != null) ScreenPlaylistRuntime.reconcile(key);
    }

    private static int reconcile(CommandContext<CommandSourceStack> ctx) {
        String key = network(ctx);
        if (key == null) return 0;
        var service = ScreenPlaylistRuntime.service();
        if (service != null && service.managesContent(key)) refreshPlayback(key);
        else ScreenAccessService.refreshLoadedContent(key);
        return mutation(ctx, key, "Reconcile loaded displays", true);
    }

    private static int media(CommandContext<CommandSourceStack> ctx, int page) {
        List<ImageMetadata> all = new ArrayList<>(ServerImageManager.getImageList(ctx.getSource().getServer()));
        all.sort(Comparator.comparing(ImageMetadata::getName).thenComparing(ImageMetadata::getId));
        long start = (long) (page - 1) * PAGE_SIZE;
        if (start >= all.size() && !all.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Page out of range; " + all.size() + " images."));
            return 0;
        }
        success(ctx, "Stored images (" + all.size() + " total), page " + page + ":");
        for (int i = (int) start; i < Math.min(all.size(), start + PAGE_SIZE); i++) {
            ImageMetadata item = all.get(i);
            success(ctx, "  " + item.getId() + " — " + item.getName() + " (owner " + item.getOwnerUUID() + ")");
        }
        return all.size();
    }

    private static int display(CommandContext<CommandSourceStack> ctx, boolean forget) {
        String dimension = net.minecraft.commands.arguments.IdentifierArgument.getId(ctx, "dimension").toString();
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        for (var level : ctx.getSource().getServer().getAllLevels()) {
            if (!level.dimension().identifier().toString().equals(dimension)) continue;
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) break;
            String anchor = ScreenRegistry.getDimensionId(level) + "/" +
                    com.nstut.simplyscreens.ScreenRegistryHelper.formatPos(pos.getX(), pos.getY(), pos.getZ());
            UUID registered = ScreenRegistry.networks().displayAt(anchor);
            if (forget) {
                if (registered == null || !registered.toString().equals(StringArgumentType.getString(ctx, "expected"))
                        || chunk.getBlockEntity(pos) != null || !chunk.getBlockState(pos).isAir()
                        || !ScreenRegistry.networks().forgetAnchor(anchor, registered)) {
                    ctx.getSource().sendFailure(Component.literal("Recovery refused. Check the display UUID and verify the location is empty."));
                    return 0;
                }
                return success(ctx, "Removed stale location for " + registered + ". Display data and media retained.");
            }
            if (chunk.getBlockEntity(pos) instanceof ScreenBlockEntity screen) {
                String key = screen.contentKey();
                var state = ScreenRegistry.networks().snapshot(key);
                return success(ctx, "Display " + dimension + " " + pos.toShortString()
                    + "\n  key=" + key + ", display=" + screen.getDisplayId()
                    + "\n  image=" + screen.getResolvedImageId() + ", override=" + screen.isLocalImageOverride()
                    + "\n  size=" + screen.getScreenWidth() + "x" + screen.getScreenHeight()
                    + ", owner=" + (state == null ? null : state.owner()));
            }
            if (registered != null) return success(ctx, "STALE_ANCHOR " + registered + " empty=" + chunk.getBlockState(pos).isAir());
            break;
        }
        ctx.getSource().sendFailure(Component.literal("Display absent or chunk unloaded; chunks were not force-loaded."));
        return 0;
    }
}
