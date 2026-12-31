package io.github.bxwbb.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftServerFilesDataPackTest {

    @TempDir
    Path tempDir;

    @Test
    void copiesDataPackResourcesButSkipsFunctionsAndFunctionTags() throws IOException {
        Path pack = tempDir.resolve("vein-miner-pack");
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1}}\n");
        write(pack.resolve("pack.png"), "png");
        write(pack.resolve("data/demo/enchantment/vein_miner.json"), "{}");
        write(pack.resolve("data/demo/tags/item/tools.json"), "{\"values\":[]}");
        write(pack.resolve("data/demo/item_modifier/damage.json"), "{}");
        write(pack.resolve("data/demo/function/main.mcfunction"), "say main\n");
        write(pack.resolve("data/demo/functions/legacy.mcfunction"), "say legacy\n");
        write(pack.resolve("data/demo/tags/function/load.json"), "{\"values\":[]}");
        write(pack.resolve("data/demo/tags/functions/legacy.json"), "{\"values\":[]}");
        Path target = tempDir.resolve("server/world/datapacks/redtrace-vein-miner-pack");

        MinecraftServerFiles.copyDataPackWithoutFunctions(pack, target);

        assertTrue(Files.isRegularFile(target.resolve("pack.mcmeta")));
        assertTrue(Files.isRegularFile(target.resolve("pack.png")));
        assertTrue(Files.isRegularFile(target.resolve("data/demo/enchantment/vein_miner.json")));
        assertTrue(Files.isRegularFile(target.resolve("data/demo/tags/item/tools.json")));
        assertTrue(Files.isRegularFile(target.resolve("data/demo/item_modifier/damage.json")));
        assertFalse(Files.exists(target.resolve("data/demo/function")));
        assertFalse(Files.exists(target.resolve("data/demo/functions")));
        assertFalse(Files.exists(target.resolve("data/demo/tags/function")));
        assertFalse(Files.exists(target.resolve("data/demo/tags/functions")));
    }

    @Test
    void acceptsDataDirectoryAsPackRootAndReplacesStaleTargetContents() throws IOException {
        Path pack = tempDir.resolve("pack");
        write(pack.resolve("pack.mcmeta"), "{}");
        write(pack.resolve("data/demo/enchantment/present.json"), "{}");
        write(pack.resolve("data/demo/recipe/recipe.json"), "{}");
        Path target = tempDir.resolve("server/world/datapacks/redtrace-pack");
        write(target.resolve("data/demo/recipe/stale.json"), "{}");

        MinecraftServerFiles.copyDataPackWithoutFunctions(pack.resolve("data"), target);

        assertTrue(Files.isRegularFile(target.resolve("data/demo/enchantment/present.json")));
        assertTrue(Files.isRegularFile(target.resolve("data/demo/recipe/recipe.json")));
        assertFalse(Files.exists(target.resolve("data/demo/recipe/stale.json")));
        assertTrue(MinecraftServerFiles.isDataPack(pack.resolve("data")));
        assertFalse(MinecraftServerFiles.isDataPack(tempDir.resolve("not-a-pack")));
        assertTrue(MinecraftServerFiles.dataPackTargetDirectory(tempDir, pack)
                .getFileName().toString().startsWith("redtrace-"));
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
