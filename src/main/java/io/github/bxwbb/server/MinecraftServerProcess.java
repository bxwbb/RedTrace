package io.github.bxwbb.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 管理 Minecraft 服务端进程：启动后异步读取日志识别 "Done ..."，
 * 停止时先请求游戏内核按正常流程保存并退出，再强制终止；
 * 运行生成文件的清理由单独的 {@link #cleanupGeneratedFiles()} 完成。
 * 同时通过控制台标准输入/输出提供 {@link MinecraftServerCommandConsole} 命令接口。
 */
public final class MinecraftServerProcess implements MinecraftServerLifecycle {
    private static final long DEFAULT_STOP_WAIT_MILLIS = 20_000;
    private static final long DEFAULT_KILL_WAIT_MILLIS = 5_000;
    private static final Pattern READY_LINE = Pattern.compile(
            "Done\\s*\\([^)]*\\)!\\s*For help", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-?]*[ -/]*[@-~]");
    private static final int RECENT_OUTPUT_LINES = 12;
    private static final long COMMAND_OUTPUT_QUIET_MILLIS = 250;
    private static final long COMMAND_MARKER_FALLBACK_QUIET_MILLIS = 1_500;
    private static final long READY_COMMANDS_TIMEOUT_MILLIS = 15_000;
    static final String COMMAND_MARKER_PREFIX = "rtm_";

    @FunctionalInterface
    interface ProcessLauncher {
        Process start(List<String> command, Path workingDirectory) throws IOException;
    }

    private static final class CommandExchange {
        final List<String> lines = new ArrayList<>();
        long lastOutputNanos;
        boolean serverExited;
        boolean collectChat;
        String completionMarker;
        boolean completionMarkerSeen;
    }

    private final Consumer<String> noticeSink;
    private final ProcessLauncher launcher;
    private List<String> readyCommands;
    private volatile Consumer<MinecraftServerCommandOutput> readyOutputListener = ignored -> { };
    private volatile Consumer<String> outputListener = ignored -> { };
    private final long stopWaitMillis;
    private final long killWaitMillis;
    private final Object lock = new Object();
    private final Object inputLock = new Object();
    private final Object commandLock = new Object();
    private final Object commandSignal = new Object();
    private final ArrayDeque<String> recentOutput = new ArrayDeque<>();

    private Process process;
    private Thread monitorThread;
    private CommandExchange activeCommand;
    /** 最近一次 send 的写入时刻；execute 开始前据此等待镜像命令的反馈排空。 */
    private long lastSendNanos;
    /** 最近一条 System chat 文本反馈的时刻，即使当时没有 execute 在收集输出。 */
    private long lastChatOutputNanos;
    private Path serverDirectory;
    private volatile Path dataPackRoot;
    private volatile MinecraftServerStatus status = MinecraftServerStatus.STOPPED;
    private volatile boolean stopRequested;
    private boolean ready;

    public MinecraftServerProcess(Consumer<String> noticeSink) {
        this(noticeSink, null);
    }

    /** 可在服务器首次就绪时自动发送一条控制台命令（例如 {@code /tick freeze}）。 */
    public MinecraftServerProcess(Consumer<String> noticeSink, String readyCommand) {
        this(noticeSink, readyCommand == null ? List.of() : List.of(readyCommand),
                MinecraftServerProcess::launch,
                DEFAULT_STOP_WAIT_MILLIS, DEFAULT_KILL_WAIT_MILLIS);
    }

    MinecraftServerProcess(Consumer<String> noticeSink, ProcessLauncher launcher,
                           long stopWaitMillis, long killWaitMillis) {
        this(noticeSink, List.of(), launcher, stopWaitMillis, killWaitMillis);
    }

    MinecraftServerProcess(Consumer<String> noticeSink, String readyCommand, ProcessLauncher launcher,
                           long stopWaitMillis, long killWaitMillis) {
        this(noticeSink, readyCommand == null ? List.of() : List.of(readyCommand),
                launcher, stopWaitMillis, killWaitMillis);
    }

    MinecraftServerProcess(Consumer<String> noticeSink, List<String> readyCommands,
                           ProcessLauncher launcher, long stopWaitMillis, long killWaitMillis) {
        this.noticeSink = noticeSink == null ? ignored -> { } : noticeSink;
        this.launcher = Objects.requireNonNull(launcher, "launcher");
        this.readyCommands = normalizeCommands(readyCommands);
        this.stopWaitMillis = Math.max(0, stopWaitMillis);
        this.killWaitMillis = Math.max(0, killWaitMillis);
    }

    private static List<String> normalizeCommands(List<String> commands) {
        if (commands == null || commands.isEmpty()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        for (String command : commands) {
            normalized.add(normalizeCommand(command));
        }
        return List.copyOf(normalized);
    }

    private static Process launch(List<String> command, Path directory) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(directory.toFile());
        builder.redirectErrorStream(true);
        return builder.start();
    }

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings) throws IOException {
        start(applicationDir, settings, MinecraftServerStartOptions.defaults());
    }

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings,
                      MinecraftServerStartOptions options) throws IOException {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(options, "options");
        if (applicationDir == null) {
            throw new IOException("Configuration directory is unavailable");
        }
        Path directory = MinecraftServerInstaller.serverDirectory(applicationDir);
        if (!MinecraftServerInstaller.isInstalled(applicationDir)) {
            throw new IOException("Minecraft server is not installed; download it in server settings first");
        }
        if (!settings.eulaAccepted() || !MinecraftServerFiles.eulaAccepted(applicationDir)) {
            throw new IOException("Accept the Minecraft EULA in server settings before starting the server");
        }
        String javaExecutable = resolveJava(settings.javaPath());
        List<String> command = new ArrayList<>();
        command.add(javaExecutable);
        command.addAll(options.jvmArguments());
        command.addAll(List.of("-jar", MinecraftServerFiles.SERVER_JAR, "nogui"));

        synchronized (lock) {
            if (process != null && process.isAlive()) {
                throw new IOException("Minecraft server is already running");
            }
            serverDirectory = directory;
            if (options.resetGeneratedFiles()) {
                MinecraftServerFiles.deleteGeneratedFiles(directory);
            }
            MinecraftServerFiles.writeServerProperties(applicationDir, settings);
            if (dataPackRoot != null && MinecraftServerFiles.isDataPack(dataPackRoot)) {
                MinecraftServerFiles.copyDataPackWithoutFunctions(dataPackRoot,
                        MinecraftServerFiles.dataPackTargetDirectory(directory, dataPackRoot));
            }
            recentOutput.clear();
            stopRequested = false;
            ready = false;
            status = MinecraftServerStatus.STARTING;
            synchronized (commandSignal) {
                lastSendNanos = 0;
                lastChatOutputNanos = 0;
            }
            Process launched;
            try {
                launched = launcher.start(command, directory);
            } catch (IOException | RuntimeException exception) {
                status = MinecraftServerStatus.STOPPED;
                String detail = exception.getMessage();
                throw new IOException("Minecraft server failed to launch"
                        + (detail == null || detail.isBlank() ? "" : ": " + detail), exception);
            }
            process = launched;
            Thread monitor = new Thread(() -> monitor(launched),
                    "RedTrace-Minecraft-server-" + launched.pid());
            monitor.setDaemon(true);
            monitorThread = monitor;
            monitor.start();
            lock.notifyAll();
        }
    }

    @Override
    public void setReadyCommands(List<String> commands) {
        List<String> normalized = normalizeCommands(commands);
        synchronized (lock) {
            if (process != null && process.isAlive()) {
                throw new IllegalStateException(
                        "Cannot change ready commands while the Minecraft server is running");
            }
            readyCommands = normalized;
        }
    }

    @Override
    public void setReadyOutputListener(Consumer<MinecraftServerCommandOutput> listener) {
        readyOutputListener = listener == null ? ignored -> { } : listener;
    }

    @Override
    public void setOutputListener(Consumer<String> listener) {
        outputListener = listener == null ? ignored -> { } : listener;
    }

    @Override
    public void setDataPackRoot(Path packRoot) {
        synchronized (lock) {
            dataPackRoot = packRoot == null ? null : packRoot.toAbsolutePath().normalize();
        }
    }

    private static String resolveJava(String configuredJava) throws IOException {
        String executable = MinecraftServerJava.configuredOrDetected(configuredJava);
        if (executable == null || executable.isBlank()) {
            throw new IOException("Java 25 executable not found; configure it in Minecraft server settings");
        }
        try {
            Path path = Path.of(executable);
            if (Files.isRegularFile(path)) {
                return path.toAbsolutePath().toString();
            }
            if (path.isAbsolute() || executable.contains("/") || executable.contains("\\")) {
                throw new IOException("Java executable not found: " + executable);
            }
        } catch (java.nio.file.InvalidPathException exception) {
            throw new IOException("Invalid Java executable path: " + executable, exception);
        }
        return executable;
    }

    private void monitor(Process running) {
        String readFailure = null;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(running.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String cleaned = ANSI.matcher(line).replaceAll("").strip();
                boolean serverReady = false;
                synchronized (lock) {
                    if (!cleaned.isEmpty()) {
                        recentOutput.addLast(cleaned.length() > 300 ? cleaned.substring(0, 300) : cleaned);
                        while (recentOutput.size() > RECENT_OUTPUT_LINES) {
                            recentOutput.removeFirst();
                        }
                    }
                    if (!ready && !stopRequested && READY_LINE.matcher(cleaned).find()) {
                        ready = true;
                        serverReady = true;
                    }
                }
                if (serverReady) {
                    Thread readyWorker = new Thread(() -> runReadyCommands(running),
                            "RedTrace-Minecraft-ready-commands");
                    readyWorker.setDaemon(true);
                    readyWorker.start();
                }
                if (!cleaned.isEmpty()) {
                    try {
                        outputListener.accept(cleaned);
                    } catch (RuntimeException ignored) {
                        // 输出监听器失败不能影响服务端输出读取与生命周期状态。
                    }
                }
                String consoleOutput = systemChatOutput(cleaned);
                boolean systemChat = consoleOutput != null;
                if (consoleOutput == null) {
                    consoleOutput = chatMessageOutput(cleaned);
                }
                if (consoleOutput != null) {
                    synchronized (commandSignal) {
                        lastChatOutputNanos = System.nanoTime();
                        if (activeCommand != null) {
                            boolean completionMarker = activeCommand.completionMarker != null
                                    && consoleOutput.contains(activeCommand.completionMarker);
                            if (completionMarker) {
                                activeCommand.completionMarkerSeen = true;
                            } else if (!activeCommand.completionMarkerSeen
                                    && (systemChat || activeCommand.collectChat)) {
                                activeCommand.lines.add(consoleOutput);
                            }
                            activeCommand.lastOutputNanos = System.nanoTime();
                        }
                        commandSignal.notifyAll();
                    }
                }
            }
        } catch (IOException exception) {
            if (!stopRequested) {
                readFailure = exception.getMessage();
            }
        }

        int exitCode = -1;
        try {
            exitCode = running.waitFor();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        String notice = null;
        synchronized (lock) {
            if (process == running) {
                boolean wasStoppedByUs = stopRequested;
                boolean wasReady = ready;
                String tail = recentTailLocked();
                process = null;
                monitorThread = null;
                status = MinecraftServerStatus.STOPPED;
                if (!wasStoppedByUs) {
                    StringBuilder message = new StringBuilder(wasReady
                            ? "Minecraft server stopped unexpectedly (exit code " + exitCode + ")"
                            : "Minecraft server exited before it was ready (exit code " + exitCode + ")");
                    if (readFailure != null && !readFailure.isBlank()) {
                        message.append("; output error: ").append(readFailure);
                    }
                    if (!tail.isEmpty()) {
                        message.append(": ").append(tail);
                    }
                    notice = message.toString();
                }
            }
            lock.notifyAll();
        }
        synchronized (commandSignal) {
            if (activeCommand != null) {
                activeCommand.serverExited = true;
            }
            commandSignal.notifyAll();
        }
        if (notice != null) {
            try {
                noticeSink.accept(notice);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void runReadyCommands(Process running) {
        List<String> commands;
        synchronized (lock) {
            if (process != running || stopRequested) {
                return;
            }
            commands = readyCommands;
        }
        MinecraftServerCommandOutput output = new MinecraftServerCommandOutput("", List.of(), false);
        boolean notifyListener = false;
        synchronized (commandLock) {
            try {
                if (!commands.isEmpty()) {
                    output = executeWithMarkerInternal(commands, READY_COMMANDS_TIMEOUT_MILLIS,
                            false, false);
                }
            } catch (IOException ignored) {
                // 进程正在退出或输入流关闭时由 monitor 的退出路径统一报告。
            }
            synchronized (lock) {
                if (process == running && ready && !stopRequested) {
                    status = MinecraftServerStatus.RUNNING;
                    notifyListener = true;
                    lock.notifyAll();
                }
            }
        }
        if (notifyListener) {
            try {
                readyOutputListener.accept(output);
            } catch (RuntimeException ignored) {
                // 就绪监听器失败不能影响服务器生命周期状态；调用方自行处理其解析错误。
            }
        }
    }

    private String recentTailLocked() {
        if (recentOutput.isEmpty()) {
            return "";
        }
        List<String> lines = new ArrayList<>(recentOutput);
        int from = Math.max(0, lines.size() - 2);
        String tail = String.join(" | ", lines.subList(from, lines.size()));
        return tail.length() > 400 ? tail.substring(tail.length() - 400) : tail;
    }

    private static String systemChatOutput(String line) {
        String marker = "System chat:";
        int index = line.indexOf(marker);
        if (index < 0) {
            return null;
        }
        String output = line.substring(index + marker.length());
        return output.startsWith(" ") ? output.substring(1) : output;
    }

    /**
     * 提取聊天广播的正文：去掉时间戳/线程前缀以及离线/未签名聊天前的
     * {@code [Not Secure]} 标记，保留 {@code <玩家> 消息} 或 {@code [实体显示名] 消息} 结构。
     */
    private static String chatMessageOutput(String line) {
        String text = line.strip();
        int marker = text.lastIndexOf("]: ");
        if (marker >= 0) {
            text = text.substring(marker + 3).strip();
        }
        if (text.startsWith("System chat:")) {
            return null;
        }
        if (text.startsWith("[Not Secure] ")) {
            text = text.substring("[Not Secure] ".length());
        }
        if (text.startsWith("<") && text.indexOf("> ", 1) > 0) {
            return text;
        }
        if (text.startsWith("[") && text.indexOf("] ", 1) > 0) {
            return text;
        }
        return null;
    }

    private static String normalizeCommand(String command) {
        if (command == null) {
            throw new IllegalArgumentException("command must not be null");
        }
        String normalized = command.strip();
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1).strip();
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }
        if (normalized.indexOf('\n') >= 0 || normalized.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("command must be a single line");
        }
        return normalized;
    }

    @Override
    public MinecraftServerCommandOutput execute(String command) throws IOException {
        return execute(command, MinecraftServerCommandConsole.DEFAULT_COMMAND_TIMEOUT_MILLIS);
    }

    @Override
    public MinecraftServerCommandOutput execute(String command, long timeoutMillis) throws IOException {
        String normalized = normalizeCommand(command);
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("timeoutMillis must be positive");
        }
        return executeInternal(normalized, timeoutMillis, true);
    }

    private MinecraftServerCommandOutput executeInternal(String normalized, long timeoutMillis,
                                                          boolean requireRunning) throws IOException {
        return executeCommandsInternal(List.of(normalized), timeoutMillis, requireRunning, false, null);
    }

    @Override
    public MinecraftServerCommandOutput executeWithCompletionMarker(List<String> commands,
                                                                    long timeoutMillis) throws IOException {
        return executeWithMarkerInternal(normalizeCommands(commands), timeoutMillis, true, false);
    }

    @Override
    public MinecraftServerCommandOutput executeWithChatAndCompletionMarker(List<String> commands,
                                                                           long timeoutMillis) throws IOException {
        return executeWithMarkerInternal(normalizeCommands(commands), timeoutMillis, true, true);
    }

    private MinecraftServerCommandOutput executeWithMarkerInternal(List<String> normalizedCommands,
                                                                   long timeoutMillis,
                                                                   boolean requireRunning,
                                                                   boolean collectChat) throws IOException {
        if (normalizedCommands == null || normalizedCommands.isEmpty()) {
            throw new IllegalArgumentException("commands must not be empty");
        }
        String marker = COMMAND_MARKER_PREFIX
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        List<String> commandsWithMarker = new ArrayList<>(normalizedCommands);
        commandsWithMarker.add("scoreboard players list " + marker);
        MinecraftServerCommandOutput output = executeCommandsInternal(commandsWithMarker,
                timeoutMillis, requireRunning, collectChat, marker);
        return new MinecraftServerCommandOutput(String.join("\n", normalizedCommands),
                output.lines(), output.timedOut());
    }

    @Override
    public MinecraftServerCommandOutput executeWithChat(List<String> commands, long timeoutMillis)
            throws IOException {
        if (commands == null || commands.isEmpty()) {
            throw new IllegalArgumentException("commands must not be empty");
        }
        List<String> normalized = new ArrayList<>();
        for (String command : commands) {
            normalized.add(normalizeCommand(command));
        }
        return executeCommandsInternal(normalized, timeoutMillis, true, true, null);
    }

    private MinecraftServerCommandOutput executeCommandsInternal(List<String> normalizedCommands,
                                                                 long timeoutMillis,
                                                                 boolean requireRunning,
                                                                 boolean collectChat,
                                                                 String completionMarker) throws IOException {
        if (normalizedCommands == null || normalizedCommands.isEmpty()) {
            throw new IllegalArgumentException("commands must not be empty");
        }
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("timeoutMillis must be positive");
        }
        synchronized (commandLock) {
            awaitMirroredOutputQuiet();
            Process running;
            synchronized (lock) {
                running = process;
                if (running == null || !running.isAlive()) {
                    throw new IOException("Minecraft server is not running");
                }
                if (requireRunning && status != MinecraftServerStatus.RUNNING) {
                    throw new IOException("Minecraft server is not ready");
                }
            }
            CommandExchange exchange = new CommandExchange();
            exchange.collectChat = collectChat;
            exchange.completionMarker = completionMarker;
            synchronized (commandSignal) {
                activeCommand = exchange;
                exchange.lastOutputNanos = System.nanoTime();
            }
            try {
                synchronized (inputLock) {
                    OutputStream input = running.getOutputStream();
                    StringBuilder batch = new StringBuilder();
                    for (String command : normalizedCommands) {
                        batch.append(command).append('\n');
                    }
                    input.write(batch.toString().getBytes(StandardCharsets.UTF_8));
                    input.flush();
                }
                boolean timedOut = false;
                synchronized (commandSignal) {
                    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
                    long quietNanos = TimeUnit.MILLISECONDS.toNanos(completionMarker == null
                            ? COMMAND_OUTPUT_QUIET_MILLIS
                            : COMMAND_MARKER_FALLBACK_QUIET_MILLIS);
                    while (true) {
                        long now = System.nanoTime();
                        if (exchange.completionMarkerSeen) {
                            break;
                        }
                        if (exchange.serverExited) {
                            timedOut = exchange.lines.isEmpty();
                            break;
                        }
                        if (now >= deadline) {
                            timedOut = true;
                            break;
                        }
                        if (!exchange.lines.isEmpty()
                                && now - exchange.lastOutputNanos >= quietNanos) {
                            break;
                        }
                        long wakeAt = deadline;
                        if (!exchange.lines.isEmpty()) {
                            wakeAt = Math.min(wakeAt, exchange.lastOutputNanos + quietNanos);
                        }
                        long waitNanos = Math.max(1, wakeAt - now);
                        commandSignal.wait(TimeUnit.NANOSECONDS.toMillis(waitNanos),
                                (int) (waitNanos % 1_000_000));
                    }
                }
                return new MinecraftServerCommandOutput(
                        String.join("\n", normalizedCommands), exchange.lines, timedOut);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for Minecraft server command output",
                        exception);
            } finally {
                synchronized (commandSignal) {
                    if (activeCommand == exchange) {
                        activeCommand = null;
                    }
                }
            }
        }
    }

    @Override
    public void send(String command) throws IOException {
        String normalized = normalizeCommand(command);
        awaitServerReadyForSend();
        synchronized (commandLock) {
            Process running;
            synchronized (lock) {
                running = process;
                if (running == null || !running.isAlive() || stopRequested) {
                    throw new IOException("Minecraft server is not running");
                }
                if (status != MinecraftServerStatus.RUNNING) {
                    throw new IOException("Minecraft server is not ready");
                }
            }
            synchronized (inputLock) {
                OutputStream input = running.getOutputStream();
                input.write((normalized + "\n").getBytes(StandardCharsets.UTF_8));
                input.flush();
            }
            synchronized (commandSignal) {
                lastSendNanos = System.nanoTime();
                commandSignal.notifyAll();
            }
        }
    }

    private void awaitServerReadyForSend() throws IOException {
        synchronized (lock) {
            while (true) {
                Process running = process;
                if (running == null || !running.isAlive() || stopRequested) {
                    throw new IOException("Minecraft server is not running");
                }
                if (status == MinecraftServerStatus.RUNNING) {
                    return;
                }
                try {
                    lock.wait();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while waiting for Minecraft server to become ready",
                            exception);
                }
            }
        }
    }

    /** execute 开始前等待此前 send 镜像命令的文本反馈全部排空，避免误收为自身输出。 */
    private void awaitMirroredOutputQuiet() throws IOException {
        try {
            synchronized (commandSignal) {
                long maxWaitNanos = TimeUnit.MILLISECONDS.toNanos(
                        MinecraftServerCommandConsole.DEFAULT_COMMAND_TIMEOUT_MILLIS);
                long started = System.nanoTime();
                while (true) {
                    if (lastSendNanos == 0) {
                        return;
                    }
                    long now = System.nanoTime();
                    if (now - started >= maxWaitNanos) {
                        lastSendNanos = 0;
                        return;
                    }
                    long quietDeadline = Math.max(lastSendNanos, lastChatOutputNanos)
                            + TimeUnit.MILLISECONDS.toNanos(COMMAND_OUTPUT_QUIET_MILLIS);
                    long remaining = quietDeadline - now;
                    if (remaining <= 0) {
                        lastSendNanos = 0;
                        return;
                    }
                    remaining = Math.min(remaining, started + maxWaitNanos - now);
                    long waitNanos = Math.max(1, remaining);
                    commandSignal.wait(TimeUnit.NANOSECONDS.toMillis(waitNanos),
                            (int) (waitNanos % 1_000_000));
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for Minecraft server command output", exception);
        }
    }

    @Override
    public void stop() throws IOException {
        Process running;
        Thread monitor;
        synchronized (lock) {
            running = process;
            monitor = monitorThread;
            if (running == null) {
                status = MinecraftServerStatus.STOPPED;
                lock.notifyAll();
                return;
            }
            stopRequested = true;
            lock.notifyAll();
        }

        try {
            synchronized (inputLock) {
                OutputStream input = running.getOutputStream();
                input.write("stop\n".getBytes(StandardCharsets.US_ASCII));
                input.flush();
            }
        } catch (IOException ignored) {
            // 进程可能已退出；后面的等待和强制终止仍会完成收尾。
        }

        boolean exited = awaitExit(running, stopWaitMillis);
        if (!exited) {
            running.destroy();
            exited = awaitExit(running, killWaitMillis);
        }
        if (!exited) {
            running.destroyForcibly();
            exited = awaitExit(running, killWaitMillis);
        }
        if (!exited) {
            throw new IOException("Minecraft server did not exit after stop");
        }

        closeQuietly(running.getOutputStream());
        closeQuietly(running.getInputStream());
        closeQuietly(running.getErrorStream());
        if (monitor != null && monitor != Thread.currentThread()) {
            try {
                monitor.join(2_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (lock) {
            if (process == running) {
                process = null;
                monitorThread = null;
            }
            if (process == null) {
                status = MinecraftServerStatus.STOPPED;
            }
            lock.notifyAll();
        }
    }

    private static boolean awaitExit(Process running, long timeoutMillis) {
        try {
            return running.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        try {
            if (closeable != null) {
                closeable.close();
            }
        } catch (IOException ignored) {
        }
    }

    @Override
    public void cleanupGeneratedFiles() throws IOException {
        Path directory;
        synchronized (lock) {
            Process running = process;
            if (running != null && running.isAlive()) {
                throw new IOException("Cannot clean Minecraft server files while the server is still running");
            }
            directory = serverDirectory;
        }
        MinecraftServerFiles.deleteGeneratedFiles(directory);
    }

    @Override
    public MinecraftServerStatus status() {
        return status;
    }
}
