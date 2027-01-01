package com.nstut.simplyscreens.neoforge;

import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.blocks.entities.BlockEntityRegistries;
import com.nstut.simplyscreens.client.renderers.ScreenBlockEntityRenderer;
import com.nstut.simplyscreens.client.renderers.ScreenColorRestore;
import com.nstut.simplyscreens.helpers.ClientImageManager;
import com.nstut.simplyscreens.client.ClientServerConfig;
import com.nstut.simplyscreens.client.testing.UiSmokeTest;
import com.nstut.simplyscreens.network.PacketRegistries;
import com.nstut.simplyscreens.testing.LiveJoinTestProtocol;
import dev.architectury.event.events.client.ClientTickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

@Mod(value = SimplyScreens.MOD_ID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = SimplyScreens.MOD_ID, value = Dist.CLIENT)
public final class SimplyScreensClient {
    public SimplyScreensClient(ModContainer container) {
    }

    @SubscribeEvent
    public static void registerDashboard(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        var key = new net.minecraft.client.KeyMapping("key.simplyscreens.dashboard", 75, net.minecraft.client.KeyMapping.Category.MISC);
        event.register(key);
        ClientImageManager.dashboardKey = key::consumeClick;
    }

    @SubscribeEvent
    public static void registerPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(ScreenColorRestore.PIPELINE);
    }

    @SubscribeEvent
    public static void clientSetup(FMLClientSetupEvent event) {
        ClientTickEvent.CLIENT_POST.register(SimplyScreensClient::onClientTick);
        LiveJoinTestProtocol.startProbe();
        event.enqueueWork(() -> {
            ClientImageManager.initialize();
            BlockEntityRenderers.register(BlockEntityRegistries.SCREEN.get(), ScreenBlockEntityRenderer::new);
            PacketRegistries.registerS2CPackets();
            NeoForge.EVENT_BUS.addListener(SimplyScreensClient::clientDisconnect);
            NeoForge.EVENT_BUS.addListener(SimplyScreensClient::levelUnload);
            NeoForge.EVENT_BUS.addListener(SimplyScreensClient::renderLevelAfterSky);
        });
    }

    private static void onClientTick(Minecraft client) {
        if (Boolean.getBoolean("simplyscreens.personalSettingsTest")) { com.nstut.simplyscreens.client.testing.PersonalSettingsProbe.tick(client); return; }
        if (client.player == null || client.level == null) return;
        if (LiveJoinTestProtocol.isEnabled() && !UiSmokeTest.tick(client)) return;
        LiveJoinTestProtocol.markCompleted();
        finishLiveJoinTest(client);
    }

    private static void finishLiveJoinTest(Minecraft client) {
        if (LiveJoinTestProtocol.isEnabled()
                && LiveJoinTestProtocol.passed()
                && LiveJoinTestProtocol.markReported()) {
            SimplyScreens.LOGGER.info(LiveJoinTestProtocol.PASS_MARKER);
            LiveJoinTestProtocol.stopClient(client::stop);
        }
    }

    private static void renderLevelAfterSky(RenderLevelStageEvent.AfterSky event) {
        ScreenBlockEntityRenderer.beginRenderFrame();
    }

    private static void levelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel clientLevel) {
            ScreenBlockEntityRenderer.clearLevel(clientLevel);
        }
    }

    private static void clientDisconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        ScreenBlockEntityRenderer.clearCaches();
        ClientImageManager.clearCache();
        ClientServerConfig.reset();
    }
}
