package com.nstut.simplyscreens.network;

import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.helpers.ServerImageManager;
import dev.architectury.networking.NetworkManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

public class RequestImageListC2SPacket implements CustomPacketPayload {
    public static final Type<RequestImageListC2SPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(SimplyScreens.MOD_ID, "request_image_list_c2s"));
    
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestImageListC2SPacket> CODEC = 
            StreamCodec.ofMember(RequestImageListC2SPacket::write, RequestImageListC2SPacket::new);

    private java.util.UUID image;
    private String field, value;

    public RequestImageListC2SPacket(java.util.UUID image, String field, String value) {
        this.image = image;
        this.field = field;
        this.value = value;
    }

    public RequestImageListC2SPacket() {
    }

    public RequestImageListC2SPacket(RegistryFriendlyByteBuf buf) {
        if (buf.readBoolean()) {
            image = buf.readUUID();
            field = buf.readUtf(12);
            value = buf.readUtf(64);
        }
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeBoolean(image != null);
        if (image != null) {
            buf.writeUUID(image);
            buf.writeUtf(field, 12);
            buf.writeUtf(value, 64);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(RequestImageListC2SPacket packet, NetworkManager.PacketContext context) {
        ServerPlayer player = (ServerPlayer) context.getPlayer();
        context.queue(() -> {
            if (player == null) return;
            var server = player.level().getServer();
            if (server == null || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
            if (packet.image != null) {
                if (!ServerImageManager.editMetadata(server, player, packet.image, packet.field, packet.value))
                    player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("gui.simplyscreens.edit.denied"));
            }
            var imageList = ServerImageManager.getImageListForPlayer(player.getServer(), player.getUUID().toString());
            PacketRegistries.sendToPlayer(player, new UpdateImageListS2CPacket(imageList));
        });
    }
}