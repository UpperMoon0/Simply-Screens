package com.nstut.simplyscreens;

import java.util.Locale;
import java.util.Properties;

public enum ImportPolicy {
    EVERYONE, OPERATORS, ALLOWLIST, DISABLED;

    public boolean allows(boolean operator) {
        return this == EVERYONE || (this == OPERATORS && operator);
    }

    public static ImportPolicy read(Properties properties, String key, String legacy) {
        String value = properties.getProperty(key);
        if (value == null) {
            String old = properties.getProperty(legacy, "false").trim();
            if ("false".equalsIgnoreCase(old)) return EVERYONE;
            if ("true".equalsIgnoreCase(old)) return DISABLED;
            key = legacy;
        } else {
            try { return valueOf(value.trim().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ignored) { }
        }
        System.err.println("Simply Screens: invalid " + key + ", denying imports");
        return DISABLED;
    }
}
