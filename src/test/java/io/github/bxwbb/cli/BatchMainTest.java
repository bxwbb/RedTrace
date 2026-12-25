package io.github.bxwbb.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchMainTest {

    @TempDir
    Path tempDir;

    private record CliRun(int exitCode, String out, String err) {
    }

    private CliRun run(String input, String... args) {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        int exitCode = BatchMain.run(args,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), out, err);
        out.flush();
        err.flush();
        return new CliRun(exitCode, outBytes.toString(StandardCharsets.UTF_8),
                errBytes.toString(StandardCharsets.UTF_8));
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static String stripAnsi(String text) {
        return text.replaceAll("\u001b\\[[0-9;]*m", "");
    }

    @Test
    void helpVersionAndUsageErrorsUseExpectedExitCodes() {
        CliRun help = run("", "--help");
        assertEquals(0, help.exitCode());
        assertTrue(help.out().contains("用法:"));
        assertTrue(help.out().contains("--trace"));
        assertTrue(help.err().isEmpty());

        CliRun version = run("", "--version");
        assertEquals(0, version.exitCode());
        assertEquals("RedTrace " + BatchMain.VERSION, version.out().strip());

        CliRun missing = run("");
        assertEquals(2, missing.exitCode());
        assertTrue(missing.err().contains("缺少要执行的"));

        CliRun unknown = run("", "--wat");
        assertEquals(2, unknown.exitCode());
        assertTrue(unknown.err().contains("未知选项"));

        CliRun extra = run("", "a.mcfunction", "b.mcfunction");
        assertEquals(2, extra.exitCode());
        assertTrue(extra.err().contains("只能指定一个函数文件"));
    }

    @Test
    void runsFunctionAndPrintsChatAndDataOutput() throws IOException {
        Path file = write("main.mcfunction", """
                say 你好
                data modify storage demo:data n set value 3
                data get storage demo:data n
                """);

        CliRun result = run("", file.toString());

        assertEquals(0, result.exitCode());
        assertEquals("[0:0:0#0] [Unknow] 你好\n[0:0:0#0] [数据] n = 3\n",
                stripAnsi(result.out()).replace("\r\n", "\n"));
        assertEquals("", result.err());
    }

    @Test
    void traceOptionShowsEachExecutedCommandAndItsResult() throws IOException {
        Path file = write("trace.mcfunction", "say traced\n");

        CliRun result = run("", "--trace", file.toString());

        assertEquals(0, result.exitCode());
        assertTrue(result.out().contains("traced"));
        assertTrue(result.out().contains("[跟踪]"));
        assertTrue(result.out().contains("| say traced | 成功 | result=1"));
    }

    @Test
    void syntaxErrorsAreReportedWithLineAndNoCommandsAreExecuted() throws IOException {
        Path file = write("bad.mcfunction", "say should-not-run\nthis is not a command\n");

        CliRun result = run("", file.toString());

        assertEquals(2, result.exitCode());
        assertTrue(result.out().isEmpty());
        assertTrue(result.err().contains(file + ":2:"));
        assertTrue(result.err().contains("语法错误") || result.err().contains("extraneous")
                || result.err().contains("mismatched"));
    }

    @Test
    void missingFileIsExitCodeTwo() {
        CliRun result = run("", tempDir.resolve("does-not-exist.mcfunction").toString());

        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("无法读取"));
    }

    @Test
    void commandFailurePrintsErrorContinuesAndReturnsExitCodeOne() throws IOException {
        Path file = write("fail.mcfunction", "data get storage missing:x p\nsay after\n");

        CliRun result = run("", file.toString());

        assertEquals(1, result.exitCode());
        assertEquals("[0:0:0#0] [Unknow] after\n", stripAnsi(result.out()).replace("\r\n", "\n"));
        assertTrue(result.err().contains("[错误] " + file + ":1"));
        assertTrue(result.err().contains("不存在"));
    }

    @Test
    void stepModePausesBeforeEveryCommandUsingProvidedInput() throws IOException {
        Path file = write("step.mcfunction", "say one\nsay two\n");

        CliRun result = run("\n\n", "--step", file.toString());

        assertEquals(0, result.exitCode());
        assertEquals(2, result.out().split("下一步", -1).length - 1);
        assertTrue(result.out().contains("one"));
        assertTrue(result.out().contains("two"));
    }

    @Test
    void emptyFunctionSucceedsQuietly() throws IOException {
        Path file = write("empty.mcfunction", "# only a comment\n\n");

        CliRun result = run("", file.toString());

        assertEquals(0, result.exitCode());
        assertEquals("", result.out());
        assertEquals("", result.err());
        assertFalse(result.err().contains("错误"));
    }
}
