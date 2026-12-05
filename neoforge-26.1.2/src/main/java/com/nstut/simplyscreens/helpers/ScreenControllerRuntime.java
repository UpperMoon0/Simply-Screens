package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.blocks.entities.ScreenControllerBlockEntity;
import com.nstut.simplyscreens.control.ControllerWire;
import com.nstut.simplyscreens.network.PacketRegistries;
import com.nstut.simplyscreens.network.ScreenControllerS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ScreenControllerRuntime {
    private static final Map<UUID, long[]> BUDGET = new HashMap<>();
    private ScreenControllerRuntime() {}
    public static void reset() { BUDGET.clear(); }
    private static boolean budget(ServerPlayer player) {
        long second = System.nanoTime() / 1_000_000_000L;
        if (BUDGET.size() > 256) BUDGET.keySet().removeIf(id -> player.level().getServer().getPlayerList().getPlayer(id) == null);
        long[] count = BUDGET.computeIfAbsent(player.getUUID(), id -> new long[]{second,0});
        if (count[0] != second) { count[0] = second; count[1] = 0; }
        return ++count[1] <= 8;
    }
    public static void handle(ServerPlayer player, BlockPos pos, String json) {
        if (player == null || !budget(player)) return;
        var level = (net.minecraft.server.level.ServerLevel) player.level();
        if (level.getServer().getPlayerList().getPlayer(player.getUUID()) != player || !level.hasChunkAt(pos)
                || !player.mayInteract(level, pos)
                || player.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)>64
                || !(level.getBlockEntity(pos) instanceof ScreenControllerBlockEntity controller)) return;
        try {
            var request = ControllerWire.Request.parse(json);
            var response = controller.request(player, request);
            PacketRegistries.sendToPlayer(player, new ScreenControllerS2CPacket(pos, response.json()));
        } catch (RuntimeException invalid) { /* Invalid or stale inputs never mutate other controllers. */ }
    }
}
