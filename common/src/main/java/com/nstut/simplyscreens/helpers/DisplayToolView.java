package com.nstut.simplyscreens.helpers;

import com.google.gson.Gson;
import java.util.UUID;

/** Only the requested page is populated. Private fields stay on the owner connection. */
public final class DisplayToolView {
    private static final Gson JSON = new Gson();
    public static final String PREFIX = "tools:";
    public long request;
    public String error = "", layout = "", token = "", program = "", status = "", url = "", interval = "";
    public String[] names = {}, members = {}, grants = {}, players = {};
    public boolean shared, still, failed, pending, control, schedule, otherAuthor;
    public long lastSuccess;
    public String failure = "", team = "", target = "", partyName = "", linkedName = "";
    public String[] playlists = {}, targets = {}, effective = {}, teams = {};

    public String encode() { return PREFIX + JSON.toJson(this); }
    public static DisplayToolView decode(String value) {
        return JSON.fromJson(value.substring(PREFIX.length()), DisplayToolView.class);
    }

    public static String confirmation(UUID owner, UUID display, String name, DisplayLayout current, DisplayLayout saved) {
        String key = owner + "/" + display + "/" + name + "/" + current.cacheKey() + "/" + saved.cacheKey();
        return UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().substring(0, 8);
    }

    public static String[] arguments(String value, int length) {
        String[] parts = value.split("\n", -1);
        if (parts.length != length) throw new IllegalArgumentException();
        for (String part : parts)
            if (part.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
        return parts;
    }

    public static DisplayLayout layout(String value) {
        String[] f = arguments(value, 6);
        return new DisplayLayout(f[0], f[2], f[1]).field("panel", f[3]).field("status", f[4]).withOverlay(f[5]);
    }
}
