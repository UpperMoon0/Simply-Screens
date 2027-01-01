package com.nstut.simplyscreens;

import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ImportRosterTest {
    @Test void explicitListsAreSeparateAndDenyWins() throws Exception {
        UUID player = UUID.randomUUID(), other = UUID.randomUUID();
        Properties rules = new Properties();
        rules.setProperty("uploadPolicy", "allowlist");
        rules.setProperty("uploadAllowedUuids", " " + player + ", " + other);
        rules.setProperty("uploadDeniedUuids", other.toString());
        rules.setProperty("urlImportPolicy", "operators");
        rules.setProperty("urlImportAllowedUuids", other.toString());
        apply(rules);
        assertTrue(files(player, false));
        assertFalse(files(other, true));
        assertFalse(files(UUID.randomUUID(), true));
        assertFalse(urls(player, false));
        assertTrue(urls(other, false));
        assertTrue(urls(player, true));
        rules.setProperty("uploadPolicy", "everyone");
        rules.setProperty("urlImportPolicy", "disabled");
        apply(rules);
        assertFalse(files(other, false));
        assertTrue(files(player, false));
        assertFalse(urls(other, true));
        rules.setProperty("uploadDeniedUuids", "1-2-3-4-5");
        rules.setProperty("urlImportPolicy", "everyone");
        rules.setProperty("urlImportDeniedUuids", player.toString());
        apply(rules);
        assertFalse(files(player, true));
        assertFalse(urls(player, true));
        assertTrue(urls(other, false));
    }

    @org.junit.jupiter.api.AfterEach void reset() { Config.applyImports(new Properties()); }
    private void apply(Properties values) { Config.applyImports(values); }
    private boolean files(UUID id, boolean op) { return Config.permitsImport(id, op, false); }
    private boolean urls(UUID id, boolean op) { return Config.permitsImport(id, op, true); }
}
