package com.nstut.simplyscreens.client.ui;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.theme.Theme;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScreenButtonTest {
    @Test void stockAndDynamicControlsKeepTheirActionsAndShowFocusOnlyOnDemand() {
        Component label = Component.literal("Muted");
        ButtonWidget[] buttons = {
                ScreenButton.secondaryButton(() -> label, () -> {}),
                ScreenButton.confirmButton(label, () -> {}),
                ScreenButton.cancelButton(label, () -> {}),
                ScreenButton.closeButton(label, () -> {}),
                ScreenButton.destructiveButton(label, () -> {}),
                new ClippedTextButton(() -> label, () -> {}),
                new ScreenIconButton(ScreenIconButton.Icon.PLAY, label, () -> {})
        };
        ButtonWidget.Action[] roles = {
                ButtonWidget.Action.SECONDARY, ButtonWidget.Action.CONFIRM, ButtonWidget.Action.CANCEL,
                ButtonWidget.Action.CLOSE, ButtonWidget.Action.DESTRUCTIVE, ButtonWidget.Action.SECONDARY,
                ButtonWidget.Action.SECONDARY
        };
        for (int i = 0; i < buttons.length; i++) {
            ButtonWidget button = buttons[i];
            assertEquals(roles[i], button.action());
            for (Theme theme : new Theme[]{Theme.dark(), Theme.light()}) {
                button.theme(theme);
                int idle = button.appearance(0, true, false).border();
                assertNotEquals(0xffffffff, idle);
                assertNotEquals(0xff000000, idle);
                assertNotEquals(idle, button.appearance(1, true, false).border());
                assertNotEquals(idle, button.appearance(0, true, true).border());
            }
            button.theme(Theme.highContrast());
            assertEquals(0xffffffff, button.appearance(0, true, false).border());
        }
    }
}
