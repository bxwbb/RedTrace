package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WelcomeScreenUiTest {
    @Test
    void welcomeShowsCharacterLogoFooterAndNoLineNumberGutter() {
        EmacsSession session = new EmacsSession(WelcomeScreen.create("1.2.0-alpha"));
        session.resize(45, 130);
        Screen screen = EmacsRenderer.render(session, 45, 130);
        assertEquals("*RedTrace Welcome*", session.buffer().displayName());
        assertTrue(session.buffer().isReadOnly());
        assertTrue(session.buffer().isWelcome());
        String rendered = String.join("\n", screen.lines().stream().map(line ->
                org.jline.utils.AttributedString.stripAnsi(line)).toList());
        assertTrue(rendered.contains("bh#8@$$$$$'"), "应显示 title.txt 字符画");
        assertTrue(rendered.contains("Welcome to RedTrace"));
        assertTrue(rendered.contains("Minecraft Java Edition 26.3 · RedTrace 1.2.0-alpha"));
        assertTrue(rendered.contains("C-x C-f  Open file"));
        assertTrue(rendered.contains("Enter  Start *scratch*"));
        assertFalse(screen.plainLine(0).stripLeading().matches("^\\d+\\s.*"),
                "欢迎页不应显示行号 gutter");
    }

    @Test
    void narrowTerminalClipsCharacterArtInsteadOfWrappingIt() {
        EmacsSession session = new EmacsSession(WelcomeScreen.create("1.2.0-alpha"));
        session.resize(12, 60);
        EmacsRenderer.render(session, 12, 60);
        assertEquals(1, EmacsRenderer.wrappedRowCount(session.selectedWindow(), 0));
        assertTrue(session.buffer().line(0).length() > 60);
    }

    @Test
    void enterDismissesWelcomeIntoEditableScratchBuffer() {
        EmacsSession session = new EmacsSession(WelcomeScreen.create("1.2.0-alpha"));
        session.resize(45, 130);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertFalse(session.buffer().isWelcome());
        assertEquals("*scratch*", session.buffer().displayName());
        assertTrue(session.buffer().isEditable());
        assertEquals("Scratch buffer", session.message());
        assertEquals(1, session.buffer().lineCount());
        assertEquals(0, session.lineIndex());
        session.handleKey(KeyEvent.character('x'));
        assertEquals("x", session.buffer().line(0));
    }
}
