package com.nstut.simplyscreens.control;

import com.nstut.simplyscreens.ScreenNetworkService;
import java.util.Objects;
import java.util.UUID;

/** Validated, bounded controller configuration. Identity is supplied by the native server, not the wire. */
public record ControllerConfig(String target, ControllerSignal.Action action, String value) {
    public static final ControllerConfig UNLINKED = new ControllerConfig("", ControllerSignal.Action.NEXT, "");
    public ControllerConfig {
        Objects.requireNonNull(target); Objects.requireNonNull(action); Objects.requireNonNull(value);
        if (target.length() > 128 || value.length() > 36) throw new IllegalArgumentException("Controller input too long");
        if (!target.isEmpty()) {
            if (target.startsWith("display/")) target = ScreenNetworkService.display(parseId(target.substring(8)));
            else if (target.startsWith("network/")) target = ScreenNetworkService.network(target.substring(8));
            else target = ScreenNetworkService.network(target);
        }
        if (!target.isEmpty() && (action == ControllerSignal.Action.SELECT_IMAGE || action == ControllerSignal.Action.SELECT_PRESET))
            value = parseId(value).toString();
        else if (!value.isEmpty()) throw new IllegalArgumentException("Unexpected controller argument");
    }
    public UUID asset() { return value.isEmpty() ? null : parseId(value); }
    public static UUID parseId(String input) {
        UUID id = UUID.fromString(input);
        if (!id.toString().equalsIgnoreCase(input)) throw new IllegalArgumentException("Invalid UUID");
        return id;
    }
    public boolean linked() { return !target.isEmpty(); }
}
