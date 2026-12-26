package io.github.bxwbb.cli;

import io.github.bxwbb.editor.EditorBuffer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartMenuTest {
    @Test
    void noFileStartUsesReusableThreeItemChoiceMenu() {
        EditorBuffer buffer = ConsoleMain.startMenu();
        assertTrue(buffer.isMenu());
        assertEquals("*RedTrace Menu*", buffer.displayName());
        assertEquals(List.of("open-file", "scratch", "quit"),
                buffer.menu().items().stream().map(item -> item.id()).toList());
    }
}
