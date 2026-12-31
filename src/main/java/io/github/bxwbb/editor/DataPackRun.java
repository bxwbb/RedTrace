package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.ServerCommandMirror;
import io.github.bxwbb.simulate.SimulationLimitException;
import io.github.bxwbb.simulate.SimulationListener;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.simulate.SimulationOutputLevel;
import io.github.bxwbb.simulate.SourceLocation;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 普通模式数据包运行器：先执行一次 #minecraft:load，然后以 20 tick/秒持续执行
 * #minecraft:tick、推进内部游戏时钟；服务端模式还会在每次推进后发送 tick step 1。
 * 所有 UI 状态由编辑器线程通过队列读取，后台线程不直接修改 EmacsSession。
 */
final class DataPackRun implements Runnable {

    static final String LOAD_TAG = "minecraft:load";
    static final String TICK_TAG = "minecraft:tick";
    static final long TICK_INTERVAL_MILLIS = 50;
    private static final long TICK_INTERVAL_NANOS = TICK_INTERVAL_MILLIS * 1_000_000L;

    @FunctionalInterface
    interface TickStepper {
        void step() throws IOException;
    }

    private final Path mainFile;
    private final Path packRoot;
    private final MinecraftContext context;
    private final FunctionSimulator simulator;
    private final TickStepper tickStepper;
    private final boolean serverBacked;
    private final Thread thread;
    private final ConcurrentLinkedQueue<FormattedText> output = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<SimulationRunner.SimulationError> diagnostics =
            new ConcurrentLinkedQueue<>();

    private volatile boolean cancelRequested;
    private volatile boolean finished;
    private volatile boolean cancelled;
    private volatile String fatalMessage;
    private volatile long ticks;
    private volatile long executedCommands;
    private volatile long failedCommands;

    DataPackRun(Path mainFile, MinecraftContext context, SimulationOptions options,
                ServerCommandMirror serverCommandMirror, TickStepper tickStepper) {
        this.mainFile = Objects.requireNonNull(mainFile, "mainFile").toAbsolutePath().normalize();
        this.context = Objects.requireNonNull(context, "context");
        this.tickStepper = tickStepper;
        this.serverBacked = tickStepper != null;
        SimulationListener listener = new SimulationListener() {
            @Override
            public void afterCommand(CommandCall call, CommandResult result) {
                if (result.error() == null) {
                    return;
                }
                reportError(call.location(), call.command(), result.error());
            }

            @Override
            public void onError(String message, SourceLocation location) {
                reportError(location, "", message);
            }

            @Override
            public void onFormattedSay(FormattedText message, SourceLocation location) {
                output.add(message);
            }

            @Override
            public void onData(String path, NbtTag value, SourceLocation location) {
                output.add(timestamped("[数据] " + path + " = " + value.toSnbt(),
                        SimulationOutputLevel.INFO));
            }

            @Override
            public void onWarning(String message, SourceLocation location) {
                output.add(timestamped("[警告] " + location + " | " + message,
                        SimulationOutputLevel.WARNING));
            }
        };
        this.simulator = new FunctionSimulator(context, mainFile, null,
                listener, options, serverCommandMirror);
        this.packRoot = simulator.getPackRoot();
        this.thread = new Thread(this, "RedTrace-datapack-run");
        this.thread.setDaemon(true);
    }

    Path mainFile() {
        return mainFile;
    }

    Path packRoot() {
        return packRoot;
    }

    boolean serverBacked() {
        return serverBacked;
    }

    boolean finished() {
        return finished;
    }

    boolean cancelled() {
        return cancelled;
    }

    Map<Path, NbtCompound> lastMacroArguments() {
        return simulator.lastMacroArguments();
    }

    String fatalMessage() {
        return fatalMessage;
    }

    long ticks() {
        return ticks;
    }

    long executedCommands() {
        return executedCommands;
    }

    long failedCommands() {
        return failedCommands;
    }

    void start() {
        thread.start();
    }

    /** 请求停止；睡眠最多 50ms，下一轮检查时退出。 */
    void requestStop() {
        cancelRequested = true;
    }

    /** 退出应用时中断睡眠并请求停止。 */
    void interrupt() {
        cancelRequested = true;
        thread.interrupt();
    }

    void join(long millis) {
        try {
            thread.join(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    List<FormattedText> drainOutput() {
        List<FormattedText> lines = new ArrayList<>();
        FormattedText line;
        while ((line = output.poll()) != null) {
            lines.add(line);
        }
        return lines;
    }

    List<SimulationRunner.SimulationError> drainDiagnostics() {
        List<SimulationRunner.SimulationError> errors = new ArrayList<>();
        SimulationRunner.SimulationError error;
        while ((error = diagnostics.poll()) != null) {
            errors.add(error);
        }
        return errors;
    }

    @Override
    public void run() {
        try {
            if (!cancelRequested) {
                runTag(LOAD_TAG);
            }
            while (!cancelRequested) {
                long started = System.nanoTime();
                simulator.beginServerTick();
                runTag(TICK_TAG);
                if (cancelRequested) {
                    break;
                }
                context.advanceGameTicks(1);
                ticks++;
                if (tickStepper != null) {
                    tickStepper.step();
                }
                if (cancelRequested) {
                    break;
                }
                long remaining = TICK_INTERVAL_NANOS - (System.nanoTime() - started);
                if (remaining > 0) {
                    Thread.sleep(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
                }
            }
        } catch (InterruptedException exception) {
            cancelRequested = true;
            Thread.currentThread().interrupt();
        } catch (SimulationLimitException exception) {
            fatalMessage = detailOf(exception);
            addFatal("[中止] " + fatalMessage, SimulationOutputLevel.WARNING);
        } catch (IOException exception) {
            fatalMessage = EditorLocalization.t("Minecraft tick step failed: %s", detailOf(exception));
            addFatal("[错误] " + fatalMessage, SimulationOutputLevel.ERROR);
        } catch (RuntimeException exception) {
            fatalMessage = detailOf(exception);
            addFatal(EditorLocalization.t("Datapack run failed: %s", fatalMessage),
                    SimulationOutputLevel.ERROR);
        } finally {
            cancelled = cancelRequested;
            finished = true;
        }
    }

    private void runTag(String tagId) {
        try {
            simulator.runFunctionTag(tagId);
        } finally {
            executedCommands += simulator.getExecutedCommandCount();
            failedCommands += simulator.getFailedCommandCount();
        }
    }

    private void addFatal(String line, SimulationOutputLevel level) {
        output.add(timestamped(line, level));
    }

    private void reportError(SourceLocation location, String command, String message) {
        String line = "[错误] " + location + " | " + message;
        output.add(timestamped(line, SimulationOutputLevel.ERROR));
        diagnostics.add(new SimulationRunner.SimulationError(
                location.source(), location.line(), command, message));
    }

    private FormattedText timestamped(String line, SimulationOutputLevel level) {
        return FormattedText.plain(line).withTimestamp(context.clock().current(), level);
    }

    private static String detailOf(Throwable exception) {
        String detail = exception.getMessage();
        return detail == null || detail.isBlank() ? exception.getClass().getSimpleName() : detail;
    }
}
