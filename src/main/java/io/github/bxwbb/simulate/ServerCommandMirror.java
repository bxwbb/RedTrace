package io.github.bxwbb.simulate;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 把模拟执行成功的最终命令同步到真实 Minecraft 服务端。
 *
 * <p>本地解释器仍决定函数调用、宏展开、条件分支和执行顺序；它实际执行成功且不是
 * {@code execute}/{@code function}/{@code return} 这些调度容器的命令，会按执行顺序逐条
 * 回调。宏函数传入的是已经替换参数后的命令文本。回调抛出的异常会作为该命令的执行错误上报。</p>
 */
@FunctionalInterface
public interface ServerCommandMirror {
    ServerCommandMirror NOOP = command -> { };

    /**
     * 同步一条已经过宏展开、保留原始空白的最终命令文本（不含开头的 {@code /}）。
     *
     * @throws IOException 服务端不可用、命令写入失败或等待服务端就绪时被中断
     */
    void mirror(String command) throws IOException;

    /**
     * 同步执行一条命令并返回服务端文本反馈，供需要回读结果的调试命令适配器使用。
     * 返回空 Optional 表示当前回调不支持同步执行；支持同步执行的实现可以返回空列表，
     * 表示命令执行完成但没有文本反馈或等待超时。
     */
    default Optional<List<String>> execute(String command) throws IOException {
        return Optional.empty();
    }

    /**
     * 读取一个引用方块的服务端方块实体数据。返回空 Optional 表示当前通道不支持或无法确定；
     * 支持时返回的方块只需带有 hasBlockEntity 三态和 nbt，其他字段由调用方保留。
     */
    default Optional<ReferencedBlock> loadBlockEntity(String dimension, int x, int y, int z)
            throws IOException {
        return Optional.empty();
    }

    /**
     * 在服务端对一个方块谓词求值，供本地无法确定类型/状态/NBT 时使用。
     * 返回空 Optional 表示当前通道不支持探测。
     */
    default Optional<Boolean> testBlockPredicate(String dimension, int x, int y, int z,
                                                 BlockPredicate predicate) throws IOException {
        return Optional.empty();
    }

    /**
     * 在执行需要读取计分板的函数命令前同步服务端状态。默认不执行任何操作；调试模式用它
     * 刷新实体与非 dummy 计分项分数。抛出的 IOException 会作为当前命令的执行错误上报。
     */
    default void syncBeforeCommand(MinecraftContext context) throws IOException {
    }

    /**
     * 按当前命令的读取计划刷新具体分数；默认实现回退到旧的整表刷新，
     * 自定义镜像可以覆盖此方法只查询需要的持有者和记分项。
     */
    default void syncBeforeCommand(MinecraftContext context, ScoreboardSyncPlan plan) throws IOException {
        syncBeforeCommand(context);
    }

    /**
     * 每条命令执行前由模拟线程调用。实现可以在这里消费外部事件（例如玩家加入）并同步服务端
     * 状态；在模拟线程内写上下文是安全的。默认不执行任何操作。
     */
    default void syncAtCommandBoundary(MinecraftContext context) throws IOException {
    }

    /**
     * 持续数据包运行的每个 tick 开始前调用。支持按 tick 缓存的实现可以在这里刷新一次实体列表，
     * 并清空计分项缓存；本 tick 内后续的计分板读取再按需刷新。默认不执行任何操作。
     */
    default void beginTick(MinecraftContext context) throws IOException {
    }
}
