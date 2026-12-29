package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.ExecuteTrace;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.SourceLocation;
import io.github.bxwbb.storage.NbtTag;

/** 调试会话产生的所有事件。监听器收到事件后可以调用 session 上的控制与检查方法。 */
public sealed interface DebugEvent permits DebugEvent.Started, DebugEvent.Resumed, DebugEvent.Stopped,
        DebugEvent.Chat, DebugEvent.Data, DebugEvent.Warning, DebugEvent.Error, DebugEvent.Command,
        DebugEvent.BreakpointUpdated, DebugEvent.Terminated {

    DebugSession session();

    record Started(DebugSession session) implements DebugEvent {
    }

    record Resumed(DebugSession session, ResumeMode mode, SourceLocation from) implements DebugEvent {
    }

    record Stopped(DebugSession session, StopInfo info) implements DebugEvent {
    }

    record Chat(DebugSession session, String message, SourceLocation location,
                FormattedText formatted) implements DebugEvent {
        public Chat {
            formatted = formatted == null ? FormattedText.fromLegacy(message) : formatted;
            message = formatted.plain();
        }

        public Chat(DebugSession session, String message, SourceLocation location) {
            this(session, message, location, FormattedText.fromLegacy(message));
        }
    }

    /** data get 的输出；value 是事件创建时的深拷贝。 */
    record Data(DebugSession session, String path, NbtTag value, SourceLocation location) implements DebugEvent {
    }

    /** 非命令错误的警告，例如目标选择器没有匹配到实体。 */
    record Warning(DebugSession session, String message, SourceLocation location) implements DebugEvent {
    }

    record Error(DebugSession session, String message, SourceLocation location) implements DebugEvent {
    }

    /**
     * 仅当 DebugSession.Builder.traceCommands(true) 时产生。
     * storageChanges/contextChanges 是该命令执行前后 storage 与其他受支持上下文状态的可读变化摘要；
     * storageMutations/contextMutations 是对应的结构化变化节点。
     */
    record Command(DebugSession session, CommandCall call, CommandResult result,
                   java.util.List<String> storageChanges,
                   java.util.List<StorageMutation> storageMutations,
                   java.util.List<String> contextChanges,
                   java.util.List<ContextMutation> contextMutations,
                   java.util.List<ExecuteTrace> traces) implements DebugEvent {
        public Command {
            storageChanges = java.util.List.copyOf(storageChanges);
            storageMutations = java.util.List.copyOf(storageMutations);
            contextChanges = java.util.List.copyOf(contextChanges);
            contextMutations = java.util.List.copyOf(contextMutations);
            traces = java.util.List.copyOf(traces);
        }

        /** 兼容旧调用：不带记分板/游戏规则等其他上下文的差异。 */
        public Command(DebugSession session, CommandCall call, CommandResult result,
                       java.util.List<String> storageChanges,
                       java.util.List<StorageMutation> storageMutations,
                       java.util.List<ExecuteTrace> traces) {
            this(session, call, result, storageChanges, storageMutations,
                    java.util.List.of(), java.util.List.of(), traces);
        }
    }

    record BreakpointUpdated(DebugSession session, Breakpoint breakpoint) implements DebugEvent {
    }

    record Terminated(DebugSession session, TerminationInfo info) implements DebugEvent {
    }
}
