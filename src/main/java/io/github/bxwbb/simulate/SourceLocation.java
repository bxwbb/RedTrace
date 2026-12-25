package io.github.bxwbb.simulate;

/** 一个函数文件中的物理行。 */
public record SourceLocation(String source, int line) {

    @Override
    public String toString() {
        return source + ":" + line;
    }
}
