package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerCommandOutput;
import io.github.bxwbb.server.MinecraftServerLifecycle;
import io.github.bxwbb.simulate.VanillaEntityTypes;
import io.github.bxwbb.storage.NbtArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 从服务端反馈中的实体显示名推断候选类型，再经服务端类型谓词验证，给缺少 {@code id}
 * 的服务端实体补回类型。
 *
 * <p>服务端 {@code data get entity} 不返回实体的类型 ID，但命令反馈的前缀是实体显示名。
 * 显示名先映射成候选类型，再用服务端 {@code if entity @s[type=...]} 逐个验证，验证通过后
 * 才写入 {@code id}。这样掉落物虽然也可能显示为 {@code Arrow}，但不会被误判成箭实体；
 * 带自定义名称的实体不参与推测。</p>
 */
final class MinecraftEntityTypeProbe {
    /** 类型探测只是补全辅助信息，等待过久不应阻塞实体刷新。 */
    static final long PROBE_TIMEOUT_MILLIS = 2_000;
    private static final String TOKEN_PREFIX = "rttype";

    private record Target(NbtCompound entity, UUID uuid) {
    }

    record SayLine(String displayName, String message) {
    }

    private MinecraftEntityTypeProbe() {
    }

    /** 为列表中缺少 id 的实体批量探测类型；探测失败只影响类型补全，不使实体刷新失败。 */
    static void fillMissingTypes(MinecraftServerLifecycle lifecycle, List<NbtCompound> entities,
                                 Map<UUID, String> displayNames, Map<UUID, String> knownTypes) {
        if (displayNames == null) {
            return;
        }
        List<Target> targets = new ArrayList<>();
        for (NbtCompound entity : entities) {
            if (entity.get("id") != null) {
                continue;
            }
            UUID uuid = uuidOf(entity);
            if (uuid == null) {
                continue;
            }
            if (knownTypes != null) {
                String known = knownTypes.get(uuid);
                if (known != null) {
                    entity.put("id", new NbtString(known));
                    continue;
                }
            }
            if (entity.get("CustomName") == null) {
                targets.add(new Target(entity, uuid));
            }
        }
        if (targets.isEmpty() || lifecycle == null) {
            return;
        }
        try {
            resolveTypes(lifecycle, targets, displayNames, knownTypes);
        } catch (IOException | RuntimeException ignored) {
            // 类型补全是辅助信息；服务器连接问题由后续正式命令报告，不在这里伪造类型。
        }
    }

    private static void resolveTypes(MinecraftServerLifecycle lifecycle, List<Target> targets,
                                     Map<UUID, String> displayNames,
                                     Map<UUID, String> knownTypes)
            throws IOException {
        String batch = TOKEN_PREFIX + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 10);
        Map<String, Target> tokens = new LinkedHashMap<>();
        Map<String, String> tokenTypes = new LinkedHashMap<>();
        List<String> commands = new ArrayList<>();
        int index = 0;
        for (Target target : targets) {
            String displayName = displayNames.get(target.uuid());
            for (String candidate : VanillaEntityTypes.typesForDisplayName(displayName)) {
                String token = batch + "-" + index++;
                tokens.put(token, target);
                tokenTypes.put(token, candidate);
                commands.add("execute as " + target.uuid()
                        + " if entity @s[type=" + candidate + "] run say " + token);
            }
        }
        if (commands.isEmpty()) {
            return;
        }
        MinecraftServerCommandOutput output =
                lifecycle.executeWithChat(commands, PROBE_TIMEOUT_MILLIS);
        for (String line : output.lines()) {
            SayLine say = parseSayLine(line);
            if (say == null) continue;
            Target target = tokens.get(say.message());
            if (target == null || target.entity().get("id") != null) continue;
            String type = tokenTypes.get(say.message());
            target.entity().put("id", new NbtString(type));
            if (knownTypes != null) {
                knownTypes.put(target.uuid(), type);
            }
        }
    }

    /** 解析已经去掉日志前缀的实体 say 行：{@code [Pig] <token>}。 */
    static SayLine parseSayLine(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.strip();
        int marker = text.lastIndexOf("]: ");
        if (marker >= 0) {
            text = text.substring(marker + 3).strip();
        }
        if (text.startsWith("[Not Secure]")) {
            text = text.substring("[Not Secure]".length()).stripLeading();
        }
        if (!text.startsWith("[")) {
            return null;
        }
        int close = text.indexOf("] ", 1);
        if (close < 0) {
            return null;
        }
        String displayName = text.substring(1, close);
        String message = text.substring(close + 2).strip();
        return displayName.isEmpty() || message.isEmpty()
                ? null : new SayLine(displayName, message);
    }

    private static UUID uuidOf(NbtCompound entity) {
        if (!(entity.get("UUID") instanceof NbtArray array) || array.size() != 4) {
            return null;
        }
        NbtTag first = array.get(0);
        NbtTag second = array.get(1);
        NbtTag third = array.get(2);
        NbtTag fourth = array.get(3);
        if (!(first instanceof NbtScalar a) || !(second instanceof NbtScalar b)
                || !(third instanceof NbtScalar c) || !(fourth instanceof NbtScalar d)) {
            return null;
        }
        long most = (a.asLong() << 32) | (b.asLong() & 0xffffffffL);
        long least = (c.asLong() << 32) | (d.asLong() & 0xffffffffL);
        return new UUID(most, least);
    }
}
