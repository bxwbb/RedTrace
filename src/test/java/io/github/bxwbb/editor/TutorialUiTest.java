package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugSession;
import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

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

    private static void assertPanelStep(EmacsSession session, String step) {
        String panel = text(tutorialPanel(session));
        assertTrue(panel.contains(step), panel);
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

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition, String description)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        DebugSession debug = session.debugSession();
        fail("等待调试状态超时：" + description + "；state="
                + (debug == null ? "null" : debug.getState()) + "；message=" + session.message());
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
                            "tutorial:basics-edit", "tutorial:cursor", "tutorial:basics-windows",
                            "tutorial:run", "tutorial:execute", "tutorial:functions",
                            "tutorial:debug", "tutorial:server", "tutorial:editor-tools",
                            "tutorial:commands", "tutorial-reset", "back"),
                    menu.items().stream().map(ChoiceMenu.Item::id).toList());
            assertEquals("0 of 10 lessons completed", menu.subtitle());

            choose(session, "tutorial:basics-edit");
            assertTrue(session.buffer().isMcFunction());
            assertTrue(session.buffer().isEditable(), "第 1 课仍应可编辑并保存");
            Path lesson = session.buffer().path().orElseThrow();
            assertTrue(lesson.startsWith(tempDir.resolve("tutorial").resolve("en_us")), lesson.toString());
            assertEquals("00-basics-edit.mcfunction", lesson.getFileName().toString());
            assertTrue(session.buffer().line(0).contains("Lesson 1 practice file"));
            assertStep(session, "Step 1/12");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.FILE_WINDOW);
            EditorBuffer panel = tutorialPanel(session);
            assertTrue(panel != null, "教程应打开右侧只读步骤面板");
            assertTrue(panel.isReadOnly());
            assertTrue(text(panel).contains("Current step"), text(panel));
            assertTrue(text(panel).contains("Interface"), text(panel));
            assertTrue(text(panel).contains("Left: file window"), text(panel));
            assertTrue(text(panel).contains("Right: this tutorial panel"), text(panel));
            assertTrue(text(panel).contains("Step 1/12"), text(panel));

            enter(session);
            assertStep(session, "Step 2/12");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.TUTORIAL_PANEL);
            enter(session);
            assertStep(session, "Step 3/12");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.MODE_LINE);
            assertTrue(hasConnectorLine(session), "mode line 应有从教程面板引出的连接线");
            enter(session);
            assertStep(session, "Step 4/12");
            assertSpotlight(session, EmacsSession.TutorialSpotlight.ECHO_AREA);
            assertTrue(hasConnectorLine(session), "echo area 应有从教程面板引出的连接线");
            enter(session);
            assertStep(session, "Step 5/12");
            assertNoSpotlight(session);

            // 回车是插入新行，不是“向下移动光标”；不应完成移动步骤。
            enter(session);
            assertStep(session, "Step 5/12");
            press(session, 'n');
            assertStep(session, "Step 6/12");

            // 无关操作不应推进。
            press(session, 'x');
            type(session, "o");
            assertFalse(session.message().contains("Step 7/12"), session.message());
            press(session, 'p');
            assertStep(session, "Step 7/12");

            // 四向移动各练一次：向下、向上、向右、向左。
            press(session, 'f');
            assertStep(session, "Step 8/12");
            press(session, 'b');
            assertStep(session, "Step 9/12");

            press(session, 'e');
            enter(session);
            type(session, "# hello");
            assertStep(session, "Step 9/12");
            press(session, 'c', 's');
            assertStep(session, "Step 10/12");

            press(session, 'c', 'r');
            assertStep(session, "Step 11/12");
            assertNoSpotlight(session);
            press(session, 'x');
            type(session, "o");
            assertEquals("*RedTrace Output*", session.buffer().displayName());
            assertStep(session, "Step 12/12");
            assertNoSpotlight(session);
            press(session, 'x');
            type(session, "o");
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertFalse(hasOutputWindow(session), "教程完成后应自动关闭运行输出窗口");
            assertTrue(Files.readString(tempDir.resolve("tutorial/progress"), StandardCharsets.UTF_8)
                    .contains("basics-edit"));

            press(session, 'c', 't');
            assertEquals(StartMenus.TUTORIAL, session.buffer().menu().id());
            assertEquals("1 of 10 lessons completed", session.buffer().menu().subtitle());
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
    void cursorQuestRequiresEveryMovementToReachItsCheckpoint() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            choose(session, "tutorial:cursor");
            assertStep(session, "Step 1/13");
            assertTrue(session.message().contains("LEFTMOST character of [1DOWN]"),
                    session.message());
            assertTrue(session.buffer().isReadOnly(), "光标闯关地图应以只读缓冲区打开");
            assertFalse(session.buffer().isEditable());
            String mapFirstLine = session.buffer().line(0);
            type(session, "X");
            assertEquals(mapFirstLine, session.buffer().line(0), "只读地图不应被编辑");
            assertTrue(session.message().contains("read-only"), session.message());
            assertFalse(session.buffer().isModified());
            assertEquals(EmacsSession.TutorialSpotlight.NONE, session.tutorialSpotlight(),
                    "光标闯关不应使用整窗聚光高亮");
            assertNoSpotlight(session);

            // 第 1 关：向下到达 [1DOWN]，再横向对齐检查点。
            for (int i = 0; i < 6; i++) {
                press(session, 'n');
            }
            assertEquals(6, session.lineIndex());
            assertStep(session, "Step 1/13");
            for (int i = 0; i < 16; i++) {
                press(session, 'f');
            }
            assertStep(session, "Step 2/13");
            assertNoSpotlight(session);

            // 第 2 关：向上到达 [2UP]。
            press(session, 'p');
            press(session, 'p');
            for (int i = 0; i < 8; i++) {
                press(session, 'b');
            }
            assertStep(session, "Step 3/13");

            // 第 3 关：向右到达 [3RIGHT]。
            for (int i = 0; i < 40; i++) {
                press(session, 'f');
            }
            assertStep(session, "Step 4/13");

            // 第 4 关：向左到达 [4LEFT]。
            for (int i = 0; i < 29; i++) {
                press(session, 'b');
            }
            assertStep(session, "Step 5/13");

            // 第 5、6 关：长行行尾 C-e，再 C-a 回到行首。
            for (int i = 0; i < 5; i++) {
                press(session, 'n');
            }
            press(session, 'e');
            assertStep(session, "Step 6/13");
            press(session, 'a');
            assertStep(session, "Step 7/13");

            // 第 7、8 关：M-f 按词前进到 §，再用 M-b 回到 TENGOAL 开头。
            for (int i = 0; i < 40
                    && session.selectedWindow().charOffset != 61; i++) {
                session.handleKey(KeyEvent.meta('f'));
            }
            assertEquals(61, session.selectedWindow().charOffset);
            assertStep(session, "Step 8/13");
            session.handleKey(KeyEvent.meta('b'));
            assertEquals(54, session.selectedWindow().charOffset);
            assertStep(session, "Step 9/13");

            // 第 9、10、11 关：M-< 到开头，M-> 到末尾，再 M-< 回到开头。
            session.handleKey(KeyEvent.meta('<'));
            assertEquals(0, session.lineIndex());
            assertEquals(0, session.selectedWindow().charOffset);
            assertStep(session, "Step 10/13");
            session.handleKey(KeyEvent.meta('>'));
            assertEquals(session.buffer().lineCount() - 1, session.lineIndex());
            assertEquals(session.buffer().line(session.lineIndex()).length(),
                    session.selectedWindow().charOffset);
            assertStep(session, "Step 11/13");
            session.handleKey(KeyEvent.meta('<'));
            assertStep(session, "Step 12/13");
            assertTrue(session.message().contains("LEFTMOST character of [11PAGEDOWN]"),
                    session.message());

            // 第 12 关：C-v 翻到下半页，再 C-n/C-p 调整到 [11PAGEDOWN]。
            press(session, 'v');
            assertTrue(session.lineIndex() > 0, "C-v 应翻到下半页，当前行=" + session.lineIndex());
            moveCursorTo(session, 43, 8);
            assertStep(session, "Step 13/13");

            // 第 13 关：M-v 翻回上半页，再调整到 [12PAGEUP]。
            session.handleKey(KeyEvent.meta('v'));
            assertTrue(session.lineIndex() < 43, "M-v 应向上翻页，当前行=" + session.lineIndex());
            moveCursorTo(session, 16, 8);
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertTrue(TutorialRepository.completed().contains("cursor"));

            // 即使是手动 C-x C-f 打开这张地图，也必须是只读的。
            EmacsSession manual = new EmacsSession(
                    EditorBuffer.open(TutorialRepository.entryFile("run")));
            manual.resize(30, 120);
            assertTrue(manual.openFile(TutorialRepository.entryFile("cursor").toString()));
            assertTrue(manual.buffer().isReadOnly());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    private static void moveCursorTo(EmacsSession session, int lineIndex, int charOffset) {
        while (session.lineIndex() < lineIndex) {
            press(session, 'n');
        }
        while (session.lineIndex() > lineIndex) {
            press(session, 'p');
        }
        while (session.selectedWindow().charOffset < charOffset) {
            press(session, 'f');
        }
        while (session.selectedWindow().charOffset > charOffset) {
            press(session, 'b');
        }
    }

    private static void assertNoSpotlight(EmacsSession session) {
        assertEquals(EmacsSession.TutorialSpotlight.NONE, session.tutorialSpotlight());
        Screen screen = EmacsRenderer.render(session, 30, 120);
        String spotlightBackground = "48;2;250;214;120";
        assertFalse(screen.lines().stream()
                        .anyMatch(line -> line.contains(spotlightBackground)),
                "当前步骤不应绘制整窗聚光高亮");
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
    void debugLessonTeachesGameContextExecutePreviewAndStepCommands() throws Exception {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        EmacsSession session = null;
        try {
            initializeEnglish();
            session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            session.setMinecraftServerLifecycle(server);
            session.resize(30, 120);
            choose(session, "tutorial:debug");
            EmacsSession current = session;
            assertStep(session, "Step 1/13");

            press(session, 'n');
            assertEquals(1, session.lineIndex(), "光标应位于第一条 say 行");
            press(session, 'x');
            type(session, " ");
            assertStep(session, "Step 2/13");
            press(session, 'c', 'd');
            assertStep(session, "Step 3/13");
            press(session, 'c', 'r');
            pumpUntil(session, () -> {
                DebugSession debug = current.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED;
            }, "教程断点暂停");
            assertStep(session, "Step 4/13");
            assertNoSpotlight(session);
            Screen paused = EmacsRenderer.render(session, 30, 120);
            assertTrue(paused.lines().stream().anyMatch(line ->
                            line.contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE)),
                    "调试暂停行和树应保留原始蓝色高亮");
            assertTrue(paused.lines().stream().anyMatch(line ->
                            line.contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE)),
                    "调试树选中行应保留白色选中样式");

            // 展开 Game context，逐层进入 Storage 和 rt_demo:demo。
            enter(session);
            assertStep(session, "Step 5/13");
            press(session, 'n');
            assertStep(session, "Step 6/13");
            enter(session);
            assertStep(session, "Step 7/13");
            press(session, 'n');
            assertStep(session, "Step 8/13");
            enter(session);
            assertStep(session, "Step 9/13");

            // 下一行是 execute ... run function：先出现执行树和 i Into / s Over 提示。
            press(session, 'c', 's');
            assertPanelStep(session, "Step 10/13");
            assertTrue(session.message().contains("i Into"), session.message());
            type(session, "i");
            pumpUntil(session, () -> {
                DebugSession debug = current.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && current.buffer().displayName().equals("debug_step.mcfunction");
            }, "教程步入被调函数");
            assertStep(session, "Step 11/13");

            int lineBeforeStep = current.lineIndex();
            String fileBeforeStep = current.buffer().displayName();
            press(session, 'c', 's');
            pumpUntil(session, () -> {
                DebugSession debug = current.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && (current.lineIndex() != lineBeforeStep
                        || !current.buffer().displayName().equals(fileBeforeStep));
            }, "教程步过");
            assertStep(session, "Step 12/13");

            press(session, 'c', 'n');
            pumpUntil(session, () -> current.debugSession() == null, "教程调试运行结束");
            assertStep(session, "Step 13/13");
            press(session, 'c', 'q');
            assertFalse(session.isDebugMode(), "C-c C-q 后应退出调试模式");
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
        } finally {
            if (session != null && session.debugSession() != null) {
                session.debugSession().close();
            }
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
            assertStep(session, "Step 1/5");

            press(session, 'c', 'r');
            assertStep(session, "Step 2/5");
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 3/5");
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 4/5");
            assertTrue(session.message().contains("hover preview"), session.message());
            String greetLine = session.buffer().line(2);
            assertTrue(greetLine.contains("rt_tutorial:greet_macro"), greetLine);
            session.selectedWindow().lineIndex = 2;
            session.selectedWindow().charOffset =
                    greetLine.indexOf("rt_tutorial:greet_macro") + 5;
            session.tickHover(1_000);
            session.tickHover(1_000 + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
            assertStep(session, "Step 5/5");
            assertTrue(session.hoverPreview() != null, "悬停预览应已出现并自动推进步骤");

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
            assertEquals("0 of 10 lessons completed", session.buffer().menu().subtitle());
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
            assertStep(session, "步骤 3/12");
            assertTrue(session.message().contains("-- 普通模式 --"), session.message());
            assertFalse(session.message().contains("-- NORMAL --"), session.message());
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void debugLessonNamesTheFirstSayLineWithoutDependingOnItsLanguage() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Files.writeString(tempDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);
            EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);
            choose(session, "tutorial:debug");
            assertStep(session, "步骤 1/13");
            assertTrue(session.buffer().line(1).contains("调用函数之前"),
                    session.buffer().line(1));
            assertTrue(session.message().contains("第一条 say 命令行"), session.message());
            assertFalse(session.message().contains("Before the function call"), session.message());
            String treePrompt = EditorLocalization.t(
                    "Tutorial step: at the pause, look below the paused line. The pale-blue block is the inline summary of the command just executed, and below it is the tree starting with Game context. Press Enter to expand the Game context node (press Enter again if it is currently expanded).");
            assertTrue(treePrompt.contains("以“游戏上下文”开头"), treePrompt);
            assertFalse(treePrompt.contains("Game context"), treePrompt);
            String storagePrompt = EditorLocalization.t(
                    "Tutorial step: press C-n or Down to move the white tree selection from Game context to Storage");
            assertTrue(storagePrompt.contains("“游戏上下文”") && storagePrompt.contains("“存储”"),
                    storagePrompt);
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void newServerEditorAndCommandsLessonsAdvanceStepByStep() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            initializeEnglish();
            EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            session.resize(30, 120);

            choose(session, "tutorial:server");
            assertTrue(text(tutorialPanel(session)).contains("Tutorial 8:"),
                    text(tutorialPanel(session)));
            assertStep(session, "Step 1/6");
            enter(session);
            assertStep(session, "Step 2/6");
            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts");
            enter(session);
            assertStep(session, "Step 3/6");
            for (int step = 3; step <= 6; step++) {
                assertStep(session, "Step " + step + "/6");
                enter(session);
            }
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertTrue(TutorialRepository.completed().contains("server"));

            press(session, 'c', 't');
            choose(session, "tutorial:editor-tools");
            assertTrue(text(tutorialPanel(session)).contains("Tutorial 9:"),
                    text(tutorialPanel(session)));
            assertStep(session, "Step 1/12");
            enter(session);
            assertStep(session, "Step 2/12");
            press(session, ' ');
            assertStep(session, "Step 3/12");
            for (int i = 0; i < 4; i++) {
                press(session, 'f');
            }
            assertStep(session, "Step 4/12");
            session.handleKey(KeyEvent.meta('w'));
            assertStep(session, "Step 5/12");
            press(session, 'g');
            assertStep(session, "Step 6/12");
            press(session, 'x');
            type(session, "h");
            assertStep(session, "Step 7/12");
            press(session, 'w');
            assertStep(session, "Step 8/12");
            press(session, 'y');
            assertStep(session, "Step 9/12");
            press(session, 'c', 's');
            assertStep(session, "Step 10/12");
            for (int step = 10; step <= 12; step++) {
                assertStep(session, "Step " + step + "/12");
                enter(session);
            }
            assertTrue(TutorialRepository.completed().contains("editor-tools"));

            press(session, 'c', 't');
            choose(session, "tutorial:commands");
            assertTrue(text(tutorialPanel(session)).contains("Tutorial 10:"),
                    text(tutorialPanel(session)));
            for (int step = 1; step <= 4; step++) {
                assertStep(session, "Step " + step + "/7");
                enter(session);
            }
            assertStep(session, "Step 5/7");
            press(session, 'c', 'r');
            assertStep(session, "Step 6/7");
            assertFalse(session.message().contains("failed command"), session.message());
            press(session, 'x');
            type(session, "o");
            assertStep(session, "Step 7/7");
            press(session, 'x');
            type(session, "o");
            assertTrue(session.message().contains("Tutorial lesson complete"), session.message());
            assertTrue(TutorialRepository.completed().contains("commands"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void serverLessonAdvancesWhenManualServerBecomesReady() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        EmacsSession session = null;
        try {
            initializeEnglish();
            session = new EmacsSession(StartMenus.create(StartMenus.TUTORIAL));
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = false;
            session.setMinecraftServerLifecycle(server);
            session.resize(30, 120);
            choose(session, "tutorial:server");
            assertStep(session, "Step 1/6");

            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts -s");
            enter(session);
            assertPanelStep(session, "Step 1/6");
            assertTrue(server.startCalls > 0, "mts -s 应已请求启动服务端");

            server.ready();
            session.tickMinecraftServer();
            assertStep(session, "Step 2/6");
        } finally {
            if (session != null) {
                session.close();
            }
            EditorLocalization.restore(previous);
        }
    }
}
