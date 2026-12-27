package io.github.bxwbb.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftServerProcessTest {
    @TempDir
    Path tempDir;

    @Test
    void startsMarksRunningStopsAndDeletesRuntimeFilesButKeepsJarEulaAndChecksum() throws Exception {
        installFakeServer();
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir.resolve("world"));
        Files.writeString(serverDir.resolve("world/level.dat"), "stale world", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.properties"), "stale config", StandardCharsets.UTF_8);

        FakeLauncher launcher = new FakeLauncher();
        CopyOnWriteArrayList<String> notices = new CopyOnWriteArrayList<>();
        MinecraftServerProcess server = new MinecraftServerProcess(notices::add, launcher, 2_000, 500);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());

        server.start(tempDir, settings());

        assertEquals(1, launcher.launches.get());
        assertEquals(serverDir, launcher.directory);
        assertEquals(List.of(javaExecutable(), "-jar", "server.jar", "nogui"), launcher.command);
        assertEquals(MinecraftServerStatus.STARTING, server.status());
        assertFalse(Files.exists(serverDir.resolve("world/level.dat")), "stale world must be removed before launch");
        assertFalse(Files.exists(serverDir.resolve("server.properties")),
                "stale server.properties must be removed before launch");

        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);

        Files.createDirectories(serverDir.resolve("world"));
        Files.writeString(serverDir.resolve("world/level.dat"), "new world", StandardCharsets.UTF_8);
        Files.createDirectories(serverDir.resolve("logs"));
        Files.writeString(serverDir.resolve("logs/latest.log"), "log", StandardCharsets.UTF_8);
        Files.createDirectories(serverDir.resolve("libraries/example"));
        Files.writeString(serverDir.resolve("libraries/example/lib.jar"), "lib", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.properties"), "online-mode=false", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.jar.part"), "partial", StandardCharsets.UTF_8);

        server.stop();
        server.cleanupGeneratedFiles();

        assertEquals(1, launcher.process.stopCommands.get());
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertTrue(notices.isEmpty(), notices.toString());
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.serverJar(tempDir)));
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.eulaFile(tempDir)));
        assertTrue(Files.isRegularFile(serverDir.resolve("server.jar.sha1")));
        assertFalse(Files.exists(serverDir.resolve("world")));
        assertFalse(Files.exists(serverDir.resolve("logs")));
        assertFalse(Files.exists(serverDir.resolve("libraries")));
        assertFalse(Files.exists(serverDir.resolve("server.properties")));
        assertFalse(Files.exists(serverDir.resolve("server.jar.part")));

        server.cleanupGeneratedFiles();
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.serverJar(tempDir)));
    }

    @Test
    void unexpectedExitBeforeReadyMarksStoppedAndReportsLastOutput() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        CopyOnWriteArrayList<String> notices = new CopyOnWriteArrayList<>();
        MinecraftServerProcess server = new MinecraftServerProcess(notices::add, launcher, 1_000, 200);

        server.start(tempDir, settings());
        launcher.process.writeLine("Preparing spawn area");
        launcher.process.exit(7);

        awaitStatus(server, MinecraftServerStatus.STOPPED);
        awaitCondition(() -> !notices.isEmpty());
        assertTrue(notices.getFirst().contains("exited before it was ready"), notices.toString());
        assertTrue(notices.getFirst().contains("exit code 7"), notices.toString());
        assertTrue(notices.getFirst().contains("Preparing spawn area"), notices.toString());
        assertTrue(server.status() == MinecraftServerStatus.STOPPED);
    }

    @Test
    void refusesToLaunchWithoutVerifiedServerEulaOrConfiguredJava() throws Exception {
        Files.createDirectories(MinecraftServerInstaller.serverDirectory(tempDir));
        Files.writeString(MinecraftServerInstaller.serverJar(tempDir), "jar", StandardCharsets.UTF_8);
        Files.writeString(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.jar.sha1"),
                "checksum", StandardCharsets.UTF_8);
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 100, 100);

        IOException noEula = assertThrows(IOException.class, () -> server.start(tempDir, settings()));
        assertTrue(noEula.getMessage().contains("EULA"), noEula.getMessage());
        assertEquals(0, launcher.launches.get());

        MinecraftServerInstaller.writeEula(tempDir, true);
        Files.delete(MinecraftServerInstaller.serverJar(tempDir));
        IOException missingJar = assertThrows(IOException.class, () -> server.start(tempDir, settings()));
        assertTrue(missingJar.getMessage().contains("not installed"), missingJar.getMessage());
        assertEquals(0, launcher.launches.get());

        installFakeServer();
        MinecraftServerSettings missingJava = settings().withJavaPath(
                tempDir.resolve("no-such-java").resolve("java.exe").toString());
        assertThrows(IOException.class, () -> server.start(tempDir, missingJava));
        assertEquals(0, launcher.launches.get());
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
    }

    @Test
    void fallsBackToDestroyWhenGracefulStopIsIgnored() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 50, 500);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);
        launcher.process.ignoreStop = true;

        Files.writeString(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties"),
                "generated", StandardCharsets.UTF_8);
        server.stop();
        server.cleanupGeneratedFiles();

        assertEquals(1, launcher.process.stopCommands.get());
        assertTrue(launcher.process.destroyed.get() > 0);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties")));
    }

    @Test
    void reportsStopFailureAndRefusesCleanupWhileProcessIsStillAlive() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 20, 20);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);
        launcher.process.ignoreStop = true;
        launcher.process.ignoreDestroy = true;
        launcher.process.ignoreForcible = true;
        Files.writeString(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties"),
                "generated", StandardCharsets.UTF_8);

        IOException stopError = assertThrows(IOException.class, server::stop);
        assertTrue(stopError.getMessage().contains("did not exit after stop"), stopError.getMessage());
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        IOException cleanupError = assertThrows(IOException.class, server::cleanupGeneratedFiles);
        assertTrue(cleanupError.getMessage().contains("still running"), cleanupError.getMessage());
        assertTrue(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties")));

        launcher.process.exit(0);
        awaitStatus(server, MinecraftServerStatus.STOPPED);
        server.cleanupGeneratedFiles();
        assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties")));
    }

    @Test
    void cleanupKeepsOnlyWhitelistedRootFilesAndDeletesNestedEntries() throws Exception {
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir.resolve("world/region"));
        Files.writeString(serverDir.resolve("server.jar"), "jar", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.jar.sha1"), "checksum", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("eula.txt"), "eula=true\n", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("world/region/r.0.0.mca"), "chunk", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("usercache.json"), "[]", StandardCharsets.UTF_8);

        MinecraftServerFiles.deleteGeneratedFiles(serverDir);

        assertEquals("jar", Files.readString(serverDir.resolve("server.jar"), StandardCharsets.UTF_8));
        assertEquals("checksum", Files.readString(serverDir.resolve("server.jar.sha1"), StandardCharsets.UTF_8));
        assertTrue(Files.readString(serverDir.resolve("eula.txt"), StandardCharsets.UTF_8).contains("eula=true"));
        assertFalse(Files.exists(serverDir.resolve("world")));
        assertFalse(Files.exists(serverDir.resolve("usercache.json")));
        MinecraftServerFiles.deleteGeneratedFiles(serverDir);

        assertTrue(MinecraftServerFiles.eulaAccepted(tempDir));
        MinecraftServerInstaller.writeEula(tempDir, false);
        assertFalse(MinecraftServerFiles.eulaAccepted(tempDir));
    }

    private void installFakeServer() throws IOException {
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir);
        Files.writeString(MinecraftServerInstaller.serverJar(tempDir), "fake jar", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.jar.sha1"), "checksum", StandardCharsets.UTF_8);
        MinecraftServerInstaller.writeEula(tempDir, true);
    }

    private static MinecraftServerSettings settings() {
        return new MinecraftServerSettings("127.0.0.1", 25565, javaExecutable(), "", true);
    }

    private static String javaExecutable() {
        String name = System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", name).toAbsolutePath().toString();
    }

    private static void awaitStatus(MinecraftServerProcess server, MinecraftServerStatus expected)
            throws InterruptedException {
        awaitCondition(() -> server.status() == expected);
        assertEquals(expected, server.status());
    }

    private static void awaitCondition(Check condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.asBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(condition.asBoolean(), "condition was not reached before timeout");
    }

    @FunctionalInterface
    private interface Check {
        boolean asBoolean();
    }

    private static final class FakeLauncher implements MinecraftServerProcess.ProcessLauncher {
        final AtomicInteger launches = new AtomicInteger();
        List<String> command;
        Path directory;
        FakeServerProcess process;

        @Override
        public Process start(List<String> command, Path workingDirectory) throws IOException {
            launches.incrementAndGet();
            this.command = List.copyOf(command);
            directory = workingDirectory;
            process = new FakeServerProcess();
            return process;
        }
    }

    private static final class FakeServerProcess extends Process {
        private final PipedOutputStream stdin = new PipedOutputStream();
        private final PipedInputStream stdinReader;
        private final PipedOutputStream stdout = new PipedOutputStream();
        private final PipedInputStream stdoutReader;
        private final CountDownLatch exited = new CountDownLatch(1);
        private final AtomicInteger code = new AtomicInteger(-1);
        final AtomicInteger stopCommands = new AtomicInteger();
        final AtomicInteger destroyed = new AtomicInteger();
        volatile boolean ignoreStop;
        volatile boolean ignoreDestroy;
        volatile boolean ignoreForcible;

        FakeServerProcess() throws IOException {
            stdinReader = new PipedInputStream(stdin);
            stdoutReader = new PipedInputStream(stdout);
            Thread reader = new Thread(this::readCommands, "fake-minecraft-stdin");
            reader.setDaemon(true);
            reader.start();
        }

        private void readCommands() {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stdinReader, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.strip().equals("stop")) {
                        stopCommands.incrementAndGet();
                        if (!ignoreStop) {
                            exit(0);
                        }
                    }
                }
            } catch (IOException ignored) {
            }
        }

        void sayReady() throws IOException {
            writeLine("Done (0.123s)! For help, type \"help\"");
        }

        void writeLine(String line) throws IOException {
            synchronized (stdout) {
                stdout.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                stdout.flush();
            }
        }

        void exit(int exitCode) {
            if (code.compareAndSet(-1, exitCode)) {
                try {
                    stdout.close();
                } catch (IOException ignored) {
                }
                exited.countDown();
            }
        }

        @Override
        public OutputStream getOutputStream() {
            return stdin;
        }

        @Override
        public InputStream getInputStream() {
            return stdoutReader;
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public int waitFor() throws InterruptedException {
            exited.await();
            return exitValue();
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return exited.await(timeout, unit);
        }

        @Override
        public int exitValue() {
            if (exited.getCount() > 0) {
                throw new IllegalThreadStateException("not exited");
            }
            return code.get();
        }

        @Override
        public void destroy() {
            destroyed.incrementAndGet();
            if (!ignoreDestroy) {
                exit(143);
            }
        }

        @Override
        public Process destroyForcibly() {
            if (!ignoreForcible) {
                exit(137);
            }
            return this;
        }

        @Override
        public boolean isAlive() {
            return exited.getCount() > 0;
        }

        @Override
        public long pid() {
            return 4242;
        }
    }
}
