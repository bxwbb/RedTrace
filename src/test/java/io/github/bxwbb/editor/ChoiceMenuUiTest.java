package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChoiceMenuUiTest {
    private static ChoiceMenu startMenu() {
        return new ChoiceMenu("RedTrace", "Minecraft Java Edition 26.3", "↑/↓ select  Enter confirm",
                List.of(
                        new ChoiceMenu.Item("open-file", "Open file…"),
                        new ChoiceMenu.Item("scratch", "New empty *scratch* buffer"),
                        new ChoiceMenu.Item("quit", "Quit RedTrace")));
    }

    @Test
    void rendersCenteredCharacterButtonsAndArrowKeysMoveSelection() {
        EmacsSession session = new EmacsSession(EditorBuffer.menu(startMenu()));
        session.resize(20, 100);
        Screen screen = EmacsRenderer.render(session, 20, 100);
        assertTrue(screen.plainLine(screen.cursorRow()).contains("> [ Open file…"));
        List<Integer> buttonIndents = new ArrayList<>();
        List<String> buttonLines = new ArrayList<>();
        for (int row = 0; row < screen.lines().size(); row++) {
            String line = screen.plainLine(row);
            if (line.contains("[ Open file…") || line.contains("[ New empty *scratch* buffer")
                    || line.contains("[ Quit RedTrace")) {
                buttonIndents.add(line.indexOf('['));
                buttonLines.add(line);
            }
        }
        assertEquals(3, buttonIndents.size());
        assertEquals(1, buttonIndents.stream().distinct().count(),
                "按钮应位于同一居中列: indents=" + buttonIndents + " lines=" + buttonLines);

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        assertEquals(1, session.buffer().menu().selectedIndex());
        assertEquals(1, session.lineIndex());
        Screen afterDown = EmacsRenderer.render(session, 20, 100);
        assertTrue(afterDown.plainLine(afterDown.cursorRow()).contains("> [ New empty *scratch* buffer ]"));
        assertTrue(afterDown.lines().stream().anyMatch(line ->
                org.jline.utils.AttributedString.stripAnsi(line).contains("  [ Open file…")));

        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(0, session.buffer().menu().selectedIndex());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.UP));
        assertEquals(2, session.buffer().menu().selectedIndex(), "首项向上循环到最后一项");
    }

    @Test
    void enterActivatesOpenScratchAndQuitMenuItems() {
        EmacsSession session = new EmacsSession(EditorBuffer.menu(startMenu()));
        session.resize(20, 100);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertTrue(session.prompt().startsWith("Find file:"));
        session.handleKey(KeyEvent.ctrl('g'));
        assertTrue(session.buffer().isMenu());

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertFalse(session.buffer().isMenu());
        assertEquals("*scratch*", session.buffer().displayName());
        assertTrue(session.buffer().isEditable());
        assertEquals("Scratch buffer", session.message());

        EmacsSession quitSession = new EmacsSession(EditorBuffer.menu(startMenu()));
        quitSession.resize(20, 100);
        quitSession.handleKey(KeyEvent.special(KeyEvent.Kind.UP));
        quitSession.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(quitSession.isQuitRequested());
    }

    @Test
    void manyItemsScrollToKeepSelectedButtonVisible() {
        List<ChoiceMenu.Item> items = new ArrayList<>();
        for (int i = 0; i < 12; i++) items.add(new ChoiceMenu.Item("id-" + i, "Action " + i));
        ChoiceMenu menu = new ChoiceMenu("Many actions", "subtitle", "hint", items);
        EmacsSession session = new EmacsSession(EditorBuffer.menu(menu));
        session.resize(12, 80);
        for (int i = 0; i < 9; i++) session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        assertEquals(9, menu.selectedIndex());
        assertTrue(session.selectedWindow().topLine > 0, "超过可显示数量后应滚动按钮列表");
        Screen screen = EmacsRenderer.render(session, 12, 80);
        assertTrue(screen.plainLine(screen.cursorRow()).contains("> [ Action 9"));
    }
}
