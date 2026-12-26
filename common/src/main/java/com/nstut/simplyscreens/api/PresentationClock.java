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

    public void configure(String key, UUID owner, String args, long gameTime) throws IOException {
        String previous = entries.getProperty(key);
        String[] words = args.split(" +");
        String next;
        if ("off".equals(args)) next = null;
        else if (words.length == 3 && "announce".equals(words[0])) {
            int ticks = Integer.parseInt(words[1]);
            if (ticks < 20 || ticks > 72000 || previous == null || !previous.startsWith(owner + " ")) throw new IllegalArgumentException();
            String[] fields = previous.split(" ");
            next = String.join(" ", Arrays.copyOf(fields, 5)) + " " + (gameTime + ticks) + " " + media(words[2]);
        } else {
            if (words.length != 4 || !words[0].matches("[A-Za-z0-9_-]{1,32}")) throw new IllegalArgumentException();
            int dusk = Integer.parseInt(words[1]);
            if (dusk < 1 || dusk >= 24000 || (previous == null && entries.size() >= 256)) throw new IllegalArgumentException();
            next = owner + " " + words[0] + " " + dusk + " " + media(words[2]) + " " + media(words[3]) + " 0 blank";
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
            if (fields.length != 7) continue;
            try {
                int slot = gameTime < Long.parseLong(fields[5]) ? 6 :
                        Math.floorMod(dayTime, 24000L) < Integer.parseInt(fields[2]) ? 3 : 4;
                String phase = slot + ":" + fields[slot];
                if (!phase.equals(applied.get(key)) && apply.show(key, UUID.fromString(fields[0]), media(fields[slot])))
                    applied.put(key, phase);
            } catch (IllegalArgumentException invalid) { /* Ignore invalid persisted values. */ }
        }
    }
}
