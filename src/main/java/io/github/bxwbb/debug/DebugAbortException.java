package io.github.bxwbb.debug;

/** 仅用于把调试会话的 terminate 请求从命令钩子中展开到工作线程顶层。 */
final class DebugAbortException extends RuntimeException {

    static final DebugAbortException INSTANCE = new DebugAbortException();

    private DebugAbortException() {
        super("调试会话已终止", null, false, false);
    }
}
