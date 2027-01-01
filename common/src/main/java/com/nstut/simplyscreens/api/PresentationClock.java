package com.nstut.simplyscreens.api;

import com.nstut.simplyscreens.helpers.MediaFiles;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Game ticks are evaluated modulo one Minecraft day. No replay of missed events. */
public final class PresentationClock {
    private final Path path;
    private final Properties entries = new Properties();
    private final Map<String, String> applied = new HashMap<>();
    private int cursor;
    public interface Apply { boolean show(String key, UUID owner, String media); }

    public PresentationClock(Path root) throws IOException {
        path = root.resolve("screen-programs.properties");
        if (Files.exists(path)) {
            if (Files.size(path) > 131072) throw new IOException("Program file too large");
            try (InputStream input = Files.newInputStream(path)) { entries.load(input); }
        }
        if (entries.size() > 256) throw new IOException("Too many programs");
    }

    private static String media(String value) {
        if ("blank".equals(value)) return value;
        if (value.startsWith("playlist/")) return "playlist/" + UUID.fromString(value.substring(9));
        return UUID.fromString(value).toString();
    }

    private static int time(String value) {
        int t = Integer.parseInt(value);
        if (t < 0 || t >= 24000) throw new IllegalArgumentException();
        return t;
    }

    // Keep the original seven fields. Each trailing token is name,start,end,priority,media.
    private static String current(String[] fields, int now, long gameTime) {
        if (gameTime < Long.parseLong(fields[5])) return "announcement " + media(fields[6]);
        String choice = now < time(fields[2]) ? "day " + media(fields[3]) : "night " + media(fields[4]);
        int best = -101;
        for (int i = 7; i < fields.length; i++) {
            String[] slot = fields[i].split(",");
            if (slot.length != 5) throw new IllegalArgumentException();
            int start = time(slot[1]), end = time(slot[2]), priority = Integer.parseInt(slot[3]);
            boolean active = start < end ? now >= start && now < end : now >= start || now < end;
            if (active && priority > best) {
                best = priority;
                choice = "slot/" + slot[0] + " " + media(slot[4]);
            }
        }
        return choice;
    }

    public boolean otherAuthor(UUID owner, String key) {
        String saved = entries.getProperty(key);
        return saved != null && !saved.startsWith(owner + " ");
    }

    public String program(UUID owner, String key) {
        String value = entries.getProperty(key, "");
        return value.startsWith(owner + " ") ? value.substring(37) : "";
    }

    public String status(String key, UUID owner, long dayTime, long gameTime) {
        String value = entries.getProperty(key);
        if (value == null || !value.startsWith(owner + " ")) return "No program";
        String[] fields = value.split(" ");
        int now = (int)Math.floorMod(dayTime, 24000L);
        String active = current(fields, now, gameTime);
        long delay = Math.max(0, Long.parseLong(fields[5]) - gameTime);
        int start = (int)((now + delay) % 24000);
        SortedSet<Integer> boundaries = new TreeSet<>();
        boundaries.add(0);
        boundaries.add(time(fields[2]));
        for (int i = 7; i < fields.length; i++) {
            String[] slot = fields[i].split(",");
            if (slot.length != 5) throw new IllegalArgumentException();
            boundaries.add(time(slot[1]));
            boundaries.add(time(slot[2]));
        }
        SortedSet<Integer> offsets = new TreeSet<>();
        offsets.add(0);
        for (int boundary : boundaries) offsets.add(Math.floorMod(boundary - start, 24000));
        for (int offset : offsets) {
            String next = current(fields, (start + offset) % 24000, gameTime + delay + offset);
            if (!active.equals(next)) return "Active " + active + ", next " + next + " in " + (delay + offset) + " ticks";
        }
        return "Active " + active + ", no change scheduled";
    }

    public String token(String key) {
        String value = key + "\n" + entries.getProperty(key, "");
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    public void configure(String key, UUID owner, String args, long gameTime) throws IOException {
        if (args.startsWith("base  ")) throw new IllegalArgumentException();
        String previous = entries.getProperty(key);
        boolean keepSlots = args.startsWith("base ") && args.split(" +").length == 5;
        String[] words = (keepSlots ? args.substring(5) : args).split(" +");
        String next;
        if ("off".equals(args)) next = null;
        else if (words.length == 3 && "announce".equals(words[0])) {
            int ticks = Integer.parseInt(words[1]);
            if (ticks < 20 || ticks > 72000 || previous == null || !previous.startsWith(owner + " ")) throw new IllegalArgumentException();
            String[] fields = previous.split(" ");
            fields[5] = Long.toString(gameTime + ticks);
            fields[6] = media(words[2]);
            next = String.join(" ", fields);
        } else if ((words.length == 6 && "slot".equals(words[0])) || (words.length == 2 && "remove".equals(words[0]))) {
            if (previous == null || !previous.startsWith(owner + " ") || !words[1].matches("[A-Za-z0-9_-]{1,32}"))
                throw new IllegalArgumentException();
            List<String> fields = new ArrayList<>(Arrays.asList(previous.split(" ")));
            List<String> slots = fields.subList(7, fields.size());
            boolean removed = slots.removeIf(slot -> slot.startsWith(words[1] + ","));
            if (words.length == 6) {
                int start = time(words[2]), end = time(words[3]), priority = Integer.parseInt(words[4]);
                if (start == end || priority < -100 || priority > 100 || slots.size() >= 16)
                    throw new IllegalArgumentException();
                slots.add(words[1] + "," + start + "," + end + "," + priority + "," + media(words[5]));
                slots.sort(Comparator.comparing(slot -> slot.substring(0, slot.indexOf(','))));
            } else if (!removed) throw new IllegalArgumentException();
            next = String.join(" ", fields);
        } else {
            if (words.length != 4 || !words[0].matches("[A-Za-z0-9_-]{1,32}")) throw new IllegalArgumentException();
            int dusk = Integer.parseInt(words[1]);
            if (dusk < 1 || dusk >= 24000 || (previous == null && entries.size() >= 256)) throw new IllegalArgumentException();
            next = owner + " " + words[0] + " " + dusk + " " + media(words[2]) + " " + media(words[3]) + " ";
            if (keepSlots && previous != null && previous.startsWith(owner + " ")) {
                String[] fields = previous.split(" ");
                next += String.join(" ", Arrays.copyOfRange(fields, 5, fields.length));
            } else next += "0 blank";
        }
        Properties updated = new Properties();
        updated.putAll(entries);
        if (next == null) updated.remove(key); else updated.setProperty(key, next);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        updated.store(output, "Simply Screens schedules");
        if (output.size() > 131072) throw new IOException("Program storage limit");
        MediaFiles.writeAtomically(path, output.toByteArray());
        entries.clear();
        entries.putAll(updated);
        applied.remove(key);
    }

    public boolean isEmpty() { return entries.isEmpty(); }

    public void tick(long dayTime, long gameTime, Apply apply) {
        if (entries.isEmpty()) return;
        List<String> keys = new ArrayList<>(entries.stringPropertyNames());
        Collections.sort(keys);
        for (int i = 0; i < Math.min(8, keys.size()); i++) {
            cursor %= keys.size();
            String key = keys.get(cursor++);
            String[] fields = entries.getProperty(key).split(" ");
            if (fields.length < 7) continue;
            try {
                String phase = current(fields, (int)Math.floorMod(dayTime, 24000L), gameTime);
                if (!phase.equals(applied.get(key)) && apply.show(key, UUID.fromString(fields[0]), phase.split(" ")[1]))
                    applied.put(key, phase);
            } catch (IllegalArgumentException invalid) { /* Ignore invalid persisted values. */ }
        }
    }
}
