package com.nstut.simplyscreens.client.ui;

import com.nstut.openui.theme.Theme;
import com.nstut.openui.theme.ColorScheme;

public enum UiThemeMode {
    DARK,
    LIGHT;

    public Theme toOpenUiTheme() {
        Theme base = this == LIGHT ? Theme.light() : Theme.dark();
        ColorScheme c = base.colors();
        // Keep idle controls recognizable on both the shell and nested cards.
        // Hover should emphasize a control, not be required to discover it.
        int boundary = this == LIGHT ? 0xFF70717D : 0xFF858690;
        int emphasis = this == LIGHT ? 0xFF50515D : 0xFFA5A6B0;
        ColorScheme visible = new ColorScheme(c.backdrop(), c.shell(), c.surface(), c.surfaceRaised(),
                c.surfaceVariant(), c.input(), boundary, boundary, emphasis,
                c.primary(), c.primaryHover(), c.primaryDim(), c.danger(), c.dangerHover(), c.dangerDeep(),
                c.warning(), c.warningHover(), c.success(), c.successHover(), c.successDeep(),
                c.onPrimary(), c.onSurface(), c.onSurfaceMuted(), c.onSurfaceDisabled(), c.highlight(), c.shadow());
        return new Theme(visible, base.spacing(), base.radii(), base.durations(), base.buttonTheme(),
                base.textFieldTheme(), base.cardTheme(), base.tooltipTheme(), base.dialogTheme(),
                base.tableTheme(), base.toastTheme(), base.reducedMotion());
    }

    public UiThemeMode next() {
        return this == DARK ? LIGHT : DARK;
    }

    public String configValue() {
        return this == LIGHT ? "light" : "dark";
    }

    public static UiThemeMode fromConfigValue(String value) {
        return "light".equalsIgnoreCase(value) ? LIGHT : DARK;
    }
}
