package com.nstut.simplyscreens.helpers;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.zip.*;
import javax.net.ssl.HttpsURLConnection;

/** Local picker only. No URLs, checksums or executable names come from a world or server. */
public final class VideoTools {
    private VideoTools() {}
    private static final String ROOT = "https://files.pythonhosted.org/packages/";
    static final class Bundle {
        final String platform, path, archiveHash, entry, hash;
        final int size, length;
        Bundle(String platform, String path, int size, String archiveHash, String entry, int length, String hash) {
            this.platform = platform;
            this.path = path;
            this.size = size;
            this.archiveHash = archiveHash;
            this.entry = entry;
            this.length = length;
            this.hash = hash;
        }
        String executable() { return platform.startsWith("windows") ? "ffmpeg.exe" : "ffmpeg"; }
        String companion() { return "simply-screens-ffmpeg-" + platform + "-0.8.2.jar"; }
    }

    // imageio-ffmpeg 0.8.2. Pin both the original wheel and the one file we extract.
    private static final Bundle[] BUNDLES = {
        new Bundle("macos-x64",
                "9a/ba/3fec33193ac1ac28eb1a096d753955fa1db6cb09affc9eb935f3f6abbb2f/imageio_ffmpeg-0.8.2-py3-none-macosx_10_13_x86_64.whl",
                26974745, "f9cbd6416cf0238f0e94167d91b3326b22d4588eeae1fd788c2e7cac9fc0c7c5",
                "imageio_ffmpeg/binaries/ffmpeg-macos-x86_64-v9.0.2", 80827688,
                "a45b462cf91ed89148ae218c4577e30896485d7a6792c3673bcf5f823fa01b63"),
        new Bundle("macos-arm64",
                "dc/4d/6dd3d55215c69761ffcdd5042ac761cc8b70f2777f363e0e7850336523d0/imageio_ffmpeg-0.8.2-py3-none-macosx_12_0_arm64.whl",
                22625837, "113f7c0b6ea4bbc67005ddb0d8b63ed27a35b01c13c79ea9c459442f627aa4f3",
                "imageio_ffmpeg/binaries/ffmpeg-macos-aarch64-v9.0", 52070376,
                "591260c945d0eef150e3bf82b0ef988bd36a9cecc18ff05d6679617159f0a95e"),
        new Bundle("linux-arm64",
                "1f/bb/215ed2738b3bc7ecfd2021d6017fcecfdd596615ff2ee4316e04ddd34868/imageio_ffmpeg-0.8.2-py3-none-manylinux_2_28_aarch64.whl",
                60956994, "adc2265a001ea60b92b11898c01e47a4d1f3ff8443d7d5992c8e907dbfe8da92",
                "imageio_ffmpeg/binaries/ffmpeg-linux-aarch64-v9.0.2", 130865896,
                "0b0b5ac30495b4e07ce1321b8d58200f901f57782884a8b6b264c7528c2c9e77"),
        new Bundle("linux-x64",
                "5d/14/3b70aad546d18016d41ab45f41046ea0ab857a9b353fdf12f3f07a7a6f15/imageio_ffmpeg-0.8.2-py3-none-manylinux_2_28_x86_64.whl",
                67998765, "4749aa8d7c46c0c194373e97d0dba0b8cee66cd1c4fcea84a91ac37d46f79dc1",
                "imageio_ffmpeg/binaries/ffmpeg-linux-x86_64-v9.0.2", 172692552,
                "0d709a0bed1a43f24cd2c420878c63afea4580671b6949ad19ed124572f3bc3d"),
        new Bundle("windows-x64",
                "d9/07/73b19acba7237928a8199c5526d9370b842bf51db457c4cbe835d7d2b9cd/imageio_ffmpeg-0.8.2-py3-none-win_amd64.whl",
                38893844, "c5d528e1daa9c17c71d7a600c31e1a0983ca739a20dd014159b2b7431b0b1ea7",
                "imageio_ffmpeg/binaries/ffmpeg-win-x86_64-v9.0.2.exe", 105423872,
                "3256173f3f8bffd7df12227c68adf68025edb1832273a9530688a7bb1ed8edec"),
        new Bundle("windows-arm64",
                "7f/d3/577da0f5ad1f7baec1e7c2052bf6a837de4799b634754a36374348da0184/imageio_ffmpeg-0.8.2-py3-none-win_arm64.whl",
                37500044, "bfff5584740caa1e84375f53d3e7dc2dd12051d5c56e3bc3611c76c6e2300c76",
                "imageio_ffmpeg/binaries/ffmpeg-win-aarch64-v9.0.1.exe", 78507008,
                "a169b9d26b2380be66211022525c9ac16affc923ba05b561024e57c5ed4281f9"),
    };

    static Bundle platform(String os, String arch) {
        String name = os.toLowerCase(Locale.ROOT);
        String family = name.startsWith("windows") ? "windows" : name.startsWith("linux") ? "linux"
                : name.startsWith("mac") || name.startsWith("darwin") ? "macos" : "";
        String cpu = arch.toLowerCase(Locale.ROOT);
        if ("amd64".equals(cpu) || "x86_64".equals(cpu)) cpu = "x64";
        if ("aarch64".equals(cpu)) cpu = "arm64";
        for (Bundle b : BUNDLES) if (b.platform.equals(family + "-" + cpu)) return b;
        return null;
    }

    private static Bundle local() { return platform(System.getProperty("os.name"), System.getProperty("os.arch")); }
    public static int downloadMiB() {
        Bundle b = local();
        return b == null ? 0 : (b.size + 1048575) / 1048576;
    }

    static Path target(Path game, Bundle b) {
        return game.toAbsolutePath().resolve("simply_screens/tools").resolve(b.platform)
                .resolve(b.hash.substring(0, 16)).resolve(b.executable());
    }

    private static Path system() {
        String env = System.getenv("PATH");
        String exe = File.separatorChar == '\\' ? "ffmpeg.exe" : "ffmpeg";
        List<String> dirs = new ArrayList<>();
        if (env != null) Collections.addAll(dirs, env.split(File.pathSeparator));
        if (File.separatorChar != '\\') Collections.addAll(dirs, "/opt/homebrew/bin", "/usr/local/bin", "/usr/bin");
        for (String dir : dirs) {
            try {
                Path folder = Paths.get(dir.replace("\"", ""));
                if (!folder.isAbsolute() || folder.toString().startsWith("\\\\")) continue;
                Path program = folder.resolve(exe);
                if (Files.isRegularFile(program) && Files.isExecutable(program) && works(program)) return program;
            } catch (InvalidPathException ignored) {}
        }
        return null;
    }

    private static boolean works(Path path) {
        Process p = null;
        try {
            p = new ProcessBuilder(path.toString(), "-version").redirectErrorStream(true)
                    .redirectOutput(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null")).start();
            return p.waitFor(8, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException failed) { return false; }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return false; }
        finally { if (p != null && p.isAlive()) p.destroyForcibly(); }
    }

    /** A null result requests a decision in the importing client's UI. Discovery never goes online. */
    public static synchronized Path find(Path game) throws IOException {
        Path program = system();
        if (program != null) return program;
        Bundle b = local();
        if (b == null) return null;
        return offline(game, b);
    }

    static Path offline(Path game, Bundle b) throws IOException {
        Path exe = target(game, b);
        if (Files.isRegularFile(exe, LinkOption.NOFOLLOW_LINKS) && Files.size(exe) == b.length) {
            try (InputStream in = Files.newInputStream(exe)) {
                if (b.hash.equals(copy(in, null, b.length, n -> {})) && works(exe)) return exe;
            }
        }
        Path jar = game.resolve("mods").resolve(b.companion());
        if (!Files.isRegularFile(jar)) jar = game.resolve("simply_screens").resolve(b.companion());
        if (!Files.isRegularFile(jar)) return null;
        try { return extract(jar, game, b); }
        catch (IOException invalid) { return null; }
    }

    /** Called only by the confirmation button. Retain the validated executable in this instance. */
    public static synchronized Path install(Path game, IntConsumer progress) throws IOException {
        Bundle b = local();
        if (b == null) throw new IOException("No download for this platform.");
        Path dir = target(game, b).getParent();
        Files.createDirectories(dir);
        Path archive = Files.createTempFile(dir, "download-", ".part");
        try {
            HttpsURLConnection connection = (HttpsURLConnection)new URL(ROOT + b.path).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            try {
                if (connection.getResponseCode() != 200 || (connection.getContentLengthLong() >= 0
                        && connection.getContentLengthLong() != b.size)) throw new IOException("Unexpected package response.");
                try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(archive)) {
                    if (!b.archiveHash.equals(copy(in, out, b.size, progress)))
                        throw new IOException("FFmpeg package verification failed.");
                }
            } finally { connection.disconnect(); }
            return extract(archive, game, b);
        } finally { Files.deleteIfExists(archive); }
    }

    static Path extract(Path archive, Path game, Bundle b) throws IOException {
        Path exe = target(game, b);
        Files.createDirectories(exe.getParent());
        Path temp = Files.createTempFile(exe.getParent(), "verify-", b.executable());
        try {
            try (ZipFile zip = new ZipFile(archive.toFile())) {
                ZipEntry entry = zip.getEntry(b.entry);
                if (entry == null || entry.getSize() != b.length) throw new IOException("Incorrect FFmpeg package.");
                try (InputStream in = zip.getInputStream(entry); OutputStream out = Files.newOutputStream(temp)) {
                    if (!b.hash.equals(copy(in, out, b.length, n -> {})))
                        throw new IOException("FFmpeg executable verification failed.");
                }
            }
            if (File.separatorChar != '\\' && !temp.toFile().setExecutable(true, true))
                throw new IOException("Cannot enable FFmpeg in this game folder.");
            if (!works(temp)) throw new IOException("FFmpeg cannot run on this system. Check OS compatibility and folder permissions.");
            try { Files.move(temp, exe, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temp, exe, StandardCopyOption.REPLACE_EXISTING); }
            return exe;
        } finally { Files.deleteIfExists(temp); }
    }

    static String copy(InputStream in, OutputStream out, int length, IntConsumer progress) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException missing) { throw new AssertionError(missing); }
        byte[] buffer = new byte[65536];
        int total = 0, percent = -1, count;
        long started = System.nanoTime();
        while ((count = in.read(buffer)) != -1) {
            if (count > length - total) throw new IOException("FFmpeg package too large.");
            if (System.nanoTime() - started > TimeUnit.MINUTES.toNanos(5)) throw new IOException("FFmpeg download timed out.");
            total += count;
            digest.update(buffer, 0, count);
            if (out != null) out.write(buffer, 0, count);
            int current = (int)(100L * total / length);
            if (current != percent) progress.accept(percent = current);
        }
        if (total != length) throw new IOException("Incomplete FFmpeg download.");
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        return hex.toString();
    }
}
