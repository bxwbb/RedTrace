package io.github.bxwbb.server;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftClientProcessLauncherTest {
    @TempDir
    Path tempDir;

    private static NbtCompound metadata() {
        return (NbtCompound) SnbtParser.parse("""
                {
                  "mainClass": "net.minecraft.client.main.Main",
                  "type": "release",
                  "assetIndex": {"id": "34"},
                  "libraries": [
                    {"name": "allowed", "downloads": {"artifact": {
                      "path": "a/allowed.jar", "url": "https://example.invalid/a", "sha1": "a", "size": 1}}},
                    {"name": "windows-only", "rules": [{"action": "allow", "os": {"name": "windows"}}],
                     "downloads": {"artifact": {
                      "path": "d/win.jar", "url": "https://example.invalid/d", "sha1": "d", "size": 1}}},
                    {"name": "osx-only", "rules": [{"action": "allow", "os": {"name": "osx"}}],
                     "downloads": {"artifact": {
                      "path": "b/osx.jar", "url": "https://example.invalid/b", "sha1": "b", "size": 1}}},
                    {"name": "x86-only", "rules": [{"action": "allow", "os": {"name": "windows", "arch": "x86"}}],
                     "downloads": {"artifact": {
                      "path": "c/x86.jar", "url": "https://example.invalid/c", "sha1": "c", "size": 1}}},
                    {"name": "linux-only", "rules": [{"action": "allow", "os": {"name": "linux"}}],
                     "downloads": {"artifact": {
                      "path": "e/linux.jar", "url": "https://example.invalid/e", "sha1": "e", "size": 1}}}
                  ],
                  "arguments": {
                    "game": [
                      "--username", "${auth_player_name}",
                      "--version", "${version_name}",
                      "--gameDir", "${game_directory}",
                      "--assetsDir", "${assets_root}",
                      "--assetIndex", "${assets_index_name}",
                      "--uuid", "${auth_uuid}",
                      "--accessToken", "${auth_access_token}",
                      "--clientId", "${clientid}",
                      "--xuid", "${auth_xuid}",
                      "--versionType", "${version_type}",
                      {"rules": [{"action": "allow", "features": {"has_quick_plays_support": true}}],
                       "value": ["--quickPlayPath", "${quickPlayPath}"]},
                      {"rules": [{"action": "allow", "features": {"is_quick_play_multiplayer": true}}],
                       "value": ["--quickPlayMultiplayer", "${quickPlayMultiplayer}"]}
                    ],
                    "jvm": [
                      "-Djava.library.path=${natives_directory}/java",
                      "-Dminecraft.launcher.brand=${launcher_name}",
                      {"rules": [{"action": "allow", "os": {"name": "windows"}}],
                       "value": ["-Dwindows=true", "-Dsecond=yes"]},
                      {"rules": [{"action": "allow", "os": {"name": "linux"}}], "value": ["-Dlinux=true"]},
                      {"rules": [{"action": "allow", "os": {"name": "windows", "arch": "x86"}}],
                       "value": ["-Dx86=true"]},
                      "-cp", "${classpath}"
                    ]
                  }
                }
                """);
    }

    @Test
    void buildsAnOfflineLaunchCommandWithQuickPlayAndOnlyAllowedLibraries() throws IOException {
        Path minecraftDir = tempDir.resolve(".minecraft");
        Path gameDir = tempDir.resolve("game");
        Path nativesDir = tempDir.resolve("natives");
        List<String> command = MinecraftClientProcessLauncher.buildCommand(metadata(), minecraftDir,
                "26.3", gameDir, nativesDir, "java", "BXWBB", "127.0.0.1:25565",
                new MinecraftClientInstaller.RuleEnvironment("windows", "x86_64"));

        assertEquals("java", command.getFirst());
        assertTrue(command.contains("-Xmx2G"));
        assertTrue(command.contains("-Dwindows=true"));
        assertTrue(command.contains("-Dsecond=yes"));
        assertFalse(command.contains("-Dlinux=true"));
        assertFalse(command.contains("-Dx86=true"));
        assertTrue(command.contains("-Djava.library.path="
                + nativesDir.toAbsolutePath().normalize() + "/java"));
        assertTrue(command.contains("-Dminecraft.launcher.brand=RedTrace"));

        String classpath = command.get(command.indexOf("-cp") + 1);
        String clientJar = MinecraftClientInstaller.versionJar(minecraftDir, "26.3")
                .toAbsolutePath().normalize().toString();
        assertTrue(classpath.contains(minecraftDir.resolve("libraries/a/allowed.jar")
                .toAbsolutePath().normalize().toString()));
        assertTrue(classpath.contains(minecraftDir.resolve("libraries/d/win.jar")
                .toAbsolutePath().normalize().toString()));
        assertTrue(classpath.contains(clientJar));
        assertFalse(classpath.contains("osx.jar"));
        assertFalse(classpath.contains("linux.jar"));
        assertFalse(classpath.contains("x86.jar"));
        assertTrue(classpath.contains(File.pathSeparator));

        assertEquals("BXWBB", argumentAfter(command, "--username"));
        assertEquals("26.3", argumentAfter(command, "--version"));
        assertEquals(gameDir.toAbsolutePath().normalize().toString(),
                argumentAfter(command, "--gameDir"));
        assertEquals(MinecraftClientInstaller.assetsDirectory(minecraftDir.toAbsolutePath().normalize())
                .toAbsolutePath().normalize().toString(), argumentAfter(command, "--assetsDir"));
        assertEquals("34", argumentAfter(command, "--assetIndex"));
        assertEquals("9e38295d-8c27-3e08-8a59-d706f2888aad", argumentAfter(command, "--uuid"));
        assertEquals("0", argumentAfter(command, "--accessToken"));
        assertEquals("0", argumentAfter(command, "--clientId"));
        assertEquals("0", argumentAfter(command, "--xuid"));
        assertEquals("release", argumentAfter(command, "--versionType"));
        assertEquals("127.0.0.1:25565", argumentAfter(command, "--quickPlayMultiplayer"));
        assertFalse(command.contains("--quickPlayPath"));
        assertEquals(1, command.stream().filter("--quickPlayMultiplayer"::equals).count());
    }

    @Test
    void rejectsLibraryRulesForAnotherOsOrFeature() throws IOException {
        Path minecraftDir = tempDir.resolve(".minecraft");
        List<String> command = MinecraftClientProcessLauncher.buildCommand(metadata(), minecraftDir,
                "26.3", tempDir.resolve("game"), tempDir.resolve("natives"), "java", "BXWBB",
                "127.0.0.1:25565",
                new MinecraftClientInstaller.RuleEnvironment("linux", "x86_64"));
        String classpath = command.get(command.indexOf("-cp") + 1);
        assertTrue(classpath.contains(minecraftDir.resolve("libraries/e/linux.jar")
                .toAbsolutePath().normalize().toString()));
        assertFalse(classpath.contains("win.jar"));
        assertFalse(classpath.contains("osx.jar"));
        assertFalse(classpath.contains("x86.jar"));
        assertTrue(command.contains("-Dlinux=true"));
        assertFalse(command.contains("-Dwindows=true"));
        assertFalse(command.contains("--quickPlayPath"));
        assertEquals("127.0.0.1:25565", argumentAfter(command, "--quickPlayMultiplayer"));
    }

    @Test
    void derivesLocalAddressesAndOfflineUuid() {
        assertEquals("127.0.0.1:25565", MinecraftClientProcessLauncher.clientAddress(
                new MinecraftServerSettings("0.0.0.0", 25565, "", "", true)));
        assertEquals("localhost:1234", MinecraftClientProcessLauncher.clientAddress(
                new MinecraftServerSettings("localhost", 1234, "", "", true)));
        assertEquals("[::1]:25565", MinecraftClientProcessLauncher.clientAddress(
                new MinecraftServerSettings("::1", 25565, "", "", true)));
        assertEquals("9e38295d-8c27-3e08-8a59-d706f2888aad",
                MinecraftClientProcessLauncher.offlineUuid("BXWBB"));
    }

    @Test
    void closeIgnoresLaunchRecordsThatWereNotStartedByThisLauncher() {
        MinecraftClientProcessLauncher launcher = new MinecraftClientProcessLauncher(tempDir);
        launcher.close(new MinecraftClientLaunch("BXWBB", ProcessHandle.current().pid(),
                "127.0.0.1:25565", tempDir.resolve("client.log")));
        assertTrue(ProcessHandle.current().isAlive(),
                "关闭操作绝不能向不是由启动器持有的进程发送终止请求");
    }

    @Test
    void clientDirectoryDefaultsBesideTheJarAndSupportsRelativeOrAbsolutePaths() throws IOException {
        Path application = tempDir.resolve("app");
        Path defaultDirectory = application.resolve("minecraft-client");
        assertEquals(defaultDirectory, MinecraftClientInstaller.clientDirectory(application, ""));
        assertEquals(defaultDirectory, MinecraftClientInstaller.clientDirectory(application, "  "));
        assertEquals(application.resolve("client-cache"),
                MinecraftClientInstaller.clientDirectory(application, "client-cache"));
        Path external = tempDir.resolve("other-drive").resolve("mc-client");
        assertEquals(external.toAbsolutePath().normalize(),
                MinecraftClientInstaller.clientDirectory(application, external.toString()));
    }

    @Test
    void writesClientLanguageAndSkipsFirstRunScreensWhilePreservingExistingOptions()
            throws IOException {
        Path freshGame = tempDir.resolve("fresh-game");
        MinecraftClientProcessLauncher.ensureClientOptions(freshGame, "zh_cn");
        assertEquals("lang:zh_cn\nonboardAccessibility:false\nskipMultiplayerWarning:true\n",
                Files.readString(freshGame.resolve("options.txt"), StandardCharsets.UTF_8));

        Path existingGame = tempDir.resolve("existing-game");
        Files.createDirectories(existingGame);
        Files.writeString(existingGame.resolve("options.txt"),
                "lang:en_us\nonboardAccessibility:true\nskipMultiplayerWarning:false\nfov:0.5\n",
                StandardCharsets.UTF_8);
        MinecraftClientProcessLauncher.ensureClientOptions(existingGame, "zh_cn");
        String existing = Files.readString(existingGame.resolve("options.txt"), StandardCharsets.UTF_8);
        assertTrue(existing.contains("lang:zh_cn"), existing);
        assertTrue(existing.contains("onboardAccessibility:true"), existing);
        assertTrue(existing.contains("skipMultiplayerWarning:false"), existing);
        assertTrue(existing.contains("fov:0.5"), existing);

        Path partialGame = tempDir.resolve("partial-game");
        Files.createDirectories(partialGame);
        Files.writeString(partialGame.resolve("options.txt"), "fov:0.5\n", StandardCharsets.UTF_8);
        MinecraftClientProcessLauncher.ensureClientOptions(partialGame, "ZH_CN");
        String partial = Files.readString(partialGame.resolve("options.txt"), StandardCharsets.UTF_8);
        assertTrue(partial.contains("fov:0.5"), partial);
        assertTrue(partial.contains("lang:zh_cn"), partial);
        assertTrue(partial.contains("onboardAccessibility:false"), partial);
        assertTrue(partial.contains("skipMultiplayerWarning:true"), partial);
        assertEquals("zh_cn", MinecraftClientProcessLauncher.normalizeClientLanguage("ZH_CN"));
    }

    private static String argumentAfter(List<String> command, String option) {
        int index = command.indexOf(option);
        assertTrue(index >= 0 && index + 1 < command.size(), "missing argument " + option);
        return command.get(index + 1);
    }
}
