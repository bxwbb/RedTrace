package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerLifecycle;
import io.github.bxwbb.server.MinecraftServerCommandConsole;
import io.github.bxwbb.server.MinecraftServerCommandOutput;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.MinecraftServerStatus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** 编辑器测试用的 Minecraft 生命周期替身；不启动任何真实进程。 */
final class FakeMinecraftServerLifecycle implements MinecraftServerLifecycle {
    int startCalls;
    int stopCalls;
    int cleanupCalls;
    boolean readyOnStart;
    String startError = "";
    String stopError = "";
    String cleanupError = "";
    Path startedDirectory;
    MinecraftServerSettings startedSettings;
    List<String> readyCommands = List.of();
    List<String> readyOutputLines = List.of();
    final List<String> sentCommands = new CopyOnWriteArrayList<>();
    final List<String> executedCommands = new CopyOnWriteArrayList<>();
    volatile List<String> executeOutputLines = List.of();
    final Map<String, List<String>> executeOutputLinesByCommand = new ConcurrentHashMap<>();
    volatile boolean executeTimedOut;
    volatile String executeError = "";
    private Consumer<MinecraftServerCommandOutput> readyOutputListener = ignored -> { };
    private volatile MinecraftServerStatus status = MinecraftServerStatus.STOPPED;

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings) throws IOException {
        startCalls++;
        startedDirectory = applicationDir;
        startedSettings = settings;
        if (!startError.isEmpty()) {
            throw new IOException(startError);
        }
        status = readyOnStart ? MinecraftServerStatus.RUNNING : MinecraftServerStatus.STARTING;
        if (readyOnStart) {
            readyOutputListener.accept(new MinecraftServerCommandOutput("", readyOutputLines, false));
        }
    }

    @Override
    public void stop() throws IOException {
        stopCalls++;
        if (!stopError.isEmpty()) {
            throw new IOException(stopError);
        }
        status = MinecraftServerStatus.STOPPED;
    }

    @Override
    public void cleanupGeneratedFiles() throws IOException {
        cleanupCalls++;
        if (!cleanupError.isEmpty()) {
            throw new IOException(cleanupError);
        }
    }

    @Override
    public MinecraftServerStatus status() {
        return status;
    }

    @Override
    public MinecraftServerCommandOutput execute(String command) throws IOException {
        return execute(command, MinecraftServerCommandConsole.DEFAULT_COMMAND_TIMEOUT_MILLIS);
    }

    @Override
    public MinecraftServerCommandOutput execute(String command, long timeoutMillis) throws IOException {
        executedCommands.add(command);
        if (!executeError.isEmpty()) {
            throw new IOException(executeError);
        }
        List<String> lines = executeOutputLinesByCommand.getOrDefault(command, executeOutputLines);
        return new MinecraftServerCommandOutput(command, lines, executeTimedOut);
    }

    @Override
    public void send(String command) throws IOException {
        sentCommands.add(command);
    }

    @Override
    public void setReadyCommands(List<String> commands) {
        readyCommands = List.copyOf(commands);
    }

    @Override
    public void setReadyOutputListener(Consumer<MinecraftServerCommandOutput> listener) {
        readyOutputListener = listener == null ? ignored -> { } : listener;
    }

    void ready() {
        status = MinecraftServerStatus.RUNNING;
        readyOutputListener.accept(new MinecraftServerCommandOutput("", readyOutputLines, false));
    }

    void setStatus(MinecraftServerStatus value) {
        status = value;
    }
}
