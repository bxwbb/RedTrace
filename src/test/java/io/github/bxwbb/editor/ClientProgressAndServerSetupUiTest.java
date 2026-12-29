package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftClientLaunch;
import io.github.bxwbb.server.MinecraftClientLauncher;
import io.github.bxwbb.server.MinecraftClientProgress;
import io.github.bxwbb.server.MinecraftServerDownloadTask;
import io.github.bxwbb.server.MinecraftServerFiles;
import io.github.bxwbb.server.MinecraftServerInstaller;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.ProxyConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientProgressAndServerSetupUiTest {

    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void invokeExtended(EmacsSession session, String input) {
        session.handleKey(KeyEvent.meta('x'));
        type(session, input);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition,
                                  String description) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.tickMinecraftServer();
            session.tickMinecraftClientProgress();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.tickMinecraftServer();
        session.tickMinecraftClientProgress();
        throw new AssertionError("Timed out waiting for " + description
                + "; message=" + session.message());
    }

    @Test
    void clientPreparationProgressShowsDownloadPercentAndClearsAtOutcome() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        Path file = write("pack/data/demo/function/main.mcfunction", "say hi\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        CountDownLatch progressSent = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        session.setMinecraftClientLauncher(new MinecraftClientLauncher() {
            @Override
            public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings,
                                                String language) {
                throw new AssertionError("应调用带进度的启动入口");
            }

            @Override
            public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings,
                                                String language,
                                                Consumer<MinecraftClientProgress> progress)
                    throws IOException {
                progress.accept(new MinecraftClientProgress(
                        MinecraftClientProgress.Stage.PREPARING, 0, 0, 0, 0));
                progress.accept(new MinecraftClientProgress(
                        MinecraftClientProgress.Stage.CHECKING, 0, 0, 0, 0));
                progress.accept(new MinecraftClientProgress(
                        MinecraftClientProgress.Stage.DOWNLOADING, 3, 10,
                        5L * 1024 * 1024, 10L * 1024 * 1024));
                progressSent.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", exception);
                }
                return new MinecraftClientLaunch(playerName, 4242L, "127.0.0.1:25565",
                        tempDir.resolve("client.log"));
            }
        });
        try {
            invokeExtended(session, "mts -s");
            assertEquals("Manual Minecraft server started", session.message());
            invokeExtended(session, "mts -j \"BXWBB\"");
            assertTrue(progressSent.await(5, TimeUnit.SECONDS));

            session.tickMinecraftClientProgress();
            assertEquals(EditorLocalization.t("Minecraft client %s: %s", "BXWBB",
                    EditorLocalization.t(
                            "downloading... %d%% (%d / %d MB, %d / %d files)",
                            50, 5L, 10L, 3, 10)), session.message());
            assertTrue(session.message().contains("50%"), session.message());

            release.countDown();
            pumpUntil(session, () -> session.message().equals(
                            "Started Minecraft client BXWBB (pid=4242), joining 127.0.0.1:25565"),
                    "Minecraft client start outcome");
            String finalMessage = session.message();
            session.tickMinecraftClientProgress();
            assertEquals(finalMessage, session.message(),
                    "启动完成后进度消息不应覆盖最终结果");
        } finally {
            release.countDown();
            session.close();
        }
    }

    @Test
    void missingServerPromptsEulaThenDownloadsAndResumesManualStart() throws Exception {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path appDir = Files.createDirectories(tempDir.resolve("app"));
            EditorLocalization.initialize(appDir, Locale.US);
            Path file = write("pack/data/demo/function/main.mcfunction", "say hi\n");
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            session.resize(24, 100);
            FakeServerDownloadTask download = new FakeServerDownloadTask();
            session.setServerDownloadFactory((directory, proxy) -> download);
            try {
                invokeExtended(session, "mts -s");
                assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
                assertTrue(session.prompt().contains("Minecraft server is not installed"),
                        session.prompt());
                assertTrue(session.prompt().contains(MinecraftServerInstaller.EULA_URL),
                        session.prompt());
                assertEquals(1, session.windowCount());
                assertFalse(download.started, "确认 EULA 前不应开始下载");

                type(session, "yes");
                session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
                assertTrue(download.started);
                assertTrue(MinecraftServerFiles.eulaAccepted(appDir));
                assertTrue(MinecraftServerSettings.load(appDir).eulaAccepted());
                assertTrue(Files.readString(MinecraftServerInstaller.eulaFile(appDir),
                        StandardCharsets.UTF_8).contains("eula=true"));
                assertTrue(session.message().startsWith("Resolving Minecraft 26.3 server metadata"),
                        session.message());

                FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
                server.readyOnStart = true;
                session.setMinecraftServerLifecycle(server);
                download.state = MinecraftServerDownloadTask.State.DONE;
                session.tickServerDownload();

                assertEquals(1, server.startCalls, "下载完成后应自动继续启动手动服务端");
                assertEquals("Manual Minecraft server started", session.message());
                assertTrue(server.readyCommands.contains("/tick freeze"));
            } finally {
                session.close();
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void decliningEulaCancelsThePendingStartWithoutDownloading() throws Exception {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path appDir = Files.createDirectories(tempDir.resolve("declined-app"));
            EditorLocalization.initialize(appDir, Locale.US);
            Path file = write("pack/data/demo/function/main.mcfunction", "say hi\n");
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            session.resize(24, 100);
            FakeServerDownloadTask download = new FakeServerDownloadTask();
            session.setServerDownloadFactory((directory, proxy) -> download);
            try {
                invokeExtended(session, "mts -s");
                assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
                type(session, "no");
                session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));

                assertFalse(download.started);
                assertFalse(MinecraftServerFiles.eulaAccepted(appDir));
                assertFalse(MinecraftServerSettings.load(appDir).eulaAccepted());
                assertEquals(EditorLocalization.t(
                                "Minecraft EULA declined; the requested operation was cancelled"),
                        session.message());
                assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            } finally {
                session.close();
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void acceptedEulaButMissingServerStartsDownloadingWithoutPromptingAgain() throws Exception {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path appDir = Files.createDirectories(tempDir.resolve("accepted-app"));
            EditorLocalization.initialize(appDir, Locale.US);
            MinecraftServerSettings.defaults().withEula(true).save(appDir);
            Path file = write("pack/data/demo/function/main.mcfunction", "say hi\n");
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            session.resize(24, 100);
            FakeServerDownloadTask download = new FakeServerDownloadTask();
            session.setServerDownloadFactory((directory, proxy) -> download);
            try {
                invokeExtended(session, "mts -s");
                assertEquals(EmacsSession.InputMode.NORMAL, session.mode(),
                        "已同意 EULA 时不应再次弹出确认");
                assertTrue(download.started);

                FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
                server.readyOnStart = true;
                session.setMinecraftServerLifecycle(server);
                download.state = MinecraftServerDownloadTask.State.DONE;
                session.tickServerDownload();
                assertEquals(1, server.startCalls);
                assertEquals("Manual Minecraft server started", session.message());
            } finally {
                session.close();
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void debugRunWithoutServerPromptsBeforeCreatingADebugSession() throws Exception {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            Path appDir = Files.createDirectories(tempDir.resolve("debug-app"));
            EditorLocalization.initialize(appDir, Locale.US);
            Path file = write("pack/data/demo/function/main.mcfunction", "say hi\n");
            EmacsSession session = new EmacsSession(EditorBuffer.open(file));
            session.resize(24, 100);
            try {
                press(session, 'c', 'd');
                assertTrue(session.isDebugMode());
                press(session, 'c', 'r');

                assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
                assertTrue(session.prompt().contains("Minecraft server is not installed"),
                        session.prompt());
                assertNull(session.debugSession());
                assertEquals(1, session.windowCount(), "等待 EULA 确认时不应先创建调试输出窗口");
            } finally {
                press(session, 'c', 'g');
                session.close();
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    private static final class FakeServerDownloadTask extends MinecraftServerDownloadTask {
        volatile State state = State.RESOLVING;
        volatile long received;
        volatile long total;
        volatile String error = "";
        volatile String sha1 = "test-sha1";
        volatile boolean started;

        FakeServerDownloadTask() {
            super(Path.of("."), ProxyConfig.parse(""));
        }

        @Override
        public void start() {
            started = true;
        }

        @Override
        public State state() {
            return state;
        }

        @Override
        public long received() {
            return received;
        }

        @Override
        public long total() {
            return total;
        }

        @Override
        public String error() {
            return error;
        }

        @Override
        public String sha1() {
            return sha1;
        }

        @Override
        public boolean active() {
            return state == State.RESOLVING || state == State.DOWNLOADING;
        }
    }
}
