package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minecraft Java 版 26.3 实体类型 ID 与英文显示名的对应关系。
 *
 * <p>服务端 {@code data get entity} 不返回实体的类型 ID，但反馈前缀是实体显示名。
 * 这里用客户端语言文件中的 {@code entity.minecraft.*} 名称反查候选类型 ID；调用方
 * 再用服务端 {@code type=...} 谓词确认，避免掉落物等其他实体因同名显示而被误判。
 * 同一个显示名可能对应多个类型（例如两种 Wind Charge），候选列表会全部返回。</p>
 */
public final class VanillaEntityTypes {
    private static final Map<String, List<String>> TYPES_BY_DISPLAY_NAME = load();

    private VanillaEntityTypes() {
    }

    /**
     * 按英文显示名查找唯一对应的实体类型 ID；找不到或存在歧义时返回空。
     */
    public static Optional<String> typeForDisplayName(String displayName) {
        if (displayName == null) {
            return Optional.empty();
        }
        List<String> types = TYPES_BY_DISPLAY_NAME.get(displayName);
        return types != null && types.size() == 1 ? Optional.of(types.getFirst()) : Optional.empty();
    }

    /** 按英文显示名返回所有候选实体类型 ID；名字不存在时返回空列表。 */
    public static List<String> typesForDisplayName(String displayName) {
        if (displayName == null) {
            return List.of();
        }
        return TYPES_BY_DISPLAY_NAME.getOrDefault(displayName, List.of());
    }

    private static Map<String, List<String>> load() {
        String text;
        try (InputStream input = VanillaEntityTypes.class.getResourceAsStream(
                "/vanilla/entity_names.json")) {
            if (input == null) {
                throw new IllegalStateException("缺少内置原版实体显示名数据");
            }
            text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("无法读取内置原版实体显示名数据", exception);
        }
        NbtTag parsed = SnbtParser.parse(text);
        if (!(parsed instanceof NbtCompound names)) {
            throw new IllegalStateException("内置原版实体显示名数据格式错误");
        }
        Map<String, List<String>> reverse = new LinkedHashMap<>();
        for (String id : names.keys()) {
            NbtTag value = names.get(id);
            if (!(value instanceof NbtString displayName) || displayName.value().isEmpty()) {
                throw new IllegalStateException("内置原版实体显示名数据缺少显示名：" + id);
            }
            reverse.computeIfAbsent(displayName.value(), ignored -> new ArrayList<>()).add(id);
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : reverse.entrySet()) {
            result.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(result);
    }
}
