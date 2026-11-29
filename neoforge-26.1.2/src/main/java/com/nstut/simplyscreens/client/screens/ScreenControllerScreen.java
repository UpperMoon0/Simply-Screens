package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.UIComponent;
import com.nstut.openui.api.Ui;
import com.nstut.openui.layout.Alignment;
import com.nstut.openui.state.Signal;
import com.nstut.openui.state.Signals;
import com.nstut.simplyscreens.client.ui.SimplyScreensUiScreen;
import com.nstut.simplyscreens.control.ControllerSignal;
import com.nstut.simplyscreens.control.ControllerWire;
import com.nstut.simplyscreens.network.PacketRegistries;
import com.nstut.simplyscreens.network.ScreenControllerC2SPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

public final class ScreenControllerScreen extends SimplyScreensUiScreen {
    private static final java.util.concurrent.atomic.AtomicLong REQUEST_IDS = new java.util.concurrent.atomic.AtomicLong();
    private final BlockPos pos;
    private final Signal<String> target = Signals.of(""), value = Signals.of(""), action = Signals.of("NEXT");
    private final Signal<String> status = Signals.of("");
    private long revision, pending;
    private int ticks;
    private boolean permitted;
    public ScreenControllerScreen(BlockPos pos) {
        super(Component.translatable("block.simply_screens.screen_controller"));
        this.pos = pos.immutable();
    }
    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.simplyscreens.controller."+key, args);
    }
    @Override protected void init() { super.init(); request(false); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void tick() {
        super.tick();
        if (pending != 0 && ++ticks >= 80) { pending = 0; status.set(tr("timeout").getString()); }
    }
    private void cycle() {
        var choices = ControllerSignal.Action.values();
        int i = ControllerSignal.Action.valueOf(action.get()).ordinal();
        action.set(choices[(i+1)%choices.length].name()); value.set("");
    }
    private void request(boolean write) {
        if (pending != 0 || write && !permitted) return;
        try {
            long id = REQUEST_IDS.incrementAndGet();
            var req = new ControllerWire.Request(id, revision, write,
                    write ? target.get().strip() : "", write ? action.get() : "", write ? value.get().strip() : "");
            pending = id; ticks = 0;
            PacketRegistries.sendToServer(new ScreenControllerC2SPacket(pos, req.json()));
        } catch (RuntimeException invalid) { status.set(tr("invalid").getString()); pending = 0; }
    }
    public void updateController(BlockPos responsePos, String json) {
        if (!pos.equals(responsePos)) return;
        try {
            var view = ControllerWire.View.parse(json);
            if (view.requestId() != pending) return;
            pending = 0; permitted = view.permitted(); revision = view.revision();
            target.set(view.target()); action.set(view.action()); value.set(view.value());
            status.set(tr(view.success() ? "status" : "rejected", view.status(), view.signal()).getString());
        } catch (RuntimeException invalid) { pending = 0; status.set(tr("invalid").getString()); }
    }
    @Override protected UIComponent buildUI() {
        return Ui.padding(8, Ui.scroll(Ui.card(Ui.column(
                Ui.row(Ui.heading(Component.translatable("block.simply_screens.screen_controller")).flex(),
                        buildThemeToggle().key("controller.theme"))
                        .gap(8).align(Alignment.CENTER).fillWidth().key("controller.header"),
                Ui.text(tr("target_help")).wrap(),
                Ui.textField(target).maxLength(128).fillWidth(),
                actionButton(() -> tr("action", action.get()), this::cycle),
                Ui.text(tr("value_help")).wrap(),
                Ui.textField(value).maxLength(36).fillWidth(),
                Ui.row(actionButton(tr("save"), () -> request(true)).primary(),
                       actionButton(tr("refresh"), () -> request(false)).secondary(),
                       actionButton(tr("close"), this::onClose).secondary()).gap(6),
                Ui.text(() -> Component.literal(status.get())).wrap()).gap(8).fillWidth()).padding(12).fillWidth()));
    }
}
