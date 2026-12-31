package io.github.bxwbb.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** Minecraft 服务器目录的文件清理与本地 EULA 状态检查。 */
public final class MinecraftServerFiles {
    public static final String SERVER_JAR = "server.jar";
    public static final String SERVER_CHECKSUM = "server.jar.sha1";
    public static final String EULA_FILE = "eula.txt";
    public static final String SERVER_PROPERTIES = "server.properties";
    private static final Set<String> PRESERVED = Set.of(
            SERVER_JAR, SERVER_CHECKSUM, EULA_FILE, SERVER_PROPERTIES);

    private MinecraftServerFiles() {
    }

    /** 传入的数据包根目录是否为真实数据包（包含 data 目录或 pack.mcmeta）。 */
    public static boolean isDataPack(Path packRoot) {
        if (packRoot == null) {
            return false;
        }
        Path root = dataPackSourceRoot(packRoot);
        return Files.isDirectory(root.resolve("data")) || Files.isRegularFile(root.resolve("pack.mcmeta"));
    }

    /**
     * 数据包根目录；允许传入 data 目录本身（此时取父目录作为数据包根）。
     */
    public static Path dataPackSourceRoot(Path packRoot) {
        Path root = packRoot.toAbsolutePath().normalize();
        if (Files.isRegularFile(root.resolve("pack.mcmeta")) || Files.isDirectory(root.resolve("data"))) {
            return root;
        }
        Path name = root.getFileName();
        if (name != null && name.toString().equals("data") && root.getParent() != null) {
            return root.getParent();
        }
        return root;
    }

    /** 目标世界的数据包目录；使用 redtrace- 前缀避免覆盖手动服务端已有的数据包。 */
    public static Path dataPackTargetDirectory(Path serverDirectory, Path packRoot) {
        Path source = dataPackSourceRoot(packRoot);
        Path name = source.getFileName();
        String directoryName = name == null ? "pack" : name.toString();
        directoryName = directoryName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (directoryName.isBlank()) {
            directoryName = "pack";
        }
        return serverDirectory.resolve("world").resolve("datapacks").resolve("redtrace-" + directoryName);
    }

    /**
     * 把数据包中除函数和函数标签以外的内容复制到服务端世界目录。函数由 RedTrace 在本地调度，
     * 服务端只需要附魔、维度、谓词、物品修饰器、配方和普通标签等资源。
     */
    public static void copyDataPackWithoutFunctions(Path packRoot, Path targetDirectory) throws IOException {
        Path source = dataPackSourceRoot(packRoot);
        if (!Files.isDirectory(source)) {
            throw new IOException("Data pack directory not found: " + source);
        }
        Path target = targetDirectory.toAbsolutePath().normalize();
        deleteTree(target);
        Files.createDirectories(target);
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(source) && isFunctionDirectory(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Path relative = source.relativize(dir);
                if (!relative.toString().isEmpty()) {
                    Files.createDirectories(target.resolve(relative));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path destination = target.resolve(source.relativize(file));
                if (destination.getParent() != null) {
                    Files.createDirectories(destination.getParent());
                }
                Files.copy(file, destination, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean isFunctionDirectory(Path directory) {
        Path name = directory.getFileName();
        return name != null
                && (name.toString().equals("function") || name.toString().equals("functions"));
    }

    private static void deleteTree(Path target) throws IOException {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(target)) {
            for (Path entry : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }

    /**
     * 删除服务器目录中除 server.jar、eula.txt、server.properties 和下载校验标记以外的全部文件和目录。
     * 服务器运行产生的 world、logs、libraries、versions、其余配置和缓存都会在调试停止时和下次启动前被移除。
     */
    public static void deleteGeneratedFiles(Path serverDirectory) throws IOException {
        if (serverDirectory == null || !Files.isDirectory(serverDirectory)) {
            return;
        }
        List<Path> targets;
        try (Stream<Path> paths = Files.walk(serverDirectory)) {
            targets = paths
                    .filter(path -> !path.equals(serverDirectory))
                    .filter(path -> !isPreserved(serverDirectory, path))
                    .sorted(Comparator.comparingInt(Path::getNameCount).reversed())
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
        IOException failure = null;
        for (Path target : targets) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * 把 RedTrace 的 Minecraft 服务器设置写入 server.properties 的 server-ip / server-port，
     * 并强制写 online-mode=false（正版验证始终关闭）、white-list=false 和
     * enforce-whitelist=false（白名单始终关闭，保证调试服务端可以直接进入），
     * 保留文件中的其他属性、注释和顺序。
     */
    public static void writeServerProperties(Path applicationDir, MinecraftServerSettings settings)
            throws IOException {
        if (applicationDir == null) {
            throw new IOException("Configuration directory is unavailable");
        }
        Path directory = MinecraftServerInstaller.serverDirectory(applicationDir);
        Files.createDirectories(directory);
        Path config = directory.resolve(SERVER_PROPERTIES);
        List<String> lines = Files.exists(config)
                ? new ArrayList<>(Files.readAllLines(config, StandardCharsets.UTF_8))
                : new ArrayList<>();
        boolean updatedIp = false;
        boolean updatedPort = false;
        boolean updatedOnlineMode = false;
        boolean updatedWhiteList = false;
        boolean updatedEnforceWhiteList = false;
        for (int i = 0; i < lines.size(); i++) {
            String stripped = lines.get(i).strip();
            if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith(";")
                    || stripped.startsWith("[")) {
                continue;
            }
            int equals = stripped.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String key = stripped.substring(0, equals).strip();
            if (key.equalsIgnoreCase("server-ip")) {
                lines.set(i, "server-ip=" + settings.ip());
                updatedIp = true;
            } else if (key.equalsIgnoreCase("server-port")) {
                lines.set(i, "server-port=" + settings.port());
                updatedPort = true;
            } else if (key.equalsIgnoreCase("online-mode")) {
                lines.set(i, "online-mode=false");
                updatedOnlineMode = true;
            } else if (key.equalsIgnoreCase("white-list")) {
                lines.set(i, "white-list=false");
                updatedWhiteList = true;
            } else if (key.equalsIgnoreCase("enforce-whitelist")) {
                lines.set(i, "enforce-whitelist=false");
                updatedEnforceWhiteList = true;
            }
        }
        if (!updatedIp) {
            lines.add("server-ip=" + settings.ip());
        }
        if (!updatedPort) {
            lines.add("server-port=" + settings.port());
        }
        if (!updatedOnlineMode) {
            lines.add("online-mode=false");
        }
        if (!updatedWhiteList) {
            lines.add("white-list=false");
        }
        if (!updatedEnforceWhiteList) {
            lines.add("enforce-whitelist=false");
        }
        Files.write(config, lines, StandardCharsets.UTF_8);
    }

    /** 读取 eula.txt 中最后一个有效 eula 值；文件缺失、不可读或为 false 时返回 false。 */
    public static boolean eulaAccepted(Path applicationDir) {
        if (applicationDir == null) {
            return false;
        }
        Path eula = MinecraftServerInstaller.eulaFile(applicationDir);
        if (!Files.isRegularFile(eula)) {
            return false;
        }
        try {
            boolean accepted = false;
            for (String raw : Files.readAllLines(eula, StandardCharsets.UTF_8)) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                    continue;
                }
                int equals = line.indexOf('=');
                if (equals < 0) {
                    continue;
                }
                if (line.substring(0, equals).strip().equalsIgnoreCase("eula")) {
                    accepted = line.substring(equals + 1).strip().equalsIgnoreCase("true");
                }
            }
            return accepted;
        } catch (IOException exception) {
            return false;
        }
    }

    private static boolean isPreserved(Path serverDirectory, Path path) {
        return path.getParent() != null
                && path.getParent().equals(serverDirectory)
                && PRESERVED.contains(path.getFileName().toString())
                && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }
}
