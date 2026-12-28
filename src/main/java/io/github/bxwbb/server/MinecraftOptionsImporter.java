package io.github.bxwbb.server;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 查找本机已安装的 Minecraft 版本，并把版本最接近的原版客户端 options.txt 首次导入 RedTrace 的客户端目录。
 *
 * <p>先按“原版版本”优先于模组版；原版之间再比较版本号与发布阶段，优先正式版、较新的预发布/快照。
 * 同一版本优先使用版本隔离目录中的配置，其次才是安装根目录共享的 options.txt。
 * 官方启动器目录优先于第三方启动器配置的目录；多个 BakaXL 游戏目录也会自动纳入候选。</p>
 */
final class MinecraftOptionsImporter {
    private static final String TARGET_VERSION = MinecraftServerInstaller.VERSION;
    private static final Pattern NUMERIC_VERSION = Pattern.compile("^(\\d+(?:\\.\\d+)+)");
    private static final Pattern OFFICIAL_SUFFIX = Pattern.compile(
            "^-(snapshot|pre|rc)(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEEKLY_SNAPSHOT = Pattern.compile(
            "^(\\d{2})w(\\d{2})([a-z])$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VANILLA_RELEASE = Pattern.compile("^\\d+(?:\\.\\d+)+$");
    private static final Pattern VANILLA_PRERELEASE = Pattern.compile(
            "^\\d+(?:\\.\\d+)+-(?:pre|rc)\\d+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VANILLA_DOTTED_SNAPSHOT = Pattern.compile(
            "^\\d+(?:\\.\\d+)+-snapshot-\\d+$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> BOOTSTRAP_KEYS = Set.of(
            "lang", "onboardAccessibility", "skipMultiplayerWarning");

    record ImportedOptions(String versionId, Path source) {
    }

    private record VersionKey(long numericDistance, int phaseRank, int phaseOrder, long weeklyOrder) {
    }

    private record Candidate(String versionId, Path optionsFile, boolean isolated,
                             int installationRank, VersionKey key) implements Comparable<Candidate> {
        @Override
        public int compareTo(Candidate other) {
            int result = Integer.compare(isVanillaVersion(versionId) ? 0 : 1,
                    isVanillaVersion(other.versionId) ? 0 : 1);
            if (result != 0) {
                return result;
            }
            result = Long.compare(key.numericDistance, other.key.numericDistance);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(other.key.phaseRank, key.phaseRank);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(other.key.phaseOrder, key.phaseOrder);
            if (result != 0) {
                return result;
            }
            result = Long.compare(other.key.weeklyOrder, key.weeklyOrder);
            if (result != 0) {
                return result;
            }
            result = Boolean.compare(other.isolated, isolated);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(installationRank, other.installationRank);
            if (result != 0) {
                return result;
            }
            return versionId.compareTo(other.versionId);
        }
    }

    private MinecraftOptionsImporter() {
    }

    static Optional<ImportedOptions> importNearest(Path gameDir) {
        return importNearest(gameDir, defaultInstallationRoots());
    }

    static Optional<ImportedOptions> importNearest(Path gameDir, List<Path> installationRoots) {
        if (gameDir == null || !needsImport(gameDir)) {
            return Optional.empty();
        }
        List<Candidate> candidates = new ArrayList<>(collectCandidates(installationRoots));
        candidates.sort(Comparator.naturalOrder());
        Path target = gameDir.resolve("options.txt").toAbsolutePath().normalize();
        for (Candidate candidate : candidates) {
            Path source = candidate.optionsFile.toAbsolutePath().normalize();
            if (source.equals(target)) {
                continue;
            }
            try {
                copyOptions(source, target);
                return Optional.of(new ImportedOptions(candidate.versionId, source));
            } catch (IOException | RuntimeException ignored) {
                // 某个来源不可读时继续尝试下一个；导入失败不能阻止客户端启动。
            }
        }
        return Optional.empty();
    }

    /**
     * 只在目标尚未配置或仍是 RedTrace 首次启动生成的最小文件时导入，避免覆盖玩家在 RedTrace
     * 启动的客户端里改好的设置。
     */
    static boolean needsImport(Path gameDir) {
        if (gameDir == null) {
            return false;
        }
        Path options = gameDir.resolve("options.txt");
        if (!Files.exists(options)) {
            return true;
        }
        if (!Files.isRegularFile(options)) {
            return false;
        }
        try {
            for (String raw : Files.readAllLines(options, StandardCharsets.UTF_8)) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon <= 0
                        || !BOOTSTRAP_KEYS.contains(line.substring(0, colon).strip())) {
                    return false;
                }
            }
            return true;
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }

    private static List<Candidate> collectCandidates(List<Path> installationRoots) {
        if (installationRoots == null || installationRoots.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<Path> roots = new LinkedHashSet<>();
        for (Path root : installationRoots) {
            if (root != null) {
                roots.add(root.toAbsolutePath().normalize());
            }
        }
        Map<Path, Boolean> usabilityCache = new HashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        int installationRank = 0;
        for (Path root : roots) {
            List<Path> versionDirectories = versionDirectories(root);
            if (!versionDirectories.isEmpty()) {
                Path sharedOptions = root.resolve("options.txt");
                boolean sharedUsable = isUsableOptions(sharedOptions, usabilityCache);
                for (Path versionDirectory : versionDirectories) {
                    String versionId = versionDirectory.getFileName().toString();
                    Path isolated = versionDirectory.resolve("options.txt");
                    if (!isUsableOptions(isolated, usabilityCache)) {
                        isolated = versionDirectory.resolve("game").resolve("options.txt");
                        if (!isUsableOptions(isolated, usabilityCache)) {
                            isolated = null;
                        }
                    }
                    if (isolated != null) {
                        candidates.add(new Candidate(versionId, isolated, true, installationRank,
                                versionKey(versionId)));
                    } else if (sharedUsable) {
                        candidates.add(new Candidate(versionId, sharedOptions, false, installationRank,
                                versionKey(versionId)));
                    }
                }
            }
            installationRank++;
        }
        return candidates;
    }

    private static List<Path> versionDirectories(Path root) {
        Path versions = root.resolve("versions");
        if (!Files.isDirectory(versions)) {
            return List.of();
        }
        List<Path> directories = new ArrayList<>();
        try (Stream<Path> entries = Files.list(versions)) {
            entries.filter(Files::isDirectory).forEach(directories::add);
        } catch (IOException | RuntimeException exception) {
            return List.of();
        }
        directories.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return directories;
    }

    private static boolean isUsableOptions(Path options, Map<Path, Boolean> cache) {
        Path normalized = options.toAbsolutePath().normalize();
        return cache.computeIfAbsent(normalized, path -> {
            try {
                if (!Files.isRegularFile(path) || Files.size(path) == 0) {
                    return false;
                }
                for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    String line = raw.strip();
                    int colon = line.indexOf(':');
                    if (colon > 0 && colon < line.length() - 1) {
                        return true;
                    }
                }
                return false;
            } catch (IOException | RuntimeException exception) {
                return false;
            }
        });
    }

    private static void copyOptions(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), "options-import-", ".tmp");
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static VersionKey versionKey(String versionId) {
        if (versionId == null) {
            return new VersionKey(Long.MAX_VALUE, 0, 0, 0);
        }
        String id = versionId.strip();
        Matcher numeric = NUMERIC_VERSION.matcher(id);
        if (numeric.find()) {
            long value = encodeVersion(numeric.group(1));
            long target = encodeVersion(TARGET_VERSION);
            int phaseRank = 4;
            int phaseOrder = 0;
            String suffix = id.substring(numeric.end());
            if (!suffix.isEmpty()) {
                Matcher official = OFFICIAL_SUFFIX.matcher(suffix);
                if (official.matches()) {
                    phaseRank = switch (official.group(1).toLowerCase(Locale.ROOT)) {
                        case "rc" -> 3;
                        case "pre" -> 2;
                        case "snapshot" -> 1;
                        default -> 0;
                    };
                    phaseOrder = parseVersionNumber(official.group(2));
                } else {
                    phaseRank = 0;
                }
            }
            return new VersionKey(Math.abs(value - target), phaseRank, phaseOrder, 0);
        }
        Matcher weekly = WEEKLY_SNAPSHOT.matcher(id);
        if (weekly.matches()) {
            int year = 2000 + parseVersionNumber(weekly.group(1));
            int week = parseVersionNumber(weekly.group(2));
            int letter = Character.toLowerCase(weekly.group(3).charAt(0)) - 'a';
            long weeklyOrder = ((long) year * 100 + week) * 26 + Math.max(0, letter);
            return new VersionKey(Long.MAX_VALUE, 0, 0, weeklyOrder);
        }
        return new VersionKey(Long.MAX_VALUE, 0, 0, 0);
    }

    private static long encodeVersion(String version) {
        String[] parts = version.split("\\.");
        long result = 0;
        for (int i = 0; i < 3; i++) {
            int part = i < parts.length ? parseVersionNumber(parts[i]) : 0;
            result = result * 1000 + Math.min(part, 999);
        }
        return result;
    }

    private static int parseVersionNumber(String value) {
        try {
            return Math.max(0, Integer.parseInt(value));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static boolean isVanillaVersion(String versionId) {
        if (versionId == null) {
            return false;
        }
        String id = versionId.strip();
        return VANILLA_RELEASE.matcher(id).matches()
                || VANILLA_PRERELEASE.matcher(id).matches()
                || VANILLA_DOTTED_SNAPSHOT.matcher(id).matches()
                || WEEKLY_SNAPSHOT.matcher(id).matches();
    }

    static List<Path> defaultInstallationRoots() {
        LinkedHashSet<Path> roots = new LinkedHashSet<>();
        Path home = homeDirectory();
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path appData = environmentPath("APPDATA");
        Path localAppData = environmentPath("LOCALAPPDATA");
        if (osName.contains("win")) {
            Path roaming = appData != null
                    ? appData
                    : home.resolve("AppData").resolve("Roaming");
            addRoot(roots, roaming.resolve(".minecraft"));
            if (localAppData != null) {
                addRoot(roots, localAppData.resolve("Packages")
                        .resolve("Microsoft.4297127D64EC6_8wekyb3d8bbwe")
                        .resolve("LocalCache").resolve("Local").resolve("minecraft"));
            }
            for (Path root : bakaXlDirectories(
                    roaming.resolve("BakaXL").resolve("CoreDirectory.json"))) {
                addRoot(roots, root);
            }
        } else if (osName.contains("mac")) {
            addRoot(roots, home.resolve("Library").resolve("Application Support")
                    .resolve("minecraft"));
        } else {
            addRoot(roots, home.resolve(".minecraft"));
        }
        return List.copyOf(roots);
    }

    static List<Path> bakaXlDirectories(Path configurationFile) {
        if (configurationFile == null || !Files.isRegularFile(configurationFile)) {
            return List.of();
        }
        try {
            NbtTag parsed = SnbtParser.parse(
                    Files.readString(configurationFile, StandardCharsets.UTF_8));
            if (!(parsed instanceof NbtCompound root)
                    || !(root.get("directories") instanceof NbtCompound directories)) {
                return List.of();
            }
            List<Path> result = new ArrayList<>();
            for (String raw : directories.keys()) {
                String value = raw == null ? "" : raw.strip();
                if (value.isEmpty()) {
                    continue;
                }
                try {
                    Path path = Path.of(value);
                    result.add(path.isAbsolute()
                            ? path.normalize()
                            : configurationFile.getParent().resolve(path).normalize());
                } catch (InvalidPathException ignored) {
                    // 忽略无法解析的第三方启动器目录项。
                }
            }
            return result;
        } catch (IOException | RuntimeException exception) {
            return List.of();
        }
    }

    private static Path environmentPath(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Path.of(value);
        } catch (InvalidPathException exception) {
            return null;
        }
    }

    private static Path homeDirectory() {
        String value = System.getProperty("user.home", "");
        if (value.isBlank()) {
            value = System.getenv("USERPROFILE");
        }
        if (value == null || value.isBlank()) {
            value = ".";
        }
        return Path.of(value);
    }

    private static void addRoot(LinkedHashSet<Path> roots, Path root) {
        if (root != null) {
            roots.add(root.toAbsolutePath().normalize());
        }
    }
}
