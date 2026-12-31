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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
    void startsMarksRunningStopsAndCleansRuntimeFilesButKeepsInstallationAndServerProperties()
            throws Exception {
        installFakeServer();
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir.resolve("world"));
        Files.writeString(serverDir.resolve("world/level.dat"), "stale world", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.properties"),
                "# keep header\nmotd=Keep me\nonline-mode=true\nwhite-list=true\n"
                        + "enforce-whitelist=true\nserver-ip=0.0.0.0\nserver-port=12345\n",
                StandardCharsets.UTF_8);

        FakeLauncher launcher = new FakeLauncher();
        CopyOnWriteArrayList<String> notices = new CopyOnWriteArrayList<>();
        MinecraftServerProcess server = new MinecraftServerProcess(notices::add, launcher, 2_000, 500);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());

        server.start(tempDir, settings());

        assertEquals(1, launcher.launches.get());
        assertEquals(serverDir, launcher.directory);
        assertEquals(List.of(javaExecutable(), "-jar", "server.jar", "nogui"), launcher.command);
        assertEquals(MinecraftServerStatus.STARTING, server.status());
        assertTrue(launcher.propertiesAtLaunch.contains("server-ip=127.0.0.1"), launcher.propertiesAtLaunch);
        assertTrue(launcher.propertiesAtLaunch.contains("server-port=25565"), launcher.propertiesAtLaunch);
        assertTrue(launcher.propertiesAtLaunch.contains("motd=Keep me"), launcher.propertiesAtLaunch);
        assertTrue(launcher.propertiesAtLaunch.contains("online-mode=false"), launcher.propertiesAtLaunch);
        assertTrue(launcher.propertiesAtLaunch.contains("white-list=false"), launcher.propertiesAtLaunch);
        assertFalse(launcher.propertiesAtLaunch.contains("white-list=true"), launcher.propertiesAtLaunch);
        assertTrue(launcher.propertiesAtLaunch.contains("enforce-whitelist=false"), launcher.propertiesAtLaunch);
        assertFalse(launcher.propertiesAtLaunch.contains("enforce-whitelist=true"), launcher.propertiesAtLaunch);
        assertFalse(Files.exists(serverDir.resolve("world/level.dat")), "stale world must be removed before launch");
        String initialProperties = Files.readString(serverDir.resolve("server.properties"), StandardCharsets.UTF_8);
        assertTrue(initialProperties.contains("# keep header"), initialProperties);
        assertTrue(initialProperties.contains("motd=Keep me"), initialProperties);
        assertTrue(initialProperties.contains("online-mode=false"), initialProperties);
        assertFalse(initialProperties.contains("online-mode=true"), initialProperties);
        assertTrue(initialProperties.contains("white-list=false"), initialProperties);
        assertFalse(initialProperties.contains("white-list=true"), initialProperties);
        assertTrue(initialProperties.contains("enforce-whitelist=false"), initialProperties);
        assertFalse(initialProperties.contains("enforce-whitelist=true"), initialProperties);
        assertTrue(initialProperties.contains("server-ip=127.0.0.1"), initialProperties);
        assertTrue(initialProperties.contains("server-port=25565"), initialProperties);
        assertFalse(initialProperties.contains("server-ip=0.0.0.0"), initialProperties);
        assertFalse(initialProperties.contains("server-port=12345"), initialProperties);

        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);

        Files.createDirectories(serverDir.resolve("world"));
        Files.writeString(serverDir.resolve("world/level.dat"), "new world", StandardCharsets.UTF_8);
        Files.createDirectories(serverDir.resolve("logs"));
        Files.writeString(serverDir.resolve("logs/latest.log"), "log", StandardCharsets.UTF_8);
        Files.createDirectories(serverDir.resolve("libraries/example"));
        Files.writeString(serverDir.resolve("libraries/example/lib.jar"), "lib", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("usercache.json"), "[]", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.jar.part"), "partial", StandardCharsets.UTF_8);

        server.stop();
        server.cleanupGeneratedFiles();

        assertEquals(1, launcher.process.stopCommands.get());
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertTrue(notices.isEmpty(), notices.toString());
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.serverJar(tempDir)));
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.eulaFile(tempDir)));
        assertTrue(Files.isRegularFile(serverDir.resolve("server.jar.sha1")));
        assertTrue(Files.isRegularFile(serverDir.resolve("server.properties")));
        assertFalse(Files.exists(serverDir.resolve("world")));
        assertFalse(Files.exists(serverDir.resolve("logs")));
        assertFalse(Files.exists(serverDir.resolve("libraries")));
        assertFalse(Files.exists(serverDir.resolve("usercache.json")));
        assertFalse(Files.exists(serverDir.resolve("server.jar.part")));
        String finalProperties = Files.readString(serverDir.resolve("server.properties"), StandardCharsets.UTF_8);
        assertTrue(finalProperties.contains("# keep header"), finalProperties);
        assertTrue(finalProperties.contains("motd=Keep me"), finalProperties);
        assertTrue(finalProperties.contains("online-mode=false"), finalProperties);
        assertFalse(finalProperties.contains("online-mode=true"), finalProperties);
        assertTrue(finalProperties.contains("white-list=false"), finalProperties);
        assertFalse(finalProperties.contains("white-list=true"), finalProperties);
        assertTrue(finalProperties.contains("enforce-whitelist=false"), finalProperties);
        assertFalse(finalProperties.contains("enforce-whitelist=true"), finalProperties);
        assertTrue(finalProperties.contains("server-ip=127.0.0.1"), finalProperties);
        assertTrue(finalProperties.contains("server-port=25565"), finalProperties);

        server.cleanupGeneratedFiles();
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertTrue(Files.isRegularFile(MinecraftServerInstaller.serverJar(tempDir)));
    }

    @Test
    void startCopiesDataPackResourcesWithoutFunctionsBeforeLaunch() throws Exception {
        installFakeServer();
        Path pack = tempDir.resolve("pack");
        Files.createDirectories(pack.resolve("data/demo/enchantment"));
        Files.createDirectories(pack.resolve("data/demo/function"));
        Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1}}\n",
                StandardCharsets.UTF_8);
        Files.writeString(pack.resolve("data/demo/enchantment/vein_miner.json"), "{}",
                StandardCharsets.UTF_8);
        Files.writeString(pack.resolve("data/demo/function/main.mcfunction"), "say main\n",
                StandardCharsets.UTF_8);
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(
                ignored -> { }, launcher, 1_000, 200);
        server.setDataPackRoot(pack);

        server.start(tempDir, settings());

        Path copied = launcher.directory.resolve("world/datapacks/redtrace-pack");
        assertTrue(Files.isRegularFile(copied.resolve("pack.mcmeta")));
        assertTrue(Files.isRegularFile(
                copied.resolve("data/demo/enchantment/vein_miner.json")));
        assertFalse(Files.exists(copied.resolve("data/demo/function")));
        server.stop();
    }

    @Test
    void startsWithoutResetAndAddsJvmMemoryOptionsBeforeJar() throws Exception {
        installFakeServer();
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir.resolve("world"));
        Files.writeString(serverDir.resolve("world/level.dat"), "keep world",
                StandardCharsets.UTF_8);
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(
                ignored -> { }, launcher, 1_000, 200);

        server.start(tempDir, settings(), new MinecraftServerStartOptions(false, "512M", "2G"));

        assertEquals(List.of(javaExecutable(), "-Xms512M", "-Xmx2G",
                "-jar", "server.jar", "nogui"), launcher.command);
        assertEquals("keep world",
                Files.readString(serverDir.resolve("world/level.dat"), StandardCharsets.UTF_8),
                "mts -s 不应清空现有世界数据");
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);
        server.stop();
    }

    @Test
    void rejectsInvalidMemorySizes() {
        assertThrows(IllegalArgumentException.class,
                () -> new MinecraftServerStartOptions(false, "2GB", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new MinecraftServerStartOptions(false, "", "-1G"));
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
    void outputListenerReceivesRawConsoleLinesIncludingPlayerJoin() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 1_000, 200);
        CopyOnWriteArrayList<String> lines = new CopyOnWriteArrayList<>();
        server.setOutputListener(lines::add);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);

        launcher.process.writeLine("[12:34:56] [Server thread/INFO]: Steve joined the game");
        awaitCondition(() -> lines.stream().anyMatch(
                line -> line.contains("Steve joined the game")));

        assertTrue(lines.stream().anyMatch(line -> line.contains("Done (0.123s)!")),
                lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("Steve joined the game")),
                lines.toString());
        server.stop();
    }

    @Test
    void consoleCommandsReturnFeedbackAndAcceptOptionalLeadingSlash() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        server.start(tempDir, settings());
        assertThrows(IOException.class, () -> server.execute("tick freeze", 100),
                "commands must wait until the server is ready");
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);
        launcher.process.commandResponses.put("tick freeze", "The game is frozen");
        launcher.process.commandResponses.put("help", "Line one\nLine two");

        MinecraftServerCommandOutput output = server.execute("/tick freeze", 2_500);
        assertEquals("tick freeze", output.command());
        assertEquals(List.of("The game is frozen"), output.lines());
        assertEquals("The game is frozen", output.text());
        assertFalse(output.timedOut());
        assertTrue(output.hasOutput());

        MinecraftServerCommandOutput multiline = server.execute("help", 2_500);
        assertEquals("help", multiline.command());
        assertEquals(List.of("Line one", "Line two"), multiline.lines());
        assertEquals("Line one\nLine two", multiline.text());
        assertFalse(multiline.timedOut());
        server.stop();
    }

    @Test
    void completionMarkerReturnsWithoutWaitingForQuietAndHidesTheMarkerLine() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);
        launcher.process.commandResponses.put("help", "Line one\nLine two");

        MinecraftServerCommandOutput help = server.executeWithCompletionMarker(
                List.of("help"), 4_000);
        assertEquals(List.of("Line one", "Line two"), help.lines());
        assertFalse(help.timedOut());

        long started = System.nanoTime();
        MinecraftServerCommandOutput silent = server.executeWithCompletionMarker(
                List.of("silent"), 4_000);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(silent.lines().isEmpty(), silent.lines().toString());
        assertFalse(silent.timedOut(), "完成标记应让无文本反馈的命令立即结束");
        assertTrue(elapsedMillis < 1_000,
                "完成标记应避免等待 250ms 静默窗口或完整超时，实际 " + elapsedMillis + "ms");
        server.stop();
    }

    @Test
    void executeWithChatCollectsEntitySayLinesWithoutLeakingIntoOrdinaryExecute() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);

        String uuid = "00000005-0000-0006-0000-000700000008";
        String first = "execute as " + uuid + " run say rttype-a";
        String second = "execute as " + uuid + " run say rttype-b";
        launcher.process.chatResponses.put(first,
                "[Not Secure] [Pig] rttype-a");
        launcher.process.chatResponses.put(second,
                "[00:00:00] [Server thread/INFO]: [Not Secure] [Arrow] rttype-b");

        MinecraftServerCommandOutput output = server.executeWithChat(
                List.of(first, second), 2_000);
        assertEquals(List.of("[Pig] rttype-a", "[Arrow] rttype-b"), output.lines());
        assertFalse(output.timedOut());

        launcher.process.chatResponses.put("say ignored", "[Not Secure] [Pig] hidden");
        MinecraftServerCommandOutput ordinary = server.execute("say ignored", 200);
        assertTrue(ordinary.timedOut(), "ordinary execute must keep collecting only System chat feedback");
        assertFalse(ordinary.hasOutput());
        server.stop();
    }

    @Test
    void consoleCommandTimesOutWithoutFeedbackAndRejectsInvalidInput() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        server.start(tempDir, settings());
        launcher.process.sayReady();
        awaitStatus(server, MinecraftServerStatus.RUNNING);

        MinecraftServerCommandOutput empty = server.execute("save-all", 120);
        assertEquals("save-all", empty.command());
        assertTrue(empty.timedOut());
        assertFalse(empty.hasOutput());
        assertEquals("", empty.text());
        assertThrows(IllegalArgumentException.class, () -> server.execute("say hi\nstop", 100));
        assertThrows(IllegalArgumentException.class, () -> server.execute("   ", 100));
        assertThrows(IllegalArgumentException.class, () -> server.execute("tick freeze", 0));

        launcher.process.commandResponses.put("tick freeze", "The game is frozen");
        assertFalse(server.execute("tick freeze", 2_000).timedOut(),
                "a timed-out command must not poison the next exchange");
        server.stop();
    }

    @Test
    void sendsReadyCommandOnceServerReportsDone() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(
                ignored -> { }, "/tick freeze", launcher, 500, 200);
        server.start(tempDir, settings());
        awaitStatus(server, MinecraftServerStatus.STARTING);
        assertFalse(launcher.process.receivedCommands.contains("tick freeze"));
        launcher.process.commandResponses.put("tick freeze", "The game is frozen");

        launcher.process.sayReady();

        awaitStatus(server, MinecraftServerStatus.RUNNING);
        awaitCondition(() -> launcher.process.receivedCommands.contains("tick freeze"));
        assertEquals(1, launcher.process.receivedCommands.stream()
                .filter("tick freeze"::equals).count());
        server.stop();
    }

    @Test
    void sendsAllReadyCommandsInOrderBeforeBecomingRunning() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        CopyOnWriteArrayList<MinecraftServerCommandOutput> readyOutputs = new CopyOnWriteArrayList<>();
        server.setReadyOutputListener(readyOutputs::add);
        server.setReadyCommands(List.of(
                "/tick freeze",
                "gamerule keep_inventory true",
                "gamerule random_tick_speed 5"));
        server.start(tempDir, settings());
        launcher.process.commandResponses.put("tick freeze", "The game is frozen");
        launcher.process.commandResponses.put("gamerule keep_inventory true",
                "Gamerule keep_inventory is now set to: true");
        launcher.process.commandResponses.put("gamerule random_tick_speed 5",
                "Gamerule random_tick_speed is now set to: 5");
        awaitStatus(server, MinecraftServerStatus.STARTING);
        assertTrue(launcher.process.receivedCommands.isEmpty());

        launcher.process.sayReady();

        awaitStatus(server, MinecraftServerStatus.RUNNING);
        assertEquals(List.of(
                        "tick freeze",
                        "gamerule keep_inventory true",
                        "gamerule random_tick_speed 5"),
                launcher.process.receivedCommands.stream()
                        .filter(command -> !command.startsWith("scoreboard players list "
                                + MinecraftServerProcess.COMMAND_MARKER_PREFIX))
                        .toList());
        awaitCondition(() -> !readyOutputs.isEmpty());
        MinecraftServerCommandOutput readyOutput = readyOutputs.getFirst();
        assertEquals(List.of(
                "The game is frozen",
                "Gamerule keep_inventory is now set to: true",
                "Gamerule random_tick_speed is now set to: 5"), readyOutput.lines());
        assertFalse(readyOutput.timedOut());
        server.stop();
    }

    @Test
    void sendWaitsForReadinessAndDoesNotLeakFeedbackIntoLaterExecute() throws Exception {
        installFakeServer();
        FakeLauncher launcher = new FakeLauncher();
        MinecraftServerProcess server = new MinecraftServerProcess(ignored -> { }, launcher, 500, 200);
        server.start(tempDir, settings());
        launcher.process.commandResponses.put("scoreboard objectives add pts dummy", "Added new objective");
        launcher.process.commandResponses.put("tick freeze", "The game is frozen");

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> sent = executor.submit(() -> {
                server.send("scoreboard objectives add pts dummy");
                return null;
            });
            Thread.sleep(50);
            assertFalse(sent.isDone(), "send must wait until the server is running");
            assertFalse(launcher.process.receivedCommands.contains("scoreboard objectives add pts dummy"));

            launcher.process.sayReady();
            awaitStatus(server, MinecraftServerStatus.RUNNING);
            sent.get(2, TimeUnit.SECONDS);
            awaitCondition(() -> launcher.process.receivedCommands.contains(
                    "scoreboard objectives add pts dummy"));

            MinecraftServerCommandOutput output = server.execute("tick freeze", 3_000);
            assertEquals(List.of("The game is frozen"), output.lines());
            assertFalse(output.timedOut());
        } finally {
            executor.shutdownNow();
            server.stop();
        }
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

        Files.writeString(MinecraftServerInstaller.serverDirectory(tempDir).resolve("usercache.json"),
                "[]", StandardCharsets.UTF_8);
        server.stop();
        server.cleanupGeneratedFiles();

        assertEquals(1, launcher.process.stopCommands.get());
        assertTrue(launcher.process.destroyed.get() > 0);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("usercache.json")));
        assertTrue(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.properties")));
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
        Files.writeString(MinecraftServerInstaller.serverDirectory(tempDir).resolve("usercache.json"),
                "[]", StandardCharsets.UTF_8);

        IOException stopError = assertThrows(IOException.class, server::stop);
        assertTrue(stopError.getMessage().contains("did not exit after stop"), stopError.getMessage());
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        IOException cleanupError = assertThrows(IOException.class, server::cleanupGeneratedFiles);
        assertTrue(cleanupError.getMessage().contains("still running"), cleanupError.getMessage());
        assertTrue(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("usercache.json")));

        launcher.process.exit(0);
        awaitStatus(server, MinecraftServerStatus.STOPPED);
        server.cleanupGeneratedFiles();
        assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("usercache.json")));
    }

    @Test
    void writesIpPortAndForcedOfflineModeIntoExistingAndNewServerProperties() throws Exception {
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir);
        Path properties = serverDir.resolve("server.properties");
        Files.writeString(properties,
                "# keep this comment\n"
                        + "motd=Keep me\n"
                        + "online-mode=true\n"
                        + "white-list=true\n"
                        + "enforce-whitelist=true\n"
                        + "server-port=12345\n"
                        + "SERVER-IP=0.0.0.0\n"
                        + "server-port=23456\n",
                StandardCharsets.UTF_8);
        MinecraftServerSettings configured = settings().withIp("10.0.0.5").withPort(25566);

        MinecraftServerFiles.writeServerProperties(tempDir, configured);

        String updated = Files.readString(properties, StandardCharsets.UTF_8);
        assertTrue(updated.contains("# keep this comment"), updated);
        assertTrue(updated.contains("motd=Keep me"), updated);
        assertTrue(updated.contains("online-mode=false"), updated);
        assertFalse(updated.contains("online-mode=true"), updated);
        assertTrue(updated.contains("white-list=false"), updated);
        assertFalse(updated.contains("white-list=true"), updated);
        assertTrue(updated.contains("enforce-whitelist=false"), updated);
        assertFalse(updated.contains("enforce-whitelist=true"), updated);
        assertTrue(updated.contains("server-ip=10.0.0.5"), updated);
        assertEquals(2, updated.lines().filter(line -> line.equals("server-port=25566")).count(), updated);
        assertFalse(updated.contains("server-ip=0.0.0.0"), updated);
        assertFalse(updated.contains("server-port=12345"), updated);
        assertFalse(updated.contains("server-port=23456"), updated);

        Files.delete(properties);
        MinecraftServerFiles.writeServerProperties(tempDir, settings().withIp("192.168.1.20").withPort(25567));

        String created = Files.readString(properties, StandardCharsets.UTF_8);
        assertTrue(created.contains("server-ip=192.168.1.20"), created);
        assertTrue(created.contains("server-port=25567"), created);
        assertTrue(created.contains("online-mode=false"), created);
        assertTrue(created.contains("white-list=false"), created);
        assertTrue(created.contains("enforce-whitelist=false"), created);
    }

    @Test
    void cleanupKeepsOnlyWhitelistedRootFilesAndDeletesNestedEntries() throws Exception {
        Path serverDir = MinecraftServerInstaller.serverDirectory(tempDir);
        Files.createDirectories(serverDir.resolve("world/region"));
        Files.writeString(serverDir.resolve("server.jar"), "jar", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.jar.sha1"), "checksum", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("eula.txt"), "eula=true\n", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("server.properties"), "motd=Keep me\nonline-mode=false\n",
                StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("world/region/r.0.0.mca"), "chunk", StandardCharsets.UTF_8);
        Files.writeString(serverDir.resolve("usercache.json"), "[]", StandardCharsets.UTF_8);

        MinecraftServerFiles.deleteGeneratedFiles(serverDir);

        assertEquals("jar", Files.readString(serverDir.resolve("server.jar"), StandardCharsets.UTF_8));
        assertEquals("checksum", Files.readString(serverDir.resolve("server.jar.sha1"), StandardCharsets.UTF_8));
        assertTrue(Files.readString(serverDir.resolve("eula.txt"), StandardCharsets.UTF_8).contains("eula=true"));
        String properties = Files.readString(serverDir.resolve("server.properties"), StandardCharsets.UTF_8);
        assertTrue(properties.contains("motd=Keep me"), properties);
        assertTrue(properties.contains("online-mode=false"), properties);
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
        String propertiesAtLaunch = "";
        FakeServerProcess process;

        @Override
        public Process start(List<String> command, Path workingDirectory) throws IOException {
            launches.incrementAndGet();
            this.command = List.copyOf(command);
            directory = workingDirectory;
            Path properties = workingDirectory.resolve("server.properties");
            if (Files.isRegularFile(properties)) {
                propertiesAtLaunch = Files.readString(properties, StandardCharsets.UTF_8);
            }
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
        final Map<String, String> commandResponses = new ConcurrentHashMap<>();
        final Map<String, String> chatResponses = new ConcurrentHashMap<>();
        final CopyOnWriteArrayList<String> receivedCommands = new CopyOnWriteArrayList<>();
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
                    String stripped = line.strip();
                    receivedCommands.add(stripped);
                    if (stripped.equals("stop")) {
                        stopCommands.incrementAndGet();
                        if (!ignoreStop) {
                            exit(0);
                        }
                        continue;
                    }
                    if (stripped.startsWith("scoreboard players list "
                            + MinecraftServerProcess.COMMAND_MARKER_PREFIX)) {
                        String holder = stripped.substring("scoreboard players list ".length());
                        writeLine("[00:00:00] [Server thread/INFO]: System chat: "
                                + holder + " has no scores to show");
                        continue;
                    }
                    String response = commandResponses.get(stripped);
                    if (response != null) {
                        for (String responseLine : response.split("\n", -1)) {
                            writeLine("[00:00:00] [Server thread/INFO]: System chat: " + responseLine);
                        }
                    }
                    String chat = chatResponses.get(stripped);
                    if (chat != null) {
                        String prefix = chat.startsWith("[00:00:00]") ? "" : "[00:00:00] [Server thread/INFO]: ";
                        for (String chatLine : chat.split("\n", -1)) {
                            writeLine(prefix + chatLine);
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
