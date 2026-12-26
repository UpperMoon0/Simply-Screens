package com.nstut.simplyscreens.compat.computercraft;

import com.nstut.simplyscreens.ScreenNetworkService;
import com.nstut.simplyscreens.ScreenRegistry;
import com.nstut.simplyscreens.api.ScreenControlService;
import com.nstut.simplyscreens.api.ScreenEvents;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.helpers.ScreenPlaylistRuntime;
import com.nstut.simplyscreens.playlist.PlaylistSlide;
import dan200.computercraft.api.lua.*;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.core.asm.LuaMethodSupplier;
import dan200.computercraft.core.asm.PeripheralMethodSupplier;
import dan200.computercraft.core.computer.TimeoutState;
import dan200.computercraft.core.lua.CobaltLuaMachine;
import dan200.computercraft.core.lua.MachineEnvironment;
import dan200.computercraft.core.methods.PeripheralMethod;
import dan200.computercraft.core.metrics.MetricsObserver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real CC:Tweaked dispatch and Cobalt, with the server thread and world supplied by the test. */
public class ComputerCraftLuaTest {
    private final UUID owner = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
    private final String key = ScreenNetworkService.network("cc-lua");
    private final ScreenNetworkService.Actor actor = new ScreenNetworkService.Actor(owner, false);
    private final IComputerAccess computer = mock(IComputerAccess.class);
    private SimplyScreensPeripheral peripheral;
    private ServerChunkCache chunks;
    private LevelChunk chunk;

    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        SimplyScreensPeripheral.initialize();
    }

    @BeforeEach void setup(@TempDir Path root) {
        ScreenRegistry.init(root);
        assertTrue(ScreenRegistry.networks().createOwned(key, owner, first));
        MinecraftServer server = mock(MinecraftServer.class);
        ServerLevel level = mock(ServerLevel.class);
        chunks = mock(ServerChunkCache.class);
        chunk = mock(LevelChunk.class);
        ScreenBlockEntity screen = mock(ScreenBlockEntity.class);
        when(server.isSameThread()).thenReturn(true);
        when(level.getServer()).thenReturn(server);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(0, 0)).thenReturn(chunk);
        when(chunk.getBlockEntity(BlockPos.ZERO)).thenReturn(screen);
        when(screen.getLevel()).thenReturn(level);
        when(screen.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(screen.isAnchor()).thenReturn(true);
        when(screen.configureLayout(any())).thenReturn(true);
        when(screen.contentKey()).thenReturn(key);
        when(computer.getAttachmentName()).thenReturn("left");
        peripheral = new SimplyScreensPeripheral(screen);
        peripheral.attach(computer);
    }

    @AfterEach void cleanup() {
        SimplyScreensPeripheral.reset();
        ScreenEvents.resetPending();
        ScreenPlaylistRuntime.shutdown();
    }

    private void access(String action, String policy) {
        var networks = ScreenRegistry.networks();
        assertTrue(networks.access(key, actor, networks.snapshot(key).revision(), action, policy));
    }

    @Test void playAndControlFromLua() throws Exception {
        runLua("""
                local s = screen.call("getStatus")
                assert(s.canView and not s.canControl and s.image == "%s")
                assert(screen.call("getNetwork") == "%s")
                assert(not screen.call("setImage", ""))
                assert(not screen.call("setField", "caption", "No access"))
                """.formatted(first, key));
        var store = ScreenPlaylistRuntime.service();
        var id = store.create(owner, "Lua", store.library(owner).revision());
        assertTrue(store.replaceSlides(owner, id, List.of(new PlaylistSlide(first, 1000),
                new PlaylistSlide(second, 1000)), store.library(owner).revision()));
        var control = new ScreenControlService(ScreenRegistry.networks(), store);
        assertTrue(control.play(actor, key, owner, id, image -> true));
        ScreenPlaylistRuntime.reconcile(key);
        runLua("assert(not screen.call('pause'))");
        access("CONTROL", "PUBLIC");
        runLua("""
                assert(screen.call("setField", "title", "Departures"))
                assert(screen.call("setField", "caption", "Northbound 12:40"))
                assert(not screen.call("setField", "url", "invalid"))
                assert(not screen.call("setField", "caption", string.rep("x", 200)))
                assert(screen.call("pause"))
                assert(screen.call("getStatus").playback == "paused")
                assert(screen.call("next"))
                assert(screen.call("getImage") == "%s")
                assert(screen.call("previous"))
                assert(screen.call("getImage") == "%s")
                assert(screen.call("play"))
                assert(screen.call("restart"))
                assert(screen.call("stop"))
                assert(not screen.call("setImage", "bad uuid"))
                assert(screen.call("setImage", ""))
                assert(screen.call("getImage") == "")
                """.formatted(second, first));
    }

    @Test void revokedAccessAndStaleAnchorsFailClosed() throws Exception {
        ScreenEvents.resetPending();
        ScreenEvents.imageChanged(key, first, 1);
        ScreenEvents.imageChanged(key, second, 2);
        ScreenEvents.flush(Assertions::fail);
        verify(computer).queueEvent("screen_image_changed", "left", key, first.toString(), 0, 1L);
        verify(computer).queueEvent("screen_image_changed", "left", key, "", 0, 2L);
        clearInvocations(computer);
        ScreenEvents.imageChanged(key, first, 3);
        access("VIEW", "OWNER_ONLY");
        ScreenEvents.flush(Assertions::fail);
        verifyNoInteractions(computer);
        runLua("""
                local s = screen.call("getStatus")
                assert(not s.canView and s.image == nil)
                assert(screen.call("getImage") == "")
                assert(#screen.call("getPlaylist") == 0)
                assert(#screen.call("getLibrary") == 0)
                """);
        access("VIEW", "PUBLIC");
        peripheral.detach(computer);
        ScreenEvents.imageChanged(key, first, 4);
        ScreenEvents.flush(Assertions::fail);
        verifyNoInteractions(computer);
        peripheral.attach(computer);
        when(chunk.getBlockEntity(BlockPos.ZERO)).thenReturn(mock(ScreenBlockEntity.class));
        runLua("assert(screen.call('getNetwork') == '')");
        when(chunks.getChunkNow(0, 0)).thenReturn(null);
        runLua("assert(screen.call('getNetwork') == '')");
    }

    private void runLua(String script) throws Exception {
        var bridge = new Bridge(peripheral, computer);
        var context = new ILuaContext() {
            @Override public long issueMainThreadTask(LuaTask task) { throw new AssertionError(); }
            @Override public MethodResult executeMainThreadTask(LuaTask task) throws LuaException {
                return MethodResult.of(task.execute());
            }
        };
        var env = new MachineEnvironment(context, MetricsObserver.discard(), new TimeoutState() {
            @Override public void refresh() {}
        }, List.of(bridge), LuaMethodSupplier.create(List.of()), "Simply Screens");
        var source = script + "\nscreen.passed()\ncoroutine.yield()";
        var machine = new CobaltLuaMachine(env, new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)));
        try {
            var result = machine.handleEvent(null, null);
            assertFalse(result.isError(), result::getMessage);
            assertTrue(bridge.done);
        } finally {
            machine.close();
        }
    }

    public static final class Bridge implements ILuaAPI {
        private final SimplyScreensPeripheral target;
        private final IComputerAccess computer;
        private final Map<String, PeripheralMethod> methods;
        private boolean done;

        Bridge(SimplyScreensPeripheral target, IComputerAccess computer) {
            this.target = target;
            this.computer = computer;
            this.methods = PeripheralMethodSupplier.create(List.of()).getSelfMethods(target);
        }

        @Override public String[] getNames() { return new String[]{"screen"}; }
        @LuaFunction public final void passed() { done = true; }
        @LuaFunction public final MethodResult call(ILuaContext context, IArguments args) throws LuaException {
            return methods.get(args.getString(0)).apply(target, context, computer, args.drop(1));
        }
    }
}
