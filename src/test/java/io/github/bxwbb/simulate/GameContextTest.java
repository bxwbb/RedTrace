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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void triggerEnabledStateRoundTripsInContextFileAndCopiesIndependently() throws IOException {
        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("t", "trigger");
        scoreboard.addObjective("d", "dummy");
        scoreboard.set("Alice", "t", 7);
        assertTrue(scoreboard.enableTrigger("Alice", "t"));
        assertFalse(scoreboard.enableTrigger("Alice", "t"));
        assertTrue(scoreboard.enableTrigger("Bob", "t"));
        assertEquals(0, scoreboard.get("Bob", "t"));
        assertThrows(CommandExecutionException.class,
                () -> scoreboard.enableTrigger("Alice", "d"));

        GameContext original = new GameContext(new NbtStorage(), scoreboard, 0);
        GameContext copy = original.copy();
        assertTrue(copy.scoreboard().isTriggerEnabled("Alice", "t"));
        assertTrue(copy.scoreboard().disableTrigger("Alice", "t"));
        assertTrue(original.scoreboard().isTriggerEnabled("Alice", "t"),
                "复制后的记分板状态应与原上下文独立");

        Path file = tempDir.resolve("trigger.json");
        GameContextFiles.save(file, original);
        GameContext loaded = GameContextFiles.load(file);
        assertTrue(loaded.scoreboard().isTriggerEnabled("Alice", "t"));
        assertTrue(loaded.scoreboard().isTriggerEnabled("Bob", "t"));
        assertEquals(7, loaded.scoreboard().get("Alice", "t"));
        assertEquals(0, loaded.scoreboard().get("Bob", "t"));
        assertFalse(loaded.scoreboard().isTriggerEnabled("Alice", "d"));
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
    void referencedBlocksRoundTripInContextFileWithPartialKnowledge() throws IOException {
        Map<String, Boolean> chestChecks = new LinkedHashMap<>();
        chestChecks.put("#minecraft:beds", false);
        chestChecks.put("minecraft:chest", true);
        Map<String, String> chestStates = new LinkedHashMap<>();
        chestStates.put("facing", "north");
        chestStates.put("type", "single");
        chestStates.put("waterlogged", "false");
        NbtCompound chestNbt = (NbtCompound) SnbtParser.parse("""
                {id:"minecraft:chest",Items:[],LootTable:"minecraft:chests/simple_dungeon"}
                """);
        ReferencedBlock chest = new ReferencedBlock("minecraft:overworld", 27, 12, -20,
                "minecraft:chest", chestStates, chestChecks,
                ReferencedBlock.BlockEntityState.PRESENT, chestNbt);
        Map<String, Boolean> unknownChecks = new LinkedHashMap<>();
        unknownChecks.put("#minecraft:beds", true);
        unknownChecks.put("minecraft:red_bed", false);
        ReferencedBlock unknownType = new ReferencedBlock("overworld", 0, 64, 0, null,
                null, unknownChecks, ReferencedBlock.BlockEntityState.UNKNOWN, null);
        ReferencedBlock noEntity = new ReferencedBlock("minecraft:the_nether", -1, 70, 3,
                null, Map.of(), Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null);
        GameContext context = GameContext.blank().withBlocks(List.of(chest, unknownType, noEntity));
        assertTrue(GameContext.blank().blocks().isEmpty());
        assertEquals("minecraft:overworld", unknownType.dimension());
        assertNull(unknownType.type());
        assertEquals(3, context.blocks().size());
        assertEquals("minecraft:chest", context.block("overworld", 27, 12, -20).type());

        Path file = tempDir.resolve("blocks.json");
        GameContextFiles.save(file, context);
        String json = Files.readString(file);
        assertTrue(json.contains("\"version\": 4"), json);
        assertTrue(json.contains("\"blocks\": ["), json);
        assertTrue(json.contains("\"hasBlockEntity\": true"), json);
        assertTrue(json.contains("\"hasBlockEntity\": false"), json);
        assertTrue(json.contains("\"typeChecks\": {\"#minecraft:beds\": false, \"minecraft:chest\": true}"), json);
        assertTrue(json.contains("\"states\": {\"facing\": \"north\", \"type\": \"single\", \"waterlogged\": \"false\"}"), json);
        assertTrue(json.contains("\"states\": {}"), json);
        assertFalse(json.contains("\"type\": \"\""), json);

        GameContext loaded = GameContextFiles.load(file);
        assertEquals(3, loaded.blocks().size());
        ReferencedBlock loadedChest = loaded.block("minecraft:overworld", 27, 12, -20);
        assertNotNull(loadedChest);
        assertEquals("minecraft:chest", loadedChest.type());
        assertEquals(chestStates, loadedChest.states());
        assertTrue(loadedChest.statesKnown());
        assertEquals(chestChecks, loadedChest.typeChecks());
        assertEquals(ReferencedBlock.BlockEntityState.PRESENT, loadedChest.blockEntityState());
        assertEquals(chest.nbt().toSnbt(), loadedChest.nbt().toSnbt());
        ReferencedBlock loadedUnknown = loaded.block("minecraft:overworld", 0, 64, 0);
        assertNotNull(loadedUnknown);
        assertNull(loadedUnknown.type());
        assertNull(loadedUnknown.states());
        assertFalse(loadedUnknown.statesKnown());
        assertEquals(unknownChecks, loadedUnknown.typeChecks());
        assertEquals(ReferencedBlock.BlockEntityState.UNKNOWN, loadedUnknown.blockEntityState());
        ReferencedBlock loadedNoEntity = loaded.block("minecraft:the_nether", -1, 70, 3);
        assertNotNull(loadedNoEntity);
        assertTrue(loadedNoEntity.statesKnown());
        assertTrue(loadedNoEntity.states().isEmpty());
        assertEquals(ReferencedBlock.BlockEntityState.ABSENT, loadedNoEntity.blockEntityState());

        chestNbt.put("id", new NbtString("minecraft:barrel"));
        assertEquals("minecraft:chest",
                ((NbtString) context.blocks().getFirst().nbt().get("id")).value(),
                "外部修改原 NBT 不应影响上下文中的引用方块副本");
    }

    @Test
    void minecraftContextIndexesReferencedBlocksByDimensionAndCoordinates() {
        MinecraftContext context = new MinecraftContext();
        ReferencedBlock first = new ReferencedBlock("minecraft:overworld", 1, 2, 3,
                "minecraft:chest", Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
        ReferencedBlock otherDimension = new ReferencedBlock("minecraft:the_nether", 1, 2, 3,
                "minecraft:furnace", Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
        context.blocks(List.of(first, otherDimension));

        assertEquals("minecraft:chest", context.block("overworld", 1, 2, 3).type());
        assertEquals("minecraft:furnace", context.block("minecraft:the_nether", 1, 2, 3).type());
        context.putBlock(new ReferencedBlock("overworld", 1, 2, 3, "minecraft:barrel",
                Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        assertEquals(2, context.blocks().size());
        assertEquals("minecraft:barrel", context.block("minecraft:overworld", 1, 2, 3).type());
        assertEquals(2, context.snapshot().blocks().size());
        assertEquals("minecraft:barrel",
                new MinecraftContext(context.snapshot()).block("overworld", 1, 2, 3).type());
    }

    @Test
    void referencedBlocksRejectDuplicateCoordinatesAndInvalidEntries() throws IOException {
        ReferencedBlock block = new ReferencedBlock("minecraft:overworld", 1, 2, 3,
                null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
        assertThrows(IllegalArgumentException.class,
                () -> GameContext.blank().withBlocks(List.of(block, block)));

        Path file = tempDir.resolve("invalid-block.json");
        Files.writeString(file, """
                {"format":"RedTraceGameContext","version":2,"blocks":[
                  {"x":1,"y":2,"z":3,"hasBlockEntity":true}
                ]}
                """);
        assertThrows(IOException.class, () -> GameContextFiles.load(file));

        Files.writeString(file, """
                {"format":"RedTraceGameContext","version":2,"blocks":[
                  {"x":1,"y":2,"z":3,"typeChecks":{"minecraft:chest":"yes"}}
                ]}
                """);
        assertThrows(IOException.class, () -> GameContextFiles.load(file));

        Files.writeString(file, """
                {"format":"RedTraceGameContext","version":3,"blocks":[
                  {"x":1,"y":2,"z":3,"states":{"facing":1}}
                ]}
                """);
        assertThrows(IOException.class, () -> GameContextFiles.load(file));
    }

    @Test
    void teamsRoundTripSettingsMembersAndDefaultContextVersion() throws IOException {
        Teams teams = new Teams();
        assertTrue(teams.addTeam("red", "{\"text\":\"Red Team\",\"color\":\"red\"}"));
        Team red = teams.find("red");
        red.setColor("red");
        red.setFriendlyFire(false);
        red.setSeeFriendlyInvisibles(false);
        red.setNametagVisibility("hideForOwnTeam");
        red.setDeathMessageVisibility("never");
        red.setCollisionRule("pushOwnTeam");
        red.setPrefix("{\"text\":\"[R]\"}");
        red.setSuffix("{\"text\":\"!\"}");
        teams.join("red", List.of("00000001-0000-0002-0000-000300000004", "Alice"));
        assertTrue(teams.addTeam("blue", null));
        GameContext context = GameContext.blank().withTeams(teams);
        Path file = tempDir.resolve("teams.json");

        GameContextFiles.save(file, context);

        String json = Files.readString(file);
        assertTrue(json.contains("\"version\": 4"), json);
        assertTrue(json.contains("\"teams\": ["), json);
        assertTrue(json.contains("\"friendlyFire\": false"), json);
        GameContext loaded = GameContextFiles.load(file);
        assertEquals(List.of("red", "blue"), loaded.teams().names());
        Team loadedRed = loaded.teams().find("red");
        assertNotNull(loadedRed);
        assertEquals("{\"text\":\"Red Team\",\"color\":\"red\"}", loadedRed.displayName());
        assertEquals("red", loadedRed.color());
        assertFalse(loadedRed.friendlyFire());
        assertFalse(loadedRed.seeFriendlyInvisibles());
        assertEquals("hideForOwnTeam", loadedRed.nametagVisibility());
        assertEquals("never", loadedRed.deathMessageVisibility());
        assertEquals("pushOwnTeam", loadedRed.collisionRule());
        assertEquals("{\"text\":\"[R]\"}", loadedRed.prefix());
        assertEquals("{\"text\":\"!\"}", loadedRed.suffix());
        assertEquals(List.of("00000001-0000-0002-0000-000300000004", "Alice"),
                loadedRed.members());
        Team loadedBlue = loaded.teams().find("blue");
        assertNotNull(loadedBlue);
        assertEquals("blue", loadedBlue.displayName());
        assertEquals("reset", loadedBlue.color());
        assertTrue(loadedBlue.friendlyFire());
        assertTrue(loadedBlue.seeFriendlyInvisibles());
        assertEquals("always", loadedBlue.nametagVisibility());
        assertEquals("always", loadedBlue.deathMessageVisibility());
        assertEquals("always", loadedBlue.collisionRule());
        assertEquals("", loadedBlue.prefix());
        assertEquals("", loadedBlue.suffix());
        assertTrue(loadedBlue.members().isEmpty());

        GameContext copy = context.copy();
        copy.teams().find("red").setFriendlyFire(true);
        assertFalse(context.teams().find("red").friendlyFire(),
                "上下文快照的团队设置必须独立");
        Path legacy = tempDir.resolve("legacy-teams.json");
        Files.writeString(legacy, "{\"format\":\"RedTraceGameContext\",\"version\":3}");
        assertTrue(GameContextFiles.load(legacy).teams().all().isEmpty());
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
        assertTrue(loaded.blocks().isEmpty());
    }
}
