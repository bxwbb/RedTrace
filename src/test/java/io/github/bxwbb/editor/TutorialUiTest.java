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

class TutorialUiTest {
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

    private static void assertStep(EmacsSession session, String step) {
        assertTrue(session.message().contains(step), session.message());
    }

    private static void assertSpotlight(EmacsSession session,
                                        EmacsSession.TutorialSpotlight target) {
        assertEquals(target, session.tutorialSpotlight());
        Screen screen = EmacsRenderer.render(session, 30, 100);
        String spotlightBackground = "48;2;250;214;120";
        assertTrue(screen.lines().stream()
                        .anyMatch(line -> line.contains(spotlightBackground)),
                "当前区域应显示教程聚光灯 target=" + target);
    }

    private static boolean hasConnectorLine(EmacsSession session) {
        Screen screen = EmacsRenderer.render(session, 30, 100);
        boolean line = false;
        boolean endpoint = false;
        for (int row = 0; row < screen.lines().size(); row++) {
            String text = screen.plainLine(row);
            line |= text.contains("█");
            endpoint |= text.contains("●");
        }
        return line && endpoint;
    }

    private static EditorBuffer tutorialPanel(EmacsSession session) {
        return session.windows().stream()
                .map(window -> window.buffer)
                .filter(buffer -> buffer.displayName().equals("*Tutorial*"))
                .findFirst()
                .orElse(null);
    }

    private static boolean hasOutputWindow(EmacsSession session) {
        return session.windows().stream()
                .anyMatch(window -> window.buffer.displayName().equals("*RedTrace Output*"));
    }

    private static String text(EditorBuffer buffer) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < buffer.lineCount(); i++) {
            text.append(buffer.line(i)).append('\n');
        }
        return text.toString();
    }

    @Test
    void tutorialShowsOneStepAtATimeAndAdvancesAutomatically() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.MAIN));
            session.resize(30, 100);

            choose(session, "tutorial");
            ChoiceMenu menu = session.buffer().menu();
            assertEquals(StartMenus.TUTORIAL, menu.id());
            assertEquals(List.of(
                            "tutorial:basics-edit", "tutorial:basics-windows", "tutorial:run",
                            "tutorial:execute", "tutorial:functions",
                            "tutorial:debug", "tutorial-reset", "back"),
                    menu.items().stream().map(ChoiceMenu.Item::id).toList());
            assertEquals("0 of 6 lessons completed", menu.subtitle());

            choose(session, "tutorial:basics-edit");
            assertTrue(session.buffer().isMcFunction());
            Path lesson = session.buffer().path().orElseThrow();
            assertTrue(lesson.startsWith(tempDir.resolve("tutorial").resolve("en_us")), lesson.toString());
            assertEquals("00-basics-edit.mcfunction", lesson.getFileName().toString());
            assertTrue(session.buffer().line(0).contains("Lesson 1 practice file"));
            assertStep(session, "Step 1/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.FILE_WINDOW);
            EditorBuffer panel = tutorialPanel(session);
            assertTrue(panel != null, "教程应打开右侧只读步骤面板");
            assertTrue(panel.isReadOnly());
            assertTrue(text(panel).contains("Current step"), text(panel));
            assertTrue(text(panel).contains("Interface"), text(panel));
            assertTrue(text(panel).contains("Left: file window"), text(panel));
            assertTrue(text(panel).contains("Right: this tutorial panel"), text(panel));
            assertTrue(text(panel).contains("Step 1/9"), text(panel));

            enter(session);
            assertStep(session, "Step 2/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.TUTORIAL_PANEL);
            enter(session);
            assertStep(session, "Step 3/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.MODE_LINE);
            assertTrue(hasConnectorLine(session), "mode line 应有从教程面板引出的连接线");
            enter(session);
            assertStep(session, "Step 4/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.ECHO_AREA);
            assertTrue(hasConnectorLine(session), "echo area 应有从教程面板引出的连接线");
            enter(session);
            assertStep(session, "Step 5/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.FILE_WINDOW);

            // 回车是插入新行，不是“向下移动光标”；不应完成移动步骤。
            enter(session);
            assertStep(session, "Step 5/9");
            press(session, 'n');
            assertStep(session, "Step 6/9");

            // 无关操作不应推进；之后移动光标会恢复底部步骤提示。
            press(session, 'x');
            type(session, "o");
            assertFalse(session.message().contains("Step 7/9"), session.message());
            press(session, 'p');
            assertStep(session, "Step 6/9");

            press(session, 'n');
            enter(session);
            type(session, "# hello");
            assertStep(session, "Step 6/9");
            press(session, 'c', 's');
            assertStep(session, "Step 7/9");

            press(session, 'c', 'r');
            assertStep(session, "Step 8/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.OUTPUT_WINDOW);
            press(session, 'x');
            type(session, "o");
            assertEquals("*RedTrace Output*", session.buffer().displayName());
            assertStep(session, "Step 9/9");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.FILE_WINDOW);
            press(session, 'x');
            type(session, "o");
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertFalse(hasOutputWindow(session), "教程完成后应自动关闭运行输出窗口");
            assertTrue(Files.readString(tempDir.resolve("tutorial/progress"), StandardCharsets.UTF_8)
                    .contains("basics-edit"));

            press(session, 'c', 't');
            assertEquals(StartMenus.TUTORIAL, session.buffer().menu().id());
            assertEquals("1 of 6 lessons completed", session.buffer().menu().subtitle());
            assertTrue(session.buffer().menu().items().getFirst().label().endsWith("[done]"));
            assertTrue(tutorialPanel(session) == null, "返回教程目录时关闭步骤面板");
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void lessonExamplesAreGeneratedAndRunnableWithoutCountingAsCompleted() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            for (TutorialRepository.Lesson lesson : TutorialRepository.lessons()) {
                Path file = TutorialRepository.entryFile(lesson.id());
                assertTrue(session.openFile(file.toString()), lesson.id());
                press(session, 'c', 'r');
                assertFalse(session.message().contains("failed command"),
                        lesson.id() + ": " + session.message());
            }
            Path functions = tempDir.resolve(
                    "tutorial/en_us/03-functions/data/rt_tutorial/function/greet_macro.mcfunction");
            assertTrue(Files.readString(functions, StandardCharsets.UTF_8).contains("$(name)"));
            assertTrue(TutorialRepository.completed().isEmpty(),
                    "只运行文件不等于完成交互步骤");
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void windowLessonAdvancesThroughSplitSwitchCloseAndOpenFileSteps() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            choose(session, "tutorial:basics-windows");
            assertStep(session, "Step 1/5");

            press(session, 'x');
            type(session, "2");
            assertStep(session, "Step 2/5");
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 3/5");
            assertTrue(session.message().contains("focused window's mode line is lit up"),
                    session.message());
            enter(session);
            assertStep(session, "Step 4/5");
            press(session, 'x');
            type(session, "1");
            assertStep(session, "Step 5/5");

            Path runFile = TutorialRepository.entryFile("run");
            assertTrue(session.openFile(runFile.toString()));
            session.handleKey(KeyEvent.ctrl('g'));
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertTrue(TutorialRepository.completed().contains("basics-windows"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void debugLessonAdvancesAfterBreakpointAndEnteringDebugMode() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            choose(session, "tutorial:debug");
            assertStep(session, "Step 1/6");

            press(session, 'n');
            press(session, 'n');
            press(session, 'n');
            press(session, 'x');
            type(session, " ");
            assertStep(session, "Step 2/6");
            press(session, 'c', 'd');
            assertStep(session, "Step 3/6");
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void functionLessonCompletesAfterViewingOutputAndFollowingFunctionLink() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            choose(session, "tutorial:functions");
            assertStep(session, "Step 1/4");

            press(session, 'c', 'r');
            assertStep(session, "Step 2/4");
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 3/4");
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 4/4");

            String line = session.buffer().line(2);
            assertTrue(line.contains("rt_tutorial:greet_macro"), line);
            session.selectedWindow().lineIndex = 2;
            session.selectedWindow().charOffset = line.indexOf("rt_tutorial:greet_macro") + 5;
            press(session, 'c');
            type(session, "g");
            assertEquals("greet_macro.mcfunction", session.buffer().displayName(), session.message());
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void userEditsSurviveReopeningAndResetRewritesExamplesAndProgress() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            Path lesson = TutorialRepository.entryFile("run");
            Files.writeString(lesson, "# my custom edit\n", StandardCharsets.UTF_8);

            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 100);
            choose(session, "tutorial:run");
            assertTrue(session.buffer().line(0).equals("# my custom edit"),
                    "重新打开教程不应覆盖用户修改");

            press(session, 'c', 't');
            choose(session, "tutorial-reset");
            assertEquals(StartMenus.TUTORIAL_RESET, session.buffer().menu().id());
            assertTrue(TutorialRepository.markCompleted("run"));
            enter(session);

            assertEquals(StartMenus.TUTORIAL, session.buffer().menu().id());
            assertEquals("Tutorial examples were reset", session.message());
            assertEquals("0 of 6 lessons completed", session.buffer().menu().subtitle());
            assertTrue(TutorialRepository.completed().isEmpty());
            assertTrue(Files.readString(lesson, StandardCharsets.UTF_8)
                    .contains("say Hello from RedTrace!"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void tutorialShortcutDoesNotDiscardUnsavedEdits() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            Path lesson = TutorialRepository.entryFile("run");
            EmacsSession session = new EmacsSession(EditorBuffer.open(lesson));
            session.resize(30, 100);
            session.handleKey(KeyEvent.character('x'));
            press(session, 'c', 't');
            assertTrue(session.buffer().isMcFunction());
            assertTrue(session.message().startsWith("Unsaved changes"), session.message());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void tutorialModeLineTextFollowsCurrentLanguage() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 100);
            choose(session, "tutorial:basics-edit");
            String panelText = text(tutorialPanel(session));
            assertTrue(panelText.contains("-- 普通模式 --"), panelText);
            assertFalse(panelText.contains("-- NORMAL --"), panelText);

            enter(session);
            enter(session);
            assertStep(session, "步骤 3/9");
            assertTrue(session.message().contains("-- 普通模式 --"), session.message());
            assertFalse(session.message().contains("-- NORMAL --"), session.message());
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
