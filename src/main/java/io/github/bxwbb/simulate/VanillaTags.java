package io.github.bxwbb.simulate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 读取随程序发布的 Minecraft Java 版 26.3 原版标签数据。
 *
 * <p>原版标签并不在服务端 jar 中；这里使用客户端 jar 内置的 {@code data/minecraft/tags}
 * 文件，让离线模拟和没有下载客户端的调试环境也能解析这些标签。</p>
 */
final class VanillaTags {
    private static final String ENTITY_TYPE_DIRECTORY =
            "/vanilla/data/minecraft/tags/entity_type/";
    private static final String ITEM_DIRECTORY =
            "/vanilla/data/minecraft/tags/item/";

    private VanillaTags() {
    }

    /** 读取内置实体类型标签 JSON；不存在或路径不安全时返回空。 */
    static Optional<String> loadEntityType(String namespace, String path) throws IOException {
        return load(ENTITY_TYPE_DIRECTORY, namespace, path);
    }

    /** 读取内置物品标签 JSON；不存在或路径不安全时返回空。 */
    static Optional<String> loadItem(String namespace, String path) throws IOException {
        return load(ITEM_DIRECTORY, namespace, path);
    }

    private static Optional<String> load(String directory, String namespace, String path)
            throws IOException {
        if (!"minecraft".equals(namespace) || !isSafePath(path)) {
            return Optional.empty();
        }
        try (InputStream input = VanillaTags.class.getResourceAsStream(
                directory + path + ".json")) {
            if (input == null) {
                return Optional.empty();
            }
            return Optional.of(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static boolean isSafePath(String path) {
        if (path == null || path.isEmpty() || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
