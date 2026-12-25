package io.github.bxwbb.parser;

import io.github.bxwbb.antlr.ErrorCollector;
import io.github.bxwbb.antlr.McFunctionLexer;
import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtByteArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtIntArray;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtLongArray;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import io.github.bxwbb.storage.NbtStrings;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;

/** 把 ANTLR 的 snbt 语法树转换为带类型的 NBT 标签。 */
public final class SnbtParser {

    private SnbtParser() {
    }

    /** 独立解析一个字面量，供库调用者和测试使用。 */
    public static NbtTag parse(String literal) {
        // 独立调用时允许排版用的换行；函数文件中的 SNBT 仍然必须写在同一行。
        literal = literal.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
        ErrorCollector errors = new ErrorCollector("<snbt>");
        McFunctionLexer lexer = new McFunctionLexer(CharStreams.fromString(literal));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        McFunctionParser parser = new McFunctionParser(tokens);
        lexer.removeErrorListeners();
        parser.removeErrorListeners();
        lexer.addErrorListener(errors);
        parser.addErrorListener(errors);
        McFunctionParser.SnbtRootContext root = parser.snbtRoot();
        if (errors.hasErrors()) {
            throw new IllegalArgumentException("无效的 SNBT：" + errors.formatDiagnostics());
        }
        try {
            return build(root.snbt());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("无效的 SNBT：" + exception.getMessage(), exception);
        }
    }

    public static NbtTag build(McFunctionParser.SnbtContext context) {
        if (context.LBRACE() != null) {
            NbtCompound compound = new NbtCompound();
            for (McFunctionParser.SnbtPairContext pair : context.snbtPair()) {
                String key = keyText(pair);
                compound.put(key, build(pair.snbt()));
            }
            return compound;
        }
        if (context.LBRACK() != null) {
            NbtList list = new NbtList();
            for (McFunctionParser.SnbtContext element : context.snbt()) {
                list.addLast(build(element));
            }
            return list;
        }
        if (context.typedArray() != null) {
            return buildTypedArray(context.typedArray());
        }
        if (context.STRING() != null) {
            return new NbtString(NbtStrings.unquote(context.STRING().getText()));
        }
        if (context.NUMBER() != null) {
            return parseNumber(context.NUMBER().getText());
        }
        if (context.name() != null) {
            String text = context.getText();
            if (text.equals("true")) {
                return new NbtByte((byte) 1);
            }
            if (text.equals("false")) {
                return new NbtByte((byte) 0);
            }
            // SNBT 允许不带引号的字符串，例如 data modify ... set value hello
            return new NbtString(text);
        }
        throw new IllegalArgumentException("无法识别的 SNBT 字面量：" + context.getText());
    }

    private static String keyText(McFunctionParser.SnbtPairContext pair) {
        String text = pair.getChild(0).getText();
        if (pair.STRING() != null) {
            return NbtStrings.unquote(text);
        }
        return text;
    }

    private static NbtTag buildTypedArray(McFunctionParser.TypedArrayContext context) {
        String type = context.ID().getText();
        return switch (type) {
            case "B" -> {
                NbtByteArray array = new NbtByteArray();
                for (McFunctionParser.SnbtContext element : context.snbt()) {
                    requireType(element, NbtByte.class, type);
                    array.addLast(build(element));
                }
                yield array;
            }
            case "I" -> {
                NbtIntArray array = new NbtIntArray();
                for (McFunctionParser.SnbtContext element : context.snbt()) {
                    requireType(element, NbtInt.class, type);
                    array.addLast(build(element));
                }
                yield array;
            }
            case "L" -> {
                NbtLongArray array = new NbtLongArray();
                for (McFunctionParser.SnbtContext element : context.snbt()) {
                    requireType(element, NbtLong.class, type);
                    array.addLast(build(element));
                }
                yield array;
            }
            default -> throw new IllegalArgumentException(
                    "数组类型只能是 B、I 或 L，实际为 " + type);
        };
    }

    private static void requireType(McFunctionParser.SnbtContext element, Class<? extends NbtTag> expected,
                                    String arrayType) {
        if (element.NUMBER() == null && element.name() == null) {
            throw new IllegalArgumentException("[" + arrayType + ";...] 的元素必须是数字字面量");
        }
        NbtTag tag = build(element);
        if (!expected.isInstance(tag)) {
            String suffix = switch (arrayType) {
                case "B" -> "b";
                case "I" -> "无后缀";
                case "L" -> "L";
                default -> "";
            };
            throw new IllegalArgumentException(
                    "[" + arrayType + ";...] 的元素类型不匹配，需要 " + suffix + " 数字，实际为 " + tag.toSnbt());
        }
    }

    private static NbtTag parseNumber(String raw) {
        char last = raw.charAt(raw.length() - 1);
        boolean suffixed = Character.isLetter(last);
        String body = suffixed ? raw.substring(0, raw.length() - 1) : raw;
        try {
            if (!suffixed) {
                if (body.indexOf('.') >= 0 || body.indexOf('e') >= 0 || body.indexOf('E') >= 0) {
                    float value = Float.parseFloat(body);
                    if (!Float.isFinite(value)) {
                        throw new IllegalArgumentException("浮点数超出 float 范围：" + raw);
                    }
                    return new NbtFloat(value);
                }
                return new NbtInt(Integer.parseInt(body));
            }
            return switch (Character.toLowerCase(last)) {
                case 'b' -> new NbtByte(Byte.parseByte(body));
                case 's' -> new NbtShort(Short.parseShort(body));
                case 'l' -> new NbtLong(Long.parseLong(body));
                case 'f' -> {
                    float value = Float.parseFloat(body);
                    if (!Float.isFinite(value)) {
                        throw new IllegalArgumentException("浮点数超出 float 范围：" + raw);
                    }
                    yield new NbtFloat(value);
                }
                case 'd' -> finiteDouble(Double.parseDouble(body));
                default -> throw new IllegalArgumentException("无法识别的数字后缀：" + raw);
            };
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("无效或超出范围的数字字面量：" + raw, exception);
        }
    }

    private static NbtDouble finiteDouble(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("浮点数超出 double 范围");
        }
        return new NbtDouble(value);
    }
}
