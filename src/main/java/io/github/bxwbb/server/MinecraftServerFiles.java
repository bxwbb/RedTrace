package io.github.bxwbb.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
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
