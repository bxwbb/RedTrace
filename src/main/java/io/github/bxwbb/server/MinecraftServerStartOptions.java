package io.github.bxwbb.server;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 一次 Minecraft 服务端启动的可选设置。
 *
 * @param resetGeneratedFiles 启动前是否删除运行生成的文件，保留 server.jar、eula.txt、
 *                            server.properties 和 server.jar.sha1
 * @param initialMemory       {@code -Xms} 的内存大小参数；留空表示沿用 JVM 默认值
 * @param maximumMemory       {@code -Xmx} 的内存大小参数；留空表示沿用 JVM 默认值
 */
public record MinecraftServerStartOptions(boolean resetGeneratedFiles,
                                          String initialMemory, String maximumMemory) {
    private static final Pattern MEMORY_SIZE = Pattern.compile("[0-9]+[kKmMgG]?");

    public MinecraftServerStartOptions {
        initialMemory = normalizeMemory(initialMemory, "initialMemory");
        maximumMemory = normalizeMemory(maximumMemory, "maximumMemory");
    }

    /** 调试和普通自动模拟沿用的默认行为：启动前清空运行生成的文件。 */
    public static MinecraftServerStartOptions defaults() {
        return new MinecraftServerStartOptions(true, "", "");
    }

    public List<String> jvmArguments() {
        List<String> arguments = new ArrayList<>();
        if (!initialMemory.isEmpty()) {
            arguments.add("-Xms" + initialMemory);
        }
        if (!maximumMemory.isEmpty()) {
            arguments.add("-Xmx" + maximumMemory);
        }
        return List.copyOf(arguments);
    }

    private static String normalizeMemory(String value, String field) {
        String normalized = value == null ? "" : value.strip();
        if (!normalized.isEmpty() && !MEMORY_SIZE.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Invalid Minecraft server " + field
                    + " size: " + normalized);
        }
        return normalized;
    }
}
