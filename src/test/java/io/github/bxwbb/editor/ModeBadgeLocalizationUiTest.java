package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeBadgeLocalizationUiTest {
    @TempDir
    Path tempDir;

    @Test
    void modeBadgesFollowLanguageAndKeepTheirColorStyles() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
            Path file = tempDir.resolve("badge.mcfunction");
            Files.writeString(file, "say one\nsay two\n", StandardCharsets.UTF_8);
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            Screen normal = EmacsRenderer.render(session, 24, 80);
            assertTrue(normal.plainLine(22).startsWith("-- 普通模式 --  -:---  badge.mcfunction"),
                    normal.plainLine(22));
            assertFalse(normal.plainLine(22).contains("-- NORMAL --"));
            assertTrue(normal.lines().get(22).startsWith(EmacsRenderer.NORMAL_MODE_STYLE));

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.ctrl('d'));
            Screen debug = EmacsRenderer.render(session, 24, 80);
            assertTrue(debug.plainLine(22).startsWith("-- 调试模式 --  -:---  badge.mcfunction"),
                    debug.plainLine(22));
            assertTrue(debug.lines().get(22).startsWith(EmacsRenderer.DEBUG_MODE_STYLE));

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.ctrl('q'));
            Screen returned = EmacsRenderer.render(session, 24, 80);
            assertTrue(returned.plainLine(22).startsWith("-- 普通模式 --"));
            assertTrue(returned.lines().get(22).startsWith(EmacsRenderer.NORMAL_MODE_STYLE));

            Path directory = Files.createDirectory(tempDir.resolve("listing"));
            EmacsSession dired = new EmacsSession(EditorBuffer.openDirectory(directory));
            Screen diredScreen = EmacsRenderer.render(dired, 24, 80);
            assertTrue(diredScreen.plainLine(22).startsWith("-- 目录模式 --"), diredScreen.plainLine(22));
            assertTrue(diredScreen.lines().get(22).startsWith(EmacsRenderer.DIRED_MODE_STYLE));

            assertTrue(EditorLocalization.setLanguage("en_us"));
            Screen english = EmacsRenderer.render(session, 24, 80);
            assertTrue(english.plainLine(22).startsWith("-- NORMAL --"), english.plainLine(22));
            assertTrue(english.lines().get(22).startsWith(EmacsRenderer.NORMAL_MODE_STYLE));
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
