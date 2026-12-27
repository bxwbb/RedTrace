package io.github.bxwbb.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JAVA_HOME / PATH 中查找可运行 Minecraft 26.3 所需的 Java 25+。 */
public final class MinecraftServerJava {
    private static final Pattern VERSION = Pattern.compile("version\\s+\"(\\d+)");
    private static volatile String cachedDetected;

    private MinecraftServerJava() {
    }

    public static String configuredOrDetected(String configured) {
        if (configured != null && !configured.isBlank()) return configured;
        String cached = cachedDetected;
        if (cached != null) return cached;
        String detected = detect();
        cachedDetected = detected;
        return detected;
    }

    private static String detect() {
        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null && !javaHome.isBlank()) {
            String found = checkCandidate(Path.of(javaHome, "bin", javaExecutableName()).toString());
            if (!found.isBlank()) return found;
        }
        String path = System.getenv("PATH");
        if (path == null || path.isBlank()) return "";
        for (String entry : path.split(Pattern.quote(java.io.File.pathSeparator))) {
            if (entry.isBlank()) continue;
            try {
                String found = checkCandidate(Paths.get(entry, javaExecutableName()).toString());
                if (!found.isBlank()) return found;
            } catch (RuntimeException ignored) {
            }
        }
        return "";
    }

    private static String checkCandidate(String candidate) {
        try {
            Path path = Path.of(candidate);
            if (!Files.isRegularFile(path)) return "";
            return isJava25OrNewer(path) ? path.toAbsolutePath().toString() : "";
        } catch (RuntimeException exception) {
            return "";
        }
    }

    static boolean isJava25OrNewer(Path executable) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(executable.toString(), "-version");
            builder.redirectErrorStream(true);
            process = builder.start();
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            byte[] output = process.getInputStream().readAllBytes();
            return versionAtLeast25(new String(output, StandardCharsets.UTF_8));
        } catch (IOException | InterruptedException exception) {
            if (process != null) process.destroyForcibly();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    static boolean versionAtLeast25(String output) {
        Matcher matcher = VERSION.matcher(output);
        if (!matcher.find()) return false;
        try {
            return Integer.parseInt(matcher.group(1)) >= 25;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static String javaExecutableName() {
        return System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
    }
}
