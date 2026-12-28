package io.github.bxwbb.editor;

import org.jline.terminal.Attributes;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedString;
import org.jline.utils.NonBlockingReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用 JLine 的 ExternalTerminal（xterm 能力表）验证真实 Display 输出；
 * 输入侧用队列伪装成 NonBlockingReader，以便无 TTY 的测试环境也能驱动按键。
 */
class EmacsTerminalIntegrationTest {

    @TempDir
    Path tempDir;

    private static final class QueueReader extends NonBlockingReader {
        private final BlockingQueue<Integer> keys = new LinkedBlockingQueue<>();

        void feed(int... values) {
            for (int value : values) {
                keys.add(value);
            }
        }

        @Override
        protected int read(long timeout, boolean isPeek) throws IOException {
            try {
                Integer value = isPeek
                        ? keys.peek()
                        : keys.poll(timeout, TimeUnit.MILLISECONDS);
                if (value == null) {
                    return READ_EXPIRED;
                }
                if (isPeek) {
                    return value;
                }
                return value;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", interrupted);
            }
        }

        @Override
        public int readBuffered(char[] buffer, int offset, int length, long timeout) throws IOException {
            if (length == 0) {
                return 0;
            }
            try {
                Integer value = keys.poll(timeout, TimeUnit.MILLISECONDS);
                if (value == null) {
                    return READ_EXPIRED;
                }
                buffer[offset] = (char) (int) value;
                return 1;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", interrupted);
            }
        }

        @Override
        public void close() {
        }
    }

    private static Terminal proxyTerminal(ByteArrayOutputStream output, QueueReader keys) throws IOException {
        return proxyTerminal(output, keys, null);
    }

    private static Terminal proxyTerminal(ByteArrayOutputStream output, QueueReader keys,
                                          List<Attributes> attributeLog) throws IOException {
        Terminal base = TerminalBuilder.builder()
                .streams(new ByteArrayInputStream(new byte[0]), output)
                .type("xterm-256color")
                .dumb(true)
                .encoding(StandardCharsets.UTF_8)
                .stdinEncoding(StandardCharsets.UTF_8)
                .stdoutEncoding(StandardCharsets.UTF_8)
                .stderrEncoding(StandardCharsets.UTF_8)
                .size(new org.jline.terminal.Size(80, 24))
                .build();
        return (Terminal) Proxy.newProxyInstance(
                Terminal.class.getClassLoader(), new Class<?>[]{Terminal.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("reader") && method.getParameterCount() == 0) {
                        return keys;
                    }
                    if (attributeLog != null && method.getName().equals("setAttributes")
                            && args != null && args.length == 1 && args[0] instanceof Attributes attributes) {
                        attributeLog.add(new Attributes(attributes));
                    }
                    try {
                        return method.invoke(base, args);
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                });
    }

    private static void feedAscii(QueueReader keys, String text) {
        text.chars().forEach(keys::feed);
    }

    private static void clearMinibuffer(QueueReader keys) {
        for (int i = 0; i < 200; i++) {
            keys.feed(127);
        }
    }

    @Test
    void rendersFullScreenAndQuitsOnCtrlXCtrlCFromXtermByteStream() throws Exception {
        Path file = tempDir.resolve("demo.mcfunction");
        Files.writeString(file, "say one\nsay two\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        Terminal terminal = proxyTerminal(output, keys);

        // Ctrl-n、Ctrl-f 然后 Ctrl-x Ctrl-c。
        keys.feed(14, 6, 24, 3);

        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertTrue(session.isQuitRequested());
        assertEquals(1, session.lineIndex());
        assertEquals(1, session.charOffset());

        String rawOutput = output.toString(StandardCharsets.UTF_8);
        String plainOutput = AttributedString.stripAnsi(rawOutput);
        assertTrue(plainOutput.contains("demo.mcfunction"), plainOutput);
        assertTrue(plainOutput.contains("-- NORMAL --"), plainOutput);
        // Display 采用增量刷新，移动后的 mode line 可能只输出变化的字符；
        // 初始整帧中应能看到起始 mode line，最终光标位置由 session 状态断言覆盖。
        assertTrue(plainOutput.contains("All L1 C0"), plainOutput);
        assertTrue(plainOutput.contains("[RW]"), plainOutput);
        assertTrue(rawOutput.contains("\u001b[?1049h"), "应进入备用屏幕");
        assertTrue(rawOutput.contains("\u001b[?1049l"), "应退出备用屏幕");
    }

    @Test
    void findFileTabCompletionWorksThroughTerminalByteStream() throws Exception {
        Path work = tempDir.resolve("work");
        Path home = tempDir.resolve("home");
        Files.createDirectories(work);
        Files.createDirectories(home);
        Path alpha = work.resolve("alpha.mcfunction");
        Files.writeString(alpha, "say alpha\n", StandardCharsets.UTF_8);
        Files.writeString(work.resolve("alpine.mcfunction"), "say alpine\n", StandardCharsets.UTF_8);

        FileNameCompleter completer = new FileNameCompleter(work, home, '/', false);
        EmacsSession session = new EmacsSession(EditorBuffer.scratch(), completer);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        Terminal terminal = proxyTerminal(output, keys);

        // C-x C-f，输入唯一前缀 alpha.，TAB 补全，RET 打开，最后 C-x C-c 退出。
        keys.feed(24, 6);
        clearMinibuffer(keys);
        feedAscii(keys, work.toString() + File.separator + "alpha.");
        keys.feed(9);
        keys.feed(13);
        keys.feed(24, 3);

        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertEquals(alpha.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.isQuitRequested());
        String plainOutput = AttributedString.stripAnsi(output.toString(StandardCharsets.UTF_8));
        // JLine Display 做增量刷新时可能用光标移动代替输出 prompt 末尾的空格。
        assertTrue(plainOutput.contains("Find file:"), plainOutput);
        assertTrue(plainOutput.contains("alpha.mcfunction"), plainOutput);
    }

    @Test
    void ctrlCIsDeliveredAsAKeyBecauseIsigIsDisabledAndOnlyCtrlXCtrlCQuits() throws Exception {
        Path file = tempDir.resolve("ctrl-c.mcfunction");
        Files.writeString(file, "say one\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        List<Attributes> attributeLog = new ArrayList<>();
        Terminal terminal = proxyTerminal(output, keys, attributeLog);

        // 普通 C-c 进入调试命令前缀（不退出），C-g 取消，随后 C-x C-c 才退出。
        keys.feed(3, 7, 24, 3);
        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertTrue(session.isQuitRequested());
        assertTrue(attributeLog.stream().anyMatch(attributes ->
                        !attributes.getLocalFlag(Attributes.LocalFlag.ISIG)
                                && !attributes.getInputFlag(Attributes.InputFlag.IXON)),
                "进入 raw 模式后必须关闭 ISIG 和 IXON");
        String plainOutput = AttributedString.stripAnsi(output.toString(StandardCharsets.UTF_8));
        assertTrue(plainOutput.contains("C-c-"), "C-c 应作为普通按键到达 EmacsSession 并显示前缀提示");
    }

    @Test
    void diredDirectoryNavigationWorksThroughTerminalByteStream() throws Exception {
        Path work = tempDir.resolve("dired-work");
        Path src = work.resolve("src");
        Files.createDirectories(src);
        Files.writeString(work.resolve("alpha.mcfunction"), "say alpha\n", StandardCharsets.UTF_8);
        Path child = src.resolve("child.mcfunction");
        Files.writeString(child, "say child\n", StandardCharsets.UTF_8);

        EmacsSession session = new EmacsSession(EditorBuffer.scratch());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        Terminal terminal = proxyTerminal(output, keys);

        // C-x C-f 打开目录；C-n 选 src/，Enter 进入；C-n 选 child.mcfunction，Enter 打开；最后退出。
        keys.feed(24, 6);
        clearMinibuffer(keys);
        feedAscii(keys, work.toString());
        keys.feed(13, 14, 13, 14, 13, 24, 3);

        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertEquals(child.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.isQuitRequested());
        String plainOutput = AttributedString.stripAnsi(output.toString(StandardCharsets.UTF_8));
        assertTrue(plainOutput.contains("-- DIRED --"), plainOutput);
        assertTrue(plainOutput.contains("src/"), plainOutput);
        assertTrue(plainOutput.contains("child.mcfunction"), plainOutput);
    }

    @Test
    void ctrlXSpaceSetsBreakpointThroughTerminalByteStream() throws Exception {
        Path file = tempDir.resolve("breakpoint.mcfunction");
        Files.writeString(file, "say one\nsay two\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        Terminal terminal = proxyTerminal(output, keys);
        org.junit.jupiter.api.Assertions.assertEquals(StandardCharsets.UTF_8, terminal.encoding());

        // C-x、空格设置第 1 行断点；C-n 后再设置第 2 行；最后退出。空格是原始字节 32。
        keys.feed(24, 32, 14, 24, 32, 24, 3);
        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.hasBreakpointAt(1));
        assertTrue(session.isQuitRequested());
        String plainOutput = AttributedString.stripAnsi(output.toString(StandardCharsets.UTF_8));
        assertTrue(plainOutput.contains("Breakpoint set at breakpoint.mcfunction:1"), plainOutput);
        assertTrue(plainOutput.contains("Breakpoint set at breakpoint.mcfunction:2"), plainOutput);
        assertTrue(plainOutput.contains("●"), "断点行应在屏幕上出现红色圆点: " + plainOutput);
    }

    @Test
    void typingAndCtrlXCtrlSSaveThroughTerminalByteStream() throws Exception {
        Path file = tempDir.resolve("edit-and-save.mcfunction");
        Files.writeString(file, "say one\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        QueueReader keys = new QueueReader();
        Terminal terminal = proxyTerminal(output, keys);

        // 在行首输入 "# "，然后 C-x C-s 保存，最后 C-x C-c 退出。
        keys.feed('#', ' ', 24, 19, 24, 3);
        try {
            int exitCode = assertTimeoutPreemptively(Duration.ofSeconds(8),
                    () -> EmacsTerminal.run(session, terminal));
            assertEquals(0, exitCode);
        } finally {
            terminal.close();
        }

        assertFalse(session.buffer().isModified());
        assertTrue(session.isQuitRequested());
        assertEquals("# say one\n", Files.readString(file, StandardCharsets.UTF_8));
        String plainOutput = AttributedString.stripAnsi(output.toString(StandardCharsets.UTF_8));
        assertTrue(plainOutput.contains("Wrote "), plainOutput);
    }
}
