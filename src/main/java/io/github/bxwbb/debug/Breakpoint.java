package io.github.bxwbb.debug;

/**
 * 调试会话中的一个断点快照。所有字段都是只读的，修改断点请调用 DebugSession 的方法。
 *
 * @param id        会话内唯一且递增的 id
 * @param source    设置时给出的来源：函数 id 或源码文件路径
 * @param line      从 1 开始的物理行号
 * @param enabled   是否启用
 * @param condition 可选的内联谓词 SNBT（true/false 或带 type 的复合标签），null 表示无条件
 * @param hitCount  条件和位置都命中并导致暂停的次数
 * @param verified  是否已在一次实际执行中看到该可执行行
 */
public record Breakpoint(long id, String source, int line, boolean enabled, String condition,
                         int hitCount, boolean verified) {
}
