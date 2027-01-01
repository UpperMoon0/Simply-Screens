package com.nstut.simplyscreens.helpers;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Server-thread tables, scoped to the loaded world. Group keys include the gallery owner. */
public final class DisplayLibrary {
    private static final int LIMIT = 1024 * 1024;
    private static volatile DisplayLibrary active;
    private final Path file;
    private volatile Properties records = new Properties();

    public static void load(Path root) throws IOException {
        active = null;
        roster = key -> Set.of();
        active = new DisplayLibrary(root.resolve("display-library.properties"));
    }

    public static DisplayLibrary get() {
        if (active == null) throw new IllegalArgumentException("Library unavailable");
        return active;
    }

    private DisplayLibrary(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            if (Files.size(file) > LIMIT) throw new IOException("Oversized library");
            try (InputStream in = Files.newInputStream(file)) { records.load(in); }
        }
    }

    private static String name(String value) {
        if (!value.matches("[a-zA-Z0-9_-]{1,24}")) throw new IllegalArgumentException();
        return value;
    }

    private void put(String prefix, String key, String value, String remove) throws IOException {
        Properties copy = new Properties();
        copy.putAll(records);
        if (remove != null && copy.remove(prefix + name(remove)) == null) throw new IllegalArgumentException();
        if (value != null) copy.setProperty(prefix + name(key), value);
        if (copy.stringPropertyNames().stream().filter(k -> k.startsWith(prefix)).count() > 32)
            throw new IllegalArgumentException();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy.store(out, "Simply Screens");
        if (out.size() > LIMIT) throw new IOException("Library full");
        MediaFiles.writeAtomically(file, out.toByteArray());
        records = copy;
    }

    public String[] names(UUID owner, boolean groups) {
        String prefix = owner + (groups ? "/group/" : "/layout/");
        return records.stringPropertyNames().stream().filter(k -> k.startsWith(prefix))
                .map(k -> k.substring(prefix.length())).sorted().toArray(count -> new String[count]);
    }

    /** A linked group follows one fixed team identity. Never follow the owner's next team. */
    private static volatile java.util.function.Function<String, Set<UUID>> roster = key -> Set.of();
    public static void roster(java.util.function.Function<String, Set<UUID>> provider) { roster = provider; }

    public String team(UUID owner, String group) {
        String raw = records.getProperty(owner + "/group/" + name(group), "");
        return raw.startsWith("team:") ? raw.substring(5) : "";
    }

    public void bind(UUID owner, String group, String team) throws IOException {
        String prefix = owner + "/group/";
        if (records.containsKey(prefix + name(group)) || team.isEmpty()) throw new IllegalArgumentException();
        put(prefix, group, "team:" + team, null);
    }

    /** Keep the group identity and its grants, but immediately stop granting team membership. */
    public void unlink(UUID owner, String group, String expected) throws IOException {
        if (expected.isEmpty() || !expected.equals(team(owner, group))) throw new IllegalArgumentException();
        put(owner + "/group/", group, "", null);
    }

    public String[] members(UUID owner, String group) {
        return values(records.getProperty(owner + "/group/" + name(group))).toArray(new String[0]);
    }

    public String templates(UUID owner) {
        String[] names = names(owner, false);
        return names.length == 0 ? "No templates" : String.join(", ", names);
    }

    public DisplayLayout template(UUID owner, String key) {
        String value = records.getProperty(owner + "/layout/" + name(key));
        if (value == null) throw new IllegalArgumentException();
        return DisplayToolView.layout(value);
    }

    public void save(UUID owner, String key, DisplayLayout layout, boolean replace) throws IOException {
        String prefix = owner + "/layout/";
        if (!replace && records.containsKey(prefix + name(key))) throw new IllegalArgumentException();
        put(prefix, key, layout.cacheKey(), null);
    }

    public void rename(UUID owner, String key, String newName) throws IOException {
        String prefix = owner + "/layout/";
        if (newName != null && records.containsKey(prefix + name(newName))) throw new IllegalArgumentException();
        put(prefix, newName, newName == null ? null : template(owner, key).cacheKey(), key);
    }

    private static SortedSet<String> values(String csv) {
        SortedSet<String> result = new TreeSet<>();
        if (csv != null && csv.startsWith("team:")) {
            for (UUID id : roster.apply(csv.substring(5))) result.add(id.toString());
            return result;
        }
        if (csv != null && !csv.isEmpty()) result.addAll(Arrays.asList(csv.split(",")));
        return result;
    }

    public String group(UUID owner, String key, String operation) throws IOException {
        String prefix = owner + "/group/";
        SortedSet<String> members = values(records.getProperty(prefix + name(key)));
        if (!"list".equals(operation)) {
            if (!team(owner, key).isEmpty()) throw new IllegalArgumentException();
            String[] args = operation.split(" ");
            if (args.length != 2) throw new IllegalArgumentException();
            String id = UUID.fromString(args[1]).toString();
            if ("add".equals(args[0])) members.add(id);
            else if (!"remove".equals(args[0]) || !members.remove(id)) throw new IllegalArgumentException();
            if (members.size() > 32) throw new IllegalArgumentException();
            put(prefix, key, String.join(",", members), null);
        }
        return key + " " + members;
    }

    private static String recipient(String entry) {
        return entry.startsWith("@") ? "@" + name(entry.substring(1)) : UUID.fromString(entry).toString();
    }

    public static String normalize(String csv) {
        if ("public".equals(csv)) return csv;
        SortedSet<String> set = values(csv);
        if (set.size() > 16) return "";
        try {
            for (String entry : set) if (!recipient(entry).equals(entry)) return "";
            return String.join(",", set);
        } catch (IllegalArgumentException invalid) { return ""; }
    }

    public static String change(String owner, String csv, String entry, boolean revoke) {
        if (!revoke && ("public".equals(entry) || "private".equals(entry)))
            return "public".equals(entry) ? entry : "";
        String target = recipient(entry);
        if ("public".equals(csv)) throw new IllegalArgumentException("Set private first");
        SortedSet<String> set = values(csv);
        if (revoke) {
            if (!set.remove(target)) throw new IllegalArgumentException();
        } else {
            if (target.startsWith("@") && !get().records.containsKey(owner + "/group/" + target.substring(1)))
                throw new IllegalArgumentException();
            set.add(target);
        }
        if (set.size() > 16) throw new IllegalArgumentException();
        return String.join(",", set);
    }

    public static boolean includes(String owner, String csv, String viewer) {
        if (viewer == null || viewer.isEmpty() || csv == null || csv.isEmpty()) return false;
        DisplayLibrary library = active;
        for (String entry : csv.split(",")) {
            if (entry.equals(viewer)) return true;
            if (entry.startsWith("@") && library != null && values(library.records.getProperty(
                    owner + "/group/" + entry.substring(1))).contains(viewer)) return true;
        }
        return false;
    }

    public static String access(String owner, String csv) {
        if (csv == null || csv.isEmpty()) return "private";
        if ("public".equals(csv)) return csv;
        SortedSet<String> effective = new TreeSet<>();
        for (String entry : csv.split(",")) {
            if (entry.startsWith("@")) effective.addAll(values(get().records.getProperty(owner + "/group/" + entry.substring(1))));
            else effective.add(entry);
        }
        return csv + " grants " + effective;
    }
}
