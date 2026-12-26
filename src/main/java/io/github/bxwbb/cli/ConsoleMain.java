package io.github.bxwbb.cli;

import io.github.bxwbb.editor.EditorBuffer;
import io.github.bxwbb.editor.ChoiceMenu;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.editor.EmacsSession;
import io.github.bxwbb.editor.EmacsTerminal;
import io.github.bxwbb.editor.WelcomeScreen;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * RedTrace 的主控制台入口：单终端、Emacs 风格多窗口文本编辑器（Dired 目录列表保持只读）。
 *
 * <p>原批处理命令行执行器保留在 {@link BatchMain}，可通过 {@code java -cp ... io.github.bxwbb.cli.BatchMain}
 * 或 Gradle 的 {@code runBatch} 任务使用。</p>
 */
public final class ConsoleMain {

    public static final String VERSION = BatchMain.VERSION;

    private ConsoleMain() {
    }

    public static void main(String[] args) {
        forceUtf8WhenNoConsole();
        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static void forceUtf8WhenNoConsole() {
        if (System.console() != null) {
            return;
        }
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    }

    /** 不直接调用 System.exit 的入口，便于测试帮助、版本和参数错误。 */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            return runLocalized(args, out, err);
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    private static int runLocalized(String[] args, PrintStream out, PrintStream err) {
        EditorLocalization.initialize(applicationDirectory());
        String file = null;
        boolean help = false;
        boolean version = false;
        boolean positionalOnly = false;
        try {
            for (String argument : args) {
                if (!positionalOnly && argument.equals("--")) {
                    positionalOnly = true;
                } else if (!positionalOnly && (argument.equals("-h") || argument.equals("--help"))) {
                    help = true;
                } else if (!positionalOnly && (argument.equals("-V") || argument.equals("--version"))) {
                    version = true;
                } else if (!positionalOnly && argument.startsWith("-") && !argument.equals("-")) {
                    throw new IllegalArgumentException(EditorLocalization.t("Unknown option %s", argument));
                } else if (file == null) {
                    file = argument;
                } else {
                    throw new IllegalArgumentException(EditorLocalization.t(
                            "Only one file can be opened; extra argument: %s", argument));
                }
            }
        } catch (IllegalArgumentException exception) {
            err.println(EditorLocalization.t("Argument error: %s", exception.getMessage()));
            err.println();
            printUsage(err);
            return 2;
        }

        if (help) {
            printUsage(out);
            return 0;
        }
        if (version) {
            out.println(EditorLocalization.t("RedTrace Emacs-like editor %s", VERSION));
            return 0;
        }

        EmacsSession session = EmacsSession.persistent(
                file == null ? startMenu() : EditorBuffer.scratch());
        if (file != null) {
            // 打开失败时保留 *scratch*，错误信息显示在 echo area。
            session.openFile(file);
        }

        Terminal terminal;
        Logger logger = Logger.getLogger("org.jline.utils.Log");
        Level previousLevel = logger.getLevel();
        try {
            // 非交互终端下 JLine 会退回 dumb terminal；不让它把内部警告写到用户控制台。
            logger.setLevel(Level.OFF);
            terminal = TerminalBuilder.builder()
                    .system(true)
                    .providers("jni,jna,jansi,exec")
                    .dumb(true)
                    // 三个阶段都固定 UTF-8，避免 Windows 默认代码页把 ● 等非 ASCII 字符替换成 U+FFFD。
                    .encoding(StandardCharsets.UTF_8)
                    .stdinEncoding(StandardCharsets.UTF_8)
                    .stdoutEncoding(StandardCharsets.UTF_8)
                    .stderrEncoding(StandardCharsets.UTF_8)
                    .build();
        } catch (IOException exception) {
            err.println(EditorLocalization.t("Unable to initialize terminal: %s", exception.getMessage()));
            return 2;
        } finally {
            logger.setLevel(previousLevel);
        }

        try {
            if (Terminal.TYPE_DUMB.equals(terminal.getType()) || terminal.getHeight() < 3) {
                err.println(EditorLocalization.t(
                        "RedTrace Emacs editor must run in an interactive terminal (current terminal is not a TTY)."));
                err.println(EditorLocalization.t(
                        "Batch runner: java -cp <this jar> io.github.bxwbb.cli.BatchMain --help"));
                return 2;
            }
            try {
                return EmacsTerminal.run(session, terminal);
            } catch (IOException exception) {
                err.println(EditorLocalization.t("Terminal error: %s", exception.getMessage()));
                return 1;
            }
        } finally {
            try {
                terminal.close();
            } catch (IOException ignored) {
                // 终端已经退出，关闭失败不再覆盖用户的退出状态。
            }
        }
    }

    static EditorBuffer startMenu() {
        ChoiceMenu menu = new ChoiceMenu(
                WelcomeScreen.titleArt(),
                "RedTrace",
                EditorLocalization.t("Minecraft Java Edition 26.3 · RedTrace %s", VERSION),
                EditorLocalization.t("↑/↓ or C-p/C-n  Select    Enter  Confirm"),
                List.of(
                        new ChoiceMenu.Item("open-file", EditorLocalization.t("Open file…")),
                        new ChoiceMenu.Item("scratch", EditorLocalization.t("New empty *scratch* buffer")),
                        new ChoiceMenu.Item("quit", EditorLocalization.t("Quit RedTrace"))));
        return EditorBuffer.menu(menu);
    }

    /** 以 jar 所在目录为编辑器的配置、语言目录位置；开发时退回当前工作目录。 */
    private static Path applicationDirectory() {
        try {
            URI location = ConsoleMain.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path path = Path.of(location).toAbsolutePath().normalize();
            if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase().endsWith(".jar")) {
                return path.getParent() == null ? Path.of("").toAbsolutePath() : path.getParent();
            }
        } catch (Exception ignored) {
            // 开发/非标准类加载环境下使用当前工作目录
        }
        return Path.of("").toAbsolutePath().normalize();
    }
    private static void printUsage(PrintStream stream) {
        stream.println(EditorLocalization.t("console.help"));
    }
}
