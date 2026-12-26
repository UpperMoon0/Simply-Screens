package com.nstut.simplyscreens.network;

import net.minecraft.network.chat.Component;
import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.helpers.ServerImageManager;
import dev.architectury.networking.NetworkManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Supplier;

public class RequestImageListC2SPacket {
    public static final ResourceLocation ID = new ResourceLocation(SimplyScreens.MOD_ID, "request_image_list");

    private java.util.UUID image;
    private String field, value;

    public RequestImageListC2SPacket(java.util.UUID image, String field, String value) {
        this.image = image;
        this.field = field;
        this.value = value;
    }

    public RequestImageListC2SPacket() {
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(image != null);
        if (image != null) {
            buf.writeUUID(image);
            buf.writeUtf(field, 12);
            buf.writeUtf(value, 64);
        }
    }

    public static RequestImageListC2SPacket read(FriendlyByteBuf buf) {
        return buf.readBoolean() ? new RequestImageListC2SPacket(buf.readUUID(), buf.readUtf(12), buf.readUtf(64))
                : new RequestImageListC2SPacket();
    }

    public static void apply(RequestImageListC2SPacket msg, Supplier<NetworkManager.PacketContext> context) {
        ServerPlayer player = (ServerPlayer) context.get().getPlayer();
        context.get().queue(() -> {
            if (player == null) return;
            var server = player.level().getServer();
            if (server == null || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
            if (msg.image != null) {
                if (!ServerImageManager.editMetadata(server, player, msg.image, msg.field, msg.value))
                    player.displayClientMessage(Component.translatable("gui.simplyscreens.edit.denied"), false);
            }
            var imageList = ServerImageManager.getImageListForPlayer(player.getServer(), player.getUUID().toString());
            PacketRegistries.sendToPlayer(player, new UpdateImageListS2CPacket(imageList));
        });
    }
}