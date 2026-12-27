package io.github.bxwbb.server;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 检测可运行 Minecraft 26.3 所需的 Java 25+。
 *
 * <p>除 JAVA_HOME / PATH 外，还扫描 Windows Java 注册表项、Mojang 官方启动器运行时目录、
 * 常见 JDK 厂商安装目录和用户级 JDK 目录（如 .jdks / .gradle/jdks / SDKMAN）。</p>
 */
public final class MinecraftServerJava {
    private static final int MINIMUM_MAJOR = 25;
    private static final int SEARCH_DEPTH = 5;
    private static final Pattern REPORTED_VERSION =
            Pattern.compile("(?i)(?:java_)?version\\s*[=:]?\\s*\"([^\"]+)\"");
    private static final Pattern REGISTRY_VALUE = Pattern.compile("\\s+REG_(?:EXPAND_)?SZ\\s+(.+)$");
    private static final Pattern ENVIRONMENT_REFERENCE = Pattern.compile("%([^%]+)%");
    private static final List<String> REGISTRY_ROOTS = List.of(
            "HKLM\\SOFTWARE\\JavaSoft",
            "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft",
            "HKCU\\SOFTWARE\\JavaSoft",
            "HKLM\\SOFTWARE\\Eclipse Adoptium",
            "HKLM\\SOFTWARE\\WOW6432Node\\Eclipse Adoptium",
            "HKLM\\SOFTWARE\\Eclipse Foundation",
            "HKLM\\SOFTWARE\\Adoptium",
            "HKLM\\SOFTWARE\\Microsoft\\JDK",
            "HKLM\\SOFTWARE\\Azul Systems",
            "HKLM\\SOFTWARE\\BellSoft",
            "HKLM\\SOFTWARE\\Amazon",
            "HKLM\\SOFTWARE\\SapMachine",
            "HKLM\\SOFTWARE\\Semeru",
            "HKLM\\SOFTWARE\\IBM",
            "HKCU\\SOFTWARE\\Eclipse Adoptium");
    private static final List<String> WINDOWS_VENDOR_DIRECTORIES = List.of(
            "Java", "Eclipse Adoptium", "Eclipse Foundation", "Temurin", "AdoptOpenJDK",
            "Adoptium", "Microsoft", "Zulu", "BellSoft", "Amazon Corretto", "Semeru",
            "IBM", "SapMachine", "OpenJDK", "RedHat");
    private static final List<String> UNIX_ROOTS = List.of(
            "/usr/lib/jvm",
            "/usr/lib64/jvm",
            "/usr/java",
            "/usr/local/sdkman/candidates/java",
            "/opt/java",
            "/opt/jdk",
            "/opt/jdks",
            "/Library/Java/JavaVirtualMachines",
            "/opt/homebrew/opt",
            "/opt/homebrew/Cellar",
            "/usr/local/opt",
            "/usr/local/Cellar");
    private static final Object DETECTION_LOCK = new Object();
    private static volatile String cachedDetected;

    private MinecraftServerJava() {
    }

    public static String configuredOrDetected(String configured) {
        if (configured != null && !configured.isBlank()) return configured;
        String cached = cachedDetected;
        if (validCached(cached)) return cached;
        synchronized (DETECTION_LOCK) {
            cached = cachedDetected;
            if (validCached(cached)) return cached;
            String detected = detect();
            cachedDetected = detected.isBlank() ? null : detected;
            return detected;
        }
    }

    private static boolean validCached(String cached) {
        if (cached == null || cached.isBlank()) return false;
        try {
            return Files.isRegularFile(Path.of(cached));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static String detect() {
        Map<String, String> environment = System.getenv();
        String executableName = javaExecutableName();
        Set<Path> candidates = new LinkedHashSet<>();
        addHomeCandidate(candidates, environment.get("JAVA_HOME"), executableName);
        addHomeCandidate(candidates, environment.get("JDK_HOME"), executableName);
        addHomeCandidate(candidates, environment.get("JRE_HOME"), executableName);
        addPathCandidates(candidates, environment.get("PATH"), executableName);

        String found = findSupported(candidates, executableName);
        if (!found.isBlank()) return found;

        if (isWindows()) {
            addRegistryCandidates(candidates, environment, executableName);
            found = findSupported(candidates, executableName);
            if (!found.isBlank()) return found;
        }
        return findSupportedInRoots(searchRoots(environment), executableName);
    }

    private static void addHomeCandidate(Set<Path> candidates, String home, String executableName) {
        if (home == null || home.isBlank()) return;
        String cleaned = unquote(home.strip());
        if (cleaned.isEmpty()) return;
        try {
            candidates.add(Path.of(cleaned, "bin", executableName));
            candidates.add(Path.of(cleaned, executableName));
        } catch (RuntimeException ignored) {
        }
    }

    private static void addPathCandidates(Set<Path> candidates, String path, String executableName) {
        if (path == null || path.isBlank()) return;
        for (String raw : path.split(Pattern.quote(File.pathSeparator))) {
            String entry = unquote(raw.strip());
            if (entry.isEmpty()) continue;
            try {
                candidates.add(Path.of(entry, executableName));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static void addRegistryCandidates(Set<Path> candidates, Map<String, String> environment,
                                              String executableName) {
        String systemRoot = envValue(environment, "SystemRoot");
        String registryTool = "reg.exe";
        if (systemRoot != null && !systemRoot.isBlank()) {
            Path bundled = Path.of(systemRoot, "System32", "reg.exe");
            if (Files.isRegularFile(bundled)) registryTool = bundled.toString();
        }
        Charset outputCharset = nativeCharset();
        for (String key : REGISTRY_ROOTS) {
            String output = runForOutput(outputCharset, 3_000, registryTool, "query", key, "/s");
            if (output.isBlank()) continue;
            candidates.addAll(parseRegistryCandidates(output, executableName, environment));
        }
    }

    static List<Path> parseRegistryCandidates(String output, String executableName,
                                              Map<String, String> environment) {
        List<Path> candidates = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher matcher = REGISTRY_VALUE.matcher(line);
            if (!matcher.find()) continue;
            String value = unquote(expandEnvironment(matcher.group(1).strip(), environment));
            if (value.isEmpty() || (!value.contains("\\") && !value.contains("/"))) continue;
            try {
                Path path = Path.of(value);
                if (Files.isRegularFile(path) && matchesExecutableName(path, executableName)) {
                    candidates.add(path);
                }
                candidates.add(path.resolve("bin").resolve(executableName));
            } catch (RuntimeException ignored) {
            }
        }
        return candidates;
    }

    private static String expandEnvironment(String value, Map<String, String> environment) {
        Matcher matcher = ENVIRONMENT_REFERENCE.matcher(value);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            String name = matcher.group(1);
            String replacement = envValue(environment, name);
            matcher.appendReplacement(expanded,
                    Matcher.quoteReplacement(replacement == null ? matcher.group(0) : replacement));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }

    private static String envValue(Map<String, String> environment, String name) {
        String direct = environment.get(name);
        if (direct != null) return direct;
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        }
        return null;
    }

    private static List<Path> searchRoots(Map<String, String> environment) {
        LinkedHashSet<Path> roots = new LinkedHashSet<>();
        String userProfile = envValue(environment, "USERPROFILE");
        if (userProfile == null || userProfile.isBlank()) userProfile = System.getProperty("user.home");
        if (userProfile != null && !userProfile.isBlank()) {
            Path home = Path.of(userProfile.strip());
            addRoot(roots, home.resolve(".jdks"));
            addRoot(roots, home.resolve(".gradle").resolve("jdks"));
            addRoot(roots, home.resolve(".sdkman").resolve("candidates").resolve("java"));
            addRoot(roots, home.resolve("scoop").resolve("apps"));
            addRoot(roots, home.resolve(".minecraft").resolve("runtime"));
            addRoot(roots, home.resolve("Library").resolve("Java").resolve("JavaVirtualMachines"));
        }
        String appData = envValue(environment, "APPDATA");
        if (appData != null && !appData.isBlank()) {
            addRoot(roots, Path.of(appData.strip(), ".minecraft", "runtime"));
        }
        String localAppData = envValue(environment, "LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            Path local = Path.of(localAppData.strip());
            for (String vendor : WINDOWS_VENDOR_DIRECTORIES) {
                addRoot(roots, local.resolve("Programs").resolve(vendor));
            }
            addRoot(roots, local.resolve("Packages").resolve("Microsoft.4297127D64EC6_8wekyb3d8bbwe")
                    .resolve("LocalCache").resolve("Local").resolve("runtime"));
        }
        if (isWindows()) {
            String programFiles = envValue(environment, "ProgramFiles");
            if (programFiles != null && !programFiles.isBlank()) {
                Path root = Path.of(programFiles.strip());
                for (String vendor : WINDOWS_VENDOR_DIRECTORIES) addRoot(roots, root.resolve(vendor));
            }
            String programFilesX86 = envValue(environment, "ProgramFiles(x86)");
            if (programFilesX86 != null && !programFilesX86.isBlank()) {
                Path root = Path.of(programFilesX86.strip());
                for (String vendor : WINDOWS_VENDOR_DIRECTORIES) addRoot(roots, root.resolve(vendor));
            }
            String chocolatey = envValue(environment, "ChocolateyInstall");
            if (chocolatey != null && !chocolatey.isBlank()) {
                addRoot(roots, Path.of(chocolatey.strip()).resolve("lib"));
            }
            for (File drive : File.listRoots()) {
                try {
                    if (!Files.isDirectory(drive.toPath())) continue;
                    addRoot(roots, drive.toPath().resolve("Java"));
                    addRoot(roots, drive.toPath().resolve("JDK"));
                    addRoot(roots, drive.toPath().resolve("jdk"));
                    Path programFilesOnDrive = drive.toPath().resolve("Program Files");
                    for (String vendor : WINDOWS_VENDOR_DIRECTORIES) {
                        addRoot(roots, programFilesOnDrive.resolve(vendor));
                    }
                } catch (RuntimeException ignored) {
                }
            }
        } else {
            for (String path : UNIX_ROOTS) addRoot(roots, Path.of(path));
        }
        return new ArrayList<>(roots);
    }

    private static void addRoot(Set<Path> roots, Path root) {
        if (root == null) return;
        try {
            roots.add(root.toAbsolutePath().normalize());
        } catch (RuntimeException ignored) {
        }
    }

    private static String javaExecutableName() {
        return isWindows() ? "java.exe" : "java";
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * 测试与生产共用的检索入口：先按优先级检查显式候选，再在根目录下最多扫描 5 层。
     */
    static String detectCandidates(Iterable<Path> directCandidates, Iterable<Path> searchRoots,
                                   String executableName) {
        String found = findSupported(directCandidates, executableName);
        if (!found.isBlank()) return found;
        return findSupportedInRoots(searchRoots, executableName);
    }

    private static String findSupported(Iterable<Path> candidates, String executableName) {
        Set<Path> checked = new HashSet<>();
        for (Path candidate : candidates) {
            if (candidate == null) continue;
            Path executable;
            try {
                executable = candidate.toRealPath();
            } catch (IOException | RuntimeException exception) {
                continue;
            }
            if (!checked.add(executable) || !matchesExecutableName(executable, executableName)) continue;
            if (isJava25OrNewer(executable)) return executable.toString();
        }
        return "";
    }

    private static String findSupportedInRoots(Iterable<Path> roots, String executableName) {
        for (Path root : roots) {
            if (root == null) continue;
            Path directory;
            try {
                directory = root.toAbsolutePath().normalize();
            } catch (RuntimeException exception) {
                continue;
            }
            if (!Files.isDirectory(directory)) continue;
            List<Path> matches = new ArrayList<>();
            try (Stream<Path> paths = Files.walk(directory, SEARCH_DEPTH)) {
                paths.filter(Files::isRegularFile)
                        .filter(path -> matchesExecutableName(path, executableName))
                        .forEach(matches::add);
            } catch (IOException | UncheckedIOException | SecurityException ignored) {
                continue;
            }
            matches.sort(Comparator.comparing(Path::toString));
            String found = findSupported(matches, executableName);
            if (!found.isBlank()) return found;
        }
        return "";
    }

    private static boolean matchesExecutableName(Path path, String executableName) {
        Path name = path.getFileName();
        return name != null && name.toString().equalsIgnoreCase(executableName);
    }

    static boolean isJava25OrNewer(Path executable) {
        return javaMajorVersion(executable) >= MINIMUM_MAJOR;
    }

    static int javaMajorVersion(Path executable) {
        Path normalized;
        try {
            normalized = executable.toAbsolutePath().normalize();
        } catch (RuntimeException exception) {
            return -1;
        }
        int releaseMajor = releaseFileMajorVersion(normalized);
        if (releaseMajor >= 0) return releaseMajor;
        String output = runForOutput(StandardCharsets.UTF_8, 3_000, normalized.toString(), "-version");
        return reportedMajorVersion(output);
    }

    private static int releaseFileMajorVersion(Path executable) {
        Path bin = executable.getParent();
        Path javaHome = bin == null ? null : bin.getParent();
        if (javaHome == null) return -1;
        Path release = javaHome.resolve("release");
        if (!Files.isRegularFile(release)) return -1;
        try {
            for (String line : Files.readAllLines(release, StandardCharsets.UTF_8)) {
                Matcher matcher = REPORTED_VERSION.matcher(line);
                if (matcher.find()) {
                    int major = parseMajorVersion(matcher.group(1));
                    if (major >= 0) return major;
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return -1;
    }

    static boolean versionAtLeast25(String output) {
        return reportedMajorVersion(output) >= MINIMUM_MAJOR;
    }

    private static int reportedMajorVersion(String output) {
        if (output == null) return -1;
        Matcher matcher = REPORTED_VERSION.matcher(output);
        while (matcher.find()) {
            int major = parseMajorVersion(matcher.group(1));
            if (major >= 0) return major;
        }
        return -1;
    }

    private static int parseMajorVersion(String version) {
        if (version == null) return -1;
        String value = version.strip();
        int digits = 0;
        while (digits < value.length() && Character.isDigit(value.charAt(digits))) digits++;
        if (digits == 0) return -1;
        try {
            int major = Integer.parseInt(value.substring(0, digits));
            if (major == 1) {
                int start = value.indexOf('.', digits);
                if (start >= 0) {
                    int end = start + 1;
                    while (end < value.length() && Character.isDigit(value.charAt(end))) end++;
                    if (end > start + 1) return Integer.parseInt(value.substring(start + 1, end));
                }
            }
            return major;
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private static String runForOutput(Charset charset, long timeoutMillis, String... command) {
        Process process = null;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            Process running = process;
            Thread reader = new Thread(() -> {
                try (InputStream input = running.getInputStream()) {
                    input.transferTo(output);
                } catch (IOException ignored) {
                }
            }, "RedTrace-process-output");
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!finished) process.destroyForcibly();
            reader.join(500);
            return finished ? output.toString(charset) : "";
        } catch (IOException | InterruptedException exception) {
            if (process != null) process.destroyForcibly();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return "";
        }
    }

    private static Charset nativeCharset() {
        for (String property : List.of("native.encoding", "sun.jnu.encoding")) {
            String name = System.getProperty(property);
            if (name == null || name.isBlank()) continue;
            try {
                return Charset.forName(name);
            } catch (RuntimeException ignored) {
            }
        }
        return Charset.defaultCharset();
    }
}
