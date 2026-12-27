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
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 为一次调试会话运行 Minecraft 服务端：启动后异步读取日志识别 "Done ..."，
 * 停止时先请求游戏内核按正常流程保存并退出，再强制终止，最后清理运行文件。
 */
public final class MinecraftServerProcess implements MinecraftServerLifecycle {
    private static final long DEFAULT_STOP_WAIT_MILLIS = 20_000;
    private static final long DEFAULT_KILL_WAIT_MILLIS = 5_000;
    private static final Pattern READY_LINE = Pattern.compile(
            "Done\\s*\\([^)]*\\)!\\s*For help", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-?]*[ -/]*[@-~]");
    private static final int RECENT_OUTPUT_LINES = 12;

    @FunctionalInterface
    interface ProcessLauncher {
        Process start(List<String> command, Path workingDirectory) throws IOException;
    }

    private final Consumer<String> noticeSink;
    private final ProcessLauncher launcher;
    private final long stopWaitMillis;
    private final long killWaitMillis;
    private final Object lock = new Object();
    private final ArrayDeque<String> recentOutput = new ArrayDeque<>();

    private Process process;
    private Thread monitorThread;
    private Path serverDirectory;
    private volatile MinecraftServerStatus status = MinecraftServerStatus.STOPPED;
    private volatile boolean stopRequested;
    private boolean ready;

    public MinecraftServerProcess(Consumer<String> noticeSink) {
        this(noticeSink, MinecraftServerProcess::launch, DEFAULT_STOP_WAIT_MILLIS, DEFAULT_KILL_WAIT_MILLIS);
    }

    MinecraftServerProcess(Consumer<String> noticeSink, ProcessLauncher launcher,
                           long stopWaitMillis, long killWaitMillis) {
        this.noticeSink = noticeSink == null ? ignored -> { } : noticeSink;
        this.launcher = Objects.requireNonNull(launcher, "launcher");
        this.stopWaitMillis = Math.max(0, stopWaitMillis);
        this.killWaitMillis = Math.max(0, killWaitMillis);
    }

    private static Process launch(List<String> command, Path directory) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(directory.toFile());
        builder.redirectErrorStream(true);
        return builder.start();
    }

    @Override
    public void start(Path applicationDir, MinecraftServerSettings settings) throws IOException {
        Objects.requireNonNull(settings, "settings");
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
        List<String> command = List.of(javaExecutable, "-jar", MinecraftServerFiles.SERVER_JAR, "nogui");

        synchronized (lock) {
            if (process != null && process.isAlive()) {
                throw new IOException("Minecraft server is already running");
            }
            serverDirectory = directory;
            MinecraftServerFiles.deleteGeneratedFiles(directory);
            MinecraftServerFiles.writeServerProperties(applicationDir, settings);
            recentOutput.clear();
            stopRequested = false;
            ready = false;
            status = MinecraftServerStatus.STARTING;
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
                synchronized (lock) {
                    if (!cleaned.isEmpty()) {
                        recentOutput.addLast(cleaned.length() > 300 ? cleaned.substring(0, 300) : cleaned);
                        while (recentOutput.size() > RECENT_OUTPUT_LINES) {
                            recentOutput.removeFirst();
                        }
                    }
                    if (!ready && !stopRequested && READY_LINE.matcher(cleaned).find()) {
                        ready = true;
                        status = MinecraftServerStatus.RUNNING;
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
            if (process != running) {
                return;
            }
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
        if (notice != null) {
            try {
                noticeSink.accept(notice);
            } catch (RuntimeException ignored) {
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

    @Override
    public void stop() throws IOException {
        Process running;
        Thread monitor;
        synchronized (lock) {
            running = process;
            monitor = monitorThread;
            if (running == null) {
                status = MinecraftServerStatus.STOPPED;
                return;
            }
            stopRequested = true;
        }

        try {
            OutputStream input = running.getOutputStream();
            input.write("stop\n".getBytes(StandardCharsets.US_ASCII));
            input.flush();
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
