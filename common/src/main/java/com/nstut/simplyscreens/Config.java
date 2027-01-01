package com.nstut.simplyscreens;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

public class Config {
    /** Runtime client value loaded from the in-game personal display preferences. */
    public static volatile int VIEW_DISTANCE = 64;
    public static int SCREEN_TICK_RATE = 100;
    public static volatile ImportPolicy uploadPolicy = ImportPolicy.EVERYONE;
    public static volatile ImportPolicy urlImportPolicy = ImportPolicy.EVERYONE;
    private static volatile ImportRoster files = new ImportRoster(new Properties(), "upload");
    private static volatile ImportRoster urls = new ImportRoster(new Properties(), "urlImport");
    public static boolean DISABLE_UPLOAD = false;
    public static boolean DISABLE_URL_DOWNLOAD = false;
    public static boolean ANIMATIONS = true;
    public static boolean DEBUG_RENDERING = false;
    public static int MAX_UPLOAD_SIZE = 5 * 1024 * 1024; // 5MB
    public static int MAX_URL_DOWNLOAD_SIZE = 10 * 1024 * 1024; // 10MB for URL downloads
    public static int MAX_IMAGES_PER_PLAYER = 256;
    public static final int MAX_IMAGES_PER_PLAYER_CAP = 1024;
    public static long MAX_STORAGE_PER_PLAYER = 512L * 1024 * 1024;
    public static long MAX_STORAGE_TOTAL = 2L * 1024 * 1024 * 1024;

    public static final int MIN_UPLOAD_SIZE = 1024; // 1KB
    public static final int MAX_UPLOAD_SIZE_LIMIT = 100 * 1024 * 1024; // 100MB

    private static String modId = "simply_screens"; // default
    private static final Properties properties = new Properties();

    /**
     * Sets the mod ID for config file naming.
     * Must be called before load().
     */
    public static void setModId(String id) {
        modId = id;
    }
    
    private static Path getConfigPath() {
        return Paths.get("config", modId + ".properties");
    }

    public static void load() {
        properties.clear();
        try {
            Path path = getConfigPath();
            if (Files.notExists(path)) {
                createDefaultConfig(path);
            }
            try (FileInputStream stream = new FileInputStream(path.toFile())) {
                properties.load(stream);
            }
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            properties.setProperty("uploadPolicy", "DISABLED");
            properties.setProperty("urlImportPolicy", "DISABLED");
            System.err.println("Failed to load config file: " + e.getMessage());
        }

        SCREEN_TICK_RATE = clamp(getInt("screenTickRate", SCREEN_TICK_RATE), 1, 72_000);
        applyImports(properties);
        ANIMATIONS = getBoolean("animations", true);
        DEBUG_RENDERING = getBoolean("debugRendering", DEBUG_RENDERING);
        MAX_UPLOAD_SIZE = clamp(getInt("maxUploadSize", MAX_UPLOAD_SIZE), MIN_UPLOAD_SIZE, MAX_UPLOAD_SIZE_LIMIT);
        MAX_URL_DOWNLOAD_SIZE = clamp(getInt("maxUrlDownloadSize", MAX_URL_DOWNLOAD_SIZE), MIN_UPLOAD_SIZE, MAX_UPLOAD_SIZE_LIMIT);
        MAX_IMAGES_PER_PLAYER = clamp(getInt("maxImagesPerPlayer", MAX_IMAGES_PER_PLAYER), 1, MAX_IMAGES_PER_PLAYER_CAP);
        MAX_STORAGE_PER_PLAYER = getLong("maxStoragePerPlayer", MAX_STORAGE_PER_PLAYER, MIN_UPLOAD_SIZE, Long.MAX_VALUE);
        MAX_STORAGE_TOTAL = getLong("maxStorageTotal", MAX_STORAGE_TOTAL, MIN_UPLOAD_SIZE, Long.MAX_VALUE);
    }

    static void applyImports(Properties values) {
        files = new ImportRoster(values, "upload");
        urls = new ImportRoster(values, "urlImport");
        uploadPolicy = ImportPolicy.read(values, "uploadPolicy", "disableUpload");
        urlImportPolicy = ImportPolicy.read(values, "urlImportPolicy", "disableUrlDownload");
        DISABLE_UPLOAD = !files.valid || uploadPolicy == ImportPolicy.DISABLED;
        DISABLE_URL_DOWNLOAD = !urls.valid || urlImportPolicy == ImportPolicy.DISABLED;
    }

    public static boolean reloadImports() {
        boolean read = true;
        Properties loaded = new Properties();
        try (var stream = Files.newInputStream(getConfigPath())) {
            loaded.load(stream);
        } catch (IOException | IllegalArgumentException | SecurityException failure) {
            read = false;
            System.err.println("Cannot read Simply Screens import settings. Disabling imports.");
            loaded.setProperty("uploadPolicy", "DISABLED");
            loaded.setProperty("urlImportPolicy", "DISABLED");
        }
        applyImports(loaded);
        return read && files.valid && urls.valid
                && (uploadPolicy != ImportPolicy.DISABLED || explicitlyDisabled(loaded, "uploadPolicy", "disableUpload"))
                && (urlImportPolicy != ImportPolicy.DISABLED || explicitlyDisabled(loaded, "urlImportPolicy", "disableUrlDownload"));
    }

    private static boolean explicitlyDisabled(Properties values, String key, String legacy) {
        return values.containsKey(key) ? "DISABLED".equalsIgnoreCase(values.getProperty(key).trim())
                : "true".equalsIgnoreCase(values.getProperty(legacy, "").trim());
    }

    public static boolean permitsImport(java.util.UUID player, boolean operator, boolean url) {
        if (player == null || (url ? DISABLE_URL_DOWNLOAD : DISABLE_UPLOAD)) return false;
        ImportPolicy policy = url ? urlImportPolicy : uploadPolicy;
        return (url ? urls : files).permits(player, policy.allows(operator),
                policy == ImportPolicy.ALLOWLIST || policy == ImportPolicy.OPERATORS);
    }

    public static String importSummary() {
        return "Files " + uploadPolicy + files.summary() + ", URLs " + urlImportPolicy + urls.summary();
    }

    private static void createDefaultConfig(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        properties.setProperty("screenTickRate", String.valueOf(SCREEN_TICK_RATE));
        properties.setProperty("disableUpload", String.valueOf(DISABLE_UPLOAD));
        properties.setProperty("disableUrlDownload", String.valueOf(DISABLE_URL_DOWNLOAD));
        properties.setProperty("uploadAllowedUuids", "");
        properties.setProperty("uploadDeniedUuids", "");
        properties.setProperty("urlImportAllowedUuids", "");
        properties.setProperty("urlImportDeniedUuids", "");
        properties.setProperty("debugRendering", String.valueOf(DEBUG_RENDERING));
        properties.setProperty("maxUploadSize", String.valueOf(MAX_UPLOAD_SIZE));
        properties.setProperty("maxUrlDownloadSize", String.valueOf(MAX_URL_DOWNLOAD_SIZE));
        properties.setProperty("maxImagesPerPlayer", String.valueOf(MAX_IMAGES_PER_PLAYER));
        properties.setProperty("maxStoragePerPlayer", String.valueOf(MAX_STORAGE_PER_PLAYER));
        properties.setProperty("maxStorageTotal", String.valueOf(MAX_STORAGE_TOTAL));
        try (FileOutputStream stream = new FileOutputStream(path.toFile())) {
            properties.store(stream, "Simply Screens Config");
        }
    }

    private static int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(properties.getProperty(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static boolean getBoolean(String key, boolean defaultValue) {
        return Boolean.parseBoolean(properties.getProperty(key, String.valueOf(defaultValue)));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static long getLong(String key, long defaultValue, long min, long max) {
        try {
            long value = Long.parseLong(properties.getProperty(key, String.valueOf(defaultValue)));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
