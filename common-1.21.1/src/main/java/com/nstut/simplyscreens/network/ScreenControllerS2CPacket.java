package com.nstut.simplyscreens.network;
import com.nstut.simplyscreens.SimplyScreens;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import dev.architectury.networking.NetworkManager;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public final class ScreenControllerS2CPacket implements CustomPacketPayload {
    public static final Type<ScreenControllerS2CPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SimplyScreens.MOD_ID, "screen_controller_s2c"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ScreenControllerS2CPacket> CODEC = StreamCodec.ofMember(ScreenControllerS2CPacket::write, ScreenControllerS2CPacket::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public final BlockPos pos;
    public final String json;
    public ScreenControllerS2CPacket(BlockPos pos, String json) {
        this.pos = pos;
        this.json = json;
    }
    public ScreenControllerS2CPacket(RegistryFriendlyByteBuf buf) {
        pos = buf.readBlockPos();
        json = buf.readUtf(com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeUtf(json, com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public static void handle(ScreenControllerS2CPacket packet, NetworkManager.PacketContext context) { context.queue(() -> { ClientPacketHandler.handleScreenController(packet.pos, packet.json); }); }
}
