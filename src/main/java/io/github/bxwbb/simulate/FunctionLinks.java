package io.github.bxwbb.simulate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 编辑器函数超链接目标解析：基于当前函数文件推断数据包根，解析函数 id 或 #函数标签。 */
public final class FunctionLinks {
    private FunctionLinks() {
    }

    public static Optional<Path> resolve(Path sourceFile, Path packRootHint, String token) {
        if (sourceFile == null || token == null || token.isBlank()) return Optional.empty();
        Path source = sourceFile.toAbsolutePath().normalize();
        Path packRoot = packRootHint != null ? packRootHint.toAbsolutePath().normalize() : inferPackRoot(source);
        boolean tag = token.startsWith("#");
        String id = tag ? token.substring(1) : token;
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) return Optional.empty();
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("function", "functions")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                if (tag) {
                    candidates.add(base.resolve(namespace).resolve("tags").resolve(kind).resolve(path + ".json"));
                } else {
                    candidates.add(base.resolve(namespace).resolve(kind).resolve(path + ".mcfunction"));
                }
            }
        }
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (normalized.startsWith(packRoot) && Files.isRegularFile(normalized)) {
                return Optional.of(normalized);
            }
        }
        return Optional.empty();
    }

    /** 解析 execute if/unless predicate 引用的数据包谓词 JSON。 */
    public static Optional<Path> resolvePredicate(Path sourceFile, Path packRootHint, String token) {
        if (sourceFile == null || token == null || token.isBlank() || token.startsWith("#")) {
            return Optional.empty();
        }
        Path source = sourceFile.toAbsolutePath().normalize();
        Path packRoot = packRootHint != null ? packRootHint.toAbsolutePath().normalize() : inferPackRoot(source);
        int separator = token.indexOf(':');
        if (separator <= 0 || separator == token.length() - 1) return Optional.empty();
        String namespace = token.substring(0, separator);
        String path = token.substring(separator + 1);
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("predicate", "predicates")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve(kind).resolve(path + ".json"));
            }
        }
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (normalized.startsWith(packRoot) && Files.isRegularFile(normalized)) {
                return Optional.of(normalized);
            }
        }
        return Optional.empty();
    }

    /** 解析 type=#namespace:path / type=!#namespace:path 中的实体类型标签文件。 */
    public static Optional<Path> resolveEntityTypeTag(Path sourceFile, Path packRootHint, String token) {
        if (sourceFile == null || token == null || !token.startsWith("#")) return Optional.empty();
        Path source = sourceFile.toAbsolutePath().normalize();
        Path packRoot = packRootHint != null ? packRootHint.toAbsolutePath().normalize() : inferPackRoot(source);
        String id = token.substring(1);
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) return Optional.empty();
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("entity_type", "entity_types")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve("tags").resolve(kind).resolve(path + ".json"));
            }
        }
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (normalized.startsWith(packRoot) && Files.isRegularFile(normalized)) {
                return Optional.of(normalized);
            }
        }
        return Optional.empty();
    }

    /** 解析 execute if/unless block 引用的方块标签文件。 */
    public static Optional<Path> resolveBlockTag(Path sourceFile, Path packRootHint, String token) {
        if (sourceFile == null || token == null || !token.startsWith("#")) return Optional.empty();
        Path source = sourceFile.toAbsolutePath().normalize();
        Path packRoot = packRootHint != null ? packRootHint.toAbsolutePath().normalize() : inferPackRoot(source);
        String id = token.substring(1);
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) return Optional.empty();
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("block", "blocks")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve("tags").resolve(kind)
                        .resolve(path + ".json"));
            }
        }
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (normalized.startsWith(packRoot) && Files.isRegularFile(normalized)) {
                return Optional.of(normalized);
            }
        }
        return Optional.empty();
    }

    private static Path inferPackRoot(Path functionFile) {
        for (Path current = functionFile.getParent(); current != null; current = current.getParent()) {
            Path name = current.getFileName();
            if (name != null && name.toString().equals("data") && current.getParent() != null) {
                return current.getParent();
            }
        }
        Path parent = functionFile.getParent();
        return parent == null ? functionFile : parent;
    }
}
