package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.UIComponent;
import com.nstut.openui.api.ButtonWidget;
import com.nstut.simplyscreens.client.ui.ScreenButton;
import com.nstut.openui.api.VStack;
import com.nstut.openui.state.Subscription;
import com.nstut.openui.controls.Dialog;
import com.nstut.openui.controls.ScrollView;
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
    private enum TargetType { NETWORK, DISPLAY }
    private final Signal<TargetType> targetType = Signals.of(TargetType.NETWORK);
    private final Signal<String> status = Signals.of("loading");
    private final Signal<String> feedback = Signals.of("");
    private final Signal<Integer> signal = Signals.of(-1);
    private long pollPending;
    private int pollAge, pollClock;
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
        if (pending != 0 && ++ticks >= 80) {
            pending = 0; status.set("timeout"); signal.set(-1);
            uiRuntime().requestLayout();
        }
        if (pollPending != 0 && ++pollAge >= 80) {
            pollPending = 0; status.set("timeout"); signal.set(-1);
            uiRuntime().requestLayout();
        }
        // One read per second while this editor is open. No writes, no draft replacement.
        if (++pollClock >= 20) {
            pollClock=0;
            if (pending==0 && pollPending==0) pollStatus();
        }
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

    // The filter owns no subscription beyond the lifetime of this picker.
    private void openModePicker() {
        OverlayHandle[] handle = {null};
        Signal<String> query = Signals.of("");
        VStack choices = new VStack() {
            private Subscription searchSubscription = Subscription.EMPTY;
            @Override protected void onMount() {
                super.onMount();
                searchSubscription = query.subscribe(term -> {
                    filterModeChoices(this, term);
                    if (parent() instanceof ScrollView) ((ScrollView) parent()).scrollTo(0);
                });
                filterModeChoices(this, query.get());
            }
            @Override protected void onUnmount() {
                searchSubscription.close();
                searchSubscription = Subscription.EMPTY;
                super.onUnmount();
            }
        };
        choices.gap(4).fillWidth();
        ButtonWidget selectedOption = null;
        for (var mode : MODES) {

            String id = mode.name();
            ButtonWidget option = ScreenButton.secondaryButton(modeName(id), () -> {
                chooseMode(mode);
                handle[0].close();
            });

            option.alignLeft().activeIndicator();
            option.setActive(id.equals(action.get()));
            option.fillWidth().tooltip(modeHelp(id)).key("controller.mode."+id);
            choices.addChild(option);
            if (id.equals(action.get())) selectedOption = option;
        }
        var empty = Ui.text(tr("mode_empty")).wrap().key("controller.mode_empty");
        empty.setVisible(false);
        choices.addChild(empty);
        ScrollView scroll = Ui.scroll(choices);
        scroll.height(Math.max(24, Math.min(260, height-126))).fillWidth().key("controller.choices");
        if (selectedOption != null) scroll.reveal(selectedOption);
        var card = Ui.card(Ui.column(
                Ui.heading(tr("mode_picker")),
                Ui.textField(query).maxLength(96).placeholder(tr("mode_search").getString()).fillWidth().key("controller.mode_search"),
                scroll,
                ScreenButton.closeButton(tr("close"), () -> handle[0].close()).fillWidth()
        ).gap(6)).padding(12);
        card.width(Math.max(100, Math.min(300, width-24)));
        handle[0] = Dialog.show(uiRuntime().overlays(), card);
    }

    static void filterModeChoices(VStack choices, String query) {
        String term = query.trim().toLowerCase(java.util.Locale.ROOT);
        UIComponent empty = null;
        boolean found = false;
        for (UIComponent child : choices.children()) {
            if ("controller.mode_empty".equals(child.key())) {
                empty = child;
                continue;
            }
            if (!(child instanceof ButtonWidget)) continue;
            ButtonWidget option = (ButtonWidget) child;
            String searchable = (option.getLabel().getString() + " " + option.tooltip().getString()
                    + " " + option.key().substring("controller.mode.".length())).toLowerCase(java.util.Locale.ROOT);
            boolean match = true;
            for (String word : term.split("\\s+"))
                if (!searchable.contains(word)) { match = false; break; }
            option.setVisible(match);
            found |= match;
        }
        if (empty != null) empty.setVisible(!found);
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

    private void loadTarget(String wireTarget) {
        boolean display=wireTarget.startsWith("display/");
        targetType.set(display?TargetType.DISPLAY:TargetType.NETWORK);
        target.set(wireTarget.startsWith("network/") || display ? wireTarget.substring(8) : wireTarget);
    }

    private String wireTarget() {
        String id=target.get().strip();
        if (id.isEmpty()) return "";
        if (targetType.get()==TargetType.DISPLAY)
            return "display/"+com.nstut.simplyscreens.control.ControllerConfig.parseId(id);
        return com.nstut.simplyscreens.ScreenNetworkService.network(id);
    }

    private UIComponent targetEditor() {
        var selector=Ui.select(targetType)
                .option(tr("target_network"),TargetType.NETWORK)
                .option(tr("target_display"),TargetType.DISPLAY)
                .onChange(type -> target.set(""))
                .width(Math.max(96,Math.min(180,width-100)));
        return Ui.column(
                Ui.row(Ui.text(tr("target_type")).flex(),selector.key("controller.target_type"))
                        .gap(6).align(Alignment.CENTER).fillWidth(),
                Ui.text(() -> tr(targetType.get()==TargetType.DISPLAY?"target_uuid":"target_id")).wrap(),
                Ui.textField(target).maxLength(120).fillWidth().key("controller.target_id"),
                Ui.text(() -> tr(targetType.get()==TargetType.DISPLAY?"target_display_help":"target_network_help")).wrap().fillWidth(),
                Ui.text(tr("target_unlink")).wrap().fillWidth()
        ).gap(4).fillWidth();
    }

    private void pollStatus() {
        try {
            long id=REQUEST_IDS.incrementAndGet();
            pollPending=id; pollAge=0;
            PacketRegistries.sendToServer(new ScreenControllerC2SPacket(pos,
                    new ControllerWire.Request(id,revision,false,"","","").json()));
        } catch (RuntimeException unavailable) {
            pollPending=0; status.set("timeout"); signal.set(-1);
            uiRuntime().requestLayout();
        }
    }

    ControllerWire.Request buildRequest(long id, boolean write) {
        return write ? ControllerWire.Request.save(id, revision, wireTarget(), action.get(), value.get().strip())
                : new ControllerWire.Request(id, revision, false, "", "", "");
    }

    private void request(boolean write) {
        if (pending != 0 || write && !permitted) return;
        pollPending=0; pollClock=0; feedback.set("");
        try {
            long id = REQUEST_IDS.incrementAndGet();
            var req = buildRequest(id, write);
            pending = id; ticks = 0;
            PacketRegistries.sendToServer(new ScreenControllerC2SPacket(pos, req.json()));
        } catch (RuntimeException invalid) { feedback.set("invalid"); pending = 0; if(uiRuntime()!=null)uiRuntime().requestLayout(); }
    }
    public void updateController(BlockPos responsePos, String json) {
        if (!pos.equals(responsePos)) return;
        try {
            var view = ControllerWire.View.parse(json);
            boolean live=view.requestId()==pollPending;
            int oldSignal=signal.get();
            String oldStatus=status.get();
            if (!live && view.requestId()!=pending) return;
            if (live) {
                pollPending=0;
                // Never adopt a newer configuration revision without loading its fields.
                // Doing so would permit stale drafts to overwrite another player's changes.
                if(view.permitted() && view.revision()!=revision) feedback.set("changed");
            } else {
                pending=0; revision=view.revision();
                loadTarget(view.target()); action.set(view.action()); value.set(view.value());
                feedback.set(view.success()?"":"rejected_config");
            }
            permitted=view.permitted();
            signal.set(permitted?view.signal():-1);
            status.set(switch(view.status()) {
                case "ready","unlinked","denied","denied_or_missing","action_rejected" -> view.status();
                default -> "unknown";
            });
            if(uiRuntime()!=null && (!live || oldSignal!=signal.get() || !oldStatus.equals(status.get())))uiRuntime().requestLayout();
        } catch (RuntimeException invalid) {
            pending=0; pollPending=0; feedback.set("invalid");
            if(uiRuntime()!=null)uiRuntime().requestLayout();
        }
    }
    private UIComponent statusPanel() {
        return Ui.card(Ui.column(
            Ui.heading(tr("status_label")),
            Ui.text(() -> tr("state."+status.get())).wrap().fillWidth().key("controller.status_value"),
            Ui.row(Ui.text(tr("signal_label")).flex(),
                Ui.text(() -> signal.get()<0?tr("signal_unknown"):tr("signal_value",signal.get()))).gap(6),
            Ui.progress(Signals.computed(() -> Math.max(0,signal.get())/15.0)).fillWidth().height(6).key("controller.signal_meter"),
            Ui.text(() -> signal.get()<0?tr("signal_unknown"):tr(signal.get()==0?"unpowered":"powered")).wrap(),
            Ui.switcher(feedback).when("",()->Ui.spacer().height(0))
                .when("invalid",()->Ui.text(tr("invalid")).wrap())
                .when("changed",()->Ui.text(tr("changed")).wrap())
                .when("rejected_config",()->Ui.text(tr("rejected_config")).wrap())
        ).gap(4)).padding(8).fillWidth().key("controller.status_panel");
    }
    @Override protected UIComponent buildUI() {
        return Ui.padding(8, Ui.scroll(Ui.card(Ui.column(
                Ui.row(Ui.heading(Component.translatable("block.simply_screens.screen_controller")).flex(),
                        buildThemeToggle().key("controller.theme"))
                        .gap(8).align(Alignment.CENTER).fillWidth().key("controller.header"),
                targetEditor(),
                Ui.row(Ui.text(tr("mode_label")).flex(),
                        ScreenButton.secondaryButton(() -> tr("mode_selected", modeName(action.get())), this::openModePicker)
                                .width(Math.max(96, Math.min(180, width-100)))
                                .key("controller.mode"))
                        .gap(6).align(Alignment.CENTER).fillWidth(),
                modeDetails(),
                Ui.row(ScreenButton.confirmButton(tr("save"), () -> request(true)),
                       ScreenButton.secondaryButton(tr("refresh"), () -> request(false)),
                       ScreenButton.closeButton(tr("close"), this::onClose)).gap(6).key("controller.actions"),
                statusPanel()).gap(8).fillWidth()).padding(12).fillWidth()));
    }
}
