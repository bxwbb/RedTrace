package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerLifecycle;
import io.github.bxwbb.server.MinecraftServerCommandConsole;
import io.github.bxwbb.server.MinecraftServerCommandOutput;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.MinecraftServerStartOptions;
import io.github.bxwbb.server.MinecraftServerStatus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 编辑器测试用的 Minecraft 生命周期替身；不启动任何真实进程。 */
final class FakeMinecraftServerLifecycle implements MinecraftServerLifecycle {
    private static final Pattern ENTITY_SAY = Pattern.compile(
            "^execute as (\\S+)(?: if entity @s\\[type=([^]]+)])? run say (.+)$");

    int startCalls;
    int stopCalls;
    int cleanupCalls;
    boolean readyOnStart;
    String startError = "";
    String stopError = "";
    String cleanupError = "";
    Path startedDirectory;
    MinecraftServerSettings startedSettings;
    MinecraftServerStartOptions startedOptions = MinecraftServerStartOptions.defaults();
    List<String> readyCommands = List.of();
    List<String> readyOutputLines = List.of();
    final List<String> sentCommands = new CopyOnWriteArrayList<>();
    final List<String> executedCommands = new CopyOnWriteArrayList<>();
    final List<String> chatExecutedCommands = new CopyOnWriteArrayList<>();
    final Map<UUID, String> probeDisplayNamesByUuid = new ConcurrentHashMap<>();
    final Map<UUID, String> probeTypesByUuid = new ConcurrentHashMap<>();
    volatile List<String> executeOutputLines = List.of();
    final Map<String, List<String>> executeOutputLinesByCommand = new ConcurrentHashMap<>();
    final Map<String, Queue<List<String>>> executeOutputSequencesByCommand =
            new ConcurrentHashMap<>();
    volatile boolean executeTimedOut;
    volatile String executeError = "";
    private Consumer<MinecraftServerCommandOutput> readyOutputListener = ignored -> { };
    private Consumer<String> outputListener = ignored -> { };
    private volatile MinecraftServerStatus status = MinecraftServerStatus.STOPPED;

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings) throws IOException {
        start(applicationDir, settings, MinecraftServerStartOptions.defaults());
    }

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings,
                      MinecraftServerStartOptions options) throws IOException {
        startCalls++;
        startedDirectory = applicationDir;
        startedSettings = settings;
        startedOptions = options;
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
        Queue<List<String>> sequence = executeOutputSequencesByCommand.get(command);
        List<String> lines = sequence == null ? null : sequence.poll();
        if (lines == null) {
            lines = executeOutputLinesByCommand.getOrDefault(command, executeOutputLines);
        }
        return new MinecraftServerCommandOutput(command, lines, executeTimedOut);
    }

    /** 模拟 executeWithChat：按实体 UUID 返回 `/say` 的显示名聊天行。 */
    @Override
    public MinecraftServerCommandOutput executeWithChat(List<String> commands, long timeoutMillis)
            throws IOException {
        chatExecutedCommands.addAll(commands);
        if (!executeError.isEmpty()) {
            throw new IOException(executeError);
        }
        List<String> lines = new ArrayList<>();
        for (String command : commands) {
            Matcher matcher = ENTITY_SAY.matcher(command);
            if (!matcher.matches()) {
                Queue<List<String>> sequence = executeOutputSequencesByCommand.get(command);
                List<String> mapped = sequence == null ? null : sequence.poll();
                if (mapped == null) {
                    mapped = executeOutputLinesByCommand.get(command);
                }
                if (mapped != null) {
                    lines.addAll(mapped);
                }
                continue;
            }
            UUID uuid;
            try {
                uuid = UUID.fromString(matcher.group(1));
            } catch (IllegalArgumentException exception) {
                continue;
            }
            String displayName = probeDisplayNamesByUuid.get(uuid);
            if (displayName == null) {
                continue;
            }
            String type = probeTypesByUuid.get(uuid);
            if (matcher.group(2) != null && !matcher.group(2).equals(type)) {
                continue;
            }
            lines.add("[" + displayName + "] " + matcher.group(3));
        }
        return new MinecraftServerCommandOutput(String.join("\n", commands), lines, false);
    }

    /** 为同一命令按执行次数依次返回不同输出；队列耗尽后回退到固定输出。 */
    void queueExecuteOutput(String command, List<String> lines) {
        executeOutputSequencesByCommand
                .computeIfAbsent(command, ignored -> new ConcurrentLinkedQueue<>())
                .add(List.copyOf(lines));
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

    @Override
    public void setOutputListener(Consumer<String> listener) {
        outputListener = listener == null ? ignored -> { } : listener;
    }

    /** 模拟服务端控制台输出一行原始日志；用于玩家加入等事件测试。 */
    void emitOutputLine(String line) {
        outputListener.accept(line);
    }

    void ready() {
        status = MinecraftServerStatus.RUNNING;
        readyOutputListener.accept(new MinecraftServerCommandOutput("", readyOutputLines, false));
    }

    void setStatus(MinecraftServerStatus value) {
        status = value;
    }
}
