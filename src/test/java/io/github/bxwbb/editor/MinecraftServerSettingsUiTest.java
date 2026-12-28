package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftServerInstaller;
import io.github.bxwbb.server.MinecraftServerSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftServerSettingsUiTest {
    @TempDir
    Path tempDir;

    private static void type(EmacsSession session, String text) {
        for (int i = 0; i < text.length(); i++) session.handleKey(KeyEvent.character(text.charAt(i)));
    }

    private static void enter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void replaceMinibuffer(EmacsSession session, String text) {
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
        type(session, text);
    }

    private EmacsSession setUp() throws IOException {
        Files.writeString(tempDir.resolve("RedTrace.ini"),
                "# config\nlanguage=en_us\ncustom=keep\n", StandardCharsets.UTF_8);
        EditorLocalization.initialize(tempDir, java.util.Locale.US);
        EmacsSession session = new EmacsSession(StartMenus.create(StartMenus.SERVER));
        session.resize(40, 120);
        return session;
    }

    @Test
    void serverSettingsScreenEditsPersistIpPortJavaProxyAndEula() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EmacsSession session = setUp();
            ChoiceMenu menu = session.buffer().menu();
            assertEquals(StartMenus.SERVER, menu.id());
            assertEquals(List.of("server-ip", "server-port", "server-java", "server-proxy",
                            "server-client-dir", "server-eula", "server-download", "back"),
                    menu.items().stream().map(ChoiceMenu.Item::id).toList());
            assertEquals("Server IP: 127.0.0.1", menu.items().get(0).label());
            assertEquals("Port: 25565", menu.items().get(1).label());
            assertEquals("Client directory: " + tempDir.resolve("minecraft-client")
                    .toAbsolutePath().normalize(), menu.items().get(4).label());
            assertEquals("EULA: not accepted", menu.items().get(5).label());

            enter(session);
            assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
            assertEquals("Server IP: ", session.prompt());
            assertEquals("127.0.0.1", session.minibuffer());
            replaceMinibuffer(session, "192.168.1.50");
            enter(session);
            assertEquals("server-ip", session.buffer().menu().selected().id());
            assertEquals("Server IP: 192.168.1.50", session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            enter(session);
            assertEquals("Server port (1-65535): ", session.prompt());
            assertEquals("25565", session.minibuffer());
            replaceMinibuffer(session, "25566");
            enter(session);
            assertEquals("Port: 25566", session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            enter(session);
            assertEquals("Java 25 executable path (empty = auto-detect): ", session.prompt());
            replaceMinibuffer(session, "C:\\Java25\\bin\\java.exe");
            enter(session);
            assertEquals("Java 25 path: C:\\Java25\\bin\\java.exe",
                    session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            enter(session);
            assertEquals("Download proxy (http://host:port or socks5://host:port, empty = direct): ",
                    session.prompt());
            replaceMinibuffer(session, "127.0.0.1:7890");
            enter(session);
            assertEquals("Download proxy: http://127.0.0.1:7890",
                    session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            enter(session);
            assertEquals("Minecraft client directory (empty = default beside the JAR): ",
                    session.prompt());
            replaceMinibuffer(session, "client-cache");
            enter(session);
            assertEquals("Client directory: " + tempDir.resolve("client-cache")
                    .toAbsolutePath().normalize(), session.buffer().menu().selected().label());

            session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
            enter(session);
            assertTrue(session.prompt().startsWith("Accept Minecraft EULA? Type yes or no"));
            type(session, "yes");
            enter(session);
            assertEquals("EULA: accepted", session.buffer().menu().selected().label());

            MinecraftServerSettings saved = MinecraftServerSettings.load(tempDir);
            assertEquals("192.168.1.50", saved.ip());
            assertEquals(25566, saved.port());
            assertEquals("C:\\Java25\\bin\\java.exe", saved.javaPath());
            assertEquals("http://127.0.0.1:7890", saved.proxy());
            assertEquals("client-cache", saved.clientDirectory());
            assertTrue(saved.eulaAccepted());
            String eula = Files.readString(MinecraftServerInstaller.eulaFile(tempDir), StandardCharsets.UTF_8);
            assertTrue(eula.contains("eula=true"));
            assertTrue(eula.contains("https://aka.ms/MinecraftEULA"));
            String config = Files.readString(tempDir.resolve("RedTrace.ini"), StandardCharsets.UTF_8);
            assertTrue(config.contains("language=en_us"));
            assertTrue(config.contains("custom=keep"));
            assertTrue(config.contains("mc_server_proxy=http://127.0.0.1:7890"));
            assertTrue(config.contains("mc_client_dir=client-cache"));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void invalidPortProxyAndEulaInputAreRejectedWithoutSilentChanges() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EmacsSession session = setUp();
            ChoiceMenu menu = session.buffer().menu();
            menu.select(1);
            session.selectedWindow().lineIndex = 1;
            enter(session);
            replaceMinibuffer(session, "70000");
            enter(session);
            assertEquals("Invalid port: use 1..65535", session.message());
            assertEquals(25565, MinecraftServerSettings.load(tempDir).port());

            menu.select(3);
            session.selectedWindow().lineIndex = 3;
            enter(session);
            replaceMinibuffer(session, "ftp://127.0.0.1:21");
            enter(session);
            assertTrue(session.message().startsWith("Invalid proxy:"), session.message());
            assertEquals("", MinecraftServerSettings.load(tempDir).proxy());

            Files.writeString(tempDir.resolve("not-a-dir"), "not a directory", StandardCharsets.UTF_8);
            menu.select(4);
            session.selectedWindow().lineIndex = 4;
            enter(session);
            assertEquals("Minecraft client directory (empty = default beside the JAR): ",
                    session.prompt());
            replaceMinibuffer(session, "not-a-dir");
            enter(session);
            assertEquals("Invalid client directory: not-a-dir", session.message());
            assertEquals("", MinecraftServerSettings.load(tempDir).clientDirectory());

            menu.select(5);
            session.selectedWindow().lineIndex = 5;
            enter(session);
            type(session, "maybe");
            enter(session);
            assertEquals("Please type yes or no", session.message());
            assertFalse(MinecraftServerSettings.load(tempDir).eulaAccepted());
            assertFalse(Files.exists(MinecraftServerInstaller.eulaFile(tempDir)));
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void downloadRequiresExplicitEulaAcceptance() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EmacsSession session = setUp();
            ChoiceMenu menu = session.buffer().menu();
            menu.select(6);
            session.selectedWindow().lineIndex = 6;
            enter(session);
            assertEquals("Accept the Minecraft EULA in server settings before downloading", session.message());
            assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.jar")));
        } finally {
            EditorLocalization.restore(previous);
        }
    }
}
