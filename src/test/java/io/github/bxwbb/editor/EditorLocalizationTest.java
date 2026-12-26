package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorLocalizationTest {
    @TempDir
    Path tempDir;

    @Test
    void firstLaunchCreatesLanguageFilesAndUsesChineseForChineseSystemLocale() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
            Path languageDir = tempDir.resolve("language");
            assertTrue(Files.isDirectory(languageDir));
            assertTrue(Files.isRegularFile(languageDir.resolve("zh_cn.json")));
            assertTrue(Files.isRegularFile(languageDir.resolve("en_us.json")));
            String config = Files.readString(tempDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8);
            assertTrue(config.contains("language=zh_cn"), config);
            assertEquals("zh_cn", EditorLocalization.currentLanguage());
            assertEquals("只有一个窗口", EditorLocalization.t("Only one window"));
            assertEquals("Missing key", EditorLocalization.t("Missing key"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void canSwitchLanguageAndAddCustomLanguageFileWithoutRebuilding() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir);
            Path config = tempDir.resolve("RedTrace.ini");
            Files.writeString(config, "language=en_us\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir);
            assertEquals("en_us", EditorLocalization.currentLanguage());
            assertEquals("Only one window", EditorLocalization.t("Only one window"));

            Files.writeString(tempDir.resolve("language/fr_custom.json"),
                    "{\"Only one window\":\"Une seule fenêtre\"}", StandardCharsets.UTF_8);
            Path english = tempDir.resolve("language/en_us.json");
            String englishJson = Files.readString(english, StandardCharsets.UTF_8);
            Files.writeString(english, englishJson.replace("\"Balanced windows\":  \"Balanced windows\"",
                    "\"Balanced windows\": \"Fallback from English file\""), StandardCharsets.UTF_8);
            Files.writeString(config, "language=fr_custom\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir);
            assertEquals("fr_custom", EditorLocalization.currentLanguage());
            assertEquals("Une seule fenêtre", EditorLocalization.t("Only one window"));
            assertEquals("Fallback from English file", EditorLocalization.t("Balanced windows"),
                    "未翻译的键应回退到外部 en_us.json");
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void missingSelectedLanguageFallsBackToBundledChinese() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=not_present\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir);
            assertEquals("zh_cn", EditorLocalization.currentLanguage());
            assertEquals("只有一个窗口", EditorLocalization.t("Only one window"));
            assertTrue(Files.isRegularFile(tempDir.resolve("language/zh_cn.json")));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void existingExternalLanguageFilesGetNewBundledKeysWithoutLosingCustomValues() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path languageDir = tempDir.resolve("language");
            Files.createDirectories(languageDir);
            Files.writeString(languageDir.resolve("zh_cn.json"),
                    "{\"Only one window\":\"自定义窗口标题\"}", StandardCharsets.UTF_8);
            Files.writeString(languageDir.resolve("en_us.json"),
                    "{\"Only one window\":\"Custom English Title\"}", StandardCharsets.UTF_8);
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);

            EditorLocalization.initialize(tempDir);
            assertEquals("自定义窗口标题", EditorLocalization.t("Only one window"),
                    "升级补键时不能覆盖用户已有翻译");
            assertEquals("已设置标记", EditorLocalization.t("Mark set"),
                    "旧外部 zh_cn.json 缺少的新键必须从内置中文文件补入");
            String zhJson = Files.readString(languageDir.resolve("zh_cn.json"), StandardCharsets.UTF_8);
            assertTrue(zhJson.contains("\"Mark set\":  \"已设置标记\""), zhJson.contains("\"Mark set\"") + " / " + zhJson.length());
            assertTrue(zhJson.contains("自定义窗口标题"));
            String enJson = Files.readString(languageDir.resolve("en_us.json"), StandardCharsets.UTF_8);
            assertTrue(enJson.contains("\"Mark set\":  \"Mark set\""));
            assertTrue(enJson.contains("Custom English Title"));

            assertTrue(EditorLocalization.selectLanguage(tempDir, "en_us"));
            assertEquals("Mark set", EditorLocalization.t("Mark set"));
            assertEquals("Custom English Title", EditorLocalization.t("Only one window"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void setLanguagePersistsLanguageLineAndKeepsOtherConfigLines() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"),
                    "# custom header\nlanguage=zh_cn\nother_setting=keep\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir);
            assertEquals("zh_cn", EditorLocalization.currentLanguage());
            assertEquals("已设置标记", EditorLocalization.t("Mark set"));

            assertTrue(EditorLocalization.setLanguage("en_us"));
            assertEquals("en_us", EditorLocalization.currentLanguage());
            assertEquals("Mark set", EditorLocalization.t("Mark set"));
            String config = Files.readString(tempDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8);
            assertTrue(config.contains("language=en_us"), config);
            assertTrue(config.contains("other_setting=keep"), config);
            assertTrue(config.startsWith("# custom header"), config);

            assertFalse(EditorLocalization.setLanguage("not_present"));
            assertEquals("en_us", EditorLocalization.currentLanguage());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void firstLaunchDetectsEnglishOrChineseSystemLocaleAndWritesInitialConfig() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path englishDir = tempDir.resolve("english-system");
            EditorLocalization.initialize(englishDir, Locale.US);
            assertEquals("en_us", EditorLocalization.currentLanguage());
            assertEquals("Only one window", EditorLocalization.t("Only one window"));
            assertTrue(Files.readString(englishDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8)
                    .contains("language=en_us"));

            Path chineseDir = tempDir.resolve("chinese-system");
            EditorLocalization.initialize(chineseDir, Locale.SIMPLIFIED_CHINESE);
            assertEquals("zh_cn", EditorLocalization.currentLanguage());
            assertEquals("只有一个窗口", EditorLocalization.t("Only one window"));
            assertTrue(Files.readString(chineseDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8)
                    .contains("language=zh_cn"));

            assertEquals("zh_cn", EditorLocalization.detectSystemLanguage(Locale.JAPAN),
                    "没有对应内置语言时回退默认中文");
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void explicitLanguageSavedBySettingsWinsOverSystemLocaleOnNextLaunch() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path dir = tempDir.resolve("override-system");
            EditorLocalization.initialize(dir, Locale.US);
            assertEquals("en_us", EditorLocalization.currentLanguage());
            assertTrue(EditorLocalization.setLanguage("zh_cn"));
            assertEquals("zh_cn", EditorLocalization.currentLanguage());

            EditorLocalization.initialize(dir, Locale.US);
            assertEquals("zh_cn", EditorLocalization.currentLanguage(),
                    "已有 language= 配置时不能被系统语言覆盖");
            assertEquals("只有一个窗口", EditorLocalization.t("Only one window"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
