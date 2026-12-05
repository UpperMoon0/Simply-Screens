package com.nstut.simplyscreens.blocks.entities;

import com.nstut.simplyscreens.api.ScreenApi;
import com.nstut.simplyscreens.control.ControllerConfig;
import com.nstut.simplyscreens.control.ControllerSignal;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControllerEligibilityTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }
    @Test void idlePulseRevalidatesPermissionAndMissingTargetWithoutReplaying() {
        var server=mock(MinecraftServer.class);
        var level=mock(ServerLevel.class);
        var chunks=mock(ServerChunkCache.class);
        var chunk=mock(LevelChunk.class);
        var controller=mock(ScreenControllerBlockEntity.class,CALLS_REAL_METHODS);
        var pos=new BlockPos(0,64,0);
        var actor=UUID.randomUUID();
        var config=new ControllerConfig("network/demo",ControllerSignal.Action.NEXT,"");
        doReturn(level).when(controller).getLevel();
        doReturn(pos).when(controller).getBlockPos();
        doReturn(false).when(controller).isRemoved();
        doReturn(config).when(controller).config();
        doReturn(actor).when(controller).actor();
        when(level.getServer()).thenReturn(server);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(0,0)).thenReturn(chunk);
        when(chunk.getBlockEntity(pos)).thenReturn(controller);
        ControllerCoordinator.reset();
        try(var api=mockStatic(ScreenApi.class)) {
            ControllerCoordinator.register(controller);
            api.when(()->ScreenApi.controllerAllowed(server,actor,config.target())).thenReturn(true,false,true,false,true);
            for(String expected:new String[]{"ready","denied_or_missing","ready","denied_or_missing","ready"}) {
                ControllerCoordinator.flush(server);
                assertEquals(expected,controller.status());
            }
            api.verify(()->ScreenApi.controllerAction(any(),any(),any(),anyInt()),never());
        } finally { ControllerCoordinator.reset(); }
    }
}
