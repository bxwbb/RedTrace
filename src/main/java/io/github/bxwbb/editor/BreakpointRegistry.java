package io.github.bxwbb.editor;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeSet;

/** 当前查看器会话中各 .mcfunction 文件的行断点。路径为规范化的绝对路径，行号从 1 开始。 */
final class BreakpointRegistry {

    private final Map<Path, NavigableSet<Integer>> byFile = new HashMap<>();
    private final Path storageFile;

    BreakpointRegistry() {
        this.storageFile = null;
    }

    /** 从 properties 文件加载断点，并在每次修改后写回；文件损坏时忽略坏条目。 */
    BreakpointRegistry(Path storageFile) {
        this.storageFile = storageFile == null ? null : storageFile.toAbsolutePath().normalize();
        load();
    }

    static Path defaultStorageFile() {
        String override = System.getProperty("redtrace.breakpoints.file");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String appData = System.getenv("APPDATA");
        Path base = appData != null && !appData.isBlank()
                ? Path.of(appData) : Path.of(System.getProperty("user.home", "."), ".redtrace");
        return base.resolve("RedTrace").resolve("breakpoints.properties");
    }

    /** 设置或清除一个断点，返回切换后该行是否处于断点状态。 */
    boolean toggle(Path file, int lineNumber) {
        Objects.requireNonNull(file, "file");
        if (lineNumber < 1) {
            throw new IllegalArgumentException("断点行号必须从 1 开始：" + lineNumber);
        }
        Path normalized = file.toAbsolutePath().normalize();
        NavigableSet<Integer> lines = byFile.computeIfAbsent(normalized, ignored -> new TreeSet<>());
        if (lines.remove(lineNumber)) {
            if (lines.isEmpty()) {
                byFile.remove(normalized);
            }
            persist();
            return false;
        }
        lines.add(lineNumber);
        persist();
        return true;
    }

    boolean contains(Path file, int lineNumber) {
        if (file == null) {
            return false;
        }
        NavigableSet<Integer> lines = byFile.get(file.toAbsolutePath().normalize());
        return lines != null && lines.contains(lineNumber);
    }

    int count(Path file) {
        if (file == null) {
            return 0;
        }
        NavigableSet<Integer> lines = byFile.get(file.toAbsolutePath().normalize());
        return lines == null ? 0 : lines.size();
    }

    /** 在 lineNumber（1 起始）所在行的末尾换行后，其下所有断点下移一行。 */
    void insertLineBreak(Path file, int lineNumber) {
        NavigableSet<Integer> lines = linesOrNull(file);
        if (lines == null) {
            return;
        }
        NavigableSet<Integer> shifted = new TreeSet<>();
        for (int line : lines) {
            shifted.add(line > lineNumber ? line + 1 : line);
        }
        replace(file, shifted);
        persist();
    }

    /**
     * 删除第 lineNumber 行（与上一行合并）或删除其后换行时调整断点。
     * 指向被删除行的断点移动到合并后的前一行；其后的行号全部减一。
     */
    void removeLine(Path file, int lineNumber) {
        NavigableSet<Integer> lines = linesOrNull(file);
        if (lines == null) {
            return;
        }
        NavigableSet<Integer> shifted = new TreeSet<>();
        for (int line : lines) {
            if (line < lineNumber) {
                shifted.add(line);
            } else if (line == lineNumber) {
                shifted.add(Math.max(1, lineNumber - 1));
            } else {
                shifted.add(line - 1);
            }
        }
        replace(file, shifted);
        persist();
    }

    /** 另存为后把断点从旧路径迁移到新路径（并集）。 */
    void renameFile(Path oldFile, Path newFile) {
        if (oldFile == null || newFile == null) {
            return;
        }
        Path oldPath = oldFile.toAbsolutePath().normalize();
        Path newPath = newFile.toAbsolutePath().normalize();
        if (oldPath.equals(newPath)) {
            return;
        }
        NavigableSet<Integer> moved = byFile.remove(oldPath);
        if (moved != null) {
            byFile.computeIfAbsent(newPath, ignored -> new TreeSet<>()).addAll(moved);
            persist();
        }
    }

    /** 所有断点的只读快照：规范化绝对路径 -> 1 起始行号集合。 */
    Map<Path, NavigableSet<Integer>> snapshot() {
        Map<Path, NavigableSet<Integer>> copy = new HashMap<>();
        for (Map.Entry<Path, NavigableSet<Integer>> entry : byFile.entrySet()) {
            copy.put(entry.getKey(), new TreeSet<>(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private NavigableSet<Integer> linesOrNull(Path file) {
        if (file == null) {
            return null;
        }
        return byFile.get(file.toAbsolutePath().normalize());
    }

    private void replace(Path file, NavigableSet<Integer> newLines) {
        Path normalized = file.toAbsolutePath().normalize();
        if (newLines.isEmpty()) {
            byFile.remove(normalized);
        } else {
            byFile.put(normalized, newLines);
        }
    }

    void clear() {
        byFile.clear();
        persist();
    }

    private void load() {
        if (storageFile == null || !Files.isRegularFile(storageFile)) {
            return;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(storageFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException exception) {
            return;
        }
        for (String pathText : properties.stringPropertyNames()) {
            try {
                Path path = Path.of(pathText).toAbsolutePath().normalize();
                NavigableSet<Integer> lines = new TreeSet<>();
                for (String part : properties.getProperty(pathText, "").split(",")) {
                    String trimmed = part.trim();
                    if (!trimmed.isEmpty()) {
                        int line = Integer.parseInt(trimmed);
                        if (line > 0) {
                            lines.add(line);
                        }
                    }
                }
                if (!lines.isEmpty()) {
                    byFile.put(path, lines);
                }
            } catch (RuntimeException ignored) {
                // 忽略损坏的单条路径记录，不影响其他文件。
            }
        }
    }

    private void persist() {
        if (storageFile == null) {
            return;
        }
        Properties properties = new Properties();
        for (Map.Entry<Path, NavigableSet<Integer>> entry : byFile.entrySet()) {
            StringBuilder lines = new StringBuilder();
            for (int line : entry.getValue()) {
                if (!lines.isEmpty()) {
                    lines.append(',');
                }
                lines.append(line);
            }
            properties.setProperty(entry.getKey().toString(), lines.toString());
        }
        try {
            if (storageFile.getParent() != null) {
                Files.createDirectories(storageFile.getParent());
            }
            try (Writer writer = Files.newBufferedWriter(storageFile, StandardCharsets.UTF_8)) {
                properties.store(writer, "RedTrace breakpoints (absolute path -> 1-based line numbers)");
            }
        } catch (IOException | RuntimeException ignored) {
            // 持久化失败不应中断编辑会话。
        }
    }
}
