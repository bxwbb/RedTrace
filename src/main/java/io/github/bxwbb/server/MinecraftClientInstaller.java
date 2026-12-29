package io.github.bxwbb.server;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 在 RedTrace 可配置的临时目录中准备官方 Java 版 26.3 客户端。
 *
 * <p>所有版本文件、库、资源、游戏目录、natives 和日志都放在可配置的 RedTrace 临时目录中，默认位于
 * jar 同目录的 minecraft-client 文件夹；客户端 jar、库和资源对象都来自 Mojang 官方元数据。</p>
 */
public final class MinecraftClientInstaller {
    private static final String RESOURCE_SERVER = "https://resources.download.minecraft.net/";
    private static final int DOWNLOAD_THREADS = 4;
    private static final int DOWNLOAD_ATTEMPTS = 3;

    public record RuleEnvironment(String osName, String arch) {
    }

    record LibraryArtifact(String path, String url, String sha1, long size) {
    }

    private record DownloadItem(Path target, String url, String sha1, long size) {
    }

    private MinecraftClientInstaller() {
    }

    /**
     * 解析 Minecraft 客户端临时目录。空配置表示 jar 同目录的 minecraft-client；相对路径按 jar 同目录解析，
     * 绝对路径直接使用。
     */
    public static Path clientDirectory(Path applicationDir, String configured) throws IOException {
        Path application = applicationDir.toAbsolutePath().normalize();
        String value = configured == null ? "" : configured.strip();
        if (value.isEmpty()) {
            return application.resolve("minecraft-client");
        }
        try {
            Path path = Path.of(value);
            if (!path.isAbsolute()) {
                path = application.resolve(path);
            }
            return path.toAbsolutePath().normalize();
        } catch (RuntimeException exception) {
            throw new IOException("Invalid Minecraft client directory: " + value, exception);
        }
    }

    public static Path versionDirectory(Path minecraftDir, String version) {
        return minecraftDir.resolve("versions").resolve(version);
    }

    public static Path versionJson(Path minecraftDir, String version) {
        return versionDirectory(minecraftDir, version).resolve(version + ".json");
    }

    public static Path versionJar(Path minecraftDir, String version) {
        return versionDirectory(minecraftDir, version).resolve(version + ".jar");
    }

    public static Path librariesDirectory(Path minecraftDir) {
        return minecraftDir.resolve("libraries");
    }

    public static Path assetsDirectory(Path minecraftDir) {
        return minecraftDir.resolve("assets");
    }

    public static Path assetIndexFile(Path minecraftDir, String assetIndexId) {
        return assetsDirectory(minecraftDir).resolve("indexes").resolve(assetIndexId + ".json");
    }

    /**
     * 确保 26.3 客户端版本元数据、客户端 jar、所需库和资源对象都已存在，返回解析后的版本元数据。
     * 临时目录中已有的客户端文件会被复用；只有缺失或不完整的文件才会从官方地址下载。
     */
    public static NbtCompound ensureInstalled(Path minecraftDir, String version, ProxyConfig proxy)
            throws IOException {
        return ensureInstalled(minecraftDir, version, proxy, ignored -> { });
    }

    /** 带进度回调的客户端准备入口；回调可能来自多个下载线程，字段均为不可变快照。 */
    public static NbtCompound ensureInstalled(Path minecraftDir, String version, ProxyConfig proxy,
                                              Consumer<MinecraftClientProgress> progress)
            throws IOException {
        Objects.requireNonNull(minecraftDir, "minecraftDir");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(progress, "progress");
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.PREPARING, 0, 0, 0, 0));
        Path root = minecraftDir.toAbsolutePath().normalize();
        Files.createDirectories(versionDirectory(root, version));
        NbtCompound metadata = readLocalMetadata(versionJson(root, version));
        if (metadata == null) {
            metadata = downloadVersionMetadata(root, version, proxy);
        }
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.CHECKING, 0, 0, 0, 0));
        NbtCompound client = requiredCompound(requiredCompound(metadata, "downloads"), "client");
        downloadSingleWithProgress(new DownloadItem(versionJar(root, version),
                        requiredString(client, "url"), requiredString(client, "sha1"),
                        requiredLong(client, "size")), proxy, true, progress, 0, 1);
        ensureLibraries(root, metadata, proxy, progress);
        ensureAssets(root, metadata, proxy, progress);
        return metadata;
    }

    private static NbtCompound readLocalMetadata(Path path) {
        if (!Files.isRegularFile(path)) return null;
        try {
            NbtCompound parsed = parseCompound(Files.readAllBytes(path), "Minecraft client version metadata");
            return looksUsable(parsed) ? parsed : null;
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    private static boolean looksUsable(NbtCompound metadata) {
        return metadata.get("downloads") instanceof NbtCompound downloads
                && downloads.get("client") instanceof NbtCompound
                && metadata.get("libraries") instanceof NbtList
                && metadata.get("assetIndex") instanceof NbtCompound
                && metadata.get("arguments") instanceof NbtCompound
                && metadata.get("mainClass") instanceof NbtString;
    }

    private static NbtCompound downloadVersionMetadata(Path minecraftDir, String version, ProxyConfig proxy)
            throws IOException {
        NbtCompound manifest = parseCompound(
                HttpLite.getBytes(MinecraftServerInstaller.MANIFEST_URL, proxy), "version manifest");
        NbtList versions = requiredList(manifest, "versions");
        String url = null;
        String sha1 = null;
        for (int i = 0; i < versions.size(); i++) {
            if (!(versions.get(i) instanceof NbtCompound entry)) continue;
            if (entry.get("id") instanceof NbtString id && id.value().equals(version)) {
                if (entry.get("url") instanceof NbtString value) url = value.value();
                if (entry.get("sha1") instanceof NbtString value) sha1 = value.value();
                break;
            }
        }
        if (url == null || url.isBlank()) {
            throw new IOException("Minecraft version " + version + " not found in manifest");
        }
        byte[] bytes = HttpLite.getBytes(url, proxy);
        if (sha1 != null && !sha1.isBlank() && !sha1.equalsIgnoreCase(sha1(bytes))) {
            throw new IOException("Minecraft client version metadata SHA-1 mismatch");
        }
        NbtCompound metadata = parseCompound(bytes, "Minecraft client version metadata");
        if (!looksUsable(metadata)) {
            throw new IOException("Mojang client metadata is incomplete for " + version);
        }
        Path directory = versionDirectory(minecraftDir, version);
        Files.createDirectories(directory);
        Path target = versionJson(minecraftDir, version);
        Path temporary = target.resolveSibling(target.getFileName().toString() + ".part");
        try {
            Files.write(temporary, bytes);
            moveReplacing(temporary, target);
        } catch (IOException | RuntimeException exception) {
            Files.deleteIfExists(temporary);
            throw exception;
        }
        return metadata;
    }

    private static void ensureLibraries(Path minecraftDir, NbtCompound metadata, ProxyConfig proxy,
                                        Consumer<MinecraftClientProgress> progress) throws IOException {
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.CHECKING, 0, 0, 0, 0));
        Path librariesRoot = librariesDirectory(minecraftDir).toAbsolutePath().normalize();
        Map<Path, DownloadItem> missing = new LinkedHashMap<>();
        for (LibraryArtifact artifact : allowedLibraries(metadata, currentEnvironment())) {
            Path target = librariesRoot.resolve(artifact.path()).normalize();
            if (!target.startsWith(librariesRoot)) {
                throw new IOException("Minecraft client library path escapes libraries directory: "
                        + artifact.path());
            }
            if (!validExisting(target, artifact.size(), artifact.sha1(), false)) {
                missing.putIfAbsent(target,
                        new DownloadItem(target, artifact.url(), artifact.sha1(), artifact.size()));
            }
        }
        downloadAll(missing.values(), proxy, progress);
    }

    private static void ensureAssets(Path minecraftDir, NbtCompound metadata, ProxyConfig proxy,
                                     Consumer<MinecraftClientProgress> progress) throws IOException {
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.CHECKING, 0, 0, 0, 0));
        NbtCompound assetIndex = requiredCompound(metadata, "assetIndex");
        String assetIndexId = requiredString(assetIndex, "id");
        Path indexPath = assetIndexFile(minecraftDir.toAbsolutePath().normalize(), assetIndexId);
        downloadSingleWithProgress(new DownloadItem(indexPath, requiredString(assetIndex, "url"),
                requiredString(assetIndex, "sha1"), requiredLong(assetIndex, "size")),
                proxy, true, progress, 0, 1);
        NbtCompound index = parseCompound(Files.readAllBytes(indexPath), "Minecraft client asset index");
        NbtCompound objects = requiredCompound(index, "objects");
        Path objectsRoot = assetsDirectory(minecraftDir.toAbsolutePath().normalize())
                .resolve("objects").normalize();
        Map<Path, DownloadItem> missing = new LinkedHashMap<>();
        for (String name : objects.keys()) {
            if (!(objects.get(name) instanceof NbtCompound object)) continue;
            String hash = requiredString(object, "hash");
            long size = requiredLong(object, "size");
            if (hash.length() < 2) {
                throw new IOException("Invalid Minecraft asset hash: " + hash);
            }
            Path target = objectsRoot.resolve(hash.substring(0, 2)).resolve(hash).normalize();
            if (!target.startsWith(objectsRoot)) {
                throw new IOException("Minecraft asset path escapes assets directory: " + hash);
            }
            if (!validExisting(target, size, hash, false)) {
                missing.putIfAbsent(target, new DownloadItem(target,
                        RESOURCE_SERVER + hash.substring(0, 2) + "/" + hash, hash, size));
            }
        }
        downloadAll(missing.values(), proxy, progress);
    }

    private static void downloadAll(Collection<DownloadItem> items, ProxyConfig proxy,
                                    Consumer<MinecraftClientProgress> progress) throws IOException {
        if (items.isEmpty()) return;
        List<DownloadItem> itemList = new ArrayList<>(items);
        long totalBytes = 0;
        AtomicLong[] currentBytes = new AtomicLong[itemList.size()];
        for (int i = 0; i < itemList.size(); i++) {
            totalBytes += itemList.get(i).size();
            currentBytes[i] = new AtomicLong();
        }
        long total = totalBytes;
        AtomicLong completedBytes = new AtomicLong();
        AtomicInteger completedFiles = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(
                Math.min(DOWNLOAD_THREADS, itemList.size()), runnable -> {
                    Thread thread = new Thread(runnable, "RedTrace-Minecraft-client-download");
                    thread.setDaemon(true);
                    return thread;
                });
        List<Future<?>> futures = new ArrayList<>(itemList.size());
        try {
            for (int index = 0; index < itemList.size(); index++) {
                int itemIndex = index;
                futures.add(executor.submit(() -> {
                    DownloadItem item = itemList.get(itemIndex);
                    downloadSingle(item, proxy, false, (received, ignored) -> {
                        long previous = currentBytes[itemIndex].getAndSet(received);
                        completedBytes.addAndGet(received - previous);
                        progress.accept(new MinecraftClientProgress(
                                MinecraftClientProgress.Stage.DOWNLOADING,
                                completedFiles.get(), itemList.size(),
                                Math.max(0, Math.min(completedBytes.get(), total)),
                                total));
                    });
                    long previous = currentBytes[itemIndex].getAndSet(item.size());
                    completedBytes.addAndGet(item.size() - previous);
                    int finished = completedFiles.incrementAndGet();
                    progress.accept(new MinecraftClientProgress(
                            MinecraftClientProgress.Stage.DOWNLOADING,
                            finished, itemList.size(),
                            Math.max(0, Math.min(completedBytes.get(), total)),
                            total));
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while downloading Minecraft client files", exception);
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause();
                    if (cause instanceof IOException io) throw io;
                    if (cause instanceof RuntimeException runtime) throw runtime;
                    throw new IOException("Minecraft client download failed", cause);
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static void downloadSingleWithProgress(DownloadItem item, ProxyConfig proxy,
                                                   boolean verifyExistingHash,
                                                   Consumer<MinecraftClientProgress> progress,
                                                   int completedBefore, int totalFiles)
            throws IOException {
        if (validExisting(item.target(), item.size(), item.sha1(), verifyExistingHash)) {
            return;
        }
        downloadSingle(item, proxy, verifyExistingHash, (received, ignored) ->
                progress.accept(new MinecraftClientProgress(
                        MinecraftClientProgress.Stage.DOWNLOADING,
                        completedBefore, totalFiles,
                        Math.max(0, Math.min(received, item.size())), item.size())));
        progress.accept(new MinecraftClientProgress(
                MinecraftClientProgress.Stage.DOWNLOADING,
                completedBefore + 1, totalFiles, item.size(), item.size()));
    }

    private static void downloadSingle(DownloadItem item, ProxyConfig proxy, boolean verifyExistingHash,
                                       MinecraftServerInstaller.ProgressListener listener) throws IOException {
        if (validExisting(item.target(), item.size(), item.sha1(), verifyExistingHash)) return;
        Files.createDirectories(item.target().getParent());
        Path temporary = item.target().resolveSibling(item.target().getFileName().toString() + ".part");
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= DOWNLOAD_ATTEMPTS; attempt++) {
            try {
                HttpLite.download(item.url(), temporary, proxy, listener);
                long actualSize = Files.size(temporary);
                if (actualSize != item.size()) {
                    throw new IOException("Minecraft client download size mismatch for " + item.target()
                            + ": expected " + item.size() + ", got " + actualSize);
                }
                String actualSha1 = MinecraftServerInstaller.sha1(temporary);
                if (!actualSha1.equalsIgnoreCase(item.sha1())) {
                    throw new IOException("Minecraft client download SHA-1 mismatch for " + item.target());
                }
                moveReplacing(temporary, item.target());
                return;
            } catch (IOException exception) {
                lastFailure = exception;
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
                if (attempt < DOWNLOAD_ATTEMPTS) {
                    try {
                        Thread.sleep(250L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted while downloading " + item.url(), interrupted);
                    }
                }
            } catch (RuntimeException exception) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
                throw exception;
            }
        }
        throw new IOException("Failed to download Minecraft client file " + item.url()
                + " after " + DOWNLOAD_ATTEMPTS + " attempts: "
                + (lastFailure == null ? "unknown error" : lastFailure.getMessage()), lastFailure);
    }

    private static boolean validExisting(Path path, long size, String sha1, boolean verifyHash)
            throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) != size) return false;
        return !verifyHash || sha1.equalsIgnoreCase(MinecraftServerInstaller.sha1(path));
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static List<LibraryArtifact> allowedLibraries(NbtCompound metadata, RuleEnvironment environment)
            throws IOException {
        NbtList libraries = requiredList(metadata, "libraries");
        List<LibraryArtifact> result = new ArrayList<>();
        for (int i = 0; i < libraries.size(); i++) {
            if (!(libraries.get(i) instanceof NbtCompound library)) continue;
            if (!rulesAllow(library, environment)) continue;
            if (!(library.get("downloads") instanceof NbtCompound downloads)) continue;
            if (!(downloads.get("artifact") instanceof NbtCompound artifact)) continue;
            result.add(new LibraryArtifact(requiredString(artifact, "path"),
                    requiredString(artifact, "url"), requiredString(artifact, "sha1"),
                    requiredLong(artifact, "size")));
        }
        return result;
    }

    static List<String> jvmArguments(NbtCompound metadata, RuleEnvironment environment) throws IOException {
        return selectedArguments(requiredCompound(metadata, "arguments"), "jvm", environment);
    }

    static List<String> gameArguments(NbtCompound metadata, RuleEnvironment environment) throws IOException {
        return selectedArguments(requiredCompound(metadata, "arguments"), "game", environment);
    }

    private static List<String> selectedArguments(NbtCompound arguments, String key,
                                                  RuleEnvironment environment) throws IOException {
        NbtList entries = requiredList(arguments, key);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            NbtTag entry = entries.get(i);
            if (entry instanceof NbtString string) {
                result.add(string.value());
            } else if (entry instanceof NbtCompound object && rulesAllow(object, environment)) {
                NbtTag value = object.get("value");
                if (value instanceof NbtString string) {
                    result.add(string.value());
                } else if (value instanceof NbtList list) {
                    for (int j = 0; j < list.size(); j++) {
                        if (list.get(j) instanceof NbtString string) result.add(string.value());
                    }
                }
            }
        }
        return result;
    }

    static boolean rulesAllow(NbtCompound node, RuleEnvironment environment) {
        if (!(node.get("rules") instanceof NbtList rules) || rules.size() == 0) return true;
        for (int i = 0; i < rules.size(); i++) {
            if (!(rules.get(i) instanceof NbtCompound rule)) continue;
            if (!ruleMatches(rule, environment)) continue;
            String action = rule.get("action") instanceof NbtString value ? value.value() : "";
            return action.equalsIgnoreCase("allow");
        }
        return false;
    }

    private static boolean ruleMatches(NbtCompound rule, RuleEnvironment environment) {
        if (rule.get("features") instanceof NbtCompound) return false;
        if (rule.get("os") instanceof NbtCompound os) {
            if (os.get("name") instanceof NbtString name
                    && !environment.osName().equals(name.value().toLowerCase(Locale.ROOT))) {
                return false;
            }
            if (os.get("arch") instanceof NbtString arch
                    && !architectureMatches(arch.value(), environment.arch())) {
                return false;
            }
            if (os.get("versionRange") instanceof NbtCompound) return false;
        }
        return true;
    }

    private static boolean architectureMatches(String ruleArchitecture, String currentArchitecture) {
        String arch = ruleArchitecture.toLowerCase(Locale.ROOT);
        if (arch.equals("x86")) return currentArchitecture.equals("x86");
        if (arch.equals("x86_64") || arch.equals("amd64")) {
            return currentArchitecture.equals("x86_64");
        }
        if (arch.equals("arm64") || arch.equals("aarch64")) {
            return currentArchitecture.equals("aarch64");
        }
        return currentArchitecture.equals(arch);
    }

    static RuleEnvironment currentEnvironment() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String osName;
        if (os.contains("win")) osName = "windows";
        else if (os.contains("mac") || os.contains("darwin")) osName = "osx";
        else osName = "linux";
        String rawArchitecture = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String architecture;
        if (rawArchitecture.equals("amd64") || rawArchitecture.equals("x86_64")) {
            architecture = "x86_64";
        } else if (rawArchitecture.equals("aarch64") || rawArchitecture.equals("arm64")) {
            architecture = "aarch64";
        } else if (rawArchitecture.contains("x86") || rawArchitecture.equals("i386")
                || rawArchitecture.equals("i686")) {
            architecture = "x86";
        } else {
            architecture = rawArchitecture;
        }
        return new RuleEnvironment(osName, architecture);
    }

    private static NbtCompound parseCompound(byte[] bytes, String description) throws IOException {
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            NbtTag parsed = SnbtParser.parse(text);
            if (!(parsed instanceof NbtCompound compound)) {
                throw new IOException(description + " is not a compound object");
            }
            return compound;
        } catch (IOException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IOException(description + " is invalid: " + exception.getMessage(), exception);
        }
    }

    private static NbtCompound requiredCompound(NbtCompound parent, String key) throws IOException {
        NbtTag value = parent.get(key);
        if (value instanceof NbtCompound compound) return compound;
        throw new IOException("Minecraft client metadata is missing " + key);
    }

    private static NbtList requiredList(NbtCompound parent, String key) throws IOException {
        NbtTag value = parent.get(key);
        if (value instanceof NbtList list) return list;
        throw new IOException("Minecraft client metadata is missing " + key);
    }

    private static String requiredString(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtString value) return value.value();
        throw new IOException("Minecraft client metadata is missing " + key);
    }

    private static long requiredLong(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtScalar scalar && !(scalar instanceof NbtString)) {
            return scalar.asLong();
        }
        throw new IOException("Minecraft client metadata is missing " + key);
    }

    private static String sha1(byte[] bytes) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-1");
            return java.util.HexFormat.of().formatHex(digest.digest(bytes));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-1 is unavailable", exception);
        }
    }
}
