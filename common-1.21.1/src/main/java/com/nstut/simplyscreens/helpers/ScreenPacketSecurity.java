package com.nstut.simplyscreens.helpers;
import com.nstut.simplyscreens.ScreenNetworkService.Permission;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
public final class ScreenPacketSecurity {
    private ScreenPacketSecurity() { }
    public static boolean canModify(ServerPlayer player, BlockPos pos) { return can(player, pos, Permission.CONTROL); }
    public static boolean canEdit(ServerPlayer player, BlockPos pos) { return can(player, pos, Permission.EDIT); }
    public static boolean canManage(ServerPlayer player, BlockPos pos) { return can(player, pos, Permission.MANAGE); }
    public static ScreenBlockEntity nearby(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null) return null;
        ServerLevel level = player.serverLevel();
        if (level.getServer().getPlayerList().getPlayer(player.getUUID()) != player || !level.hasChunkAt(pos)
                || !player.mayInteract(level, pos) || !inReach(player, level, pos)) return null;
        return level.getBlockEntity(pos) instanceof ScreenBlockEntity tile ? tile.getAnchorEntity() : null;
    }
    private static boolean inReach(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (!dev.architectury.platform.Platform.isModLoaded("sable"))
            return player.distanceToSqr(pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5) <= 64;
        var world = logicalPosition(dev.ryanhcode.sable.companion.SableCompanion.INSTANCE, level, pos);
        return world != null && player.distanceToSqr(world.x, world.y, world.z) <= 64;
    }

    // Keep packet coordinates in plot space. Only the reach check uses the server's current world pose.
    static net.minecraft.world.phys.Vec3 logicalPosition(dev.ryanhcode.sable.companion.SableCompanion sable,
                                                         ServerLevel level, BlockPos pos) {
        var local = net.minecraft.world.phys.Vec3.atCenterOf(pos);
        var body = sable.getContaining(level, pos);
        if (body != null) return body.logicalPose().transformPosition(local);
        return sable.isInPlotGrid(level, pos) ? null : local;
    }

    private static boolean can(ServerPlayer player, BlockPos pos, Permission permission) {
        ScreenBlockEntity anchor = nearby(player, pos);
        return anchor != null && ScreenAccessService.allowed(player, anchor, permission);
    }
}
