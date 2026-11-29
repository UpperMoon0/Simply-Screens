package com.nstut.simplyscreens.client.ui;

import com.nstut.openui.api.ButtonWidget;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.function.Supplier;

/** Visible action controls, with readable labels even during hover transitions. */
public class ScreenActionButton extends ButtonWidget {
    private Variant actionVariant = Variant.SECONDARY;
    private Variant appliedVariant;
    private com.nstut.openui.theme.ColorScheme appliedColors;

    public ScreenActionButton(Component label, Runnable action) {
        this(() -> label, action);
    }
    public ScreenActionButton(Supplier<Component> label, Runnable action) {
        super(label);
        onPress(action);
    }
    @Override public ButtonWidget variant(Variant variant) {
        actionVariant = variant;
        return super.variant(variant);
    }
    @Override public void render(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY, float partialTick) {
        var c = theme().colors();
        if (actionVariant != appliedVariant || !c.equals(appliedColors)) {
        // Avoid the bright accent / white-label combination in the dark theme.
        boolean dark = (c.shell() & 0xFF) < 128;
        if (actionVariant == Variant.PRIMARY) {
            setColors(dark ? 0xFF185747 : c.primaryDim(), dark ? 0xFF246A57 : c.primary());
        } else if (actionVariant == Variant.DANGER) {
            setColors(c.dangerDeep(), dark ? 0xFF82323C : c.danger());
        } else if (actionVariant == Variant.SECONDARY) {
            setColors(c.surfaceRaised(), c.surfaceVariant());
        }
        appliedColors = c;
        appliedVariant = actionVariant;
        }
        super.render(graphics, font, mouseX, mouseY, partialTick);
    }
}
