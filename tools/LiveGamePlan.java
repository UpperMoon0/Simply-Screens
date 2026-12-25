import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Preflight entry point only. Keep the loader's resolved arguments, including
 * the expanded classpath, after the single-use Gradle supervisor has exited. */
public final class LiveGamePlan {
    private static void field(DataOutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.writeByte(0);
    }

    // Windows Gradle may collapse a long command into a temporary pathing
    // JAR. Resolve those manifest entries before the supervisor deletes it.
    private static String classPath() throws IOException {
        String path = System.getProperty("java.class.path");
        if (File.separatorChar != '\\' || path.contains(File.pathSeparator)) return path;
        File jar = new File(path);
        if (!jar.isFile() || !jar.getName().startsWith("gradle-javaexec-classpath")) return path;
        try (java.util.jar.JarFile archive = new java.util.jar.JarFile(jar)) {
            String entries = archive.getManifest().getMainAttributes().getValue("Class-Path");
            if (entries == null) throw new IOException("Empty Gradle pathing JAR");
            java.util.List<String> paths = new java.util.ArrayList<>();
            for (String entry : entries.trim().split(" +"))
                paths.add(new File(jar.toURI().resolve(entry)).getAbsolutePath());
            return String.join(File.pathSeparator, paths);
        }
    }

    public static void main(String[] args) throws IOException {
        String directory = System.getenv("SS_PLAN_DIRECTORY");
        String name = System.getenv("SS_PLAN_NAME");
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(Paths.get(directory, name)))) {
            field(out, new File(".").getCanonicalPath());
            field(out, System.getenv().getOrDefault("MOD_CLASSES", ""));
            field(out, new File(System.getProperty("java.home"), File.separatorChar == '\\' ? "bin/java.exe" : "bin/java").getAbsolutePath());
            for (String option : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (!option.equals("-Xbootclasspath/a:" + directory)) field(out, option);
            }
            field(out, "-cp");
            field(out, classPath());
            field(out, System.getenv("SS_PLAN_MAIN"));
            for (String arg : args) field(out, arg);
        }
    }
}
