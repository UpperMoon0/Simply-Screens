package com.nstut.simplyscreens.network;
import com.nstut.simplyscreens.SimplyScreens;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import dev.architectury.networking.NetworkManager;
import java.util.function.Supplier;
public final class ScreenControllerS2CPacket {
    public final BlockPos pos;
    public final String json;
    public ScreenControllerS2CPacket(BlockPos pos, String json) {
        this.pos = pos;
        this.json = json;
    }
    public ScreenControllerS2CPacket(FriendlyByteBuf buf) {
        pos = buf.readBlockPos();
        json = buf.readUtf(com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeUtf(json, com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public void handle(Supplier<NetworkManager.PacketContext> context) { context.get().queue(() -> { ClientPacketHandler.handleScreenController(this.pos, this.json); }); }
}
