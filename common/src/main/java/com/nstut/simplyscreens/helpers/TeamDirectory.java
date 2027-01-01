package com.nstut.simplyscreens.helpers;

import java.lang.reflect.Method;
import java.util.*;
import java.nio.file.*;
import java.io.*;

/** World-local name hints. Identity and permission records always use UUIDs. */
public final class TeamDirectory {
    private static final Properties known = new Properties();
    private static Path file;
    private static boolean dirty;
    private static Map<String, Set<UUID>> online = Map.of();
    public static void load(Path root) {
        known.clear();
        online = Map.of();
        dirty = false;
        file = root.resolve("screen-players.properties");
        if (Files.isRegularFile(file)) try (var input = Files.newInputStream(file)) {
            if (Files.size(file) < 1048576) known.load(input);
        } catch (IOException | IllegalArgumentException bad) { known.clear(); }
        DisplayLibrary.roster(TeamDirectory::members);
    }
    public static void remember(UUID id, String name) {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) return;
        String key = name.toLowerCase(Locale.ROOT);
        if (id.toString().equals(known.getProperty(key))) return;
        if (known.size() >= 10000) return;
        known.values().remove(id.toString());
        known.setProperty(key, id.toString());
        dirty = true;
    }
    public static UUID lookup(String name) {
        String id = known.getProperty(name.toLowerCase(Locale.ROOT));
        return id == null ? null : UUID.fromString(id);
    }
    public static String name(UUID id) {
        String value = id.toString();
        for (String key : known.stringPropertyNames()) if (value.equals(known.getProperty(key))) return key;
        return value;
    }
    public static void update(Map<String, Set<UUID>> teams) {
        online = teams;
        if (dirty && file != null) try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            known.store(bytes, "Simply Screens player names");
            MediaFiles.writeAtomically(file, bytes.toByteArray());
            dirty = false;
        } catch (IOException ignored) { /* The directory is optional. */ }
    }

    private static final String API = "dev.ftb.mods.ftbteams.api.";
    private static final Method api = find();
    private static Method find() {
        try { return Class.forName(API + "FTBTeamsAPI", false, TeamDirectory.class.getClassLoader()).getMethod("api"); }
        catch (ReflectiveOperationException | LinkageError absent) { return null; }
    }
    private static Object party(String method, UUID id) throws ReflectiveOperationException {
        if (api == null) return null;
        Object instance = api.invoke(null);
        if (!Boolean.TRUE.equals(api.getReturnType().getMethod("isManagerLoaded").invoke(instance))) return null;
        Object manager = api.getReturnType().getMethod("getManager").invoke(instance);
        Object team = ((Optional<?>) Class.forName(API + "TeamManager").getMethod(method, UUID.class)
                .invoke(manager, id)).orElse(null);
        return team != null && Boolean.TRUE.equals(Class.forName(API + "Team").getMethod("isPartyTeam").invoke(team)) ? team : null;
    }
    public static String partyId(UUID player) {
        try {
            Object team = party("getTeamForPlayerID", player);
            if (team != null) return "FTB/" + Class.forName(API + "Team").getMethod("getId").invoke(team);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) { }
        return "";
    }
    public static Set<UUID> members(String key) {
        if (key.startsWith("Minecraft/")) return online.getOrDefault(key, Set.of());
        if (key.startsWith("FTB/")) try {
            Object team = party("getTeamByID", UUID.fromString(key.substring(4)));
            if (team != null) {
                Set<UUID> ids = new HashSet<>();
                for (Object id : (Collection<?>)Class.forName(API + "Team").getMethod("getMembers").invoke(team))
                    if (id instanceof UUID uuid) ids.add(uuid);
                return ids;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) { }
        return Set.of();
    }
}
