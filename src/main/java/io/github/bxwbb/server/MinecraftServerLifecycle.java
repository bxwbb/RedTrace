package io.github.bxwbb.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** 调试会话和手动服务端使用的 Minecraft 服务器进程生命周期和控制台命令接口。 */
public interface MinecraftServerLifecycle extends MinecraftServerCommandConsole {
    /** 启动服务器进程；调用成功后进程可能仍在启动，状态从 STARTING 变为 RUNNING。 */
    void start(Path applicationDir, MinecraftServerSettings settings) throws IOException;

    /**
     * 使用指定启动选项启动服务器。默认实现忽略选项并委托给
     * {@link #start(Path, MinecraftServerSettings)}，以兼容只实现旧方法的生命周期。
     */
    default void start(Path applicationDir, MinecraftServerSettings settings,
                       MinecraftServerStartOptions options) throws IOException {
        start(applicationDir, settings);
    }

    /** 发送控制台 stop 命令并等待进程退出；超时后依次 destroy、destroyForcibly。 */
    void stop() throws IOException;

    /** 删除运行产生的文件；保留 server.jar、eula.txt、server.properties 和 server.jar.sha1。 */
    void cleanupGeneratedFiles() throws IOException;

    /** 当前可供 mode line 展示的服务器状态。 */
    MinecraftServerStatus status();

    /**
     * 设置服务器就绪后依次发送的控制台命令，全部发送并完成反馈收集后再进入
     * {@code RUNNING} 状态。必须在 {@link #start(Path, MinecraftServerSettings)} 前调用。
     */
    void setReadyCommands(List<String> commands);

    /**
     * 设置就绪命令文本输出的监听器。监听器在就绪命令发送完成、状态变为 {@code RUNNING} 后调用，
     * 输出包含本批所有就绪命令的 {@code System chat:} 文本行。必须在
     * {@link #start(Path, MinecraftServerSettings)} 前调用。
     */
    void setReadyOutputListener(Consumer<MinecraftServerCommandOutput> listener);

    /**
     * 设置服务端控制台原始输出行监听器（已去除 ANSI 转义）。监听器在输出监视线程调用，
     * 必须快速返回，不能阻塞等待服务端命令反馈，否则会阻塞输出读取。必须在
     * {@link #start(Path, MinecraftServerSettings)} 前调用。
     */
    default void setOutputListener(Consumer<String> listener) {
    }

    /**
     * 设置本次模拟使用的数据包根目录。自动启动服务端时会在创建世界前把除函数和函数标签外的
     * 内容复制到 world/datapacks；不支持复制或不需要数据包时保持默认的空实现。
     */
    default void setDataPackRoot(Path packRoot) {
    }
}
