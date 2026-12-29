package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 从数据包目录中加载函数文件；同时负责主文件与数据包根目录的自动推断。 */
final class FunctionRepository {

    record LoadedFunction(String id, String content) {
    }

    record TagEntry(String id, boolean tagReference, boolean required) {
    }

    private final Path mainFile;
    private final Path packRoot;
    private final Map<String, LoadedFunction> functions = new HashMap<>();
    private final Map<String, Path> locations = new HashMap<>();
    private final Map<String, List<TagEntry>> tags = new HashMap<>();
    private final Map<String, NbtTag> predicates = new HashMap<>();
    private LoadedFunction main;

    FunctionRepository(Path mainFile, Path packRoot) {
        this.mainFile = mainFile.toAbsolutePath().normalize();
        this.packRoot = (packRoot == null ? inferPackRoot(this.mainFile) : packRoot)
                .toAbsolutePath().normalize();
    }

    Path packRoot() {
        return packRoot;
    }

    LoadedFunction loadMain() throws IOException {
        if (main == null) {
            main = new LoadedFunction(mainFile.toString(), read(mainFile));
        }
        return main;
    }

    LoadedFunction loadFunction(String id) throws IOException {
        LoadedFunction cached = functions.get(id);
        if (cached != null) {
            return cached;
        }
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) {
            throw new NoSuchFileException(id, null, "函数 id 必须是 namespace:path 形式");
        }
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        String relativeFile = path + ".mcfunction";

        // 兼容新版单数 function 目录和旧版复数 functions 目录；root 既可以是数据包根，也可以是 data 目录本身。
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("function", "functions")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve(kind).resolve(relativeFile));
            }
        }
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (!normalized.startsWith(packRoot)) {
                continue;
            }
            if (Files.isRegularFile(normalized)) {
                LoadedFunction loaded = new LoadedFunction(id, read(normalized));
                functions.put(id, loaded);
                locations.put(id, normalized);
                return loaded;
            }
        }
        throw new NoSuchFileException(candidates.getFirst().toString(), null,
                "找不到函数 " + id);
    }

    /** 已按函数 id 加载的函数文件路径；未加载或未知 id 返回 null。 */
    Path location(String id) {
        return locations.get(id);
    }

    /** 读取函数标签 JSON 的 values 列表；标签嵌套引用由调用者展开并去重。 */
    List<TagEntry> loadTag(String id) throws IOException {
        List<TagEntry> cached = tags.get(id);
        if (cached != null) {
            return cached;
        }
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) {
            throw new NoSuchFileException(id, null, "函数标签 id 必须是 namespace:path 形式");
        }
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        String relativeFile = path + ".json";
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("function", "functions")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve("tags").resolve(kind).resolve(relativeFile));
            }
        }
        Path found = null;
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (!normalized.startsWith(packRoot)) {
                continue;
            }
            if (Files.isRegularFile(normalized)) {
                found = normalized;
                break;
            }
        }
        if (found == null) {
            throw new NoSuchFileException(candidates.getFirst().toString(), null,
                    "找不到函数标签 " + id);
        }
        NbtTag parsed;
        try {
            parsed = SnbtParser.parse(read(found));
        } catch (IllegalArgumentException exception) {
            throw new IOException("函数标签 " + id + " 不是有效的 JSON/SNBT：" + exception.getMessage(), exception);
        }
        if (!(parsed instanceof NbtCompound compound)) {
            throw new IOException("函数标签 " + id + " 必须是带 values 列表的对象");
        }
        NbtTag valuesTag = compound.get("values");
        if (!(valuesTag instanceof NbtList values)) {
            throw new IOException("函数标签 " + id + " 缺少 values 列表");
        }
        List<TagEntry> entries = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            NbtTag value = values.get(i);
            String entryId;
            boolean required = true;
            if (value instanceof NbtString string) {
                entryId = string.value();
            } else if (value instanceof NbtCompound object) {
                NbtTag idTag = object.get("id");
                if (!(idTag instanceof NbtString idText)) {
                    throw new IOException("函数标签 " + id + " 的第 " + (i + 1) + " 个对象缺少字符串字段 id");
                }
                entryId = idText.value();
                NbtTag requiredTag = object.get("required");
                if (requiredTag != null) {
                    if (!(requiredTag instanceof NbtScalar scalar) || requiredTag instanceof NbtString) {
                        throw new IOException("函数标签 " + id + " 的 required 必须是布尔值");
                    }
                    required = scalar.asDouble() != 0.0d;
                }
            } else {
                throw new IOException("函数标签 " + id + " 的 values 元素必须是字符串或带 id 的对象");
            }
            entries.add(new TagEntry(entryId, entryId.startsWith("#"), required));
        }
        List<TagEntry> result = List.copyOf(entries);
        tags.put(id, result);
        return result;
    }

    /** 数据包入口标签允许缺省：不存在的 #minecraft:load / #minecraft:tick 视为空列表。 */
    List<TagEntry> loadTagIfPresent(String id) throws IOException {
        try {
            return loadTag(id);
        } catch (NoSuchFileException exception) {
            return null;
        }
    }

    /** 读取数据包谓词 JSON（新版 predicate/，兼容旧版 predicates/）。 */
    NbtTag loadPredicate(String id) throws IOException {
        NbtTag cached = predicates.get(id);
        if (cached != null) {
            return cached;
        }
        int separator = id.indexOf(':');
        if (separator <= 0 || separator == id.length() - 1) {
            throw new NoSuchFileException(id, null, "谓词 id 必须是 namespace:path 形式");
        }
        String namespace = id.substring(0, separator);
        String path = id.substring(separator + 1);
        String relativeFile = path + ".json";
        List<Path> candidates = new ArrayList<>();
        for (String dataRoot : List.of("data", "")) {
            for (String kind : List.of("predicate", "predicates")) {
                Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                candidates.add(base.resolve(namespace).resolve(kind).resolve(relativeFile));
            }
        }
        Path found = null;
        for (Path candidate : candidates) {
            Path normalized = candidate.normalize();
            if (!normalized.startsWith(packRoot)) {
                continue;
            }
            if (Files.isRegularFile(normalized)) {
                found = normalized;
                break;
            }
        }
        if (found == null) {
            throw new NoSuchFileException(candidates.getFirst().toString(), null,
                    "找不到谓词 " + id);
        }
        NbtTag parsed;
        try {
            parsed = SnbtParser.parse(read(found));
        } catch (IllegalArgumentException exception) {
            throw new IOException("谓词 " + id + " 不是有效的 JSON/SNBT：" + exception.getMessage(), exception);
        }
        predicates.put(id, parsed);
        return parsed;
    }

    private static String read(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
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
