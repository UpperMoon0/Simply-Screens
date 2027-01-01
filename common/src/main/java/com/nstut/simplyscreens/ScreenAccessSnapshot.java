package com.nstut.simplyscreens;
import com.google.gson.Gson;
import java.util.Map;
import java.util.UUID;
/** A bounded, redacted snapshot delivered in response to an editor request. */
public record ScreenAccessSnapshot(String key, ScreenNetworkService.State state, boolean manage, boolean success,
                                   boolean localOverride, Map<UUID, String> playerNames, long requestId,
                                   boolean view, boolean control, boolean edit, boolean schedule, boolean operator,
                                   boolean principal, String[] groups, String[] players) {
    public ScreenAccessSnapshot(String key, ScreenNetworkService.State state, boolean manage, boolean success,
                                boolean localOverride, Map<UUID, String> names, long requestId) {
        this(key, state, manage, success, localOverride, names, requestId, true, manage, manage, manage,
                false, manage, new String[0], new String[0]);
    }
    public ScreenAccessSnapshot(String key, ScreenNetworkService.State state, boolean manage, boolean success, boolean localOverride) {
        this(key, state, manage, success, localOverride, Map.of(), 0);
    }
    public ScreenAccessSnapshot(String key, ScreenNetworkService.State state, boolean manage, boolean success,
                                boolean localOverride, Map<UUID, String> playerNames) {
        this(key, state, manage, success, localOverride, playerNames, 0);
    }
    public ScreenAccessSnapshot {
        var safe = new java.util.HashMap<UUID, String>();
        if (playerNames != null) playerNames.forEach((id, name) -> {
            if (id != null && name != null && name.matches("[A-Za-z0-9_]{1,16}")
                    && (id.equals(state.owner()) || manage && (state.trusted().contains(id) || state.roles().containsKey(id.toString())))) safe.put(id, name);
        });
        playerNames = Map.copyOf(safe);
    }
    /** Ignore content revisions so polling cannot discard a partially entered grant. */
    public boolean sameAccess(ScreenAccessSnapshot old) {
        return old != null && key.equals(old.key) && java.util.Objects.equals(state.owner(), old.state.owner())
                && state.view() == old.state.view() && state.control() == old.state.control()
                && state.trusted().equals(old.state.trusted()) && state.roles().equals(old.state.roles())
                && manage == old.manage && localOverride == old.localOverride && view == old.view
                && control == old.control && edit == old.edit && schedule == old.schedule
                && principal == old.principal && operator == old.operator && playerNames.equals(old.playerNames)
                && java.util.Arrays.equals(groups, old.groups) && java.util.Arrays.equals(players, old.players);
    }

    public String playerName(UUID id) { return playerNames.getOrDefault(id, id.toString()); }
    public String toJson() { return new Gson().toJson(this); }
    public static ScreenAccessSnapshot fromJson(String json) { return new Gson().fromJson(json, ScreenAccessSnapshot.class); }
}
