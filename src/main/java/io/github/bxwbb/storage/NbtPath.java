package io.github.bxwbb.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * NBT 路径及 storage 内的读写操作。
 *
 * <p>路径由键和下标选择器组成，例如 {@code stack[-1].name} 或 {@code list[0,2][]}。
 * 空下标 {@code []} 选中列表或数组的全部元素。下标 {@code -1} 表示最后一个元素。</p>
 */
public final class NbtPath {

    public sealed interface Step permits Key, Indexes {
    }

    public record Key(String key) implements Step {
        public Key {
            Objects.requireNonNull(key, "key");
        }
    }

    public record Indexes(List<Integer> indexes, boolean all) implements Step {
        public Indexes {
            indexes = List.copyOf(indexes);
        }
    }

    private final String text;
    private final List<Step> steps;

    private NbtPath(String text, List<Step> steps) {
        this.text = text;
        this.steps = List.copyOf(steps);
    }

    public static NbtPath parse(String input) {
        return new PathReader(input).read();
    }

    public String describe() {
        return text;
    }

    public List<Step> steps() {
        return steps;
    }

    public List<NbtTag> get(NbtCompound root) {
        List<NbtTag> result = new ArrayList<>();
        for (Slot slot : locateExisting(root)) {
            result.add(slot.get());
        }
        return Collections.unmodifiableList(result);
    }

    /** 读取单个结果；不存在或有多个结果时返回 null。 */
    public NbtTag getOne(NbtCompound root) {
        List<NbtTag> tags = get(root);
        return tags.size() == 1 ? tags.getFirst() : null;
    }

    public boolean exists(NbtCompound root) {
        return !locateExisting(root).isEmpty();
    }

    /**
     * 覆盖已有目标；目标完全不存在且路径全为普通键时创建缺失的复合标签。
     *
     * @return 被修改的目标数，路径不适用时为 0
     */
    public int set(NbtCompound root, NbtTag value) {
        Objects.requireNonNull(value, "value");
        List<Slot> targets = locateExisting(root);
        if (targets.isEmpty()) {
            return createPlainKeyPath(root, value);
        }
        for (Slot target : targets) {
            target.validate(value);
        }
        int changed = 0;
        for (Slot target : targets) {
            if (!Objects.equals(target.get(), value)) {
                target.set(value.copy());
                changed++;
            }
        }
        return changed;
    }

    /** 递归合并复合标签。缺失的目标按 set 的规则创建；返回内容发生变化的目标数。 */
    public int merge(NbtCompound root, NbtCompound value) {
        List<Slot> targets = locateExisting(root);
        if (targets.isEmpty()) {
            return createPlainKeyPath(root, value.copy());
        }
        for (Slot target : targets) {
            if (!(target.get() instanceof NbtCompound)) {
                throw new IncorrectOperationException("merge 的目标不是复合标签");
            }
        }
        int changed = 0;
        for (Slot target : targets) {
            NbtCompound compound = (NbtCompound) target.get();
            NbtCompound before = compound.copy();
            compound.merge(value.copy());
            if (!before.equals(compound)) {
                changed++;
            }
        }
        return changed;
    }

    public int append(NbtCompound root, NbtTag value) {
        return add(root, value, AddMode.APPEND, -1);
    }

    public int prepend(NbtCompound root, NbtTag value) {
        return add(root, value, AddMode.PREPEND, -1);
    }

    public int insert(NbtCompound root, int index, NbtTag value) {
        return add(root, value, AddMode.INSERT, index);
    }

    private enum AddMode {
        APPEND, PREPEND, INSERT
    }

    private int add(NbtCompound root, NbtTag source, AddMode mode, int index) {
        List<Slot> targets = locateExisting(root);
        if (targets.isEmpty()) {
            if (mode == AddMode.INSERT || !isPlainKeyChain()) {
                return 0;
            }
            NbtList list = new NbtList();
            list.addLast(source.copy());
            return createPlainKeyPath(root, list);
        }

        for (Slot target : targets) {
            NbtTag current = target.get();
            if (!(current instanceof NbtList) && !(current instanceof NbtArray)) {
                throw new IncorrectOperationException(
                        "append/prepend/insert 的目标不是列表或数组，实际为 "
                                + current.getClass().getSimpleName());
            }
            if (mode == AddMode.INSERT && (index < 0 || index > sizeOf(current))) {
                throw new IncorrectOperationException(
                        "insert 下标越界：" + index + "，列表长度为 " + sizeOf(current));
            }
            target.validate(source);
        }
        for (Slot target : targets) {
            NbtTag current = target.get();
            if (current instanceof NbtList list) {
                switch (mode) {
                    case APPEND -> list.addLast(source.copy());
                    case PREPEND -> list.addFirst(source.copy());
                    case INSERT -> list.insert(index, source.copy());
                }
            } else if (current instanceof NbtArray array) {
                switch (mode) {
                    case APPEND -> array.addLast(source.copy());
                    case PREPEND -> array.addFirst(source.copy());
                    case INSERT -> array.insert(index, source.copy());
                }
            }
        }
        return targets.size();
    }

    private static int sizeOf(NbtTag tag) {
        return tag instanceof NbtList list ? list.size() : ((NbtArray) tag).size();
    }

    /** 使用给定的数字运算修改现有数值目标；类型保持为目标原来的类型。 */
    public int compute(NbtCompound root, String operator, NbtScalar argument) {
        List<Slot> targets = locateExisting(root);
        if (targets.isEmpty()) {
            return 0;
        }
        List<NbtTag> replacements = new ArrayList<>(targets.size());
        for (Slot target : targets) {
            NbtTag current = target.get();
            if (!(current instanceof NbtScalar)) {
                throw new IncorrectOperationException(
                        "compute 的目标必须是数字，实际为 " + current.getClass().getSimpleName());
            }
            try {
                replacements.add(NbtOperations.compute(current, operator, argument));
            } catch (ArithmeticException exception) {
                throw new IncorrectOperationException("compute 运算失败：" + exception.getMessage());
            }
        }
        for (int i = 0; i < targets.size(); i++) {
            Slot target = targets.get(i);
            NbtTag replacement = replacements.get(i);
            target.validate(replacement);
            target.set(replacement);
        }
        return targets.size();
    }

    /** 删除所有选中的标签。 */
    public int remove(NbtCompound root) {
        List<Slot> targets = locateExisting(root);
        if (targets.isEmpty()) {
            return 0;
        }
        int removed = 0;
        Map<Object, TreeSet<Integer>> listIndexes = new IdentityHashMap<>();
        Map<Object, TreeSet<Integer>> arrayIndexes = new IdentityHashMap<>();
        for (Slot target : targets) {
            if (target instanceof CompoundSlot compound) {
                compound.remove();
                removed++;
            } else if (target instanceof ListSlot listSlot) {
                listIndexes.computeIfAbsent(listSlot.owner, ignored -> new TreeSet<>()).add(listSlot.index);
            } else if (target instanceof ArraySlot arraySlot) {
                arrayIndexes.computeIfAbsent(arraySlot.owner, ignored -> new TreeSet<>()).add(arraySlot.index);
            }
        }
        for (Map.Entry<Object, TreeSet<Integer>> entry : listIndexes.entrySet()) {
            NbtList list = (NbtList) entry.getKey();
            for (int index : entry.getValue().reversed()) {
                list.remove(index);
                removed++;
            }
        }
        for (Map.Entry<Object, TreeSet<Integer>> entry : arrayIndexes.entrySet()) {
            NbtArray array = (NbtArray) entry.getKey();
            for (int index : entry.getValue().reversed()) {
                array.remove(index);
                removed++;
            }
        }
        return removed;
    }

    private int createPlainKeyPath(NbtCompound root, NbtTag value) {
        if (!isPlainKeyChain()) {
            return 0;
        }
        NbtCompound current = root;
        for (int i = 0; i < steps.size() - 1; i++) {
            String key = ((Key) steps.get(i)).key();
            NbtTag child = current.get(key);
            if (child == null) {
                NbtCompound created = new NbtCompound();
                current.put(key, created);
                current = created;
            } else if (child instanceof NbtCompound compound) {
                current = compound;
            } else {
                return 0;
            }
        }
        current.put(((Key) steps.getLast()).key(), value.copy());
        return 1;
    }

    private boolean isPlainKeyChain() {
        for (Step step : steps) {
            if (!(step instanceof Key)) {
                return false;
            }
        }
        return true;
    }

    private List<Slot> locateExisting(NbtCompound root) {
        List<Slot> current = new ArrayList<>();
        current.add(new RootSlot(root));
        for (Step step : steps) {
            List<Slot> next = new ArrayList<>();
            if (step instanceof Key key) {
                for (Slot slot : current) {
                    NbtTag value = slot.get();
                    if (value instanceof NbtCompound compound && compound.contains(key.key())) {
                        next.add(new CompoundSlot(compound, key.key()));
                    }
                }
            } else if (step instanceof Indexes indexes) {
                for (Slot slot : current) {
                    NbtTag value = slot.get();
                    if (value instanceof NbtList list) {
                        if (indexes.all()) {
                            for (int i = 0; i < list.size(); i++) {
                                next.add(new ListSlot(list, i));
                            }
                        } else {
                            for (int requested : indexes.indexes()) {
                                int resolved = resolveIndex(requested, list.size());
                                if (resolved >= 0) {
                                    next.add(new ListSlot(list, resolved));
                                }
                            }
                        }
                    } else if (value instanceof NbtArray array) {
                        if (indexes.all()) {
                            for (int i = 0; i < array.size(); i++) {
                                next.add(new ArraySlot(array, i));
                            }
                        } else {
                            for (int requested : indexes.indexes()) {
                                int resolved = resolveIndex(requested, array.size());
                                if (resolved >= 0) {
                                    next.add(new ArraySlot(array, resolved));
                                }
                            }
                        }
                    } else if (value instanceof NbtCompound compound && indexes.all()) {
                        // [] 对复合标签表示全部值，按插入顺序选择。
                        for (String key : compound.keys()) {
                            next.add(new CompoundSlot(compound, key));
                        }
                    }
                }
            }
            current = next;
            if (current.isEmpty()) {
                break;
            }
        }
        return current;
    }

    private static int resolveIndex(int requested, int size) {
        int index = requested < 0 ? size + requested : requested;
        return index >= 0 && index < size ? index : -1;
    }

    private sealed interface Slot permits RootSlot, CompoundSlot, ListSlot, ArraySlot {
        NbtTag get();

        void set(NbtTag value);

        default void validate(NbtTag value) {
        }
    }

    private record RootSlot(NbtCompound root) implements Slot {
        @Override
        public NbtTag get() {
            return root;
        }

        @Override
        public void set(NbtTag value) {
            throw new UnsupportedOperationException("不能替换 storage 根标签");
        }
    }

    private record CompoundSlot(NbtCompound owner, String key) implements Slot {
        @Override
        public NbtTag get() {
            return owner.require(key);
        }

        @Override
        public void set(NbtTag value) {
            owner.put(key, value);
        }

        public void remove() {
            owner.remove(key);
        }
    }

    private record ListSlot(NbtList owner, int index) implements Slot {
        @Override
        public NbtTag get() {
            return owner.get(index);
        }

        @Override
        public void set(NbtTag value) {
            owner.set(index, value);
        }
    }

    private record ArraySlot(NbtArray owner, int index) implements Slot {
        @Override
        public NbtTag get() {
            return owner.get(index);
        }

        @Override
        public void validate(NbtTag value) {
            boolean valid = switch (owner) {
                case NbtByteArray ignored -> value instanceof NbtByte;
                case NbtIntArray ignored -> value instanceof NbtInt;
                case NbtLongArray ignored -> value instanceof NbtLong;
            };
            if (!valid) {
                throw new IncorrectOperationException(
                        "数组元素类型不匹配：目标为 " + owner.getClass().getSimpleName()
                                + "，值为 " + value.getClass().getSimpleName());
            }
        }

        @Override
        public void set(NbtTag value) {
            owner.set(index, value);
        }
    }

    /** 解析独立路径字符串，例如谓词扩展中的 "user.level"。 */
    private static final class PathReader {
        private final String input;
        private int position;
        private final List<Step> steps = new ArrayList<>();

        private PathReader(String input) {
            this.input = Objects.requireNonNull(input, "path");
        }

        private NbtPath read() {
            skipWhitespace();
            readKey();
            while (position < input.length()) {
                skipWhitespace();
                if (position >= input.length()) {
                    break;
                }
                char c = input.charAt(position);
                if (c == '[') {
                    readIndexes();
                } else if (c == '.') {
                    position++;
                    skipWhitespace();
                    readKey();
                } else {
                    throw error("期待 '.'、'[' 或路径结尾");
                }
            }
            if (steps.isEmpty()) {
                throw error("路径不能为空");
            }
            return new NbtPath(input, steps);
        }

        private void readKey() {
            skipWhitespace();
            if (position >= input.length()) {
                throw error("缺少键名");
            }
            char c = input.charAt(position);
            String key;
            if (c == '"' || c == '\'') {
                int start = position;
                char quote = c;
                position++;
                boolean escaped = false;
                boolean closed = false;
                while (position < input.length()) {
                    char current = input.charAt(position++);
                    if (escaped) {
                        escaped = false;
                    } else if (current == '\\') {
                        escaped = true;
                    } else if (current == quote) {
                        closed = true;
                        break;
                    }
                }
                if (!closed) {
                    throw error("带引号的键没有闭合");
                }
                key = NbtStrings.unquote(input.substring(start, position));
            } else {
                int start = position;
                while (position < input.length() && isKeyChar(input.charAt(position))) {
                    position++;
                }
                if (start == position) {
                    throw error("缺少键名");
                }
                key = input.substring(start, position);
            }
            steps.add(new Key(key));
        }

        private void readIndexes() {
            position++; // [
            skipWhitespace();
            List<Integer> indexes = new ArrayList<>();
            boolean all = false;
            if (position < input.length() && input.charAt(position) == ']') {
                all = true;
                position++;
            } else {
                while (true) {
                    skipWhitespace();
                    int numberStart = position;
                    if (position < input.length() && (input.charAt(position) == '+'
                            || input.charAt(position) == '-')) {
                        position++;
                    }
                    while (position < input.length() && Character.isDigit(input.charAt(position))) {
                        position++;
                    }
                    if (numberStart == position) {
                        throw error("下标必须是整数");
                    }
                    try {
                        indexes.add(Integer.parseInt(input.substring(numberStart, position)));
                    } catch (NumberFormatException exception) {
                        throw error("下标超出整数范围");
                    }
                    skipWhitespace();
                    if (position >= input.length()) {
                        throw error("下标选择器缺少 ']'");
                    }
                    char c = input.charAt(position++);
                    if (c == ']') {
                        break;
                    }
                    if (c != ',') {
                        throw error("下标之间需要逗号");
                    }
                }
            }
            if (all) {
                steps.add(new Indexes(List.of(), true));
            } else {
                if (indexes.isEmpty()) {
                    throw error("下标选择器不能为空");
                }
                steps.add(new Indexes(indexes, false));
            }
        }

        private static boolean isKeyChar(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '+' || c == '-';
        }

        private void skipWhitespace() {
            while (position < input.length() && Character.isWhitespace(input.charAt(position))) {
                position++;
            }
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException("无效的 NBT 路径 \"" + input + "\"（位置 "
                    + (position + 1) + "）：" + message);
        }
    }
}
