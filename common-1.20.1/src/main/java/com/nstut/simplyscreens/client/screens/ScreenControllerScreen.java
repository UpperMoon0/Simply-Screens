package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.UIComponent;
import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.controls.Dialog;
import com.nstut.openui.overlay.OverlayHandle;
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
    // Display order is independent of server-side conflict priority.
    private static final ControllerSignal.Action[] MODES = {
        ControllerSignal.Action.NEXT, ControllerSignal.Action.PREVIOUS,
        ControllerSignal.Action.PAUSE, ControllerSignal.Action.RESUME,
        ControllerSignal.Action.TOGGLE, ControllerSignal.Action.STOP,
        ControllerSignal.Action.RESTART, ControllerSignal.Action.SELECT_IMAGE,
        ControllerSignal.Action.SELECT_PRESET, ControllerSignal.Action.ANALOG_SELECT,
        ControllerSignal.Action.BLANK, ControllerSignal.Action.ENABLE,
        ControllerSignal.Action.CONTINUOUS_BLANK
    };

    private static Component modeName(String mode) { return tr("mode."+mode); }
    private static Component modeHelp(String mode) { return tr("help."+mode); }

    private void chooseMode(ControllerSignal.Action mode) {
        if (!mode.name().equals(action.get())) {
            value.set("");
            action.set(mode.name());
        }
    }

    private void openModePicker() {
        OverlayHandle[] handle = {null};
        java.util.List<UIComponent> rows = new java.util.ArrayList<>();
        for (ControllerSignal.Action mode : MODES) {
            String id = mode.name();
            ButtonWidget option = Ui.secondaryButton(modeName(id), () -> {
                chooseMode(mode);
                handle[0].close();
            });
            option.alignLeft().activeIndicator();
            option.setActive(id.equals(action.get()));
            rows.add(option.fillWidth().tooltip(modeHelp(id)).key("controller.mode."+id));
        }
        var choices = Ui.column(rows.toArray(new UIComponent[0])).gap(4).fillWidth();
        var card = Ui.card(Ui.column(
                Ui.heading(tr("mode_picker")),
                Ui.scroll(choices).height(Math.max(36, Math.min(260, height-100))).fillWidth().key("controller.mode_choices"),
                Ui.closeButton(tr("close"), () -> handle[0].close()).fillWidth()
        ).gap(6)).padding(12);
        card.width(Math.max(100, Math.min(300, width-24)));
        handle[0] = Dialog.show(uiRuntime().overlays(), card);
    }

    private UIComponent modeDetails(String mode) {
        var explanation = Ui.text(modeHelp(mode)).wrap().key("controller.mode_help");
        if ("SELECT_IMAGE".equals(mode) || "SELECT_PRESET".equals(mode)) {
            return Ui.column(explanation,
                    Ui.text(tr("SELECT_IMAGE".equals(mode) ? "image_uuid" : "playlist_uuid")),
                    Ui.textField(value).maxLength(36).fillWidth().key("controller.value")).gap(4).fillWidth();
        }
        return explanation;
    }

    private UIComponent modeDetails() {
        var details = Ui.switcher(action);
        for (ControllerSignal.Action mode : MODES) {
            String id = mode.name();
            details.when(id, () -> modeDetails(id));
        }
        return details.fillWidth();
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
                Ui.row(Ui.text(tr("mode_label")).flex(),
                        Ui.secondaryButton(() -> tr("mode_selected", modeName(action.get())), this::openModePicker)
                                .width(Math.max(96, Math.min(180, width-100)))
                                .tooltip(tr("mode_picker_help")).key("controller.mode"))
                        .gap(6).align(Alignment.CENTER).fillWidth(),
                modeDetails(),
                Ui.row(Ui.confirmButton(tr("save"), () -> request(true)),
                       Ui.secondaryButton(tr("refresh"), () -> request(false)),
                       Ui.closeButton(tr("close"), this::onClose)).gap(6),
                Ui.text(() -> Component.literal(status.get())).wrap()).gap(8).fillWidth()).padding(12).fillWidth()));
    }
}
