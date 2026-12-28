package io.github.bxwbb.editor;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftEntityTypeProbeTest {
    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static String id(NbtCompound entity) {
        var id = entity.get("id");
        return id instanceof io.github.bxwbb.storage.NbtString value ? value.value() : null;
    }

    @Test
    void parsesEntitySayLinesWithOptionalLogPrefixAndNotSecureMarker() {
        MinecraftEntityTypeProbe.SayLine cleaned =
                MinecraftEntityTypeProbe.parseSayLine("[Arrow] rttype-a");
        assertEquals("Arrow", cleaned.displayName());
        assertEquals("rttype-a", cleaned.message());

        MinecraftEntityTypeProbe.SayLine prefixed = MinecraftEntityTypeProbe.parseSayLine(
                "[00:00:00] [Server thread/INFO]: [Not Secure] [Pig] rttype-b");
        assertEquals("Pig", prefixed.displayName());
        assertEquals("rttype-b", prefixed.message());

        assertNull(MinecraftEntityTypeProbe.parseSayLine("<Steve> rttype-a"),
                "玩家聊天不应被当作实体 say 输出");
        assertNull(MinecraftEntityTypeProbe.parseSayLine(
                "[00:00:00] [Server thread/INFO]: System chat: No entity was found"));
    }

    @Test
    void fillsTypesByDisplayNameAndSkipsCustomNames() {
        UUID arrowUuid = new UUID((13L << 32) | 14L, (15L << 32) | 16L);
        UUID customUuid = new UUID((17L << 32) | 18L, (19L << 32) | 20L);
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.probeDisplayNamesByUuid.put(arrowUuid, "Arrow");
        server.probeDisplayNamesByUuid.put(customUuid, "Pig");
        server.probeTypesByUuid.put(arrowUuid, "minecraft:arrow");
        NbtCompound arrow = entity("{Pos:[0.0d,64.0d,0.0d],UUID:[I;13,14,15,16]}");
        NbtCompound custom = entity(
                "{Pos:[0.0d,64.0d,0.0d],UUID:[I;17,18,19,20],CustomName:\"Bob\"}");

        MinecraftEntityTypeProbe.fillMissingTypes(server, List.of(arrow, custom),
                Map.of(arrowUuid, "Arrow", customUuid, "Bob"), new ConcurrentHashMap<>());

        assertEquals("minecraft:arrow", id(arrow));
        assertNull(id(custom), "带 CustomName 的实体显示名不再等于类型名，不能猜测");
        assertTrue(server.chatExecutedCommands.stream()
                        .noneMatch(command -> command.startsWith("execute as " + customUuid + " ")),
                server.chatExecutedCommands.toString());
    }

    @Test
    void resolvesAmbiguousDisplayNamesByServerTypePredicate() {
        UUID windUuid = new UUID((21L << 32) | 22L, (23L << 32) | 24L);
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.probeDisplayNamesByUuid.put(windUuid, "Wind Charge");
        server.probeTypesByUuid.put(windUuid, "minecraft:wind_charge");
        NbtCompound wind = entity("{Pos:[0.0d,64.0d,0.0d],UUID:[I;21,22,23,24]}");

        MinecraftEntityTypeProbe.fillMissingTypes(server, List.of(wind),
                Map.of(windUuid, "Wind Charge"), new ConcurrentHashMap<>());

        assertEquals("minecraft:wind_charge", id(wind));
        assertTrue(server.chatExecutedCommands.stream().anyMatch(command ->
                        command.startsWith("execute as " + windUuid
                                + " if entity @s[type=minecraft:wind_charge] run say rttype")),
                "同名类型应逐个候选用服务端类型谓词确认：" + server.chatExecutedCommands);
    }

    @Test
    void doesNotTreatDroppedArrowDisplayNameAsAnArrowEntity() {
        UUID itemUuid = new UUID((25L << 32) | 26L, (27L << 32) | 28L);
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.probeDisplayNamesByUuid.put(itemUuid, "Arrow");
        server.probeTypesByUuid.put(itemUuid, "minecraft:item");
        NbtCompound item = entity("{Pos:[0.0d,64.0d,0.0d],UUID:[I;25,26,27,28],"
                + "Item:{id:\"minecraft:arrow\",count:1b}}");

        MinecraftEntityTypeProbe.fillMissingTypes(server, List.of(item),
                Map.of(itemUuid, "Arrow"), new ConcurrentHashMap<>());

        assertNull(id(item), "掉落物显示名 Arrow 必须经类型谓词验证；实际类型是 minecraft:item");
        assertTrue(server.chatExecutedCommands.stream().anyMatch(command ->
                        command.startsWith("execute as " + itemUuid
                                + " if entity @s[type=minecraft:arrow] run say rttype")),
                server.chatExecutedCommands.toString());
    }

    @Test
    void reusesVerifiedTypesByUuidWithoutSendingAnotherProbe() {
        UUID uuid = new UUID((29L << 32) | 30L, (31L << 32) | 32L);
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.probeDisplayNamesByUuid.put(uuid, "Pig");
        server.probeTypesByUuid.put(uuid, "minecraft:pig");
        Map<UUID, String> cache = new ConcurrentHashMap<>();
        NbtCompound first = entity("{Pos:[0.0d,64.0d,0.0d],UUID:[I;29,30,31,32]}");

        MinecraftEntityTypeProbe.fillMissingTypes(server, List.of(first),
                Map.of(uuid, "Pig"), cache);
        int probes = server.chatExecutedCommands.size();
        NbtCompound refreshed = entity("{Pos:[0.0d,64.0d,0.0d],UUID:[I;29,30,31,32],CustomName:\"Bob\"}");
        MinecraftEntityTypeProbe.fillMissingTypes(server, List.of(refreshed),
                Map.of(uuid, "Bob"), cache);

        assertEquals(1, probes);
        assertEquals("minecraft:pig", id(first));
        assertEquals("minecraft:pig", id(refreshed), "已验证的 UUID 类型可直接复用，即使后来添加了自定义名称");
        assertEquals(probes, server.chatExecutedCommands.size(),
                "同一服务端会话内不应重复发送该 UUID 的类型验证");
    }
}
