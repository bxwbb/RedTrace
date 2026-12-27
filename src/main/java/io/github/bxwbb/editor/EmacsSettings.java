package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Emacs 编辑器行为设置，保存在 RedTrace.ini 并保留其他配置行。 */
public record EmacsSettings(boolean skipUnparsableLines) {
    public static final String KEY_SKIP_UNPARSABLE_LINES = "skip_unparsable_lines";

    public static EmacsSettings defaults() {
        return new EmacsSettings(false);
    }

    public static EmacsSettings load(Path applicationDir) {
        if (applicationDir == null) {
            return defaults();
        }
        Path config = applicationDir.resolve(EditorLocalization.CONFIG_FILE);
        if (!Files.isRegularFile(config)) {
            return defaults();
        }
        boolean skip = false;
        try {
            for (String raw : Files.readAllLines(config, StandardCharsets.UTF_8)) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) {
                    continue;
                }
                int equals = line.indexOf('=');
                if (equals < 0) {
                    continue;
                }
                if (!line.substring(0, equals).strip().equalsIgnoreCase(KEY_SKIP_UNPARSABLE_LINES)) {
                    continue;
                }
                skip = Boolean.parseBoolean(line.substring(equals + 1).strip());
            }
        } catch (IOException ignored) {
        }
        return new EmacsSettings(skip);
    }

    public void save(Path applicationDir) throws IOException {
        if (applicationDir == null) {
            throw new IOException("Configuration directory is unavailable");
        }
        Path config = applicationDir.resolve(EditorLocalization.CONFIG_FILE);
        List<String> lines = Files.exists(config)
                ? new ArrayList<>(Files.readAllLines(config, StandardCharsets.UTF_8))
                : new ArrayList<>();
        if (lines.isEmpty()) {
            lines.add("# RedTrace editor configuration");
        }
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                continue;
            }
            if (!line.substring(0, equals).strip().equalsIgnoreCase(KEY_SKIP_UNPARSABLE_LINES)) {
                continue;
            }
            lines.set(i, KEY_SKIP_UNPARSABLE_LINES + "=" + skipUnparsableLines);
            replaced = true;
        }
        if (!replaced) {
            lines.add(KEY_SKIP_UNPARSABLE_LINES + "=" + skipUnparsableLines);
        }
        Files.write(config, lines, StandardCharsets.UTF_8);
    }

    public EmacsSettings withSkipUnparsableLines(boolean value) {
        return value == skipUnparsableLines ? this : new EmacsSettings(value);
    }
}
