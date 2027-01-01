package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikiUiTest {
    @TempDir
    Path tempDir;

    private void initializeEnglish() throws IOException {
        Files.writeString(tempDir.resolve("RedTrace.ini"), "language=en_us\n", StandardCharsets.UTF_8);
        EditorLocalization.initialize(tempDir, Locale.ENGLISH);
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void enter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void choose(EmacsSession session, String id) {
        ChoiceMenu menu = session.buffer().menu();
        int target = -1;
        for (int i = 0; i < menu.items().size(); i++) {
            if (menu.items().get(i).id().equals(id)) {
                target = i;
                break;
            }
        }
        assertTrue(target >= 0, "menu item missing: " + id);
        while (menu.selectedIndex() != target) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        }
        enter(session);
    }

    private static void invokeExtended(EmacsSession session, String command) {
        session.handleKey(KeyEvent.meta('x'));
        type(session, command);
        enter(session);
    }

    private static int lineContaining(EmacsSession session, String needle) {
        for (int i = 0; i < session.buffer().lineCount(); i++) {
            if (session.buffer().line(i).contains(needle)) {
                return i;
            }
        }
        throw new AssertionError("missing line: " + needle);
    }

    private static String text(EditorBuffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < buffer.lineCount(); i++) {
            text.append(buffer.line(i)).append('\n');
        }
        return text.toString();
    }

    @Test
    void wikiMenuAndReadOnlyPagesWork() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.MAIN));
            session.resize(40, 130);
            assertTrue(session.buffer().menu().items().stream()
                    .anyMatch(item -> item.id().equals("wiki")));
            choose(session, "wiki");
            assertEquals(StartMenus.WIKI, session.buffer().menu().id());
            assertEquals(List.of("wiki:quickstart", "wiki:keys", "wiki:editing", "wiki:windows",
                            "wiki:run", "wiki:debug", "wiki:server", "wiki:settings",
                            "wiki:reference", "wiki:tutorial", "wiki:commands-output",
                            "wiki:commands-world", "wiki:commands-data", "wiki:nbt", "back"),
                    session.buffer().menu().items().stream().map(ChoiceMenu.Item::id).toList());
            assertEquals("Quick start and common workflows",
                    session.buffer().menu().items().getFirst().label());

            choose(session, "wiki:keys");
            assertTrue(session.buffer().isWiki());
            assertTrue(session.buffer().isReadOnly());
            assertTrue(session.buffer().displayName().contains("Shortcut reference"));
            assertTrue(text(session.buffer()).contains("C-x C-f"));
            assertTrue(session.buffer().formattedLine(0) != null);
            assertTrue(session.buffer().formattedLine(0).styleAt(0).bold(),
                    "wiki 标题应使用加粗样式");

            String firstLine = session.buffer().line(0);
            type(session, "X");
            assertEquals(firstLine, session.buffer().line(0));
            assertTrue(session.message().contains("read-only"), session.message());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void wikiLinksOpenPagesAndIndexAndNonLinkLinesDoNotEdit() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.WIKI));
            session.resize(40, 130);
            choose(session, "wiki:quickstart");
            session.selectedWindow().lineIndex = lineContaining(session, "[wiki:keys]");
            enter(session);
            assertTrue(session.buffer().displayName().contains("Shortcut reference"),
                    session.buffer().displayName());

            session.selectedWindow().lineIndex = lineContaining(session, "[wiki:index]");
            enter(session);
            assertEquals(StartMenus.WIKI, session.buffer().menu().id());

            choose(session, "wiki:keys");
            session.selectedWindow().lineIndex = lineContaining(session, "== Shortcut reference ==");
            int lineCount = session.buffer().lineCount();
            enter(session);
            assertEquals(lineCount, session.buffer().lineCount());
            assertTrue(session.message().contains("No wiki link on this line"), session.message());

            session.selectedWindow().lineIndex = lineContaining(session, "[wiki:index]");
            enter(session);
            assertEquals(StartMenus.WIKI, session.buffer().menu().id());
            choose(session, "wiki:reference");
            session.selectedWindow().lineIndex = lineContaining(session, "[wiki:commands-data]");
            enter(session);
            assertTrue(session.buffer().displayName().contains("Data and execute reference"),
                    session.buffer().displayName());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void wikiCanBeOpenedFromMxAndRefusesUnsavedChanges() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            Path file = tempDir.resolve("notes.mcfunction");
            Files.writeString(file, "say hi\n", StandardCharsets.UTF_8);
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            session.resize(30, 100);
            type(session, "x");
            invokeExtended(session, "wiki");
            assertTrue(session.buffer().path().isPresent(), "有未保存修改时应保持当前文件");
            assertTrue(session.message().contains("Unsaved changes"), session.message());

            press(session, 'c', 's');
            invokeExtended(session, "wiki");
            assertEquals(StartMenus.WIKI, session.buffer().menu().id());
            assertEquals("RedTrace internal wiki", session.buffer().menu().title());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void wikiTitlesAndContentFollowCurrentLanguage() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.WIKI));
            session.resize(40, 130);
            assertEquals("RedTrace 内部 wiki", session.buffer().menu().title());
            assertEquals("快速开始与常用流程",
                    session.buffer().menu().items().getFirst().label());
            choose(session, "wiki:keys");
            assertTrue(text(session.buffer()).contains("快捷键总表"));
            assertTrue(text(session.buffer()).contains("普通模式保存当前文件"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void everyWikiPageLoadsInBothLanguages() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            for (String language : List.of("en_us", "zh_cn")) {
                Files.writeString(tempDir.resolve("RedTrace.ini"),
                        "language=" + language + "\n", StandardCharsets.UTF_8);
                EditorLocalization.initialize(tempDir,
                        "en_us".equals(language) ? Locale.ENGLISH : Locale.SIMPLIFIED_CHINESE);
                for (WikiRepository.Page page : WikiRepository.pages()) {
                    String content = WikiRepository.content(page);
                    assertFalse(content.isBlank(), language + "/" + page.id());
                    assertTrue(content.contains("[wiki:index]"), language + "/" + page.id());
                    assertTrue(content.length() > 100, language + "/" + page.id());
                }
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
