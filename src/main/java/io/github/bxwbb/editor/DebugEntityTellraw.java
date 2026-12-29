package io.github.bxwbb.editor;

import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** 为游戏上下文树中显示 UUID 的顶层实体节点生成可点击传送的 tellraw 命令。 */
final class DebugEntityTellraw {
    private DebugEntityTellraw() {
    }

    /** 缺少 UUID、实体类型或合法位置时返回 null，避免发送无效命令。 */
    static String commandFor(NbtCompound entity) {
        if (entity == null) {
            return null;
        }
        String uuidText = DebugStorageTree.entityUuid(entity);
        if (uuidText == null) {
            return null;
        }
        String entityId = entity.get("id") instanceof NbtString id ? id.value() : null;
        if (entityId == null || entityId.isBlank()) {
            return null;
        }
        double[] position = position(entity);
        if (position == null) {
            return null;
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(uuidText);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        String coordinates = coordinateText(position[0]) + " " + coordinateText(position[1])
                + " " + coordinateText(position[2]);
        return "tellraw @a [{\"text\":\"[点击传送至 " + uuidText + "]\",\"color\":\"green\","
                + "\"underlined\":1b,"
                + "\"click_event\":{\"action\":\"run_command\",\"command\":\"tp " + coordinates + "\"},"
                + "\"hover_event\":{\"action\":\"show_entity\",\"uuid\":" + uuidArrayText(uuid)
                + ",\"id\":\"" + jsonText(entityId) + "\","
                + "\"name\":{\"selector\":\"" + uuidText + "\"}}}]";
    }

    private static double[] position(NbtCompound entity) {
        if (!(entity.get("Pos") instanceof NbtList pos) || pos.size() < 3) {
            return null;
        }
        double[] result = new double[3];
        for (int i = 0; i < 3; i++) {
            NbtTag value = pos.get(i);
            if (!(value instanceof NbtScalar) || value instanceof NbtString) {
                return null;
            }
            double coordinate = ((NbtScalar) value).asDouble();
            if (!Double.isFinite(coordinate)) {
                return null;
            }
            result[i] = coordinate;
        }
        return result;
    }

    private static String uuidArrayText(UUID uuid) {
        long most = uuid.getMostSignificantBits();
        long least = uuid.getLeastSignificantBits();
        return "[I;" + (int) (most >>> 32) + "," + (int) most + ","
                + (int) (least >>> 32) + "," + (int) least + "]";
    }

    /** 与调试命令镜像使用的坐标格式一致：普通十进制并去掉无意义的尾随零。 */
    private static String coordinateText(double value) {
        BigDecimal plain = BigDecimal.valueOf(value).stripTrailingZeros();
        if (plain.scale() > 15) {
            plain = plain.setScale(15, RoundingMode.HALF_UP).stripTrailingZeros();
        }
        return plain.toPlainString();
    }

    private static String jsonText(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
