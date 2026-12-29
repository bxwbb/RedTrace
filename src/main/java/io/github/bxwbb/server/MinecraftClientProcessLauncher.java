package io.github.bxwbb.server;

import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtString;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 在 RedTrace 可配置的客户端临时目录中准备官方 26.3 客户端，以离线玩家身份启动 Java 客户端并加入本地调试服务器。
 */
public final class MinecraftClientProcessLauncher implements MinecraftClientLauncher {
    private static final long STARTUP_CHECK_MILLIS = 1_500;

    private final Path applicationDir;
    private final String version;
    private final Map<Long, Process> launchedProcesses = new ConcurrentHashMap<>();

    public MinecraftClientProcessLauncher(Path applicationDir) {
        this.applicationDir = Objects.requireNonNull(applicationDir, "applicationDir")
                .toAbsolutePath().normalize();
        this.version = MinecraftServerInstaller.VERSION;
    }

    @Override
    public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language)
            throws IOException {
        return launch(playerName, settings, language, ignored -> { });
    }

    @Override
    public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language,
                                        Consumer<MinecraftClientProgress> progress) throws IOException {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(progress, "progress");
        String name = playerName == null ? "" : playerName.strip();
        if (name.isEmpty()) {
            throw new IOException("Minecraft player name must not be empty");
        }
        Path clientDirectory = MinecraftClientInstaller.clientDirectory(
                applicationDir, settings.clientDirectory());
        ProxyConfig proxy = downloadProxy(settings);
        NbtCompound metadata = MinecraftClientInstaller.ensureInstalled(
                clientDirectory, version, proxy, progress);
        Path gameDir = clientDirectory.resolve("game");
        Path nativesDir = clientDirectory.resolve("natives").resolve(version);
        Path logDirectory = clientDirectory.resolve("logs");
        Files.createDirectories(gameDir);
        Files.createDirectories(logDirectory);
        for (String directory : List.of("java", "jna", "lwjgl", "netty")) {
            Files.createDirectories(nativesDir.resolve(directory));
        }
        Optional<MinecraftOptionsImporter.ImportedOptions> importedOptions =
                prepareClientOptions(gameDir, language);
        String javaExecutable = MinecraftServerJava.configuredOrDetected(settings.javaPath());
        if (javaExecutable == null || javaExecutable.isBlank()) {
            throw new IOException("Java 25 executable not found; configure it in Minecraft server settings");
        }
        String address = clientAddress(settings);
        List<String> command = buildCommand(metadata, clientDirectory, version, gameDir, nativesDir,
                clientJavaExecutable(javaExecutable), name, address);
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.STARTING, 0, 0, 0, 0));
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
                .format(LocalDateTime.now());
        Path logFile = logDirectory.resolve("client-" + safeFileName(name) + "-" + timestamp + ".log");
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(gameDir.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(logFile.toFile());
        Process process = builder.start();
        MinecraftClientLaunch launch = new MinecraftClientLaunch(name, process.pid(), address, logFile,
                importedOptions.map(MinecraftOptionsImporter.ImportedOptions::versionId).orElse(""));
        launchedProcesses.put(launch.pid(), process);
        return launch;
    }

    @Override
    public void verifyStartup(MinecraftClientLaunch launch) throws IOException {
        Process process = launchedProcesses.get(launch.pid());
        if (process == null) {
            return;
        }
        try {
            if (process.waitFor(STARTUP_CHECK_MILLIS, TimeUnit.MILLISECONDS)) {
                if (!launchedProcesses.remove(launch.pid(), process)) {
                    // 客户端已被主动关闭；不应再报告为启动失败。
                    return;
                }
                String tail = logTail(launch.logFile(), 20);
                throw new IOException("Minecraft client exited immediately (exit code "
                        + process.exitValue() + ")"
                        + (tail.isBlank() ? "" : ": " + tail));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            close(launch);
            throw new IOException("Interrupted while starting Minecraft client", exception);
        }
    }

    @Override
    public void close(MinecraftClientLaunch launch) {
        Process process = launchedProcesses.remove(launch.pid());
        if (process != null && process.isAlive()) {
            process.destroy();
        }
    }

    static List<String> buildCommand(NbtCompound metadata, Path minecraftDir, String version,
                                     Path gameDir, Path nativesDir, String javaExecutable,
                                     String playerName, String address) throws IOException {
        return buildCommand(metadata, minecraftDir, version, gameDir, nativesDir, javaExecutable,
                playerName, address, MinecraftClientInstaller.currentEnvironment());
    }

    static List<String> buildCommand(NbtCompound metadata, Path minecraftDir, String version,
                                     Path gameDir, Path nativesDir, String javaExecutable,
                                     String playerName, String address,
                                     MinecraftClientInstaller.RuleEnvironment environment)
            throws IOException {
        Path root = minecraftDir.toAbsolutePath().normalize();
        List<String> classpathEntries = new ArrayList<>();
        for (MinecraftClientInstaller.LibraryArtifact library
                : MinecraftClientInstaller.allowedLibraries(metadata, environment)) {
            classpathEntries.add(MinecraftClientInstaller.librariesDirectory(root)
                    .resolve(library.path()).toAbsolutePath().normalize().toString());
        }
        classpathEntries.add(MinecraftClientInstaller.versionJar(root, version)
                .toAbsolutePath().normalize().toString());
        String classpath = String.join(File.pathSeparator, classpathEntries);
        String assetIndexId = requiredAssetIndexId(metadata);
        String versionType = metadata.get("type") instanceof NbtString type
                ? type.value() : "release";
        String launcherVersion = MinecraftClientProcessLauncher.class.getPackage()
                .getImplementationVersion();
        if (launcherVersion == null || launcherVersion.isBlank()) launcherVersion = "RedTrace";
        Map<String, String> replacements = new HashMap<>();
        replacements.put("auth_player_name", playerName);
        replacements.put("version_name", version);
        replacements.put("game_directory", gameDir.toAbsolutePath().normalize().toString());
        replacements.put("assets_root", MinecraftClientInstaller.assetsDirectory(root)
                .toAbsolutePath().normalize().toString());
        replacements.put("assets_index_name", assetIndexId);
        replacements.put("auth_uuid", offlineUuid(playerName));
        replacements.put("auth_access_token", "0");
        replacements.put("clientid", "0");
        replacements.put("auth_xuid", "0");
        replacements.put("version_type", versionType);
        replacements.put("natives_directory", nativesDir.toAbsolutePath().normalize().toString());
        replacements.put("launcher_name", "RedTrace");
        replacements.put("launcher_version", launcherVersion);
        replacements.put("classpath", classpath);
        List<String> command = new ArrayList<>();
        command.add(javaExecutable);
        command.add("-Xms256M");
        command.add("-Xmx2G");
        for (String argument : MinecraftClientInstaller.jvmArguments(metadata, environment)) {
            command.add(substitute(argument, replacements));
        }
        command.add(requiredString(metadata, "mainClass"));
        for (String argument : MinecraftClientInstaller.gameArguments(metadata, environment)) {
            command.add(substitute(argument, replacements));
        }
        if (!command.contains("--quickPlayMultiplayer")) {
            command.add("--quickPlayMultiplayer");
            command.add(address);
        }
        return command;
    }

    static String clientAddress(MinecraftServerSettings settings) {
        String host = settings.ip() == null ? "" : settings.ip().strip();
        if (host.isEmpty() || host.equals("0.0.0.0") || host.equals("::") || host.equals("*")) {
            host = "127.0.0.1";
        }
        if (host.contains(":") && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        return host + ":" + settings.port();
    }

    static String offlineUuid(String playerName) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + playerName)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * 首次导入本机最接近原版版本的 options.txt，再预写入 RedTrace 的语言与引导设置。
     * 导入来源只读取配置，不会修改原 Minecraft 安装。
     */
    static Optional<MinecraftOptionsImporter.ImportedOptions> prepareClientOptions(
            Path gameDir, String language) throws IOException {
        return prepareClientOptions(gameDir, language,
                MinecraftOptionsImporter.defaultInstallationRoots());
    }

    static Optional<MinecraftOptionsImporter.ImportedOptions> prepareClientOptions(
            Path gameDir, String language, List<Path> installationRoots) throws IOException {
        Optional<MinecraftOptionsImporter.ImportedOptions> imported =
                MinecraftOptionsImporter.importNearest(gameDir, installationRoots);
        ensureClientOptions(gameDir, language, imported.isPresent());
        return imported;
    }

    static void ensureClientOptions(Path gameDir, String language) throws IOException {
        ensureClientOptions(gameDir, language, false);
    }

    /**
     * 预写入客户端 options.txt：语言跟随 RedTrace 界面语言，首次启动关闭语言/辅助引导和多玩家警告，
     * 避免停留在首次启动设置页面；已有其他客户端选项保留。导入其他版本的配置时重置引导标记。
     */
    private static void ensureClientOptions(Path gameDir, String language, boolean resetOnboarding)
            throws IOException {
        String selectedLanguage = normalizeClientLanguage(language);
        Path options = gameDir.resolve("options.txt");
        if (!Files.exists(options)) {
            Files.createDirectories(gameDir);
            Files.writeString(options, "lang:" + selectedLanguage + "\n"
                    + "onboardAccessibility:false\n"
                    + "skipMultiplayerWarning:true\n", StandardCharsets.UTF_8);
            return;
        }
        List<String> lines = Files.readAllLines(options, StandardCharsets.UTF_8);
        List<String> updated = new ArrayList<>(lines.size() + 3);
        boolean languageFound = false;
        boolean onboardFound = false;
        boolean multiplayerWarningFound = false;
        for (String line : lines) {
            if (line.startsWith("lang:")) {
                updated.add("lang:" + selectedLanguage);
                languageFound = true;
            } else if (line.startsWith("onboardAccessibility:")) {
                updated.add(resetOnboarding ? "onboardAccessibility:false" : line);
                onboardFound = true;
            } else if (line.startsWith("skipMultiplayerWarning:")) {
                updated.add(resetOnboarding ? "skipMultiplayerWarning:true" : line);
                multiplayerWarningFound = true;
            } else {
                updated.add(line);
            }
        }
        if (!languageFound) updated.add("lang:" + selectedLanguage);
        if (!onboardFound) updated.add("onboardAccessibility:false");
        if (!multiplayerWarningFound) updated.add("skipMultiplayerWarning:true");
        Files.write(options, updated, StandardCharsets.UTF_8);
    }

    static String normalizeClientLanguage(String language) {
        String value = language == null ? "" : language.strip().toLowerCase(java.util.Locale.ROOT);
        if (value.matches("[a-z]{2,3}_[a-z]{2}")) return value;
        java.util.Locale locale = java.util.Locale.getDefault();
        String localeLanguage = locale.getLanguage().toLowerCase(java.util.Locale.ROOT);
        String localeCountry = locale.getCountry().toLowerCase(java.util.Locale.ROOT);
        if (!localeLanguage.isBlank() && !localeCountry.isBlank()) {
            return localeLanguage + "_" + localeCountry;
        }
        return "en_us";
    }

    private static ProxyConfig downloadProxy(MinecraftServerSettings settings) throws IOException {
        String raw = settings.proxy();
        if (raw == null || raw.isBlank()) return ProxyConfig.DIRECT;
        try {
            return ProxyConfig.parse(raw);
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid Minecraft client download proxy: "
                    + exception.getMessage(), exception);
        }
    }

    private static String clientJavaExecutable(String javaExecutable) {
        Path executable = Path.of(javaExecutable);
        if (isWindows() && executable.getFileName() != null
                && executable.getFileName().toString().equalsIgnoreCase("java.exe")) {
            Path windowless = executable.resolveSibling("javaw.exe");
            if (Files.isRegularFile(windowless)) return windowless.toString();
        }
        return javaExecutable;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    private static String safeFileName(String playerName) {
        StringBuilder result = new StringBuilder(playerName.length());
        for (int i = 0; i < playerName.length(); i++) {
            char value = playerName.charAt(i);
            result.append(value == '_' || value == '-' || Character.isLetterOrDigit(value)
                    ? value : '_');
        }
        return result.toString();
    }

    private static String requiredAssetIndexId(NbtCompound metadata) throws IOException {
        if (metadata.get("assetIndex") instanceof NbtCompound assetIndex
                && assetIndex.get("id") instanceof NbtString id) {
            return id.value();
        }
        throw new IOException("Minecraft client metadata is missing assetIndex.id");
    }

    private static String requiredString(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtString value) return value.value();
        throw new IOException("Minecraft client metadata is missing " + key);
    }

    private static String substitute(String text, Map<String, String> replacements) {
        String result = text;
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }

    private static String logTail(Path logFile, int lines) {
        try {
            List<String> all = Files.readAllLines(logFile, StandardCharsets.UTF_8);
            int from = Math.max(0, all.size() - Math.max(1, lines));
            return String.join(" | ", all.subList(from, all.size()));
        } catch (IOException | RuntimeException exception) {
            return "";
        }
    }
}
