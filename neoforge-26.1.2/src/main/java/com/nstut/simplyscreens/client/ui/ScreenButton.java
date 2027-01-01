package com.nstut.simplyscreens.client.ui;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.theme.ButtonAppearance;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/** Keep keyboard and pointer focus on the border, outside the label and icon area. */
public class ScreenButton extends ButtonWidget {
    private boolean painting;

    // A pointer click already has hover feedback. Leave keyboard activation focused.
    @Override public boolean mouseClicked(double mx, double my, int button) {
        boolean handled = super.mouseClicked(mx, my, button);
        if (handled && isFocused()) clearFocus();
        return handled;
    }

    protected ScreenButton(Component label) { super(label); }
    protected ScreenButton(Supplier<Component> label) { super(label); }

    @Override public void render(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY, float partialTick) {
        painting = true;
        try { super.render(graphics, font, mouseX, mouseY, partialTick); }
        finally { painting = false; }
    }

    // OpenUI 0.0.20 paints a second focus mark at y + 2..4, across compact text.
    // Suppress that decoration only while painting. Never clear the runtime focus.
    @Override public boolean isFocused() {
        return !painting && super.isFocused();
    }

    @Override public ButtonAppearance.Paint appearance(float hover, boolean enabled, boolean focused) {
        boolean focus = painting ? super.isFocused() : focused;
        ButtonAppearance.Paint paint = super.appearance(hover, enabled, focus);
        // Compatibility for existing 0.0.20 installations. Respect deliberately
        // high-contrast themes and pass through the corrected OpenUI palette.
        var colors = theme().colors();
        int border = paint.border();
        // Some palettes resolve both states to the same visible boundary.
        if (!focus && enabled && hover > 0 && colors.borderSubtle() != border
                && border == super.appearance(0, true, false).border()
                && border != 0xffffffff && border != 0xff000000) {
            int highlighted = com.nstut.openui.api.UiRender.mix(border, colors.onSurface(), 0.42F * hover);
            return new ButtonAppearance.Paint(paint.fill(), highlighted, paint.text(), paint.secondaryText());
        }
        if (focus || (border != 0xffffffff && border != 0xff000000) || colors.borderSubtle() == border)
            return paint;
        int idle = border == 0xffffffff ? 0xff74747c : 0xff797980;
        int edge = com.nstut.openui.api.UiRender.mix(idle, colors.onSurface(), enabled ? 0.42F * hover : 0);
        return new ButtonAppearance.Paint(paint.fill(), ButtonAppearance.visibleBoundary(colors, edge),
                paint.text(), paint.secondaryText());
    }

    public static ButtonWidget secondaryButton(Component label, Runnable press) {
        return new ScreenButton(label).onPress(press).action(Action.SECONDARY);
    }

    public static ButtonWidget secondaryButton(Supplier<Component> label, Runnable press) {
        return new ScreenButton(label).onPress(press).action(Action.SECONDARY);
    }

    public static ButtonWidget confirmButton(Component label, Runnable press) {
        return secondaryButton(label, press).action(Action.CONFIRM);
    }

    public static ButtonWidget confirmButton(Supplier<Component> label, Runnable press) {
        return secondaryButton(label, press).action(Action.CONFIRM);
    }

    public static ButtonWidget destructiveButton(Component label, Runnable press) {
        return secondaryButton(label, press).action(Action.DESTRUCTIVE);
    }

    public static ButtonWidget closeButton(Component label, Runnable press) {
        return secondaryButton(label, press).action(Action.CLOSE);
    }

    public static ButtonWidget cancelButton(Component label, Runnable press) {
        return secondaryButton(label, press).action(Action.CANCEL);
    }
}
