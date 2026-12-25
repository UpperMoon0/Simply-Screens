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
    @Test void unlinkClearsAuthorizationAndPreviouslyBlankedOutput() throws Exception {
        var server=mock(MinecraftServer.class);
        var level=mock(ServerLevel.class);
        var chunks=mock(ServerChunkCache.class);
        var chunk=mock(LevelChunk.class);
        var player=mock(net.minecraft.server.level.ServerPlayer.class);
        var controller=mock(ScreenControllerBlockEntity.class,CALLS_REAL_METHODS);
        var pos=new BlockPos(0,64,0);
        var owner=UUID.randomUUID();
        var levelField=net.minecraft.world.level.block.entity.BlockEntity.class.getDeclaredField("level");
        levelField.setAccessible(true);levelField.set(controller,level);
        var positionField=net.minecraft.world.level.block.entity.BlockEntity.class.getDeclaredField("worldPosition");
        positionField.setAccessible(true);positionField.set(controller,pos);
        doReturn(true).when(controller).canConfigure(player);
        doNothing().when(controller).setChanged();
        when(player.getUUID()).thenReturn(owner);
        when(level.getServer()).thenReturn(server);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(0,0)).thenReturn(chunk);
        when(chunk.getBlockEntity(pos)).thenReturn(controller);
        when(level.getBestNeighborSignal(pos)).thenReturn(0);
        ControllerCoordinator.reset();
        try(var api=mockStatic(ScreenApi.class);
            var outputs=mockStatic(com.nstut.simplyscreens.helpers.ScreenAccessService.class)) {
            controller.placed(owner);
            var link=com.nstut.simplyscreens.control.ControllerWire.Request.save(1,0,"network/demo","ENABLE","");
            api.when(()->ScreenApi.controllerConfigAllowed(server,owner,link.config())).thenReturn(true);
            api.when(()->ScreenApi.controllerAllowed(server,owner,"network/demo")).thenReturn(true);
            assertTrue(controller.request(player,link).success());
            ControllerCoordinator.flush(server);
            assertTrue(ControllerCoordinator.isBlanked("network/demo"));
            assertEquals(owner,controller.actor());

            var unlink=com.nstut.simplyscreens.control.ControllerWire.Request.save(2,1,"","SELECT_IMAGE",UUID.randomUUID().toString());
            var response=controller.request(player,unlink);
            assertTrue(response.success());
            assertEquals(2,response.revision());
            assertEquals(ControllerConfig.UNLINKED,controller.config());
            assertNull(controller.actor());
            assertEquals("unlinked",response.status());
            ControllerCoordinator.flush(server);
            assertFalse(ControllerCoordinator.isBlanked("network/demo"));
            outputs.verify(()->com.nstut.simplyscreens.helpers.ScreenAccessService.refreshControllerOutput("network/demo"),times(2));
            var ownerField=ScreenControllerBlockEntity.class.getDeclaredField("owner");
            ownerField.setAccessible(true);
            assertEquals(owner,ownerField.get(controller));
            api.verify(()->ScreenApi.controllerAction(any(),any(),any(),anyInt()),never());
        } finally { ControllerCoordinator.reset(); }
    }
}
