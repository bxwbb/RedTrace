package io.github.bxwbb.i18n;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtStrings;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 编辑器界面语言文件与同目录 ini 配置的加载器。
 * 默认（直接 new EmacsSession 的库调用/测试）保持 en_us；实际启动 ConsoleMain 时读取 RedTrace.ini。
 */
public final class EditorLocalization {
    public static final String CONFIG_FILE = "RedTrace.ini";
    public static final String LANGUAGE_DIRECTORY = "language";
    public static final String DEFAULT_LANGUAGE = "zh_cn";
    public static final String FALLBACK_LANGUAGE = "en_us";
    public static final String[] BUNDLED_LANGUAGES = {"zh_cn", "en_us"};
    private static final Pattern SAFE_LANGUAGE = Pattern.compile("[A-Za-z0-9_-]+");

    private static volatile Map<String, String> current = bundled(FALLBACK_LANGUAGE);
    private static volatile Map<String, String> englishFallback = bundled(FALLBACK_LANGUAGE);
    private static volatile String currentLanguage = FALLBACK_LANGUAGE;
    private static volatile Path applicationDirectory;

    public record Snapshot(Map<String, String> texts, Map<String, String> englishFallback,
                           String language, Path directory) {
    }

    private EditorLocalization() {
    }

    /** 读取/创建 jar 同目录的 RedTrace.ini 与 language 目录，并加载配置指定的语言。 */
    public static void initialize(Path applicationDir) {
        initialize(applicationDir, Locale.getDefault());
    }

    /** 同 initialize(Path)，但使用指定的系统 locale（便于测试和启动参数覆盖）。 */
    public static void initialize(Path applicationDir, Locale systemLocale) {
        Path directory = applicationDir.toAbsolutePath().normalize();
        applicationDirectory = directory;
        try {
            ensureLanguageDirectory(directory);
            refreshEnglishFallback(directory);
            String language = readOrCreateConfig(directory, systemLocale);
            if (!loadFromDirectory(directory, language, true)) {
                loadFromDirectory(directory, DEFAULT_LANGUAGE, true);
            }
        } catch (IOException | RuntimeException exception) {
            // 配置/语言文件 I/O 不能阻止编辑器启动：退回内置中文。
            current = bundled(DEFAULT_LANGUAGE);
            englishFallback = bundled(FALLBACK_LANGUAGE);
            currentLanguage = DEFAULT_LANGUAGE;
        }
    }

    public static String t(String key, Object... arguments) {
        String pattern = current.get(key);
        if (pattern == null) {
            Map<String, String> sameLanguageBundled = bundledOrNull(currentLanguage);
            if (sameLanguageBundled != null) pattern = sameLanguageBundled.get(key);
        }
        if (pattern == null) {
            pattern = englishFallback.get(key);
            if (pattern == null) pattern = bundled(FALLBACK_LANGUAGE).getOrDefault(key, key);
        }
        if (arguments == null || arguments.length == 0) return pattern;
        try {
            return String.format(Locale.ROOT, pattern, arguments);
        } catch (RuntimeException exception) {
            return pattern;
        }
    }

    public static String currentLanguage() {
        return currentLanguage;
    }

    public static Path applicationDirectory() {
        return applicationDirectory;
    }

    /** 保存当前进程内语言状态；ConsoleMain.run 返回前恢复，避免同 JVM 测试互相影响。 */
    public static Snapshot snapshot() {
        return new Snapshot(current, englishFallback, currentLanguage, applicationDirectory);
    }

    public static void restore(Snapshot snapshot) {
        if (snapshot == null) return;
        current = snapshot.texts() == null ? Map.of() : Map.copyOf(snapshot.texts());
        englishFallback = snapshot.englishFallback() == null
                ? bundled(FALLBACK_LANGUAGE) : Map.copyOf(snapshot.englishFallback());
        currentLanguage = snapshot.language() == null ? FALLBACK_LANGUAGE : snapshot.language();
        applicationDirectory = snapshot.directory();
    }

    /** 供测试/启动参数切换到同目录 language/<language>.json。 */
    public static boolean selectLanguage(Path applicationDir, String language) {
        Path directory = applicationDir.toAbsolutePath().normalize();
        try {
            ensureLanguageDirectory(directory);
            refreshEnglishFallback(directory);
        } catch (IOException ignored) {
            // 继续尝试加载已有文件/内置资源
        }
        return loadFromDirectory(directory, language, true);
    }

    /** 切换当前界面语言并把 language=... 写回 RedTrace.ini（保留其他配置行）。 */
    public static boolean setLanguage(String language) {
        Path directory = applicationDirectory;
        if (directory == null) return false;
        if (language == null || !SAFE_LANGUAGE.matcher(language).matches()) return false;
        try {
            ensureLanguageDirectory(directory);
            refreshEnglishFallback(directory);
        } catch (IOException ignored) {
            // 下面仍会尝试从内置资源加载。
        }
        Snapshot before = snapshot();
        if (!loadFromDirectory(directory, language, true)) return false;
        try {
            writeLanguageSetting(directory, language);
            return true;
        } catch (IOException exception) {
            restore(before);
            return false;
        }
    }

    private static void writeLanguageSetting(Path applicationDir, String language) throws IOException {
        Path config = applicationDir.resolve(CONFIG_FILE);
        List<String> lines = Files.exists(config)
                ? new ArrayList<>(Files.readAllLines(config, StandardCharsets.UTF_8))
                : new ArrayList<>();
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            String stripped = lines.get(i).strip();
            if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith(";")
                    || stripped.startsWith("[")) continue;
            int equals = stripped.indexOf('=');
            if (equals < 0) continue;
            if (!stripped.substring(0, equals).strip().equalsIgnoreCase("language")) continue;
            lines.set(i, "language=" + language);
            replaced = true;
            break;
        }
        if (!replaced) {
            if (lines.isEmpty()) lines.add("# RedTrace editor configuration");
            lines.add("language=" + language);
        }
        Files.write(config, lines, StandardCharsets.UTF_8);
    }

    private static void refreshEnglishFallback(Path applicationDir) {
        Path file = applicationDir.resolve(LANGUAGE_DIRECTORY).resolve(FALLBACK_LANGUAGE + ".json");
        Map<String, String> external = null;
        if (Files.isRegularFile(file)) {
            try {
                external = readLanguageFile(Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException ignored) {
                external = null;
            }
        }
        englishFallback = external == null ? bundled(FALLBACK_LANGUAGE) : Map.copyOf(external);
    }

    private static void ensureLanguageDirectory(Path applicationDir) throws IOException {
        Path languageDir = applicationDir.resolve(LANGUAGE_DIRECTORY);
        if (!Files.isDirectory(languageDir)) Files.createDirectories(languageDir);
        for (String language : BUNDLED_LANGUAGES) {
            try {
                mergeBundledLanguage(languageDir, language);
            } catch (IOException | RuntimeException ignored) {
                // 无法补写外部语言文件时仍继续启动；t() 会回退到同语言内置资源。
            }
        }
    }

    /** 首次启动复制内置语言；升级后保留已有翻译并补入新增键（已有同名键不覆盖）。 */
    private static void mergeBundledLanguage(Path languageDir, String language) throws IOException {
        Path target = languageDir.resolve(language + ".json");
        Map<String, String> bundled = bundledOrNull(language);
        if (bundled == null) return;
        Map<String, String> merged = new LinkedHashMap<>();
        boolean changed = !Files.exists(target);
        if (Files.isRegularFile(target)) {
            try {
                merged.putAll(readLanguageFile(Files.readString(target, StandardCharsets.UTF_8)));
            } catch (RuntimeException ignored) {
                return; // 外部文件损坏时不覆盖用户文件，继续使用现有文件或内置回退。
            }
        }
        for (Map.Entry<String, String> entry : bundled.entrySet()) {
            if (!merged.containsKey(entry.getKey())) {
                merged.put(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        if (!changed) return;
        StringBuilder json = new StringBuilder("{\n");
        int index = 0;
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            json.append("  ").append(NbtStrings.quote(entry.getKey())).append(":  ")
                    .append(NbtStrings.quote(entry.getValue()));
            if (++index < merged.size()) json.append(',');
            json.append('\n');
        }
        json.append("}\n");
        Files.writeString(target, json.toString(), StandardCharsets.UTF_8);
    }

    private static String readOrCreateConfig(Path applicationDir) throws IOException {
        return readOrCreateConfig(applicationDir, Locale.getDefault());
    }

    private static String readOrCreateConfig(Path applicationDir, Locale systemLocale) throws IOException {
        Path config = applicationDir.resolve(CONFIG_FILE);
        if (!Files.exists(config)) {
            String detected = detectSystemLanguage(systemLocale);
            Files.writeString(config, "# RedTrace editor configuration\nlanguage=" + detected + "\n",
                    StandardCharsets.UTF_8);
            return detected;
        }
        String language = null;
        for (String rawLine : Files.readAllLines(config, StandardCharsets.UTF_8)) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) continue;
            int equals = line.indexOf('=');
            if (equals < 0) continue;
            String key = line.substring(0, equals).strip().toLowerCase(Locale.ROOT);
            if (!key.equals("language")) continue;
            String value = line.substring(equals + 1).strip();
            int comment = value.indexOf('#');
            if (comment >= 0) value = value.substring(0, comment).strip();
            language = value;
        }
        if (language == null || language.isBlank()) {
            language = detectSystemLanguage(systemLocale);
            writeLanguageSetting(applicationDir, language);
        }
        if (!SAFE_LANGUAGE.matcher(language).matches()) language = DEFAULT_LANGUAGE;
        return language;
    }

    /** 首次启动（没有 language 配置）时根据系统 locale 选择内置语言。 */
    public static String detectSystemLanguage(Locale systemLocale) {
        if (systemLocale == null) return DEFAULT_LANGUAGE;
        String language = systemLocale.getLanguage().toLowerCase(Locale.ROOT);
        if (language.startsWith("zh")) return "zh_cn";
        if (language.startsWith("en")) return "en_us";
        return DEFAULT_LANGUAGE;
    }

    private static boolean loadFromDirectory(Path applicationDir, String language, boolean allowBundledFallback) {
        if (language == null || !SAFE_LANGUAGE.matcher(language).matches()) return false;
        Path file = applicationDir.resolve(LANGUAGE_DIRECTORY).resolve(language + ".json");
        Map<String, String> loaded = null;
        if (Files.isRegularFile(file)) {
            try {
                loaded = readLanguageFile(Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException ignored) {
                loaded = null;
            }
        }
        if (loaded == null && allowBundledFallback) {
            loaded = bundledOrNull(language);
        }
        if (loaded == null) return false;
        current = Map.copyOf(loaded);
        currentLanguage = language;
        return true;
    }

    private static Map<String, String> readLanguageFile(String json) {
        NbtTag parsed = SnbtParser.parse(json);
        if (!(parsed instanceof NbtCompound compound)) {
            throw new IllegalArgumentException("language file must be a JSON object");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : compound.keys()) {
            NbtTag value = compound.get(key);
            if (value instanceof NbtString string) result.put(key, string.value());
        }
        if (result.isEmpty()) throw new IllegalArgumentException("empty language file");
        return result;
    }

    private static Map<String, String> bundled(String language) {
        Map<String, String> loaded = bundledOrNull(language);
        return loaded == null ? Map.of() : loaded;
    }

    private static Map<String, String> bundledOrNull(String language) {
        if (!SAFE_LANGUAGE.matcher(language).matches()) return null;
        try (InputStream input = EditorLocalization.class.getResourceAsStream(
                "/" + LANGUAGE_DIRECTORY + "/" + language + ".json")) {
            if (input == null) return null;
            return readLanguageFile(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }
}
