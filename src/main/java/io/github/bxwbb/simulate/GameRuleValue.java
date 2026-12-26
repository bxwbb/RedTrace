package io.github.bxwbb.simulate;

import java.util.Objects;

/** 一条游戏规则的当前值；type 决定 booleanValue 或 integerValue 哪个有效。 */
public record GameRuleValue(GameRuleType type, boolean booleanValue, int integerValue) {
    public GameRuleValue {
        Objects.requireNonNull(type, "type");
    }

    public static GameRuleValue of(boolean value) {
        return new GameRuleValue(GameRuleType.BOOLEAN, value, 0);
    }

    public static GameRuleValue of(int value) {
        return new GameRuleValue(GameRuleType.INTEGER, false, value);
    }

    public boolean asBoolean() {
        if (type != GameRuleType.BOOLEAN) throw new IllegalStateException("该游戏规则不是布尔类型：" + type);
        return booleanValue;
    }

    public int asInteger() {
        if (type != GameRuleType.INTEGER) throw new IllegalStateException("该游戏规则不是整数类型：" + type);
        return integerValue;
    }

    @Override
    public String toString() {
        return type == GameRuleType.BOOLEAN ? Boolean.toString(booleanValue) : Integer.toString(integerValue);
    }
}
