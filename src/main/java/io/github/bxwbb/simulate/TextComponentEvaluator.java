package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把文本组件求值为 tellraw 使用的纯文本。
 * 支持文本、翻译、计分板、选择器、按键、NBT 存储以及 extra 子组件；样式和交互字段被忽略。
 */
final class TextComponentEvaluator {
    private static final Set<String> STYLE_KEYS = Set.of(
            "color", "colour", "bold", "italic", "underlined", "strikethrough", "obfuscated",
            "font", "insertion", "clickEvent", "click_event", "hoverEvent", "hover_event",
            "shadow_color", "shadowColor");

    private static final Map<String, String> COMMON_TRANSLATIONS = Map.ofEntries(
            Map.entry("chat.type.text", "<%s> %s"),
            Map.entry("chat.type.announcement", "[%s] %s"),
            Map.entry("chat.type.emote", "* %s %s"),
            Map.entry("chat.square_brackets", "[%s]"),
            Map.entry("multiplayer.player.joined", "%s joined the game"),
            Map.entry("multiplayer.player.joined.renamed", "%s (formerly known as %s) joined the game"),
            Map.entry("multiplayer.player.left", "%s left the game"),
            Map.entry("commands.message.display.incoming", "%s whispers to you: %s"),
            Map.entry("commands.message.display.outgoing", "You whisper to %s: %s"),
            Map.entry("death.attack.generic", "%1$s died"));

    private TextComponentEvaluator() {
    }

    static String evaluate(NbtTag component, NbtStorage storage, Scoreboard scoreboard) {
        if (component instanceof NbtString string) {
            return string.value();
        }
        if (component instanceof NbtList list) {
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                result.append(evaluate(list.get(i), storage, scoreboard));
            }
            return result.toString();
        }
        if (component instanceof NbtScalar scalar) {
            if (scalar instanceof NbtString string) return string.value();
            return scalarText(scalar);
        }
        if (component instanceof NbtCompound compound) {
            return evaluateCompound(compound, storage, scoreboard);
        }
        throw new CommandExecutionException("无效的文本组件：" + component.toSnbt());
    }

    private static String evaluateCompound(NbtCompound compound, NbtStorage storage, Scoreboard scoreboard) {
        String main = "";
        String typed = optionalString(compound, "type");
        if (typed != null) {
            int colon = typed.indexOf(':');
            if (colon >= 0) typed = typed.substring(colon + 1);
            main = switch (typed) {
                case "text" -> componentContent(compound, "text", "value", storage, scoreboard);
                case "translatable", "translation", "translate" -> evaluateTranslatable(compound, storage, scoreboard);
                case "score" -> evaluateScore(compound, scoreboard);
                case "selector" -> evaluateSelector(compound);
                case "keybind" -> evaluateKeybind(compound);
                case "nbt" -> evaluateNbt(compound, storage, scoreboard);
                case "storage" -> evaluateStorageComponent(compound, storage, scoreboard);
                default -> throw new CommandExecutionException("不支持的文本组件类型：" + typed);
            };
        } else if (compound.contains("text")) {
            main = componentContent(compound, "text", "value", storage, scoreboard);
        } else if (compound.contains("translate") || compound.contains("translatable")) {
            main = evaluateTranslatable(compound, storage, scoreboard);
        } else if (compound.contains("score")) {
            main = evaluateScore(compound, scoreboard);
        } else if (compound.contains("selector")) {
            main = evaluateSelector(compound);
        } else if (compound.contains("keybind")) {
            main = evaluateKeybind(compound);
        } else if (compound.contains("nbt")) {
            main = evaluateNbt(compound, storage, scoreboard);
        } else if (compound.contains("storage") && compound.contains("path")) {
            main = evaluateStorageComponent(compound, storage, scoreboard);
        } else if (compound.size() > 0 && compound.keys().stream().anyMatch(key -> !STYLE_KEYS.contains(key))) {
            throw new CommandExecutionException("无法识别的文本组件：" + compound.toSnbt());
        }
        StringBuilder result = new StringBuilder(main);
        NbtTag extra = compound.get("extra");
        if (extra == null) extra = compound.get("children");
        if (extra instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) result.append(evaluate(list.get(i), storage, scoreboard));
        } else if (extra != null) {
            result.append(evaluate(extra, storage, scoreboard));
        }
        return result.toString();
    }

    private static String componentContent(NbtCompound compound, String primaryKey, String aliasKey,
                                           NbtStorage storage, Scoreboard scoreboard) {
        NbtTag content = compound.get(primaryKey);
        if (content == null) content = compound.get(aliasKey);
        return content == null ? "" : evaluate(content, storage, scoreboard);
    }

    private static String evaluateTranslatable(NbtCompound compound, NbtStorage storage, Scoreboard scoreboard) {
        String key = optionalString(compound, "translate");
        if (key == null) key = optionalString(compound, "translatable");
        if (key == null) throw new CommandExecutionException("translate 文本组件需要 translate 字符串字段");
        String fallback = optionalString(compound, "fallback");
        NbtTag with = compound.get("with");
        List<String> arguments = new ArrayList<>();
        if (with instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) arguments.add(evaluate(list.get(i), storage, scoreboard));
        } else if (with != null) {
            arguments.add(evaluate(with, storage, scoreboard));
        }
        if (arguments.isEmpty()) {
            return fallback != null ? fallback : key;
        }
        String pattern = fallback != null ? fallback : COMMON_TRANSLATIONS.get(key);
        if (pattern == null) pattern = key;
        return formatTranslation(pattern, arguments);
    }

    private static String evaluateScore(NbtCompound compound, Scoreboard scoreboard) {
        NbtTag scoreTag = compound.get("score");
        if (!(scoreTag instanceof NbtCompound score)) {
            throw new CommandExecutionException("score 文本组件需要复合标签字段 score");
        }
        String name = optionalString(score, "name");
        String objective = optionalString(score, "objective");
        if (name == null || objective == null) {
            throw new CommandExecutionException("score 文本组件需要 name 和 objective 字符串字段");
        }
        Integer value = scoreboard == null ? null : scoreboard.get(name, objective);
        return value == null ? "" : Integer.toString(value);
    }

    private static String evaluateSelector(NbtCompound compound) {
        String selector = optionalString(compound, "selector");
        if (selector == null) throw new CommandExecutionException("selector 文本组件需要 selector 字符串字段");
        // 没有实体/世界模型，不解析选择器，直接保留其字面文本。
        return selector;
    }

    private static String evaluateKeybind(NbtCompound compound) {
        String keybind = optionalString(compound, "keybind");
        if (keybind == null) throw new CommandExecutionException("keybind 文本组件需要 keybind 字符串字段");
        return keybind;
    }

    private static String evaluateNbt(NbtCompound compound, NbtStorage storage, Scoreboard scoreboard) {
        String pathText = optionalString(compound, "nbt");
        if (pathText == null) pathText = optionalString(compound, "path");
        String storageId = optionalString(compound, "storage");
        if (pathText == null || storageId == null) {
            throw new CommandExecutionException("nbt 文本组件目前只支持 storage 来源，需要 nbt/path 和 storage 字符串字段");
        }
        return readNbtValues(pathText, storageId, compound, storage, scoreboard);
    }

    private static String evaluateStorageComponent(NbtCompound compound, NbtStorage storage, Scoreboard scoreboard) {
        String storageId = optionalString(compound, "storage");
        String pathText = optionalString(compound, "path");
        if (pathText == null) pathText = optionalString(compound, "nbt");
        if (storageId == null || pathText == null) {
            throw new CommandExecutionException("storage 文本组件需要 storage 和 path 字符串字段");
        }
        return readNbtValues(pathText, storageId, compound, storage, scoreboard);
    }

    private static String readNbtValues(String pathText, String storageId, NbtCompound component,
                                        NbtStorage storage, Scoreboard scoreboard) {
        if (!storageId.contains(":")) storageId = "minecraft:" + storageId;
        NbtCompound root = storage.findRoot(storageId);
        if (root == null) return "";
        List<NbtTag> values;
        try {
            values = NbtPath.parse(pathText).get(root);
        } catch (IllegalArgumentException exception) {
            throw new CommandExecutionException("NBT 文本组件路径无效：" + pathText);
        }
        String separator = optionalString(component, "separator");
        if (separator == null) separator = ", ";
        boolean interpret = truthy(component.get("interpret"));
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) result.append(separator);
            NbtTag value = values.get(i);
            if (interpret && value instanceof NbtString string) {
                try {
                    result.append(evaluate(SnbtParser.parse(string.value()), storage, scoreboard));
                } catch (RuntimeException exception) {
                    throw new CommandExecutionException("NBT 存储中的文本组件无效：" + string.value());
                }
            } else if (value instanceof NbtString string) {
                result.append(string.value());
            } else {
                result.append(value.toSnbt());
            }
        }
        return result.toString();
    }

    private static String formatTranslation(String pattern, List<String> arguments) {
        StringBuilder result = new StringBuilder();
        int nextArgument = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char current = pattern.charAt(i);
            if (current != '%' || i + 1 >= pattern.length()) {
                result.append(current);
                continue;
            }
            char next = pattern.charAt(i + 1);
            if (next == '%') {
                result.append('%');
                i++;
                continue;
            }
            int cursor = i + 1;
            int digitsStart = cursor;
            while (cursor < pattern.length() && Character.isDigit(pattern.charAt(cursor))) cursor++;
            int index;
            if (cursor > digitsStart && cursor < pattern.length() && pattern.charAt(cursor) == '$') {
                index = Integer.parseInt(pattern.substring(digitsStart, cursor)) - 1;
                cursor++;
            } else {
                cursor = i + 1;
                index = nextArgument;
            }
            if (cursor < pattern.length() && (pattern.charAt(cursor) == 's' || pattern.charAt(cursor) == 'd')) {
                if (index >= 0 && index < arguments.size()) {
                    result.append(arguments.get(index));
                } else {
                    result.append(pattern, i, cursor + 1);
                }
                if (cursor == i + 1) nextArgument++;
                i = cursor;
            } else {
                result.append(current);
            }
        }
        return result.toString();
    }

    private static String optionalString(NbtCompound compound, String key) {
        NbtTag tag = compound.get(key);
        return tag instanceof NbtString string ? string.value() : null;
    }

    private static boolean truthy(NbtTag tag) {
        if (tag == null) return false;
        if (tag instanceof NbtScalar scalar && !(scalar instanceof NbtString)) return scalar.asDouble() != 0;
        return false;
    }

    private static String scalarText(NbtScalar scalar) {
        return switch (scalar) {
            case NbtString string -> string.value();
            case NbtByte value -> value.value() == 1 ? "true" : value.value() == 0 ? "false"
                    : Byte.toString(value.value());
            case NbtShort value -> Short.toString(value.value());
            case NbtInt value -> Integer.toString(value.value());
            case NbtLong value -> Long.toString(value.value());
            case NbtFloat value -> Float.toString(value.value());
            case NbtDouble value -> Double.toString(value.value());
        };
    }
}
