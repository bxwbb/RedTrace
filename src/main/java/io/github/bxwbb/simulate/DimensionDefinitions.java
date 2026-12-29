package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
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
 * {@code data/<namespace>/dimension/**.json} 递归加载自定义维度，
 * 同时从 {@code data/<namespace>/dimension_type/**.json} 读取 coordinate_scale。
 */
public final class DimensionDefinitions {
    /** 原版 26.3 维度类型的 coordinate_scale。 */
    private static final Map<String, Double> VANILLA_DIMENSION_TYPE_SCALES = Map.of(
            "minecraft:overworld", 1.0,
            "minecraft:overworld_caves", 1.0,
            "minecraft:the_nether", 8.0,
            "minecraft:the_end", 1.0);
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

    /** 原版维度类型（或未知类型默认 1.0）的 coordinate_scale。 */
    static double builtInCoordinateScale(NbtCompound definition) {
        String typeId = dimensionTypeId(definition);
        if (typeId == null) {
            return 1.0;
        }
        return VANILLA_DIMENSION_TYPE_SCALES.getOrDefault(typeId, 1.0);
    }

    /** 维度定义中的 type 字段，归一化为带命名空间的维度类型 ID；缺失时返回 null。 */
    static String dimensionTypeId(NbtCompound definition) {
        if (definition != null && definition.get("type") instanceof NbtString type) {
            String value = type.value().strip();
            if (!value.isEmpty()) {
                return ReferencedBlock.normalizeDimension(value);
            }
        }
        return null;
    }

    /** 在给定维度列表中按资源位置 ID 查找维度；未找到返回 null。 */
    public static DimensionDefinition findDimension(List<DimensionDefinition> dimensions, String rawId) {
        String id = ReferencedBlock.normalizeDimension(rawId);
        if (dimensions != null) {
            for (DimensionDefinition dimension : dimensions) {
                if (dimension.id().equals(id)) {
                    return dimension;
                }
            }
        }
        return null;
    }

    /** 给定维度列表中指定维度的 coordinate_scale；维度未找到时按 1.0。 */
    public static double coordinateScaleOf(List<DimensionDefinition> dimensions, String rawId) {
        DimensionDefinition dimension = findDimension(dimensions, rawId);
        return dimension == null ? 1.0 : dimension.coordinateScale();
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
        Map<String, Double> typeScales = loadDimensionTypeScales(packRoot);
        List<DimensionDefinition> base = merge(VANILLA, existing);
        List<DimensionDefinition> merged = merge(base, loadDatapackDimensions(packRoot, typeScales));
        List<DimensionDefinition> resolved = new ArrayList<>(merged.size());
        for (DimensionDefinition dimension : merged) {
            String typeId = dimensionTypeId(dimension.definition());
            Double scale = typeId == null ? null : typeScales.get(typeId);
            resolved.add(scale == null ? dimension.copy()
                    : new DimensionDefinition(dimension.id(), dimension.definition(), scale));
        }
        return List.copyOf(resolved);
    }

    /**
     * 从数据包根目录或 data 目录加载所有维度 JSON。文件 ID 由
     * {@code <namespace>:<dimension 目录下的相对路径去 .json>} 组成。
     */
    public static List<DimensionDefinition> loadDatapack(Path packRoot) throws IOException {
        return loadDatapackDimensions(packRoot, loadDimensionTypeScales(packRoot));
    }

    private static List<DimensionDefinition> loadDatapackDimensions(Path packRoot,
                                                                    Map<String, Double> typeScales)
            throws IOException {
        if (packRoot == null || !Files.isDirectory(packRoot)) {
            return List.of();
        }
        Map<String, DimensionDefinition> loaded = new LinkedHashMap<>();
        Path dataDirectory = packRoot.resolve("data");
        if (Files.isDirectory(dataDirectory)) {
            loadFromDataDirectory(dataDirectory, loaded, typeScales);
        }
        // packRoot 本身也可能是 data 目录，保留与 FunctionRepository 相同的兼容行为。
        loadFromDataDirectory(packRoot, loaded, typeScales);
        return List.copyOf(loaded.values());
    }

    private static Map<String, Double> loadDimensionTypeScales(Path packRoot) throws IOException {
        Map<String, Double> scales = new LinkedHashMap<>(VANILLA_DIMENSION_TYPE_SCALES);
        if (packRoot == null || !Files.isDirectory(packRoot)) {
            return scales;
        }
        Path dataDirectory = packRoot.resolve("data");
        if (Files.isDirectory(dataDirectory)) {
            loadDimensionTypesFromDataDirectory(dataDirectory, scales);
        }
        loadDimensionTypesFromDataDirectory(packRoot, scales);
        return scales;
    }

    private static void loadDimensionTypesFromDataDirectory(Path dataDirectory,
                                                            Map<String, Double> target)
            throws IOException {
        for (Path namespaceDir : namespaceDirs(dataDirectory)) {
            Path typeDir = namespaceDir.resolve("dimension_type");
            if (!Files.isDirectory(typeDir)) {
                continue;
            }
            String namespace = namespaceDir.getFileName().toString();
            for (Path file : jsonFiles(typeDir)) {
                String relative = typeDir.relativize(file).toString()
                        .replace(File.separatorChar, '/');
                String path = relative.substring(0, relative.length() - ".json".length());
                NbtTag parsed = parseJson(file, "数据包维度类型文件");
                if (!(parsed instanceof NbtCompound compound)) {
                    throw new IOException("数据包维度类型文件根必须是对象：" + file);
                }
                target.put(namespace + ":" + path, readCoordinateScale(file, compound));
            }
        }
    }

    private static void loadFromDataDirectory(Path dataDirectory,
                                              Map<String, DimensionDefinition> target,
                                              Map<String, Double> typeScales) throws IOException {
        for (Path namespaceDir : namespaceDirs(dataDirectory)) {
            Path dimensionDir = namespaceDir.resolve("dimension");
            if (!Files.isDirectory(dimensionDir)) {
                continue;
            }
            String namespace = namespaceDir.getFileName().toString();
            for (Path file : jsonFiles(dimensionDir)) {
                String relative = dimensionDir.relativize(file).toString()
                        .replace(File.separatorChar, '/');
                String path = relative.substring(0, relative.length() - ".json".length());
                String id = namespace + ":" + path;
                NbtTag parsed = parseJson(file, "数据包维度文件");
                if (!(parsed instanceof NbtCompound compound)) {
                    throw new IOException("数据包维度文件根必须是对象：" + file);
                }
                String typeId = dimensionTypeId(compound);
                double scale = typeId == null ? 1.0 : typeScales.getOrDefault(typeId, 1.0);
                target.put(id, new DimensionDefinition(id, compound, scale));
            }
        }
    }

    private static List<Path> namespaceDirs(Path dataDirectory) throws IOException {
        try (Stream<Path> namespaces = Files.list(dataDirectory)) {
            return namespaces.filter(Files::isDirectory).sorted().toList();
        }
    }

    private static List<Path> jsonFiles(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static NbtTag parseJson(Path file, String label) throws IOException {
        String content = read(file);
        try {
            return SnbtParser.parse(content);
        } catch (RuntimeException exception) {
            throw new IOException(label + "不是有效的 JSON/SNBT：" + file + "：" + exception.getMessage(),
                    exception);
        }
    }

    private static double readCoordinateScale(Path file, NbtCompound compound) throws IOException {
        NbtTag tag = compound.get("coordinate_scale");
        if (tag == null) {
            return 1.0;
        }
        if (!(tag instanceof NbtScalar scalar) || tag instanceof NbtString) {
            throw new IOException("数据包维度类型文件 coordinate_scale 必须是数字：" + file);
        }
        double scale = scalar.asDouble();
        if (!Double.isFinite(scale) || scale <= 0.0) {
            throw new IOException("数据包维度类型文件 coordinate_scale 必须是有限正数：" + file);
        }
        return scale;
    }

    private static String read(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }
}
