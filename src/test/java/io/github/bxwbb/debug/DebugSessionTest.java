package io.github.bxwbb.debug;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.ExecuteTrace;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.SimulationLimitException;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugSessionTest {

    @TempDir
    Path tempDir;

    private static final class EventLog implements DebugListener {
        final List<DebugEvent> events = new CopyOnWriteArrayList<>();

        @Override
        public void onEvent(DebugEvent event) {
            events.add(event);
        }

        <T extends DebugEvent> List<T> ofType(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    /** 调试聊天事件现在包含时间戳和 [Unknow] 前缀，旧断言只比较消息正文。 */
    private static String chatText(DebugEvent.Chat event) {
        String message = event.message();
        int sender = message.indexOf("[Unknow] ");
        return sender < 0 ? message : message.substring(sender + "[Unknow] ".length());
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private Path writeFunction(Path pack, String id, String content) throws IOException {
        String namespace = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        Path file = pack.resolve("data").resolve(namespace).resolve("function")
                .resolve(path + ".mcfunction");
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static StopInfo awaitStop(DebugSession session) throws InterruptedException {
        StopInfo stop = session.awaitStopped(5, TimeUnit.SECONDS);
        assertNotNull(stop, "预期调试会话暂停，但当前状态是 " + session.getState());
        return stop;
    }

    private static void awaitEnd(DebugSession session) throws InterruptedException {
        assertTrue(session.awaitTermination(5, TimeUnit.SECONDS), "调试会话没有在限定时间内结束");
        assertEquals(DebugState.TERMINATED, session.getState());
    }

    @Test
    void lastMacroArgumentsExposeTheCallArgumentsWhilePausedInsideAMacroFunction()
            throws Exception {
        Path pack = tempDir.resolve("macro-arguments-pack");
        Path main = writeFunction(pack, "demo:main", """
                data modify storage t:d args set value {name:"Steve"}
                function demo:macros/greet with storage t:d args
                """);
        Path macro = writeFunction(pack, "demo:macros/greet", "$say hello $(name)\n");
        try (DebugSession session = DebugSession.builder(main)
                .stopOnEntry(false)
                .build()) {
            session.addBreakpoint(macro.toString(), 1);
            session.start();
            StopInfo stop = awaitStop(session);

            assertEquals("say hello Steve", stop.command());
            Map<Path, NbtCompound> arguments = session.lastMacroArguments();
            NbtCompound value = arguments.get(macro.toAbsolutePath().normalize());
            assertNotNull(value, arguments.toString());
            assertEquals("Steve", ((NbtString) value.get("name")).value());

            session.resume();
            awaitEnd(session);
        }
    }

    @Test
    void stopsOnEntryThenResumesToNormalTermination() throws Exception {
        Path file = write("entry.mcfunction", """
                say first
                data modify storage t:d n set value 1
                say done
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .traceCommands(true)
                .build()) {
            session.start();
            StopInfo stop = awaitStop(session);

            assertEquals(DebugState.PAUSED, session.getState());
            assertEquals(Set.of(StopReason.ENTRY), stop.reasons());
            assertEquals(1, stop.location().line());
            assertEquals("say first", stop.command());
            assertEquals(0, stop.depth());
            assertEquals(1, stop.stackTrace().size());
            assertEquals(stop.location(), session.getStopInfo().orElseThrow().location());
            assertEquals(stop.stackTrace(), session.getStackTrace());
            assertTrue(session.getStorageIds().isEmpty());
            assertTrue(session.getFinalResult().isEmpty());

            assertEquals(DebugEvent.Started.class, log.events.getFirst().getClass());
            assertEquals(DebugEvent.Stopped.class, log.events.get(1).getClass());

            session.resume();
            awaitEnd(session);

            CommandResult result = session.getFinalResult().orElseThrow();
            assertTrue(result.success());
            assertFalse(result.hasResult(), "没有执行 return 的主函数应返回 Void");
            assertTrue(session.getFailure().isEmpty());
            assertFalse(session.isCancelled());
            assertEquals(List.of("first", "done"), log.ofType(DebugEvent.Chat.class).stream()
                    .map(DebugSessionTest::chatText).toList());
            assertEquals(3, log.ofType(DebugEvent.Command.class).size());
            assertEquals(1, log.ofType(DebugEvent.Resumed.class).size());
            assertEquals(DebugEvent.Terminated.class, log.events.getLast().getClass());
            assertEquals(3, log.ofType(DebugEvent.Terminated.class).getFirst().info().executedCommands());
            assertEquals(new NbtInt(1), session.readStorage("t:d", "n").getFirst());
        }
    }

    @Test
    void dataMergeStorageEmitsBeforeAfterChanges() throws Exception {
        Path file = write("merge-summary.mcfunction", """
                data modify storage t:d root set value {a:1,nested:{x:1},list:[1,2]}
                data merge storage t:d {root:{a:2,nested:{y:2},extra:true}}
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .stopOnEntry(false)
                .traceCommands(true)
                .build()) {
            session.start();
            awaitEnd(session);
        }

        DebugEvent.Command merge = log.ofType(DebugEvent.Command.class).stream()
                .filter(event -> event.call().command().startsWith("data merge storage t:d"))
                .findFirst().orElseThrow();
        assertTrue(merge.result().success());
        assertEquals(1, merge.result().result());
        assertTrue(merge.storageChanges().contains("storage t:d root.a: 1 → 2"),
                merge.storageChanges().toString());
        assertTrue(merge.storageChanges().contains("storage t:d root.extra: 新增 1b"),
                merge.storageChanges().toString());
        assertTrue(merge.storageChanges().contains("storage t:d root.nested.y: 新增 2"),
                merge.storageChanges().toString());
        assertTrue(merge.storageMutations().stream()
                        .anyMatch(mutation -> mutation.path().equals("$/t:d/root/a")),
                merge.storageMutations().toString());
    }

    @Test
    void dataModifyNewStorageSourcesShowBeforeAfterDifferences() throws Exception {
        Path file = write("modify-source-summary.mcfunction", """
                data modify storage t:s root set value {text:"abcdef",n:2}
                data modify storage t:d value set value 1
                data modify storage t:d value set from storage t:s root.n
                data modify storage t:d text set string storage t:s root.text 1 4
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .stopOnEntry(false)
                .traceCommands(true)
                .build()) {
            session.start();
            awaitEnd(session);
        }

        DebugEvent.Command fromStorage = log.ofType(DebugEvent.Command.class).stream()
                .filter(event -> event.call().command()
                        .startsWith("data modify storage t:d value set from storage t:s root.n"))
                .findFirst().orElseThrow();
        assertTrue(fromStorage.result().success());
        assertEquals(1, fromStorage.result().result());
        assertTrue(fromStorage.storageChanges().contains("storage t:d value: 1 → 2"),
                fromStorage.storageChanges().toString());

        DebugEvent.Command stringSlice = log.ofType(DebugEvent.Command.class).stream()
                .filter(event -> event.call().command()
                        .startsWith("data modify storage t:d text set string storage t:s"))
                .findFirst().orElseThrow();
        assertTrue(stringSlice.result().success());
        assertTrue(stringSlice.storageChanges().contains("storage t:d text: 新增 \"bcd\""),
                stringSlice.storageChanges().toString());
        assertTrue(stringSlice.storageMutations().stream()
                        .anyMatch(mutation -> mutation.path().equals("$/t:d/text")),
                stringSlice.storageMutations().toString());
    }

    @Test
    void conditionalBreakpointByFunctionIdEvaluatesStorageAndBuildsCallStack() throws Exception {
        Path pack = tempDir.resolve("cond-pack");
        writeFunction(pack, "demo:lib/inc", "data modify storage t:d n compute add value 1\n");
        Path main = writeFunction(pack, "demo:main", """
                data modify storage t:d n set value 0
                function demo:lib/inc
                function demo:lib/inc
                say done
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .listener(log)
                .stopOnEntry(false)
                .build()) {
            Breakpoint breakpoint = session.addBreakpoint("demo:lib/inc", 1,
                    "{type:\"storage\",storage:\"t:d\",path:\"n\",match:1}");
            assertFalse(breakpoint.verified());
            session.start();
            StopInfo stop = awaitStop(session);

            assertEquals(Set.of(StopReason.BREAKPOINT), stop.reasons());
            assertEquals(List.of(breakpoint.id()), stop.breakpointIds());
            assertEquals("demo:lib/inc", stop.location().source());
            assertEquals(1, stop.location().line());
            assertEquals(1, stop.depth());
            assertEquals(2, stop.stackTrace().size());
            StackFrame inner = stop.stackTrace().getFirst();
            StackFrame caller = stop.stackTrace().getLast();
            assertEquals(1, inner.depth());
            assertEquals("demo:lib/inc", inner.source());
            assertEquals(0, caller.depth());
            assertEquals(main.toAbsolutePath().normalize().toString(), caller.source());
            assertEquals(3, caller.line());
            assertTrue(caller.command().startsWith("function demo:lib/inc"));

            Breakpoint hit = session.getBreakpoints().getFirst();
            assertTrue(hit.verified());
            assertEquals(1, hit.hitCount());

            session.resume();
            awaitEnd(session);
            assertEquals(new NbtInt(2), session.readStorage("t:d", "n").getFirst());
            List<DebugEvent.BreakpointUpdated> updates = log.ofType(DebugEvent.BreakpointUpdated.class);
            assertTrue(updates.stream().anyMatch(update -> update.breakpoint().verified()
                    && update.breakpoint().hitCount() == 0), () -> "updates=" + updates);
            assertTrue(updates.stream().anyMatch(update -> update.breakpoint().hitCount() == 1));
        }
    }

    @Test
    void breakpointsAcceptFunctionIdAndFilePathForMainAndCallees() throws Exception {
        Path pack = tempDir.resolve("alias-pack");
        Path helper = writeFunction(pack, "demo:lib/helper", "say helper\n");
        Path main = writeFunction(pack, "demo:main", """
                say one
                function demo:lib/helper
                say two
                """);
        try (DebugSession session = DebugSession.builder(main)
                .stopOnEntry(false)
                .build()) {
            Breakpoint byId = session.addBreakpoint("demo:main", 1);
            Breakpoint byCalleyPath = session.addBreakpoint(helper.toString(), 1);
            Breakpoint byMainPath = session.addBreakpoint(main.toString(), 3);
            session.start();

            StopInfo first = awaitStop(session);
            assertEquals(List.of(byId.id()), first.breakpointIds());
            assertEquals(1, first.location().line());
            session.resume();

            StopInfo second = awaitStop(session);
            assertEquals(List.of(byCalleyPath.id()), second.breakpointIds());
            assertEquals("demo:lib/helper", second.location().source());
            session.resume();

            StopInfo third = awaitStop(session);
            assertEquals(List.of(byMainPath.id()), third.breakpointIds());
            assertEquals(main.toAbsolutePath().normalize().toString(), third.location().source());
            assertEquals(3, third.location().line());
            session.resume();
            awaitEnd(session);

            assertEquals(3, session.getBreakpoints().stream()
                    .filter(Breakpoint::verified).count());
            assertEquals(1, session.getBreakpoints().get(0).hitCount());
            assertEquals(1, session.getBreakpoints().get(1).hitCount());
            assertEquals(1, session.getBreakpoints().get(2).hitCount());
        }
    }

    @Test
    void stepOverIntoAndOutFollowFunctionCallDepth() throws Exception {
        Path pack = tempDir.resolve("step-pack");
        writeFunction(pack, "demo:lib/two", """
                say two-1
                say two-2
                """);
        Path main = writeFunction(pack, "demo:main", """
                data modify storage t:d x set value 1
                function demo:lib/two
                say main-end
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .listener(log)
                .stopOnEntry(true)
                .build()) {
            session.start();
            assertEquals(1, awaitStop(session).location().line());

            session.stepOver();
            StopInfo mainCall = awaitStop(session);
            assertEquals(2, mainCall.location().line());
            assertTrue(mainCall.reasons().contains(StopReason.STEP));

            session.stepInto();
            StopInfo insideFirst = awaitStop(session);
            assertEquals("demo:lib/two", insideFirst.location().source());
            assertEquals(1, insideFirst.location().line());
            assertEquals(1, insideFirst.depth());
            assertEquals(2, insideFirst.stackTrace().size());

            session.stepOver();
            StopInfo insideSecond = awaitStop(session);
            assertEquals("demo:lib/two", insideSecond.location().source());
            assertEquals(2, insideSecond.location().line());
            assertEquals(1, insideSecond.depth());

            session.stepOut();
            StopInfo backInMain = awaitStop(session);
            assertEquals(3, backInMain.location().line());
            assertEquals(0, backInMain.depth());
            assertEquals(1, backInMain.stackTrace().size());

            session.stepOver();
            awaitEnd(session);
            assertEquals(List.of(ResumeMode.STEP_OVER, ResumeMode.STEP_INTO, ResumeMode.STEP_OVER,
                            ResumeMode.STEP_OUT, ResumeMode.STEP_OVER),
                    log.ofType(DebugEvent.Resumed.class).stream().map(DebugEvent.Resumed::mode).toList());
            assertEquals(List.of("two-1", "two-2", "main-end"),
                    log.ofType(DebugEvent.Chat.class).stream().map(DebugSessionTest::chatText).toList());
        }
    }

    @Test
    void stepThroughExecuteFunctionBranchesOneByOne() throws Exception {
        Path pack = tempDir.resolve("branch-step-pack");
        writeFunction(pack, "demo:foo", "say branch\n");
        Path main = writeFunction(pack, "demo:main",
                "execute as @a run function demo:foo\n");
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .context(context)
                .listener(log)
                .stopOnEntry(true)
                .pauseAfterCommand(true)
                .build()) {
            session.start();
            StopInfo entry = awaitStop(session);
            assertEquals(1, entry.location().line());

            session.beginFunctionBranchStep(entry.location());
            StopInfo first = awaitStop(session);
            assertTrue(first.atBranchCall());
            assertEquals(Set.of(StopReason.BRANCH_CALL), first.reasons());
            assertEquals(1, first.branchCall().index());
            assertEquals(2, first.branchCall().total());
            assertEquals("00000001-0000-0002-0000-000300000004",
                    first.branchCall().callerLabel());
            List<ExecuteTrace> firstTree = session.getCurrentExecuteBranchTraces();
            assertEquals("execute 执行中：函数调用分支 1/2",
                    firstTree.getFirst().label());
            List<String> firstLabels = traceLabels(firstTree);
            assertTrue(firstLabels.contains("as 子命令：@a，匹配 2 个实体"), firstLabels.toString());
            assertTrue(firstLabels.contains("00000001-0000-0002-0000-000300000004"),
                    "当前分支暂存树应列出各调用者：" + firstLabels);
            assertTrue(firstLabels.contains("等待选择：i 步入 / s 步进"),
                    "当前待选分支应标出等待选择：" + firstLabels);
            assertEquals(0, session.getSourceSnapshot().executorIndex(),
                    "第一个分支暂停时当前执行者是首个调用者");

            session.stepInto();
            StopInfo insideFirst = awaitStop(session);
            assertEquals("say branch", insideFirst.command());
            assertEquals(1, insideFirst.depth());
            assertEquals(1, log.ofType(DebugEvent.Chat.class).size());
            assertTrue(session.getCurrentExecuteBranchTraces().isEmpty(),
                    "进入被调函数后不再显示 execute 分支树");

            session.stepOver();
            StopInfo second = awaitStop(session);
            assertTrue(second.atBranchCall(), "完成第一个分支后应继续询问第二个分支");
            assertEquals(2, second.branchCall().index());
            assertEquals(2, second.branchCall().total());
            assertEquals("00000005-0000-0006-0000-000700000008",
                    second.branchCall().callerLabel());
            assertEquals(1, log.ofType(DebugEvent.Chat.class).size(),
                    "第二个分支在做出选择前不应执行函数");
            List<ExecuteTrace> secondTree = session.getCurrentExecuteBranchTraces();
            assertEquals("execute 执行中：函数调用分支 2/2",
                    secondTree.getFirst().label());
            List<String> secondLabels = traceLabels(secondTree);
            assertTrue(secondLabels.contains("运行命令：function demo:foo"),
                    "第二个分支暂停时应显示第一个分支的真实 run 节点：" + secondLabels);
            assertTrue(secondLabels.stream().anyMatch(label -> label.startsWith("执行结果：")),
                    "已完成分支应保留执行结果：" + secondLabels);
            assertEquals(1, session.getSourceSnapshot().executorIndex(),
                    "第二个分支暂停时当前执行者应切换到第二个调用者");

            session.stepOver();
            StopInfo finished = awaitStop(session);
            assertFalse(finished.atBranchCall());
            assertEquals(1, finished.location().line());
            assertTrue(finished.reasons().contains(StopReason.STEP));
            assertEquals(0, finished.depth());
            assertEquals(2, log.ofType(DebugEvent.Chat.class).size());

            session.resume();
            awaitEnd(session);
        }
    }

    @Test
    void continueInsideFirstBranchSkipsRemainingBranchPrompts() throws Exception {
        Path pack = tempDir.resolve("branch-continue-pack");
        writeFunction(pack, "demo:foo", "say branch\n");
        Path main = writeFunction(pack, "demo:main",
                "execute as @a run function demo:foo\n");
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .context(context)
                .listener(log)
                .stopOnEntry(true)
                .pauseAfterCommand(true)
                .build()) {
            session.start();
            StopInfo entry = awaitStop(session);
            session.beginFunctionBranchStep(entry.location());
            StopInfo first = awaitStop(session);
            assertTrue(first.atBranchCall());

            session.stepInto();
            StopInfo insideFirst = awaitStop(session);
            assertEquals("say branch", insideFirst.command());

            session.resume();
            awaitEnd(session);
            assertEquals(2, log.ofType(DebugEvent.Chat.class).size(),
                    "继续运行后剩余分支仍应执行，但不应再次暂停询问");
        }
    }

    @Test
    void overFirstExecuteBranchStillPromptsSecond() throws Exception {
        Path pack = tempDir.resolve("branch-over-pack");
        writeFunction(pack, "demo:foo", "say branch\n");
        Path main = writeFunction(pack, "demo:main",
                "execute as @a run function demo:foo\n");
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .context(context)
                .listener(log)
                .stopOnEntry(true)
                .pauseAfterCommand(true)
                .build()) {
            session.start();
            StopInfo entry = awaitStop(session);
            session.beginFunctionBranchStep(entry.location());
            StopInfo first = awaitStop(session);
            assertTrue(first.atBranchCall());

            session.stepOver();
            StopInfo second = awaitStop(session);
            assertTrue(second.atBranchCall());
            assertEquals(2, second.branchCall().index());
            assertEquals(1, log.ofType(DebugEvent.Chat.class).size());

            session.resume();
            awaitEnd(session);
            assertEquals(2, log.ofType(DebugEvent.Chat.class).size());
        }
    }

    @Test
    void pauseRequestStopsAtNextExecutableLine() throws Exception {
        Path file = write("pause.mcfunction", """
                say first
                say second
                say third
                """);
        EventLog log = new EventLog();
        AtomicBoolean pauseOnContinue = new AtomicBoolean(true);
        DebugListener listener = event -> {
            log.onEvent(event);
            if (event instanceof DebugEvent.Resumed resumed
                    && resumed.mode() == ResumeMode.CONTINUE
                    && resumed.from().line() == 1
                    && pauseOnContinue.getAndSet(false)) {
                resumed.session().pause();
            }
        };
        try (DebugSession session = DebugSession.builder(file).listener(listener)
                .stopOnEntry(true).build()) {
            session.start();
            assertEquals(1, awaitStop(session).location().line());

            session.resume();
            StopInfo paused = awaitStop(session);
            assertEquals(Set.of(StopReason.PAUSE), paused.reasons());
            assertEquals(2, paused.location().line());

            session.resume();
            awaitEnd(session);
            assertEquals(3, log.ofType(DebugEvent.Chat.class).size());
        }
    }

    @Test
    void commandErrorStopsAfterFailedLineAndCanBeDisabled() throws Exception {
        Path file = write("error.mcfunction", """
                data get storage missing:x p
                say after
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .stopOnEntry(false)
                .stopOnCommandError(true)
                .traceCommands(true)
                .build()) {
            session.start();
            StopInfo stop = awaitStop(session);
            assertEquals(Set.of(StopReason.EXCEPTION), stop.reasons());
            assertEquals(1, stop.location().line());
            assertNotNull(stop.message());
            assertTrue(stop.message().contains("不存在"));
            assertEquals(stop.message(), session.getStopInfo().orElseThrow().message());

            session.resume();
            awaitEnd(session);
            assertTrue(session.getFinalResult().orElseThrow().success());
            assertEquals(List.of("after"), log.ofType(DebugEvent.Chat.class).stream()
                    .map(DebugSessionTest::chatText).toList());
            int errorIndex = indexOf(log.events, DebugEvent.Error.class);
            int stopIndex = indexOf(log.events, DebugEvent.Stopped.class);
            assertTrue(errorIndex >= 0 && stopIndex > errorIndex);
        }

        EventLog noStopLog = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(noStopLog)
                .stopOnEntry(false)
                .stopOnCommandError(false)
                .build()) {
            session.start();
            awaitEnd(session);
            assertFalse(session.getFinalResult().orElseThrow().hasResult());
            assertFalse(session.isCancelled());
        }
    }

    @Test
    void inspectionMutationEvaluateAndSnapshotsOnlyWhenAllowed() throws Exception {
        Path file = write("inspect.mcfunction", """
                data modify storage t:d data set value {n:1,list:[1,2],nested:{x:1}}
                data modify storage t:d data.n compute add value 1
                data get storage t:d data.n
                say end
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .stopOnEntry(true)
                .build()) {
            assertThrows(IllegalStateException.class, session::getStorageSnapshot);
            assertThrows(IllegalStateException.class, () -> session.evaluate("{a:1}"));
            assertThrows(IllegalStateException.class, session::resume);

            session.start();
            awaitStop(session);
            assertEquals(List.of(), session.evaluate("storage t:d data.n"));
            assertTrue(session.getStorageIds().isEmpty());
            assertEquals("{a:1}", session.evaluate("{a:1}").getFirst().toSnbt());

            session.stepOver();
            StopInfo afterSet = awaitStop(session);
            assertEquals(2, afterSet.location().line());
            assertEquals(List.of("t:d"), session.getStorageIds());

            NbtCompound snapshot = session.getStorage("t:d").orElseThrow();
            ((NbtCompound) snapshot.require("data")).put("n", new NbtInt(999));
            assertEquals(new NbtInt(1), session.readStorage("t:d", "data.n").getFirst());

            assertEquals(1, session.setStorageValue("t:d", "data.n", new NbtInt(40)));
            assertEquals(1, session.setStorageValue("t:d", "data.added", new NbtString("x")));
            assertEquals(1, session.removeStorageValue("t:d", "data.list[0]"));
            assertEquals(List.of(new NbtInt(40)), session.evaluate("storage t:d data.n"));
            assertEquals(List.of(new NbtInt(2)), session.evaluate("storage t:d data.list[]"));
            assertTrue(session.evaluatePredicate(
                    "{type:\"storage\",storage:\"t:d\",path:\"data.n\",match:40}"));

            session.stepOver();
            StopInfo afterCompute = awaitStop(session);
            assertEquals(3, afterCompute.location().line());
            assertEquals(new NbtInt(41), session.readStorage("t:d", "data.n").getFirst());
            assertEquals(new NbtString("x"), session.readStorage("t:d", "data.added").getFirst());

            session.stepOver();
            StopInfo atSay = awaitStop(session);
            assertEquals(4, atSay.location().line());
            assertEquals(new NbtInt(41), log.ofType(DebugEvent.Data.class).getFirst().value());
            assertEquals("data.n", log.ofType(DebugEvent.Data.class).getFirst().path());

            session.resume();
            awaitEnd(session);

            NbtStorage finalSnapshot = session.getStorageSnapshot();
            NbtCompound finalData = (NbtCompound) finalSnapshot.findRoot("t:d").require("data");
            assertEquals(new NbtInt(41), finalData.require("n"));
            assertEquals(new NbtString("x"), finalData.require("added"));
            assertEquals("[2]", finalData.require("list").toSnbt());
            assertEquals("{x:1}", finalData.require("nested").toSnbt());
            assertThrows(IllegalStateException.class,
                    () -> session.setStorageValue("t:d", "data.n", new NbtInt(0)));
        }
    }

    @Test
    void eventsCanBeMarshalledToAnotherExecutor() throws Exception {
        Path file = write("async.mcfunction", "say hello\n");
        AtomicReference<String> eventThread = new AtomicReference<>();
        CountDownLatch stopped = new CountDownLatch(1);
        CountDownLatch terminated = new CountDownLatch(1);
        List<DebugEvent> events = new CopyOnWriteArrayList<>();
        ExecutorService eventExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "editor-events");
            thread.setDaemon(true);
            return thread;
        });
        try (DebugSession session = DebugSession.builder(file)
                .eventExecutor(eventExecutor)
                .listener(event -> {
                    eventThread.set(Thread.currentThread().getName());
                    events.add(event);
                    if (event instanceof DebugEvent.Stopped) {
                        stopped.countDown();
                    }
                    if (event instanceof DebugEvent.Terminated) {
                        terminated.countDown();
                    }
                })
                .stopOnEntry(true)
                .build()) {
            session.start();
            awaitStop(session);
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            assertEquals("editor-events", eventThread.get());
            session.resume();
            awaitEnd(session);
            assertTrue(terminated.await(5, TimeUnit.SECONDS));
            assertEquals("editor-events", eventThread.get());
            assertTrue(events.stream().noneMatch(event -> event.session() != session));
        } finally {
            eventExecutor.shutdownNow();
            assertTrue(eventExecutor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void terminateBeforeStartAndWhilePausedProduceCancelledTermination() throws Exception {
        Path file = write("cancel.mcfunction", "say one\nsay two\n");
        EventLog beforeStartLog = new EventLog();
        DebugSession beforeStart = DebugSession.builder(file).listener(beforeStartLog).build();
        beforeStart.terminate();
        assertEquals(DebugState.TERMINATED, beforeStart.getState());
        assertTrue(beforeStart.isCancelled());
        assertTrue(beforeStart.getFinalResult().isEmpty());
        assertTrue(beforeStart.getFailure().isEmpty());
        assertEquals(1, beforeStartLog.ofType(DebugEvent.Terminated.class).size());
        assertThrows(IllegalStateException.class, beforeStart::start);
        beforeStart.close();

        EventLog log = new EventLog();
        DebugSession whilePaused = DebugSession.builder(file).listener(log).build();
        whilePaused.start();
        awaitStop(whilePaused);
        whilePaused.close();
        assertEquals(DebugState.TERMINATED, whilePaused.getState());
        assertTrue(whilePaused.isCancelled());
        assertTrue(whilePaused.getFinalResult().isEmpty());
        assertTrue(whilePaused.getFailure().isEmpty());
        assertTrue(log.ofType(DebugEvent.Terminated.class).getFirst().info().cancelled());
        assertEquals(0, log.ofType(DebugEvent.Chat.class).size());
        whilePaused.close();
    }

    @Test
    void simulationLimitIsReportedAsFailureTermination() throws Exception {
        Path file = write("limit.mcfunction", "say 1\nsay 2\nsay 3\n");
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(file)
                .listener(log)
                .stopOnEntry(false)
                .simulationOptions(new SimulationOptions(64, 2))
                .build()) {
            session.start();
            awaitEnd(session);
            Throwable failure = session.getFailure().orElseThrow();
            assertInstanceOf(SimulationLimitException.class, failure);
            assertTrue(session.getFinalResult().isEmpty());
            assertFalse(session.isCancelled());
            TerminationInfo info = log.ofType(DebugEvent.Terminated.class).getFirst().info();
            assertInstanceOf(SimulationLimitException.class, info.error());
            assertEquals(2, info.executedCommands());
        }
    }

    @Test
    void breakpointsCanBeChangedWhilePausedAndRejectInvalidInput() throws Exception {
        Path file = write("edit-bp.mcfunction", """
                say one
                say two
                say three
                """);
        try (DebugSession session = DebugSession.builder(file).stopOnEntry(true).build()) {
            assertThrows(IllegalArgumentException.class, () -> session.addBreakpoint("", 1));
            assertThrows(IllegalArgumentException.class, () -> session.addBreakpoint("x", 0));
            assertThrows(IllegalArgumentException.class, () -> session.addBreakpoint("x", 1, "{broken"));
            assertThrows(IllegalArgumentException.class, () -> session.setBreakpointEnabled(999, true));

            session.start();
            awaitStop(session);
            Breakpoint addedWhilePaused = session.addBreakpoint(file.toString(), 2);
            Breakpoint disabled = session.setBreakpointEnabled(addedWhilePaused.id(), false);
            assertFalse(disabled.enabled());
            Breakpoint reenabled = session.setBreakpointEnabled(addedWhilePaused.id(), true);
            assertTrue(reenabled.enabled());

            session.resume();
            StopInfo stop = awaitStop(session);
            assertEquals(List.of(addedWhilePaused.id()), stop.breakpointIds());
            assertEquals(2, stop.location().line());

            assertTrue(session.removeBreakpoint(addedWhilePaused.id()));
            assertFalse(session.removeBreakpoint(addedWhilePaused.id()));
            session.resume();
            awaitEnd(session);
            assertThrows(IllegalStateException.class, () -> session.addBreakpoint("x", 1));
            assertEquals(0, session.getBreakpoints().size());
        }
    }

    @Test
    void pauseAfterCommandPausesBeforeFunctionCallBreakpointThenAfterExecutedCalleeLine() throws Exception {
        Path pack = tempDir.resolve("post-pack");
        writeFunction(pack, "demo:lib/helper", """
                say helper one
                say helper two
                """);
        Path main = writeFunction(pack, "demo:main", """
                say before
                function demo:lib/helper
                say after
                """);
        EventLog log = new EventLog();
        try (DebugSession session = DebugSession.builder(main)
                .listener(log)
                .stopOnEntry(false)
                .traceCommands(true)
                .pauseAfterCommand(true)
                .build()) {
            session.addBreakpoint("demo:main", 2);
            session.addBreakpoint("demo:lib/helper", 1);
            session.start();
            StopInfo caller = awaitStop(session);
            assertEquals(main.toAbsolutePath().normalize().toString(), caller.location().source());
            assertEquals(2, caller.location().line());
            assertEquals("function demo:lib/helper", caller.command());
            assertEquals(Set.of(StopReason.BREAKPOINT), caller.reasons());
            List<String> chatsCaller = log.ofType(DebugEvent.Chat.class).stream()
                    .map(DebugSessionTest::chatText).toList();
            assertTrue(chatsCaller.contains("before"), () -> "chats=" + chatsCaller);
            assertFalse(chatsCaller.contains("helper one"),
                    "断点在函数调用行时，后置暂停模式也必须先停在该行执行前");

            session.resume();
            StopInfo inner = awaitStop(session);
            assertEquals("demo:lib/helper", inner.location().source());
            assertEquals(1, inner.location().line());
            assertEquals("say helper one", inner.command());
            assertEquals(Set.of(StopReason.BREAKPOINT), inner.reasons());
            List<String> chatsInner = log.ofType(DebugEvent.Chat.class).stream()
                    .map(DebugSessionTest::chatText).toList();
            assertTrue(chatsInner.containsAll(List.of("before", "helper one")), () -> "chats=" + chatsInner);
            assertFalse(chatsInner.contains("helper two"));

            session.resume();
            awaitEnd(session);
            List<String> chatsFinal = log.ofType(DebugEvent.Chat.class).stream()
                    .map(DebugSessionTest::chatText).toList();
            assertTrue(chatsFinal.contains("helper two"), () -> "chats=" + chatsFinal);
            assertTrue(chatsFinal.contains("after"), () -> "chats=" + chatsFinal);
        }
    }

    private static int indexOf(List<DebugEvent> events, Class<? extends DebugEvent> type) {
        for (int i = 0; i < events.size(); i++) {
            if (type.isInstance(events.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static List<String> traceLabels(List<ExecuteTrace> traces) {
        List<String> labels = new ArrayList<>();
        for (ExecuteTrace trace : traces) {
            labels.add(trace.label());
            labels.addAll(traceLabels(trace.children()));
        }
        return labels;
    }
}
