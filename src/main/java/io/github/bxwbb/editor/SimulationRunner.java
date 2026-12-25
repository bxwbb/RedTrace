package io.github.bxwbb.editor;

import io.github.bxwbb.parser.Diagnostic;
import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.SimulationLimitException;
import io.github.bxwbb.simulate.SimulationListener;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.storage.NbtTag;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 从编辑器的“模拟运行”命令调用同步模拟器，并收集适合放进输出缓冲区的文本。 */
final class SimulationRunner {

    static final String OUTPUT_BUFFER_NAME = "*RedTrace Output*";

    record Result(String bufferText, boolean success, long executedCommands, long failedCommands,
                  String fatalMessage) {
    }

    private SimulationRunner() {
    }

    static Result run(Path mainFile) {
        List<String> outputLines = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(
                new MinecraftContext(), mainFile, null,
                new SimulationListener() {
                    @Override
                    public void afterCommand(CommandCall call, CommandResult result) {
                        if (result.error() != null) {
                            outputLines.add("[错误] " + call.location() + " | " + result.error());
                        }
                    }

                    @Override
                    public void onSay(String message, io.github.bxwbb.simulate.SourceLocation location) {
                        outputLines.add("[聊天] " + message);
                    }

                    @Override
                    public void onData(String path, NbtTag value,
                                       io.github.bxwbb.simulate.SourceLocation location) {
                        outputLines.add("[数据] " + path + " = " + value.toSnbt());
                    }
                },
                SimulationOptions.defaults());

        String fatalMessage = null;
        try {
            simulator.run();
        } catch (FunctionParseException exception) {
            fatalMessage = "语法错误";
            for (Diagnostic diagnostic : exception.getDiagnostics()) {
                outputLines.add("[错误] " + diagnostic);
            }
        } catch (SimulationLimitException exception) {
            fatalMessage = detailOf(exception);
            outputLines.add("[中止] " + fatalMessage);
        } catch (UncheckedIOException exception) {
            fatalMessage = detailOf(exception);
            outputLines.add("[错误] " + fatalMessage);
        } catch (RuntimeException exception) {
            fatalMessage = detailOf(exception);
            outputLines.add("[错误] 模拟运行失败：" + fatalMessage);
        }

        long executed = simulator.getExecutedCommandCount();
        long failed = simulator.getFailedCommandCount();
        boolean success = fatalMessage == null && failed == 0;
        String status = fatalMessage != null ? "aborted: " + fatalMessage
                : failed > 0 ? "completed with errors" : "OK";

        StringBuilder text = new StringBuilder();
        text.append("RedTrace simulation run\n");
        text.append("File: ").append(mainFile.toAbsolutePath().normalize()).append('\n');
        text.append("Status: ").append(status).append('\n');
        text.append("Commands: ").append(executed).append("  Failed: ").append(failed).append('\n');
        text.append('\n');
        if (outputLines.isEmpty()) {
            text.append("(no chat or data output)\n");
        } else {
            for (String line : outputLines) {
                text.append(line).append('\n');
            }
        }
        return new Result(text.toString(), success, executed, failed, fatalMessage);
    }

    private static String detailOf(Throwable exception) {
        String detail = exception.getMessage();
        return detail == null || detail.isBlank() ? exception.getClass().getSimpleName() : detail;
    }
}
