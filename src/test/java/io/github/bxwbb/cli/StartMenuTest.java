package io.github.bxwbb.cli;

import io.github.bxwbb.editor.EditorBuffer;
import io.github.bxwbb.editor.EmacsRenderer;
import io.github.bxwbb.editor.EmacsSession;
import io.github.bxwbb.editor.Screen;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartMenuTest {
    @Test
    void noFileStartUsesReusableThreeItemChoiceMenu() {
        EditorBuffer buffer = ConsoleMain.startMenu();
        assertTrue(buffer.isMenu());
        assertEquals("*RedTrace Menu*", buffer.displayName());
        assertEquals(List.of("open-file", "scratch", "tutorial", "wiki", "settings", "quit"),
                buffer.menu().items().stream().map(item -> item.id()).toList());
        assertFalse(buffer.menu().artwork().isEmpty(), "启动菜单应带 title.txt 字符画标题");
        assertTrue(buffer.menu().artwork().stream().anyMatch(line -> line.contains("bh#8@$$$$$'")));
    }

    @Test
    void tallTerminalShowsCharacterArtHeaderAndAllMenuButtons() {
        EditorBuffer buffer = ConsoleMain.startMenu();
        EmacsSession session = new EmacsSession(buffer);
        Screen screen = EmacsRenderer.render(session, 60, 130);
        String rendered = String.join("\n", screen.lines().stream().map(line ->
                org.jline.utils.AttributedString.stripAnsi(line)).toList());
        assertTrue(rendered.contains("bh#8@$$$$$'"));
        assertTrue(rendered.contains("[ Open file..."));
        assertTrue(rendered.contains("[ New empty *scratch* buffer ]"));
        assertTrue(rendered.contains("[ Interactive tutorial..."));
        assertTrue(rendered.contains("[ Quit RedTrace"));
        assertTrue(screen.plainLine(screen.cursorRow()).contains("> [ Open file..."));
    }

    @Test
    void shortTerminalFallsBackToTextTitleButKeepsButtonsVisible() {
        EmacsSession session = new EmacsSession(ConsoleMain.startMenu());
        Screen screen = EmacsRenderer.render(session, 20, 100);
        String rendered = String.join("\n", screen.lines().stream().map(line ->
                org.jline.utils.AttributedString.stripAnsi(line)).toList());
        assertFalse(rendered.contains("bh#8@$$$$$'"));
        assertTrue(rendered.contains("RedTrace"));
        assertTrue(rendered.contains("[ Open file..."));
        assertTrue(screen.plainLine(screen.cursorRow()).contains("> [ Open file..."));
    }
}
