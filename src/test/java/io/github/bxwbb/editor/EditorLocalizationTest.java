package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorLocalizationTest {
    @TempDir
    Path tempDir;

    @Test
    void firstLaunchCreatesLanguageFilesAndDefaultChineseConfig() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir);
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
}
