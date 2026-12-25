package io.github.bxwbb.editor;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Emacs find-file 风格的路径名补全。
 *
 * <p>只负责计算候选：输入的目录部分保持用户原来的写法（包括 {@code ~/} 和分隔符风格），
 * 返回要插入的文件名，目录末尾带路径分隔符。补全界面由 EmacsSession 负责。</p>
 */
final class FileNameCompleter {

    record Completion(String typedDirectory, String typedPrefix, List<String> candidates) {
        Completion {
            candidates = List.copyOf(candidates);
        }
    }

    private final Path workingDirectory;
    private final Path homeDirectory;
    private final char defaultSeparator;
    private final boolean ignoreCase;
    private final String homeText;

    FileNameCompleter(Path workingDirectory, Path homeDirectory, char defaultSeparator, boolean ignoreCase) {
        this.workingDirectory = workingDirectory.toAbsolutePath().normalize();
        this.homeDirectory = homeDirectory.toAbsolutePath().normalize();
        this.homeText = this.homeDirectory.toString();
        this.defaultSeparator = defaultSeparator;
        this.ignoreCase = ignoreCase;
    }

    static FileNameCompleter system() {
        String userDir = System.getProperty("user.dir", ".");
        String userHome = System.getProperty("user.home", userDir);
        return new FileNameCompleter(Path.of(userDir), Path.of(userHome), java.io.File.separatorChar,
                java.io.File.separatorChar == '\\');
    }

    /** 对光标之前的 minibuffer 文本计算候选。 */
    Completion complete(String beforeCursor) {
        Objects.requireNonNull(beforeCursor, "beforeCursor");
        if (beforeCursor.equals("~")) {
            // 在 Emacs 中 ~ 代表主目录；TAB 至少可以把它补成主目录路径前缀。
            return new Completion("", "~", List.of("~" + defaultSeparator));
        }

        int typedSeparator = lastSeparator(beforeCursor);
        String typedDirectory = typedSeparator >= 0 ? beforeCursor.substring(0, typedSeparator + 1) : "";
        String typedPrefix = typedSeparator >= 0 ? beforeCursor.substring(typedSeparator + 1) : beforeCursor;

        String expanded = expandTilde(beforeCursor);
        int expandedSeparator = lastSeparator(expanded);
        String lookupDirectory = expandedSeparator >= 0 ? expanded.substring(0, expandedSeparator + 1) : ".";
        String matchPrefix = expandedSeparator >= 0 ? expanded.substring(expandedSeparator + 1) : expanded;

        Path directory;
        try {
            directory = Path.of(lookupDirectory.isBlank() ? "." : lookupDirectory);
            if (!directory.isAbsolute()) {
                directory = workingDirectory.resolve(directory);
            }
            directory = directory.normalize();
        } catch (InvalidPathException exception) {
            return new Completion(typedDirectory, typedPrefix, List.of());
        }
        if (!Files.isDirectory(directory)) {
            return new Completion(typedDirectory, typedPrefix, List.of());
        }

        char insertionSeparator = typedDirectory.isEmpty()
                ? defaultSeparator
                : typedDirectory.charAt(typedDirectory.length() - 1);
        boolean includeHidden = matchPrefix.startsWith(".");
        List<String> candidates = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (Path entry : entries) {
                Path fileNamePath = entry.getFileName();
                if (fileNamePath == null) {
                    continue;
                }
                String name = fileNamePath.toString();
                if (!includeHidden && name.startsWith(".")) {
                    continue;
                }
                if (!startsWith(name, matchPrefix)) {
                    continue;
                }
                String insertion = Files.isDirectory(entry) ? name + insertionSeparator : name;
                candidates.add(insertion);
            }
        } catch (IOException | SecurityException exception) {
            return new Completion(typedDirectory, typedPrefix, List.of());
        }

        candidates.sort(ignoreCase
                ? String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
                : Comparator.naturalOrder());
        return new Completion(typedDirectory, typedPrefix, candidates);
    }

    private boolean startsWith(String name, String prefix) {
        return name.regionMatches(ignoreCase, 0, prefix, 0, prefix.length());
    }

    private String expandTilde(String input) {
        if (input.equals("~")) {
            return homeText;
        }
        if (input.startsWith("~/") || input.startsWith("~\\")) {
            String rest = input.substring(2);
            if (rest.isEmpty()) {
                return homeText.endsWith("\\") || homeText.endsWith("/")
                        ? homeText
                        : homeText + input.charAt(1);
            }
            return homeDirectory.resolve(rest).toString();
        }
        return input;
    }

    private static int lastSeparator(String text) {
        for (int i = text.length() - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '/' || c == '\\') {
                return i;
            }
        }
        return -1;
    }
}
