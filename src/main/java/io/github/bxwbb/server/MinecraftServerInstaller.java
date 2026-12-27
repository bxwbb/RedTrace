package io.github.bxwbb.server;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 从 Mojang 官方元数据下载、校验 Minecraft Java 版 26.3 服务端，并管理 EULA 文件。 */
public final class MinecraftServerInstaller {
    public static final String VERSION = "26.3";
    public static final String MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    public static final String EULA_URL = "https://aka.ms/MinecraftEULA";

    public record Artifact(String version, String url, String sha1, long size, int requiredJava) {
    }

    @FunctionalInterface
    public interface ProgressListener {
        void update(long received, long total);
    }

    private MinecraftServerInstaller() {
    }

    public static Path serverDirectory(Path applicationDir) {
        return applicationDir.resolve("minecraft-server").resolve(VERSION);
    }

    public static Path serverJar(Path applicationDir) {
        return serverDirectory(applicationDir).resolve("server.jar");
    }

    public static Path eulaFile(Path applicationDir) {
        return serverDirectory(applicationDir).resolve("eula.txt");
    }

    /** 已下载且通过校验的 26.3 服务端（由本程序留下 .sha1 标记）。 */
    public static boolean isInstalled(Path applicationDir) {
        return Files.isRegularFile(serverJar(applicationDir))
                && Files.isRegularFile(serverDirectory(applicationDir).resolve("server.jar.sha1"));
    }

    public static Artifact fetchArtifact(ProxyConfig proxy) throws IOException {
        return fetchArtifact(MANIFEST_URL, VERSION, proxy);
    }

    static Artifact fetchArtifact(String manifestUrl, String version, ProxyConfig proxy) throws IOException {
        NbtCompound manifest = parseCompound(HttpLite.getBytes(manifestUrl, proxy), "version manifest");
        NbtList versions = requireList(manifest, "versions");
        String versionUrl = null;
        for (int i = 0; i < versions.size(); i++) {
            if (!(versions.get(i) instanceof NbtCompound entry)) continue;
            if (entry.get("id") instanceof NbtString id && id.value().equals(version)) {
                if (entry.get("url") instanceof NbtString url) versionUrl = url.value();
                break;
            }
        }
        if (versionUrl == null) throw new IOException("Minecraft version " + version + " not found in manifest");
        NbtCompound metadata = parseCompound(HttpLite.getBytes(versionUrl, proxy), "version metadata");
        NbtCompound downloads = requireCompound(metadata, "downloads");
        NbtCompound server = requireCompound(downloads, "server");
        String url = string(server, "url");
        String sha1 = string(server, "sha1");
        long size = number(server, "size");
        int requiredJava = 0;
        if (metadata.get("javaVersion") instanceof NbtCompound javaVersion
                && javaVersion.get("majorVersion") instanceof NbtScalar major) {
            requiredJava = (int) major.asLong();
        }
        if (url.isBlank() || sha1.isBlank() || size <= 0) {
            throw new IOException("Mojang server metadata is incomplete for " + version);
        }
        return new Artifact(version, url, sha1, size, requiredJava);
    }

    /** 下载服务端到临时文件，校验 SHA-1 与大小后原子替换 server.jar。 */
    public static Path install(Path applicationDir, ProxyConfig proxy, ProgressListener listener) throws IOException {
        Artifact artifact = fetchArtifact(proxy);
        return install(applicationDir, artifact, proxy, listener);
    }

    static Path install(Path applicationDir, Artifact artifact, ProxyConfig proxy, ProgressListener listener)
            throws IOException {
        Path directory = serverDirectory(applicationDir);
        Files.createDirectories(directory);
        Path target = serverJar(applicationDir);
        Path temporary = directory.resolve("server.jar.part");
        try {
            HttpLite.download(artifact.url(), temporary, proxy,
                    listener == null ? (received, total) -> { } : listener);
            long downloaded = Files.size(temporary);
            if (downloaded != artifact.size()) {
                throw new IOException("server size mismatch: expected " + artifact.size() + ", got " + downloaded);
            }
            String actualSha1 = sha1(temporary);
            if (!actualSha1.equalsIgnoreCase(artifact.sha1())) {
                throw new IOException("server SHA-1 mismatch: expected " + artifact.sha1() + ", got " + actualSha1);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(directory.resolve("server.jar.sha1"), actualSha1 + "\n",
                    StandardCharsets.UTF_8);
            return target;
        } catch (IOException | RuntimeException exception) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
            }
            throw exception;
        }
    }

    public static String sha1(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-1 is unavailable", exception);
        }
    }

    /** 写入原版服务端读取的 eula.txt；只有用户明确同意后才会写 eula=true。 */
    public static void writeEula(Path applicationDir, boolean accepted) throws IOException {
        Path directory = serverDirectory(applicationDir);
        if (!accepted && !Files.isDirectory(directory)) return;
        Files.createDirectories(directory);
        String content = "# Minecraft EULA: " + EULA_URL + "\n"
                + "# By changing the setting below to TRUE you indicate your agreement to the EULA.\n"
                + "eula=" + (accepted ? "true" : "false") + "\n";
        Files.writeString(eulaFile(applicationDir), content, StandardCharsets.UTF_8);
    }

    private static NbtCompound parseCompound(byte[] bytes, String description) throws IOException {
        try {
            NbtTag parsed = SnbtParser.parse(new String(bytes, StandardCharsets.UTF_8));
            if (!(parsed instanceof NbtCompound compound)) {
                throw new IOException("invalid " + description + " JSON");
            }
            return compound;
        } catch (RuntimeException exception) {
            throw new IOException("invalid " + description + " JSON", exception);
        }
    }

    private static NbtCompound requireCompound(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtCompound compound) return compound;
        throw new IOException("missing JSON object: " + key);
    }

    private static NbtList requireList(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtList list) return list;
        throw new IOException("missing JSON array: " + key);
    }

    private static String string(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtString text) return text.value();
        throw new IOException("missing JSON string: " + key);
    }

    private static long number(NbtCompound parent, String key) throws IOException {
        if (parent.get(key) instanceof NbtScalar number && !(parent.get(key) instanceof NbtString)) {
            return number.asLong();
        }
        throw new IOException("missing JSON number: " + key);
    }
}
