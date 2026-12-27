package io.github.bxwbb.cli;

import io.github.bxwbb.parser.Diagnostic;
import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.SimulationLimitException;
import io.github.bxwbb.simulate.SimulationClock;
import io.github.bxwbb.simulate.SimulationListener;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.simulate.SimulationOutputLevel;
import io.github.bxwbb.simulate.SourceLocation;
import io.github.bxwbb.storage.NbtTag;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** RedTrace 命令行入口。 */
public final class BatchMain {

    public static final String VERSION = "1.2.2";

    private BatchMain() {
    }

    public static void main(String[] args) {
        forceUtf8WhenNoConsole();
        int exitCode = run(args, System.in, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /** 可直接测试的入口：不调用 System.exit，输出写入给定流。 */
    public static int run(String[] args, InputStream input, PrintStream out, PrintStream err) {
        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (IllegalArgumentException exception) {
            err.println("参数错误：" + exception.getMessage());
            err.println();
            printUsage(err);
            return 2;
        }

        if (options.help) {
            printUsage(out);
            return 0;
        }
        if (options.version) {
            out.println("RedTrace " + VERSION);
            return 0;
        }
        if (options.functionFile == null) {
            err.println("参数错误：缺少要执行的 .mcfunction 文件");
            err.println();
            printUsage(err);
            return 2;
        }

        MinecraftContext context = new MinecraftContext();
        CliListener listener = new CliListener(input, out, err, options.trace, options.step, context.clock());
        FunctionSimulator simulator = new FunctionSimulator(
                context, options.functionFile, options.packRoot,
                listener, SimulationOptions.defaults());
        try {
            simulator.run();
        } catch (FunctionParseException exception) {
            for (Diagnostic diagnostic : exception.getDiagnostics()) {
                err.println(FormattedText.plain(diagnostic.toString())
                        .withTimestamp(context.clock().current(), SimulationOutputLevel.ERROR).toAnsi());
            }
            return 2;
        } catch (UncheckedIOException exception) {
            err.println(exception.getMessage());
            return 2;
        } catch (SimulationLimitException exception) {
            err.println(FormattedText.plain("[中止] " + exception.getMessage())
                    .withTimestamp(context.clock().current(), SimulationOutputLevel.WARNING).toAnsi());
            return 1;
        }
        return simulator.getFailedCommandCount() > 0 ? 1 : 0;
    }

    private static void printUsage(PrintStream stream) {
        stream.println("""
                RedTrace - Minecraft Java 版函数文件模拟器

                用法:
                  redtrace [选项] <function-file>

                选项:
                  -r, --root <目录>   数据包根目录（包含 data/）或 data 目录本身
                  -t, --trace         显示每条已执行命令的结果
                  -s, --step          单步执行，每行命令前等待回车
                  -h, --help          显示本帮助
                  -V, --version       显示版本

                示例:
                  redtrace examples/pack/data/demo/function/main.mcfunction
                  redtrace --trace --root examples/pack examples/pack/data/demo/function/main.mcfunction

                退出码: 0 成功；1 有命令失败或触发执行上限；2 参数、文件或语法错误""");
    }

    private static void forceUtf8WhenNoConsole() {
        if (System.console() != null) {
            return;
        }
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    }

    private static final class CliOptions {
        private Path functionFile;
        private Path packRoot;
        private boolean trace;
        private boolean step;
        private boolean help;
        private boolean version;

        private static CliOptions parse(String[] args) {
            CliOptions options = new CliOptions();
            boolean positionalOnly = false;
            for (int i = 0; i < args.length; i++) {
                String argument = args[i];
                if (!positionalOnly && argument.equals("--")) {
                    positionalOnly = true;
                    continue;
                }
                if (!positionalOnly && (argument.equals("-h") || argument.equals("--help"))) {
                    options.help = true;
                } else if (!positionalOnly && (argument.equals("-V") || argument.equals("--version"))) {
                    options.version = true;
                } else if (!positionalOnly && (argument.equals("-t") || argument.equals("--trace"))) {
                    options.trace = true;
                } else if (!positionalOnly && (argument.equals("-s") || argument.equals("--step"))) {
                    options.step = true;
                } else if (!positionalOnly && (argument.equals("-r") || argument.equals("--root"))) {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException(argument + " 后面需要一个目录");
                    }
                    options.packRoot = Path.of(args[++i]);
                } else if (!positionalOnly && argument.startsWith("--root=")) {
                    String value = argument.substring("--root=".length());
                    if (value.isEmpty()) {
                        throw new IllegalArgumentException("--root= 后面需要一个目录");
                    }
                    options.packRoot = Path.of(value);
                } else if (!positionalOnly && argument.startsWith("-") && !argument.equals("-")) {
                    throw new IllegalArgumentException("未知选项 " + argument);
                } else {
                    if (options.functionFile != null) {
                        throw new IllegalArgumentException("只能指定一个函数文件，多余参数：" + argument);
                    }
                    options.functionFile = Path.of(argument);
                }
            }
            return options;
        }
    }

    private static final class CliListener implements SimulationListener {
        private final PrintStream out;
        private final PrintStream err;
        private final boolean trace;
        private final boolean step;
        private final BufferedReader input;
        private final SimulationClock clock;

        private CliListener(InputStream input, PrintStream out, PrintStream err, boolean trace, boolean step,
                            SimulationClock clock) {
            this.input = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
            this.out = out;
            this.err = err;
            this.trace = trace;
            this.step = step;
            this.clock = clock;
        }

        @Override
        public void beforeCommand(CommandCall call) {
            if (!step) {
                return;
            }
            out.print("下一步 " + call.location() + " [" + call.depth() + "] | " + call.command());
            out.flush();
            try {
                String line = input.readLine();
                if (line == null) {
                    out.println();
                }
            } catch (IOException exception) {
                throw new UncheckedIOException("读取单步输入失败", exception);
            }
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            if (result.error() != null) {
                err.println(stamped("[错误] " + call.location() + " | " + result.error(),
                        SimulationOutputLevel.ERROR).toAnsi());
            }
            if (!trace) {
                return;
            }
            String status = result.error() != null ? "失败"
                    : !result.hasResult() ? "无返回值（Void）"
                    : result.conditionFalseResult() ? "条件不成立"
                    : result.success() ? "成功" : "失败";
            out.println(stamped("[跟踪] " + call.location() + " | " + call.command()
                    + " | " + status
                    + (result.hasResult() ? " | result=" + result.result() : " | Void")).toAnsi());
        }

        @Override
        public void onWarning(String message, io.github.bxwbb.simulate.SourceLocation location) {
            err.println(stamped("[警告] " + location + " | " + message,
                    SimulationOutputLevel.WARNING).toAnsi());
        }

        @Override
        public void onSay(String message, SourceLocation location) {
            onFormattedSay(FormattedText.fromLegacy(message).withTimestamp(clock.current()), location);
        }

        @Override
        public void onFormattedSay(FormattedText message, SourceLocation location) {
            out.println(message.toAnsi());
        }

        @Override
        public void onData(String path, NbtTag value, SourceLocation location) {
            out.println(stamped("[数据] " + path + " = " + value.toSnbt()).toAnsi());
        }

        private FormattedText stamped(String line) {
            return FormattedText.plain(line).withTimestamp(clock.current());
        }

        private FormattedText stamped(String line, SimulationOutputLevel level) {
            return FormattedText.plain(line).withTimestamp(clock.current(), level);
        }
    }
}
