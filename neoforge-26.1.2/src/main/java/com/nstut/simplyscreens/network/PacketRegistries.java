package com.nstut.simplyscreens.network;

import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import net.minecraft.server.level.ServerPlayer;

public class PacketRegistries {
    public static void register() {
        NetworkManager.registerReceiver(NetworkManager.c2s(), ImageTransferReceiptC2SPacket.TYPE, ImageTransferReceiptC2SPacket.CODEC, ImageTransferReceiptC2SPacket::handle);
        if (Platform.getEnvironment() == Env.SERVER) registerS2CPayloadTypes();

        NetworkManager.registerReceiver(NetworkManager.c2s(), ScreenAccessC2SPacket.TYPE, ScreenAccessC2SPacket.CODEC, ScreenAccessC2SPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.c2s(), ScreenPlaylistC2SPacket.TYPE, ScreenPlaylistC2SPacket.CODEC, ScreenPlaylistC2SPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.c2s(), ScreenControllerC2SPacket.TYPE, ScreenControllerC2SPacket.CODEC, ScreenControllerC2SPacket::handle);

        // Register client to server packets
        NetworkManager.registerReceiver(NetworkManager.c2s(),
            UpdateScreenSelectedImageC2SPacket.TYPE,
            UpdateScreenSelectedImageC2SPacket.CODEC,
            (packet, context) -> UpdateScreenSelectedImageC2SPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.c2s(),
            UpdateScreenAspectRatioC2SPacket.TYPE,
            UpdateScreenAspectRatioC2SPacket.CODEC,
            (packet, context) -> UpdateScreenAspectRatioC2SPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.c2s(),
            UpdateScreenIdC2SPacket.TYPE,
            UpdateScreenIdC2SPacket.CODEC,
            (packet, context) -> UpdateScreenIdC2SPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.c2s(),
            DownloadImageFromUrlC2SPacket.TYPE,
            DownloadImageFromUrlC2SPacket.CODEC,
            (packet, context) -> DownloadImageFromUrlC2SPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.c2s(),
            RequestImageDownloadC2SPacket.TYPE,
            RequestImageDownloadC2SPacket.CODEC,
            (packet, context) -> RequestImageDownloadC2SPacket.handle(packet, context));
            
        NetworkManager.registerReceiver(NetworkManager.c2s(),
            RequestImageListC2SPacket.TYPE,
            RequestImageListC2SPacket.CODEC,
            (packet, context) -> RequestImageListC2SPacket.handle(packet, context));
            
        NetworkManager.registerReceiver(NetworkManager.c2s(),
            UploadImageChunkC2SPacket.TYPE,
            UploadImageChunkC2SPacket.CODEC,
            (packet, context) -> UploadImageChunkC2SPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.c2s(),
            RemoveImageC2SPacket.TYPE,
            RemoveImageC2SPacket.CODEC,
            (packet, context) -> RemoveImageC2SPacket.handle(packet, context));
    }

    static void registerS2CPayloadTypes() {
        NetworkManager.registerS2CPayloadType(ImageTransferReceiptS2CPacket.TYPE, ImageTransferReceiptS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ScreenAccessS2CPacket.TYPE, ScreenAccessS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ScreenPlaylistS2CPacket.TYPE, ScreenPlaylistS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ScreenControllerS2CPacket.TYPE, ScreenControllerS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ScreenPrefetchS2CPacket.TYPE, ScreenPrefetchS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(UpdateScreenS2CPacket.TYPE, UpdateScreenS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(UpdateImageListS2CPacket.TYPE, UpdateImageListS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ImageDownloadChunkS2CPacket.TYPE, ImageDownloadChunkS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(InvalidateImageS2CPacket.TYPE, InvalidateImageS2CPacket.CODEC);
        NetworkManager.registerS2CPayloadType(ServerConfigSyncS2CPacket.TYPE, ServerConfigSyncS2CPacket.CODEC);
    }
    
    public static void registerS2CPackets() {
        NetworkManager.registerReceiver(NetworkManager.s2c(), ImageTransferReceiptS2CPacket.TYPE, ImageTransferReceiptS2CPacket.CODEC, ImageTransferReceiptS2CPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.s2c(), ScreenAccessS2CPacket.TYPE, ScreenAccessS2CPacket.CODEC, ScreenAccessS2CPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.s2c(), ScreenPlaylistS2CPacket.TYPE, ScreenPlaylistS2CPacket.CODEC, ScreenPlaylistS2CPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.s2c(), ScreenControllerS2CPacket.TYPE, ScreenControllerS2CPacket.CODEC, ScreenControllerS2CPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.s2c(), ScreenPrefetchS2CPacket.TYPE, ScreenPrefetchS2CPacket.CODEC, ScreenPrefetchS2CPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.s2c(),
            UpdateScreenS2CPacket.TYPE,
            UpdateScreenS2CPacket.CODEC,
            (packet, context) -> UpdateScreenS2CPacket.handle(packet, context));
            
        NetworkManager.registerReceiver(NetworkManager.s2c(),
            UpdateImageListS2CPacket.TYPE,
            UpdateImageListS2CPacket.CODEC,
            (packet, context) -> UpdateImageListS2CPacket.handle(packet, context));
            
        NetworkManager.registerReceiver(NetworkManager.s2c(),
            ImageDownloadChunkS2CPacket.TYPE,
            ImageDownloadChunkS2CPacket.CODEC,
            (packet, context) -> ImageDownloadChunkS2CPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.s2c(),
            InvalidateImageS2CPacket.TYPE,
            InvalidateImageS2CPacket.CODEC,
            (packet, context) -> InvalidateImageS2CPacket.handle(packet, context));

        NetworkManager.registerReceiver(NetworkManager.s2c(),
            ServerConfigSyncS2CPacket.TYPE,
            ServerConfigSyncS2CPacket.CODEC,
            (packet, context) -> ServerConfigSyncS2CPacket.handle(packet, context));
    }
    
    public static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void sendToPlayer(ServerPlayer player, T message) {
        NetworkManager.sendToPlayer(player, message);
    }
    
    public static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void sendToPlayers(Iterable<ServerPlayer> players, T message) {
        for (ServerPlayer player : players) {
            sendToPlayer(player, message);
        }
    }
    
    public static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void sendToServer(T message) {
        NetworkManager.sendToServer(message);
    }
}
