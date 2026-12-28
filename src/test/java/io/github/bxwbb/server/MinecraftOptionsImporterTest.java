package io.github.bxwbb.server;

import io.github.bxwbb.storage.NbtStrings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftOptionsImporterTest {
    @TempDir
    Path tempDir;

    @Test
    void importPrefersVanillaVersionEvenWhenModdedVersionIsCloser() throws IOException {
        Path root = tempDir.resolve("official");
        writeVersionOptions(root, "26.3-Fabric 0.1", "version:5023\nsource:modded-exact\n");
        writeVersionOptions(root, "26.2-snapshot-5",
                "version:5023\nfullscreen:true\nsource:snapshot-5\nkey_key.jump:key.keyboard.space\n");
        writeVersionOptions(root, "26.1.2", "version:5023\nsource:older-vanilla\n");
        writeVersionOptions(root, "1.18.2", "version:2975\nsource:very-old\n");
        Path gameDir = tempDir.resolve("game");

        Optional<MinecraftOptionsImporter.ImportedOptions> imported =
                MinecraftOptionsImporter.importNearest(gameDir, List.of(root));

        assertTrue(imported.isPresent());
        assertEquals("26.2-snapshot-5", imported.get().versionId());
        assertEquals(root.resolve("versions/26.2-snapshot-5/options.txt")
                .toAbsolutePath().normalize(), imported.get().source());
        String copied = Files.readString(gameDir.resolve("options.txt"), StandardCharsets.UTF_8);
        assertTrue(copied.contains("fullscreen:true"), copied);
        assertTrue(copied.contains("key_key.jump:key.keyboard.space"), copied);
        assertFalse(copied.contains("source:modded-exact"), copied);
    }

    @Test
    void importPicksExactVanillaVersionOverNeighbors() throws IOException {
        Path official = tempDir.resolve("official");
        writeVersionOptions(official, "26.2", "version:5023\nsource:26-2\n");
        writeVersionOptions(official, "26.4", "version:5023\nsource:26-4\n");
        Path exactRoot = tempDir.resolve("exact");
        writeVersionOptions(exactRoot, "26.3", "version:5023\nsource:exact-26-3\n");
        Path gameDir = tempDir.resolve("game");

        Optional<MinecraftOptionsImporter.ImportedOptions> imported =
                MinecraftOptionsImporter.importNearest(gameDir, List.of(official, exactRoot));

        assertTrue(imported.isPresent());
        assertEquals("26.3", imported.get().versionId());
        assertEquals(exactRoot.resolve("versions/26.3/options.txt")
                .toAbsolutePath().normalize(), imported.get().source());
        assertTrue(Files.readString(gameDir.resolve("options.txt"), StandardCharsets.UTF_8)
                .contains("source:exact-26-3"));
    }

    @Test
    void importPrefersVersionIsolatedOptionsAndFallsBackToSharedRootOptions() throws IOException {
        Path isolatedRoot = tempDir.resolve("isolated");
        Files.createDirectories(isolatedRoot);
        Files.writeString(isolatedRoot.resolve("options.txt"),
                "version:5023\nsource:shared\n", StandardCharsets.UTF_8);
        writeVersionOptions(isolatedRoot, "26.3", "version:5023\nsource:isolated\n");
        Path isolatedGame = tempDir.resolve("isolated-game");

        Optional<MinecraftOptionsImporter.ImportedOptions> isolated =
                MinecraftOptionsImporter.importNearest(isolatedGame, List.of(isolatedRoot));

        assertTrue(isolated.isPresent());
        assertEquals("26.3", isolated.get().versionId());
        assertEquals(isolatedRoot.resolve("versions/26.3/options.txt")
                .toAbsolutePath().normalize(), isolated.get().source());
        assertTrue(Files.readString(isolatedGame.resolve("options.txt"), StandardCharsets.UTF_8)
                .contains("source:isolated"));

        Path sharedRoot = tempDir.resolve("shared");
        Files.createDirectories(sharedRoot.resolve("versions/26.2"));
        Files.writeString(sharedRoot.resolve("options.txt"),
                "version:5023\nsource:shared-only\n", StandardCharsets.UTF_8);
        Path sharedGame = tempDir.resolve("shared-game");

        Optional<MinecraftOptionsImporter.ImportedOptions> shared =
                MinecraftOptionsImporter.importNearest(sharedGame, List.of(sharedRoot));

        assertTrue(shared.isPresent());
        assertEquals("26.2", shared.get().versionId());
        assertEquals(sharedRoot.resolve("options.txt").toAbsolutePath().normalize(),
                shared.get().source());
        assertTrue(Files.readString(sharedGame.resolve("options.txt"), StandardCharsets.UTF_8)
                .contains("source:shared-only"));
    }

    @Test
    void importFallsBackToModdedVersionWhenNoVanillaVersionHasOptions() throws IOException {
        Path root = tempDir.resolve("modded");
        writeVersionOptions(root, "26.2-Forge_40.2.14", "version:5023\nsource:forge\n");
        writeVersionOptions(root, "26.3-Fabric 0.1", "version:5023\nsource:fabric\n");
        Path gameDir = tempDir.resolve("game");

        Optional<MinecraftOptionsImporter.ImportedOptions> imported =
                MinecraftOptionsImporter.importNearest(gameDir, List.of(root));

        assertTrue(imported.isPresent());
        assertEquals("26.3-Fabric 0.1", imported.get().versionId());
        assertTrue(Files.readString(gameDir.resolve("options.txt"), StandardCharsets.UTF_8)
                .contains("source:fabric"));
    }

    @Test
    void importOnlyFillsMissingOrBootstrapOptionsAndPreservesExistingClientSettings()
            throws IOException {
        Path root = tempDir.resolve("official");
        writeVersionOptions(root, "26.3", "version:5023\nsource:imported\n");

        Path configuredGame = tempDir.resolve("configured");
        Files.createDirectories(configuredGame);
        Files.writeString(configuredGame.resolve("options.txt"),
                "version:5023\nfullscreen:false\nsource:mine\n", StandardCharsets.UTF_8);
        assertTrue(MinecraftOptionsImporter.importNearest(configuredGame, List.of(root)).isEmpty());
        assertEquals("version:5023\nfullscreen:false\nsource:mine\n",
                Files.readString(configuredGame.resolve("options.txt"), StandardCharsets.UTF_8));

        Path bootstrapGame = tempDir.resolve("bootstrap");
        Files.createDirectories(bootstrapGame);
        Files.writeString(bootstrapGame.resolve("options.txt"),
                "lang:en_us\nonboardAccessibility:false\nskipMultiplayerWarning:true\n",
                StandardCharsets.UTF_8);
        Optional<MinecraftOptionsImporter.ImportedOptions> bootstrap =
                MinecraftOptionsImporter.importNearest(bootstrapGame, List.of(root));
        assertTrue(bootstrap.isPresent());
        assertTrue(Files.readString(bootstrapGame.resolve("options.txt"), StandardCharsets.UTF_8)
                .contains("source:imported"));

        Path missingGame = tempDir.resolve("missing");
        assertTrue(MinecraftOptionsImporter.importNearest(missingGame, List.of(root)).isPresent());
    }

    @Test
    void importedOptionsKeepGameplaySettingsButUseRedTraceLanguageAndSkipOnboarding()
            throws IOException {
        Path root = tempDir.resolve("official");
        writeVersionOptions(root, "26.3", """
                version:5023
                lang:en_us
                onboardAccessibility:true
                skipMultiplayerWarning:false
                fullscreen:true
                renderDistance:24
                key_key.jump:key.keyboard.space
                """);
        Path gameDir = tempDir.resolve("game");

        Optional<MinecraftOptionsImporter.ImportedOptions> imported =
                MinecraftClientProcessLauncher.prepareClientOptions(gameDir, "zh_cn", List.of(root));

        assertTrue(imported.isPresent());
        String prepared = Files.readString(gameDir.resolve("options.txt"), StandardCharsets.UTF_8);
        assertTrue(prepared.contains("lang:zh_cn"), prepared);
        assertFalse(prepared.contains("lang:en_us"), prepared);
        assertTrue(prepared.contains("onboardAccessibility:false"), prepared);
        assertFalse(prepared.contains("onboardAccessibility:true"), prepared);
        assertTrue(prepared.contains("skipMultiplayerWarning:true"), prepared);
        assertFalse(prepared.contains("skipMultiplayerWarning:false"), prepared);
        assertTrue(prepared.contains("fullscreen:true"), prepared);
        assertTrue(prepared.contains("renderDistance:24"), prepared);
        assertTrue(prepared.contains("key_key.jump:key.keyboard.space"), prepared);
    }

    @Test
    void readsBakaXlConfiguredGameDirectories() throws IOException {
        Path configuration = tempDir.resolve("BakaXL").resolve("CoreDirectory.json");
        Files.createDirectories(configuration.getParent());
        Path first = tempDir.resolve("games").resolve("first");
        Path second = tempDir.resolve("games").resolve("second");
        String json = "{\n  \"directories\": {\n    "
                + NbtStrings.quote(first.toString()) + ": {\"name\": \"first\"},\n    "
                + NbtStrings.quote(second.toString()) + ": {\"name\": \"second\"}\n  }\n}\n";
        Files.writeString(configuration, json, StandardCharsets.UTF_8);

        assertEquals(List.of(first.toAbsolutePath().normalize(), second.toAbsolutePath().normalize()),
                MinecraftOptionsImporter.bakaXlDirectories(configuration));
        assertTrue(MinecraftOptionsImporter.bakaXlDirectories(
                tempDir.resolve("missing.json")).isEmpty());
    }

    private static void writeVersionOptions(Path root, String versionId, String content)
            throws IOException {
        Path options = root.resolve("versions").resolve(versionId).resolve("options.txt");
        Files.createDirectories(options.getParent());
        Files.writeString(options, content, StandardCharsets.UTF_8);
    }
}
