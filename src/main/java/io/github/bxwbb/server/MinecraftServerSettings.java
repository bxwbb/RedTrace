package io.github.bxwbb.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 启动菜单“设置 → Minecraft 服务器”里保存的连接、Java、代理、EULA 与客户端目录设置。 */
public record MinecraftServerSettings(String ip, int port, String javaPath, String proxy,
                                      boolean eulaAccepted, String clientDirectory) {
    public static final String DEFAULT_IP = "127.0.0.1";
    public static final int DEFAULT_PORT = 25565;
    public static final String KEY_IP = "mc_server_ip";
    public static final String KEY_PORT = "mc_server_port";
    public static final String KEY_JAVA = "mc_server_java";
    public static final String KEY_PROXY = "mc_server_proxy";
    public static final String KEY_EULA = "mc_server_eula";
    public static final String KEY_CLIENT_DIR = "mc_client_dir";

    public MinecraftServerSettings(String ip, int port, String javaPath, String proxy,
                                   boolean eulaAccepted) {
        this(ip, port, javaPath, proxy, eulaAccepted, "");
    }

    public static MinecraftServerSettings defaults() {
        return new MinecraftServerSettings(DEFAULT_IP, DEFAULT_PORT, "", "", false, "");
    }

    public static MinecraftServerSettings load(Path applicationDir) {
        if (applicationDir == null) return defaults();
        Map<String, String> values = readConfig(applicationDir.resolve("RedTrace.ini"));
        String ip = valueOr(values, KEY_IP, DEFAULT_IP).strip();
        if (ip.isEmpty()) ip = DEFAULT_IP;
        int port = DEFAULT_PORT;
        try {
            int parsed = Integer.parseInt(valueOr(values, KEY_PORT, "").strip());
            if (parsed >= 1 && parsed <= 65535) port = parsed;
        } catch (NumberFormatException ignored) {
        }
        return new MinecraftServerSettings(ip, port,
                valueOr(values, KEY_JAVA, "").strip(),
                valueOr(values, KEY_PROXY, "").strip(),
                "true".equalsIgnoreCase(valueOr(values, KEY_EULA, "false").strip()),
                valueOr(values, KEY_CLIENT_DIR, "").strip());
    }

    public void save(Path applicationDir) throws IOException {
        Path config = applicationDir.resolve("RedTrace.ini");
        List<String> lines = Files.exists(config)
                ? new ArrayList<>(Files.readAllLines(config, StandardCharsets.UTF_8))
                : new ArrayList<>();
        if (lines.isEmpty()) lines.add("# RedTrace editor configuration");
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put(KEY_IP, ip);
        updates.put(KEY_PORT, Integer.toString(port));
        updates.put(KEY_JAVA, javaPath);
        updates.put(KEY_PROXY, proxy);
        updates.put(KEY_EULA, Boolean.toString(eulaAccepted));
        updates.put(KEY_CLIENT_DIR, clientDirectory == null ? "" : clientDirectory);
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            boolean replaced = false;
            for (int i = 0; i < lines.size(); i++) {
                String stripped = lines.get(i).strip();
                if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith(";")
                        || stripped.startsWith("[")) continue;
                int equals = stripped.indexOf('=');
                if (equals < 0) continue;
                if (!stripped.substring(0, equals).strip().equalsIgnoreCase(entry.getKey())) continue;
                lines.set(i, entry.getKey() + "=" + entry.getValue());
                replaced = true;
                break;
            }
            if (!replaced) lines.add(entry.getKey() + "=" + entry.getValue());
        }
        Files.write(config, lines, StandardCharsets.UTF_8);
    }

    public String javaDisplay() {
        return javaPath.isBlank() ? "auto" : javaPath;
    }

    public String proxyDisplay() {
        return proxy.isBlank() ? "direct" : proxy;
    }

    public MinecraftServerSettings withIp(String value) {
        return new MinecraftServerSettings(value, port, javaPath, proxy, eulaAccepted, clientDirectory);
    }

    public MinecraftServerSettings withPort(int value) {
        return new MinecraftServerSettings(ip, value, javaPath, proxy, eulaAccepted, clientDirectory);
    }

    public MinecraftServerSettings withJavaPath(String value) {
        return new MinecraftServerSettings(ip, port, value, proxy, eulaAccepted, clientDirectory);
    }

    public MinecraftServerSettings withProxy(String value) {
        return new MinecraftServerSettings(ip, port, javaPath, value, eulaAccepted, clientDirectory);
    }

    public MinecraftServerSettings withEula(boolean value) {
        return new MinecraftServerSettings(ip, port, javaPath, proxy, value, clientDirectory);
    }

    public MinecraftServerSettings withClientDirectory(String value) {
        return new MinecraftServerSettings(ip, port, javaPath, proxy, eulaAccepted, value);
    }

    private static String valueOr(Map<String, String> values, String key, String fallback) {
        String value = values.get(key.toLowerCase(Locale.ROOT));
        return value == null ? fallback : value;
    }

    private static Map<String, String> readConfig(Path config) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.isRegularFile(config)) return values;
        try {
            for (String raw : Files.readAllLines(config, StandardCharsets.UTF_8)) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) {
                    continue;
                }
                int equals = line.indexOf('=');
                if (equals < 0) continue;
                values.put(line.substring(0, equals).strip().toLowerCase(Locale.ROOT),
                        line.substring(equals + 1).strip());
            }
        } catch (IOException ignored) {
        }
        return values;
    }
}
