package com.nstut.simplyscreens.control;

import com.google.gson.Gson;
import java.util.Objects;

/** Bounded controller wire format; no caller UUID or privilege flag exists on the wire. */
public final class ControllerWire {
    public static final int LIMIT = 1024;
    private static final Gson JSON = new Gson();
    private ControllerWire() {}
    public record Request(long requestId, long revision, boolean write, String target, String action, String value) {
        public Request {
            if (requestId <= 0 || revision < 0) throw new IllegalArgumentException("Invalid controller revision");
            Objects.requireNonNull(target); Objects.requireNonNull(action); Objects.requireNonNull(value);
            if (write) new ControllerConfig(target, ControllerSignal.Action.valueOf(action), value);
            else if (!target.isEmpty() || !action.isEmpty() || !value.isEmpty())
                throw new IllegalArgumentException("Unexpected GET fields");
        }
        public ControllerConfig config() { return new ControllerConfig(target, ControllerSignal.Action.valueOf(action), value); }
        public String json() { return JSON.toJson(this); }
        public static Request parse(String json) {
            if (json == null || json.length() > LIMIT) throw new IllegalArgumentException("Controller request too long");
            Request raw = Objects.requireNonNull(JSON.fromJson(json, Request.class));
            return new Request(raw.requestId(), raw.revision(), raw.write(), raw.target(), raw.action(), raw.value());
        }
    }
    public record View(long requestId, long revision, boolean permitted, boolean success, String target,
                       String action, String value, int signal, String status) {
        public View {
            if (requestId <= 0 || revision < 0 || signal < 0 || signal > 15)
                throw new IllegalArgumentException("Invalid controller response");
            Objects.requireNonNull(status);
            new ControllerConfig(target, ControllerSignal.Action.valueOf(action), value);
        }
        public String json() { return JSON.toJson(this); }
        public static View parse(String json) {
            if (json == null || json.length() > LIMIT) throw new IllegalArgumentException("Controller response too long");
            View raw = Objects.requireNonNull(JSON.fromJson(json, View.class));
            return new View(raw.requestId(), raw.revision(), raw.permitted(), raw.success(), raw.target(), raw.action(), raw.value(), raw.signal(), raw.status());
        }
    }
}
