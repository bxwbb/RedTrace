package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.FormattedText;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormattedOutputUiTest {
    @Test
    void reportBufferRendersJavaFormattingAsAnsiWithoutShowingCodes() {
        EditorBuffer buffer = EditorBuffer.outputFormatted("*RedTrace Output*", "[聊天] Red\n",
                List.of(FormattedText.fromLegacy("[聊天] §c§lRed")));
        EmacsSession session = new EmacsSession(buffer);
        session.resize(24, 80);
        Screen screen = EmacsRenderer.render(session, 24, 80);
        assertTrue(screen.lines().getFirst().contains("38;2;255;85;85"), screen.lines().getFirst());
        assertTrue(screen.lines().getFirst().contains(";1"), screen.lines().getFirst());
        assertTrue(screen.plainLine(0).contains("[聊天] Red"), screen.plainLine(0));
        assertFalse(screen.plainLine(0).contains("§c"), screen.plainLine(0));
    }
}
