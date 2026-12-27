package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtTag;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Java 版 26.3 维度定义表：内置原版默认维度，并从数据包的
 * {@code data/<namespace>/dimension/**.json} 递归加载自定义维度。
 */
public final class DimensionDefinitions {
    private static final List<DimensionDefinition> VANILLA = createVanilla();

    private DimensionDefinitions() {
    }

    private static List<DimensionDefinition> createVanilla() {
        return List.of(
                parseVanilla("minecraft:overworld", """
                        {"type":"minecraft:overworld","generator":{"type":"minecraft:noise",
                        "biome_source":{"type":"minecraft:multi_noise","preset":"minecraft:overworld"},
                        "settings":"minecraft:overworld"}}
                        """),
                parseVanilla("minecraft:the_nether", """
                        {"type":"minecraft:the_nether","generator":{"type":"minecraft:noise",
                        "biome_source":{"type":"minecraft:multi_noise","preset":"minecraft:nether"},
                        "settings":"minecraft:nether"}}
                        """),
                parseVanilla("minecraft:the_end", """
                        {"type":"minecraft:the_end","generator":{"type":"minecraft:noise",
                        "biome_source":{"type":"minecraft:the_end"},"settings":"minecraft:end"}}
                        """));
    }

    private static DimensionDefinition parseVanilla(String id, String json) {
        NbtTag parsed = SnbtParser.parse(json.strip());
        if (!(parsed instanceof NbtCompound compound)) {
            throw new IllegalStateException("原版维度定义不是对象：" + id);
        }
        return new DimensionDefinition(id, compound);
    }

    /** 原版默认的三个维度：主世界、下界、末地。 */
    public static List<DimensionDefinition> vanilla() {
        return List.copyOf(VANILLA);
    }

    /**
     * 按 ID 合并两组维度；后出现的定义覆盖先出现的同名定义，未冲突的 ID 保留首次出现的顺序。
     */
    public static List<DimensionDefinition> merge(List<DimensionDefinition> first,
                                                  List<DimensionDefinition> second) {
        Map<String, DimensionDefinition> merged = new LinkedHashMap<>();
        if (first != null) {
            for (DimensionDefinition dimension : first) {
                Objects.requireNonNull(dimension, "dimension");
                merged.put(dimension.id(), dimension);
            }
        }
        if (second != null) {
            for (DimensionDefinition dimension : second) {
                Objects.requireNonNull(dimension, "dimension");
                merged.put(dimension.id(), dimension);
            }
        }
        return List.copyOf(merged.values());
    }

    /**
     * 生成模拟使用的维度列表：原版默认值、当前上下文中已有维度、当前数据包维度依次覆盖。
     * 因而数据包可以覆盖原版维度或添加自己的维度，而上下文中原来的自定义维度不会丢失。
     */
    public static List<DimensionDefinition> withDatapack(Path packRoot,
                                                         List<DimensionDefinition> existing) throws IOException {
        List<DimensionDefinition> base = merge(VANILLA, existing);
        return merge(base, loadDatapack(packRoot));
    }

    /**
     * 从数据包根目录或 data 目录加载所有维度 JSON。文件 ID 由
     * {@code <namespace>:<dimension 目录下的相对路径去 .json>} 组成。
     */
    public static List<DimensionDefinition> loadDatapack(Path packRoot) throws IOException {
        if (packRoot == null || !Files.isDirectory(packRoot)) {
            return List.of();
        }
        Map<String, DimensionDefinition> loaded = new LinkedHashMap<>();
        Path dataDirectory = packRoot.resolve("data");
        if (Files.isDirectory(dataDirectory)) {
            loadFromDataDirectory(dataDirectory, loaded);
        }
        // packRoot 本身也可能是 data 目录，保留与 FunctionRepository 相同的兼容行为。
        loadFromDataDirectory(packRoot, loaded);
        return List.copyOf(loaded.values());
    }

    private static void loadFromDataDirectory(Path dataDirectory,
                                              Map<String, DimensionDefinition> target) throws IOException {
        List<Path> namespaceDirs;
        try (Stream<Path> namespaces = Files.list(dataDirectory)) {
            namespaceDirs = namespaces.filter(Files::isDirectory).sorted().toList();
        }
        for (Path namespaceDir : namespaceDirs) {
            Path dimensionDir = namespaceDir.resolve("dimension");
            if (!Files.isDirectory(dimensionDir)) {
                continue;
            }
            String namespace = namespaceDir.getFileName().toString();
            List<Path> dimensionFiles;
            try (Stream<Path> paths = Files.walk(dimensionDir)) {
                dimensionFiles = paths
                        .filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .toList();
            }
            for (Path file : dimensionFiles) {
                String relative = dimensionDir.relativize(file).toString()
                        .replace(File.separatorChar, '/');
                String path = relative.substring(0, relative.length() - ".json".length());
                String id = namespace + ":" + path;
                String content = read(file);
                NbtTag parsed;
                try {
                    parsed = SnbtParser.parse(content);
                } catch (RuntimeException exception) {
                    throw new IOException("数据包维度文件不是有效的 JSON/SNBT：" + file + "：" + exception.getMessage(),
                            exception);
                }
                if (!(parsed instanceof NbtCompound compound)) {
                    throw new IOException("数据包维度文件根必须是对象：" + file);
                }
                target.put(id, new DimensionDefinition(id, compound));
            }
        }
    }

    private static String read(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }
}
