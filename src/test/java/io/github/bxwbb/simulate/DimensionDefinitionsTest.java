package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DimensionDefinitionsTest {
    @TempDir
    Path tempDir;

    @Test
    void vanillaDimensionsMatchJava263Defaults() {
        List<DimensionDefinition> dimensions = DimensionDefinitions.vanilla();

        assertEquals(List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"),
                dimensions.stream().map(DimensionDefinition::id).toList());
        NbtCompound overworld = dimensions.get(0).definition();
        assertEquals("minecraft:overworld", string(overworld, "type"));
        NbtCompound generator = (NbtCompound) overworld.get("generator");
        assertEquals("minecraft:noise", string(generator, "type"));
        assertEquals("minecraft:overworld", string(generator, "settings"));
        NbtCompound biomeSource = (NbtCompound) generator.get("biome_source");
        assertEquals("minecraft:multi_noise", string(biomeSource, "type"));
        assertEquals("minecraft:overworld", string(biomeSource, "preset"));

        NbtCompound netherGenerator = (NbtCompound) dimensions.get(1).definition().get("generator");
        assertEquals("minecraft:nether", string(netherGenerator, "settings"));
        assertEquals("minecraft:nether",
                string((NbtCompound) netherGenerator.get("biome_source"), "preset"));

        NbtCompound endGenerator = (NbtCompound) dimensions.get(2).definition().get("generator");
        assertEquals("minecraft:end", string(endGenerator, "settings"));
        assertEquals("minecraft:the_end",
                string((NbtCompound) endGenerator.get("biome_source"), "type"));

        assertEquals(1.0, dimensions.get(0).coordinateScale());
        assertEquals(8.0, dimensions.get(1).coordinateScale());
        assertEquals(1.0, dimensions.get(2).coordinateScale());
    }

    @Test
    void loadsDatapackDimensionsRecursivelyAndMergesOverrides() throws IOException {
        Path pack = tempDir.resolve("pack");
        Path data = pack.resolve("data");
        writeDimension(data, "demo", "custom", """
                {"type":"minecraft:overworld","generator":{"type":"minecraft:noise",
                 "biome_source":{"type":"minecraft:fixed","biome":"minecraft:plains"},
                 "settings":"minecraft:overworld"}}
                """);
        writeDimension(data, "demo", "nested/void", """
                {"type":"demo:void_type","generator":{"type":"minecraft:debug"}}
                """);
        writeDimension(data, "minecraft", "overworld", """
                {"type":"minecraft:overworld","generator":{"type":"minecraft:debug"}}
                """);

        List<DimensionDefinition> packOnly = DimensionDefinitions.loadDatapack(pack);
        assertEquals(List.of("demo:custom", "demo:nested/void", "minecraft:overworld"),
                packOnly.stream().map(DimensionDefinition::id).toList());
        assertEquals(packOnly.stream().map(DimensionDefinition::id).toList(),
                DimensionDefinitions.loadDatapack(data).stream().map(DimensionDefinition::id).toList());
        NbtCompound custom = packOnly.get(0).definition();
        NbtCompound generator = (NbtCompound) custom.get("generator");
        assertEquals("minecraft:plains",
                string((NbtCompound) generator.get("biome_source"), "biome"));

        DimensionDefinition existing = new DimensionDefinition("demo:existing",
                (NbtCompound) SnbtParser.parse(
                        "{type:\"demo:existing_type\",generator:{type:\"minecraft:debug\"}}"));
        List<DimensionDefinition> merged = DimensionDefinitions.withDatapack(pack, List.of(existing));

        assertEquals(List.of(
                        "minecraft:overworld",
                        "minecraft:the_nether",
                        "minecraft:the_end",
                        "demo:existing",
                        "demo:custom",
                        "demo:nested/void"),
                merged.stream().map(DimensionDefinition::id).toList());
        NbtCompound overriddenOverworld = merged.get(0).definition();
        assertEquals("minecraft:debug",
                string((NbtCompound) overriddenOverworld.get("generator"), "type"));
        assertNotNull(merged.stream().filter(
                dimension -> dimension.id().equals("demo:nested/void")).findFirst().orElse(null));
        NbtCompound netherGenerator = (NbtCompound) merged.get(1).definition().get("generator");
        assertEquals("minecraft:nether", string(netherGenerator, "settings"));
    }

    @Test
    void malformedDatapackDimensionFailsWithFileContext() throws IOException {
        Path pack = tempDir.resolve("bad-pack");
        writeDimension(pack.resolve("data"), "demo", "broken", "{broken");

        IOException error = assertThrows(IOException.class,
                () -> DimensionDefinitions.loadDatapack(pack));

        assertTrue(error.getMessage().contains("broken.json"), error.getMessage());
    }

    @Test
    void loadsDatapackDimensionTypeCoordinateScalesAndResolvesExistingDimensions() throws IOException {
        Path pack = tempDir.resolve("scale-pack");
        Path data = pack.resolve("data");
        writeDimension(data, "demo", "scaled", """
                {"type":"demo:scaled_type","generator":{"type":"minecraft:debug"}}
                """);
        writeDimension(data, "demo", "nether_like", """
                {"type":"minecraft:the_nether","generator":{"type":"minecraft:debug"}}
                """);
        Path typeDir = data.resolve("demo").resolve("dimension_type");
        Files.createDirectories(typeDir);
        Files.writeString(typeDir.resolve("scaled_type.json"),
                "{\"coordinate_scale\":2.5}", StandardCharsets.UTF_8);

        List<DimensionDefinition> loaded = DimensionDefinitions.loadDatapack(pack);
        DimensionDefinition scaled = loaded.stream()
                .filter(dimension -> dimension.id().equals("demo:scaled")).findFirst().orElseThrow();
        DimensionDefinition netherLike = loaded.stream()
                .filter(dimension -> dimension.id().equals("demo:nether_like")).findFirst().orElseThrow();
        assertEquals(2.5, scaled.coordinateScale());
        assertEquals(8.0, netherLike.coordinateScale());

        DimensionDefinition existing = new DimensionDefinition("demo:existing_scaled",
                (NbtCompound) SnbtParser.parse(
                        "{type:\"demo:scaled_type\",generator:{type:\"minecraft:debug\"}}"));
        assertEquals(1.0, existing.coordinateScale());
        List<DimensionDefinition> merged = DimensionDefinitions.withDatapack(pack, List.of(existing));
        assertEquals(2.5, DimensionDefinitions.findDimension(merged, "demo:existing_scaled")
                .coordinateScale());
        assertEquals(2.5, DimensionDefinitions.coordinateScaleOf(merged, "demo:scaled"));
        assertEquals(8.0, DimensionDefinitions.coordinateScaleOf(merged, "the_nether"));
        assertEquals(1.0, DimensionDefinitions.coordinateScaleOf(merged, "demo:missing"));
    }

    @Test
    void parsesComplexFlatGeneratorDimensionJson() throws IOException {
        Path pack = tempDir.resolve("flat-pack");
        writeDimension(pack.resolve("data"), "demo", "flat", """
                {"type":"minecraft:overworld","generator":{"type":"minecraft:flat","settings":{
                 "biome":"minecraft:plains","features":false,"lakes":false,
                 "layers":[{"block":"minecraft:bedrock","height":1},
                           {"block":"minecraft:dirt","height":2}],
                 "structure_overrides":["minecraft:strongholds","minecraft:villages"]}}}
                """);

        DimensionDefinition flat = DimensionDefinitions.loadDatapack(pack).getFirst();
        NbtCompound generator = (NbtCompound) flat.definition().get("generator");
        assertEquals("minecraft:flat", string(generator, "type"));
        NbtCompound settings = (NbtCompound) generator.get("settings");
        assertEquals("minecraft:plains", string(settings, "biome"));
        assertEquals(0, ((NbtByte) settings.get("features")).value());
        NbtList layers = (NbtList) settings.get("layers");
        assertEquals(2, layers.size());
        assertEquals("minecraft:bedrock",
                string((NbtCompound) layers.get(0), "block"));
    }

    private static void writeDimension(Path dataDirectory, String namespace, String path, String json)
            throws IOException {
        Path file = dataDirectory.resolve(namespace).resolve("dimension").resolve(path + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json, StandardCharsets.UTF_8);
    }

    private static String string(NbtCompound compound, String key) {
        return compound.get(key) instanceof NbtString value ? value.value() : null;
    }
}
