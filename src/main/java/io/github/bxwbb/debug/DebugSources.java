package io.github.bxwbb.debug;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 调试 API 的来源地址转换：断点既可以用函数 id 设置，也可以用 .mcfunction 文件路径设置。
 *
 * <p>执行器内部，主文件的位置字符串是绝对文件路径，被调函数的位置字符串是函数 id；
 * 这里给两者建立双向别名，避免编辑器必须以两种方式设置断点。</p>
 */
final class DebugSources {

    private static final Pattern FUNCTION_ID = Pattern.compile(
            "[A-Za-z0-9_+\\-]+:[A-Za-z0-9_+\\-][A-Za-z0-9_+./\\-]*");

    record Identity(String callSource, String functionId, Path file) {
    }

    private final Path mainFile;
    private final Path packRoot;

    DebugSources(Path mainFile, Path packRoot) {
        this.mainFile = mainFile.toAbsolutePath().normalize();
        this.packRoot = packRoot.toAbsolutePath().normalize();
    }

    Identity identify(String callSource) {
        if (callSource.equals(mainFile.toString())) {
            return new Identity(callSource, functionIdForFile(mainFile), mainFile);
        }
        if (FUNCTION_ID.matcher(callSource).matches()) {
            return new Identity(callSource, callSource, fileForFunctionId(callSource));
        }
        Path file = tryAbsolutePath(callSource);
        return new Identity(callSource, file == null ? null : functionIdForFile(file), file);
    }

    boolean matches(String specification, Identity identity) {
        if (specification.equals(identity.callSource())) {
            return true;
        }
        if (identity.functionId() != null && specification.equals(identity.functionId())) {
            return true;
        }
        Path path = tryAbsolutePath(specification);
        return path != null && identity.file() != null && path.equals(identity.file());
    }

    private Path fileForFunctionId(String id) {
        int separator = id.indexOf(':');
        String namespace = id.substring(0, separator);
        String functionPath = id.substring(separator + 1) + ".mcfunction";
        List<Path> candidates = new ArrayList<>();
        for (Path base : List.of(packRoot.resolve("data"), packRoot)) {
            for (String kind : List.of("function", "functions")) {
                Path candidate = base.resolve(namespace).resolve(kind).resolve(functionPath).normalize();
                if (!candidate.startsWith(packRoot)) {
                    continue;
                }
                candidates.add(candidate);
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    private String functionIdForFile(Path file) {
        for (Path base : List.of(packRoot.resolve("data"), packRoot)) {
            if (!file.startsWith(base)) {
                continue;
            }
            Path relative = base.relativize(file);
            List<String> names = new ArrayList<>();
            for (Path part : relative) {
                names.add(part.toString());
            }
            if (names.size() < 3) {
                continue;
            }
            String kind = names.get(1);
            if (!kind.equals("function") && !kind.equals("functions")) {
                continue;
            }
            String last = names.getLast();
            if (!last.endsWith(".mcfunction")) {
                continue;
            }
            String namespace = names.getFirst();
            StringBuilder path = new StringBuilder();
            for (int i = 2; i < names.size(); i++) {
                if (i > 2) {
                    path.append('/');
                }
                path.append(names.get(i));
            }
            path.setLength(path.length() - ".mcfunction".length());
            return namespace + ":" + path;
        }
        return null;
    }

    private static Path tryAbsolutePath(String source) {
        try {
            return Path.of(source).toAbsolutePath().normalize();
        } catch (InvalidPathException exception) {
            return null;
        }
    }
}
