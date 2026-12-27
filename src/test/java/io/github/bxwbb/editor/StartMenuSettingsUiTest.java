package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartMenuSettingsUiTest {
    @TempDir
    Path tempDir;

    @Test
    void settingsContainsLanguageAndSwitchRebuildsMenuInNewLanguage() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"),
                    "# test config\nlanguage=zh_cn\ncustom=keep\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir);
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.MAIN));
            session.resize(50, 130);
            ChoiceMenu main = session.buffer().menu();
            assertEquals(StartMenus.MAIN, main.id());
            assertEquals(List.of("open-file", "scratch", "settings", "quit"),
                    main.items().stream().map(ChoiceMenu.Item::id).toList());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            assertEquals("settings", main.selected().id());
            session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
            assertEquals(StartMenus.SETTINGS, session.buffer().menu().id());
            assertEquals("设置", session.buffer().menu().title());
            assertEquals(List.of("language", "minecraft-server", "back"),
                    session.buffer().menu().items().stream().map(ChoiceMenu.Item::id).toList());
            assertEquals("语言：简体中文", session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
            assertEquals(StartMenus.LANGUAGE, session.buffer().menu().id());
            assertEquals("语言", session.buffer().menu().title());
            assertEquals(List.of("language:zh_cn", "language:en_us", "back"),
                    session.buffer().menu().items().stream().map(ChoiceMenu.Item::id).toList());
            assertTrue(session.buffer().menu().selected().label().contains("（当前）"));

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            assertEquals("language:en_us", session.buffer().menu().selected().id());
            session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
            assertEquals("en_us", EditorLocalization.currentLanguage());
            assertEquals(StartMenus.SETTINGS, session.buffer().menu().id());
            assertEquals("Settings", session.buffer().menu().title());
            assertEquals("Language: English", session.buffer().menu().selected().label());
            String config = Files.readString(tempDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8);
            assertTrue(config.contains("language=en_us"));
            assertTrue(config.contains("custom=keep"));
            assertTrue(config.startsWith("# test config"));

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            assertEquals("back", session.buffer().menu().selected().id());
            session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
            assertEquals(StartMenus.MAIN, session.buffer().menu().id());
            assertEquals("Open file…", session.buffer().menu().selected().label(),
                    "返回主菜单后按钮也应使用新语言");
            assertEquals("Settings…", session.buffer().menu().items().get(2).label());
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
