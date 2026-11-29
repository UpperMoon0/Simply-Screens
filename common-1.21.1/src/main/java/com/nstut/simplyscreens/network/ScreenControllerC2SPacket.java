package com.nstut.simplyscreens.network;
import com.nstut.simplyscreens.SimplyScreens;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import dev.architectury.networking.NetworkManager;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
public final class ScreenControllerC2SPacket implements CustomPacketPayload {
    public static final Type<ScreenControllerC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SimplyScreens.MOD_ID, "screen_controller_c2s"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ScreenControllerC2SPacket> CODEC = StreamCodec.ofMember(ScreenControllerC2SPacket::write, ScreenControllerC2SPacket::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public final BlockPos pos;
    public final String json;
    public ScreenControllerC2SPacket(BlockPos pos, String json) {
        this.pos = pos;
        this.json = json;
    }
    public ScreenControllerC2SPacket(RegistryFriendlyByteBuf buf) {
        pos = buf.readBlockPos();
        json = buf.readUtf(com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeUtf(json, com.nstut.simplyscreens.control.ControllerWire.LIMIT);
    }
    public static void handle(ScreenControllerC2SPacket packet, NetworkManager.PacketContext context) { context.queue(() -> { com.nstut.simplyscreens.helpers.ScreenControllerRuntime.handle((net.minecraft.server.level.ServerPlayer) context.getPlayer(), packet.pos, packet.json); }); }
}
