package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerLifecycle;
import io.github.bxwbb.server.MinecraftServerCommandConsole;
import io.github.bxwbb.server.MinecraftServerCommandOutput;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.MinecraftServerStatus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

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
    final List<String> sentCommands = new CopyOnWriteArrayList<>();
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
        return new MinecraftServerCommandOutput(command, List.of(), false);
    }

    @Override
    public void send(String command) throws IOException {
        sentCommands.add(command);
    }

    @Override
    public void setReadyCommands(List<String> commands) {
        readyCommands = List.copyOf(commands);
    }

    void setStatus(MinecraftServerStatus value) {
        status = value;
    }
}
