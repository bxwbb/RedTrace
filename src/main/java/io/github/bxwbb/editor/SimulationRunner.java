package io.github.bxwbb.editor;

import io.github.bxwbb.parser.Diagnostic;
import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.ServerCommandMirror;
import io.github.bxwbb.simulate.SimulationLimitException;
import io.github.bxwbb.simulate.SimulationListener;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.simulate.SimulationOutputLevel;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtTag;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 从编辑器的“模拟运行”命令调用同步模拟器，并收集适合放进输出缓冲区的文本。 */
final class SimulationRunner {

    static final String OUTPUT_BUFFER_NAME = "*RedTrace Output*";

    /** 一次模拟中带源码位置的运行期错误，供悬浮诊断卡片使用。 */
    record SimulationError(String source, int line, String command, String message) {
    }

    record Result(String bufferText, boolean success, long executedCommands, long failedCommands,
                  String fatalMessage, List<FormattedText> styledLines,
                  List<SimulationError> diagnostics, Map<Path, NbtCompound> macroArguments) {
    }

    private SimulationRunner() {
    }

    static Result run(Path mainFile) {
        return run(mainFile, new MinecraftContext(), SimulationOptions.defaults());
    }

    static Result run(Path mainFile, MinecraftContext context) {
        return run(mainFile, context, SimulationOptions.defaults());
    }

    static Result run(Path mainFile, MinecraftContext context, SimulationOptions options) {
        return run(mainFile, context, options, ServerCommandMirror.NOOP);
    }

    static Result run(Path mainFile, MinecraftContext context, SimulationOptions options,
                      ServerCommandMirror serverCommandMirror) {
        List<String> outputLines = new ArrayList<>();
        List<FormattedText> styledOutputLines = new ArrayList<>();
        List<SimulationError> diagnostics = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(
                context, mainFile, null,
                new SimulationListener() {
                    @Override
                    public void afterCommand(CommandCall call, CommandResult result) {
                        if (result.error() != null) {
                            String line = "[错误] " + call.location() + " | " + result.error();
                            outputLines.add(line);
                            styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.ERROR));
                            diagnostics.add(new SimulationError(
                                    call.location().source(), call.location().line(),
                                    call.command(), result.error()));
                        }
                    }

                    @Override
                    public void onFormattedSay(FormattedText message,
                                               io.github.bxwbb.simulate.SourceLocation location) {
                        FormattedText line = message;
                        outputLines.add(line.plain());
                        styledOutputLines.add(line);
                    }

                    @Override
                    public void onData(String path, NbtTag value,
                                       io.github.bxwbb.simulate.SourceLocation location) {
                        String line = "[数据] " + path + " = " + value.toSnbt();
                        outputLines.add(line);
                        styledOutputLines.add(timestamped(context, line));
                    }

                    @Override
                    public void onWarning(String message,
                                          io.github.bxwbb.simulate.SourceLocation location) {
                        String line = "[警告] " + location + " | " + message;
                        outputLines.add(line);
                        styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.WARNING));
                    }
                },
                options, serverCommandMirror);

        String fatalMessage = null;
        try {
            simulator.run();
        } catch (FunctionParseException exception) {
            fatalMessage = "语法错误";
            for (Diagnostic diagnostic : exception.getDiagnostics()) {
                String line = "[错误] " + diagnostic;
                outputLines.add(line);
                styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.ERROR));
            }
        } catch (SimulationLimitException exception) {
            fatalMessage = detailOf(exception);
            String line = "[中止] " + fatalMessage;
            outputLines.add(line);
            styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.WARNING));
        } catch (UncheckedIOException exception) {
            fatalMessage = detailOf(exception);
            String line = "[错误] " + fatalMessage;
            outputLines.add(line);
            styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.ERROR));
        } catch (RuntimeException exception) {
            fatalMessage = detailOf(exception);
            String line = "[错误] 模拟运行失败：" + fatalMessage;
            outputLines.add(line);
            styledOutputLines.add(timestamped(context, line, SimulationOutputLevel.ERROR));
        }

        long executed = simulator.getExecutedCommandCount();
        long failed = simulator.getFailedCommandCount();
        boolean success = fatalMessage == null && failed == 0;
        String status = fatalMessage != null ? EditorLocalization.t("aborted: %s", fatalMessage)
                : failed > 0 ? EditorLocalization.t("completed with errors") : EditorLocalization.t("OK");

        List<FormattedText> reportLines = new ArrayList<>();
        reportLines.add(FormattedText.plain(EditorLocalization.t("RedTrace simulation run")));
        reportLines.add(FormattedText.plain(EditorLocalization.t("File: %s", mainFile.toAbsolutePath().normalize())));
        reportLines.add(FormattedText.plain(EditorLocalization.t("Status: %s", status)));
        reportLines.add(FormattedText.plain(EditorLocalization.t("Commands: %d  Failed: %d", executed, failed)));
        reportLines.add(FormattedText.plain(""));
        if (outputLines.isEmpty()) {
            reportLines.add(FormattedText.plain(EditorLocalization.t("(no chat or data output)")));
        } else {
            reportLines.addAll(styledOutputLines);
        }
        StringBuilder text = new StringBuilder();
        for (FormattedText line : reportLines) text.append(line.plain()).append('\n');
        return new Result(text.toString(), success, executed, failed, fatalMessage,
                List.copyOf(reportLines), List.copyOf(diagnostics), simulator.lastMacroArguments());
    }

    private static String detailOf(Throwable exception) {
        String detail = exception.getMessage();
        return detail == null || detail.isBlank() ? exception.getClass().getSimpleName() : detail;
    }

    private static FormattedText timestamped(MinecraftContext context, String line) {
        return FormattedText.plain(line).withTimestamp(context.clock().current());
    }

    private static FormattedText timestamped(MinecraftContext context, String line, SimulationOutputLevel level) {
        return FormattedText.plain(line).withTimestamp(context.clock().current(), level);
    }
}
