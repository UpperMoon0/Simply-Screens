package com.nstut.simplyscreens.blocks.entities;

import com.nstut.simplyscreens.api.ScreenApi;
import com.nstut.simplyscreens.control.ControllerConfig;
import com.nstut.simplyscreens.control.ControllerSignal;
import com.nstut.simplyscreens.control.ControllerWire;
import com.nstut.simplyscreens.helpers.ScreenAccessService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;
import java.util.UUID;

public final class ScreenControllerBlockEntity extends BlockEntity {
    private UUID owner, actor;
    private ControllerConfig config = ControllerConfig.UNLINKED;
    private long revision;
    private int signal;
    private boolean initialized;
    private String status = "unlinked";

    public ScreenControllerBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntityRegistries.SCREEN_CONTROLLER.get(), pos, state);
    }

    /** Item NBT is not an authority to impersonate the previous controller owner. */
    public void placed(UUID placer) {
        ControllerCoordinator.remove(this);
        owner = placer; actor = null; config = ControllerConfig.UNLINKED;
        revision = 0; signal = 0; initialized = false; status = "unlinked"; setChanged();
    }
    public boolean canConfigure(ServerPlayer player) {
        if (player == null || player.isRemoved() || !(level instanceof ServerLevel world)
                || player.level() != world || world.getServer().getPlayerList().getPlayer(player.getUUID()) != player
                || !world.hasChunkAt(worldPosition) || world.getBlockEntity(worldPosition) != this
                || !player.mayInteract(world, worldPosition)
                || player.distanceToSqr(worldPosition.getX()+.5,worldPosition.getY()+.5,worldPosition.getZ()+.5)>64)
            return false;
        return owner == null || owner.equals(player.getUUID()) || ScreenAccessService.actor(player).operator();
    }
    public ControllerWire.View request(ServerPlayer player, ControllerWire.Request request) {
        boolean permitted = canConfigure(player), success = permitted && !request.write();
        if (permitted && request.write() && request.revision() == revision && revision < Long.MAX_VALUE) {
            ControllerConfig next = request.config();
            if (!next.linked() || ScreenApi.controllerConfigAllowed(((ServerLevel)level).getServer(), player.getUUID(), next)) {
                ControllerCoordinator.remove(this);
                if (owner == null) owner = player.getUUID();
                actor = next.linked() ? player.getUUID() : null;
                config = next.linked() ? next : ControllerConfig.UNLINKED; revision++;
                initialized = false; status = config.linked() ? "ready" : "unlinked"; setChanged();
                observeSignal(level.getBestNeighborSignal(worldPosition));
                success = true;
            }
        }
        if (permitted) refreshEligibility(((ServerLevel)level).getServer());
        ControllerConfig shown = permitted ? config : ControllerConfig.UNLINKED;
        return new ControllerWire.View(request.requestId(), permitted ? revision : 0, permitted, success,
                shown.target(), shown.action().name(), shown.value(), permitted ? signal : 0, permitted ? status : "denied");
    }
    public void observeSignal(int raw) {
        if (!(level instanceof ServerLevel) || isRemoved()) return;
        var observation = ControllerSignal.observe(config.action(), initialized, signal, raw);
        signal = observation.signal(); initialized = true;
        ControllerCoordinator.register(this);
        if (config.linked() && observation.apply() && !config.action().continuous())
            ControllerCoordinator.pulse(this, signal, revision);
    }
    ControllerConfig config() { return config; }
    long revision() { return revision; }
    int signal() { return signal; }
    UUID actor() { return actor; }
    void status(String status) { this.status = status; }
    String status() { return status; }
    boolean refreshEligibility(net.minecraft.server.MinecraftServer server) {
        if (!config().linked()) { status("unlinked"); return false; }
        if (!ScreenApi.controllerAllowed(server, actor(), config().target())) {
            status("denied_or_missing"); return false;
        }
        // Keep the last rejected action while access stays valid, but clear it
        // after an eligibility transition. Never synthesize a pulse on recovery.
        if (!"action_rejected".equals(status)) status("ready");
        return true;
    }
    @Override public void setRemoved() {
        ControllerCoordinator.remove(this); initialized = false; super.setRemoved();
    }
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
        tag.putString("Target", config.target());
        tag.putString("Action", config.action().name());
        tag.putString("Value", config.value());
        tag.putLong("Revision", revision);
        if (owner != null) tag.putString("Owner", owner.toString());
        if (actor != null) tag.putString("Actor", actor.toString());
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        try { owner = ControllerConfig.parseId(tag.getString("Owner")); } catch (RuntimeException invalid) { owner = null; }
        try { actor = ControllerConfig.parseId(tag.getString("Actor")); } catch (RuntimeException invalid) { actor = null; }
        try { config = new ControllerConfig(tag.getString("Target"), ControllerSignal.Action.valueOf(tag.getString("Action")), tag.getString("Value")); }
        catch (RuntimeException invalid) { config = ControllerConfig.UNLINKED; actor = null; }
        if (owner == null || actor == null || !config.linked()) { config = ControllerConfig.UNLINKED; actor = null; }
        revision = Math.max(0, tag.getLong("Revision"));
        initialized = false; signal = 0; status = config.linked() ? "ready" : "unlinked";
    }
    // Configuration is private. The editor fetches an actor-authorized response.
}
