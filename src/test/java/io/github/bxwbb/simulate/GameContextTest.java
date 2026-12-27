package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameContextTest {
    @TempDir
    Path tempDir;

    @Test
    void gameContextFileRoundTripsStorageScoreboardAndTicks() throws IOException {
        NbtStorage storage = new NbtStorage();
        NbtCompound root = storage.root("minecraft:__memory__");
        root.put("n", new NbtInt(5));
        root.put("message", new NbtString("hello\n\"context\""));
        NbtList list = new NbtList();
        list.addLast(new NbtString("a"));
        list.addLast(new NbtInt(9));
        root.put("list", list);

        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("points", "dummy");
        scoreboard.addObjective("unused", "dummy");
        scoreboard.set("Alice", "points", 42);
        scoreboard.set("@s", "points", -7);

        GameContext original = new GameContext(storage, scoreboard, 73);
        Path file = tempDir.resolve("context.json");
        GameContextFiles.save(file, original);
        String json = Files.readString(file);
        assertTrue(json.contains("\"format\": \"RedTraceGameContext\""), json);

        GameContext loaded = GameContextFiles.load(file);
        assertEquals(73, loaded.gameTicks());
        assertEquals(root.toSnbt(), loaded.storage().findRoot("minecraft:__memory__").toSnbt());
        assertEquals(42, loaded.scoreboard().get("Alice", "points"));
        assertEquals(-7, loaded.scoreboard().get("@s", "points"));
        assertEquals("dummy", loaded.scoreboard().criteria("unused"));
        assertEquals(original.storage().findRoot("minecraft:__memory__").toSnbt(),
                loaded.storage().findRoot("minecraft:__memory__").toSnbt());
    }

    @Test
    void blankContextAndCopyAreIndependent() throws IOException {
        GameContext blank = GameContext.blank();
        assertEquals(0, blank.gameTicks());
        assertEquals(0, blank.storage().ids().size());
        assertTrue(blank.scoreboard().objectiveNames().isEmpty());
        Path file = tempDir.resolve("blank.json");
        GameContextFiles.save(file, blank);
        GameContext loaded = GameContextFiles.load(file);
        assertEquals(0, loaded.gameTicks());
        assertEquals(0, loaded.storage().ids().size());

        NbtStorage other = new NbtStorage();
        other.root("x:y").put("v", new NbtInt(1));
        GameContext copy = new GameContext(other, new Scoreboard(), 0).copy();
        other.findRoot("x:y").put("v", new NbtInt(2));
        assertEquals(1, ((NbtInt) copy.storage().findRoot("x:y").get("v")).value());
    }

    @Test
    void invalidContextFormatIsRejected() throws IOException {
        Path file = tempDir.resolve("bad.json");
        Files.writeString(file, "{\"format\":\"something-else\",\"version\":1}");
        assertThrows(IOException.class, () -> GameContextFiles.load(file));
    }

    @Test
    void gameRulesTableContainsJavaDefaultsAndRoundTripsInContextFile() throws IOException {
        assertEquals(58, GameRules.definitions().size());
        GameContext defaults = GameContext.blank();
        assertEquals(false, defaults.gameRule("keep_inventory").asBoolean());
        assertEquals(true, defaults.gameRule("pvp").asBoolean());
        assertEquals(3, defaults.gameRule("random_tick_speed").asInteger());
        assertEquals(32768, defaults.gameRule("max_block_modifications").asInteger());
        assertEquals(1, defaults.gameRule("max_snow_accumulation_height").asInteger());
        assertEquals(true, defaults.gameRule("locator_bar").asBoolean());
        assertEquals(false, defaults.gameRule("immediate_respawn").asBoolean());
        assertEquals(false, defaults.gameRule("lava_source_conversion").asBoolean());
        assertEquals(false, defaults.gameRule("tnt_explosion_drop_decay").asBoolean());
        assertEquals(true, defaults.gameRule("block_explosion_drop_decay").asBoolean());

        GameContext modified = defaults
                .withGameRule("keep_inventory", GameRuleValue.of(true))
                .withGameRule("random_tick_speed", GameRuleValue.of(5));
        assertEquals(false, defaults.gameRule("keep_inventory").asBoolean(), "原上下文不可变");
        Path file = tempDir.resolve("rules.json");
        GameContextFiles.save(file, modified);
        GameContext loaded = GameContextFiles.load(file);
        assertEquals(true, loaded.gameRule("keep_inventory").asBoolean());
        assertEquals(5, loaded.gameRule("random_tick_speed").asInteger());
        assertEquals(58, loaded.gameRules().size());
        assertThrows(IllegalArgumentException.class,
                () -> defaults.withGameRule("random_tick_speed", GameRuleValue.of(true)));
    }

    @Test
    void entitiesArePureNbtDataAndRoundTripInContextFile() throws IOException {
        NbtCompound pig = (NbtCompound) SnbtParser.parse("""
                {id:"minecraft:pig", Pos:[1.0d, 2.5d, -3.0d], Motion:[0.1d, 0.0d, 0.0d],
                 Rotation:[90.0f, 0.0f], UUID:[I;1,2,3,4], OnGround:1b, Tags:["demo","animal"],
                 Passengers:[{id:"minecraft:chicken", Pos:[1.0d, 3.0d, -3.0d]}]}
                """);
        GameContext context = GameContext.blank().withEntities(java.util.List.of(pig));
        assertTrue(GameContext.blank().entities().isEmpty());
        assertEquals(1, context.entities().size());
        assertEquals(pig.toSnbt(), context.entities().get(0).toSnbt());

        Path file = tempDir.resolve("entities.json");
        GameContextFiles.save(file, context);
        GameContext loaded = GameContextFiles.load(file);
        assertEquals(1, loaded.entities().size());
        assertEquals(pig.toSnbt(), loaded.entities().get(0).toSnbt());
        assertEquals("minecraft:pig",
                ((NbtString) loaded.entities().get(0).get("id")).value());

        pig.put("id", new NbtString("minecraft:cow"));
        assertEquals("minecraft:pig", ((NbtString) context.entities().get(0).get("id")).value(),
                "外部修改原 NBT 不应影响上下文中的实体副本");
    }

    @Test
    void dimensionsDefaultToVanillaAndRoundTripInContextFile() throws IOException {
        GameContext defaults = GameContext.blank();
        assertEquals(java.util.List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"),
                defaults.dimensions().stream().map(DimensionDefinition::id).toList());

        DimensionDefinition custom = new DimensionDefinition("demo:void", (NbtCompound) SnbtParser.parse("""
                {type:"demo:void_type",generator:{type:"minecraft:noise",
                 biome_source:{type:"minecraft:fixed",biome:"minecraft:the_void"},
                 settings:"minecraft:overworld"}}
                """));
        GameContext context = defaults.withDimensions(
                DimensionDefinitions.merge(defaults.dimensions(), java.util.List.of(custom)));
        Path file = tempDir.resolve("dimensions.json");
        GameContextFiles.save(file, context);

        GameContext loaded = GameContextFiles.load(file);
        assertEquals(java.util.List.of(
                        "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end", "demo:void"),
                loaded.dimensions().stream().map(DimensionDefinition::id).toList());
        DimensionDefinition loadedCustom = loaded.dimension("demo:void");
        assertNotNull(loadedCustom);
        assertEquals("demo:void_type", ((NbtString) loadedCustom.definition().get("type")).value());
        loadedCustom.definition().put("type", new NbtString("changed"));
        assertEquals("demo:void_type",
                ((NbtString) loaded.dimension("demo:void").definition().get("type")).value(),
                "外部修改维度定义副本不应影响上下文");
    }

    @Test
    void legacyContextWithoutDimensionsUsesVanillaDefaults() throws IOException {
        Path file = tempDir.resolve("legacy-context.json");
        Files.writeString(file, "{\"format\":\"RedTraceGameContext\",\"version\":1}",
                java.nio.charset.StandardCharsets.UTF_8);

        GameContext loaded = GameContextFiles.load(file);

        assertEquals(3, loaded.dimensions().size());
        assertNotNull(loaded.dimension("minecraft:overworld"));
        assertNotNull(loaded.dimension("minecraft:the_nether"));
        assertNotNull(loaded.dimension("minecraft:the_end"));
    }
}
