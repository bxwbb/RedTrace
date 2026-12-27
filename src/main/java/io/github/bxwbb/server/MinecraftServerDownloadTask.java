package io.github.bxwbb.server;

import java.nio.file.Path;

/** 在后台线程解析官方 26.3 元数据、下载并校验服务端；进度字段可被 UI 线程轮询。 */
public final class MinecraftServerDownloadTask implements Runnable {
    public enum State {
        RESOLVING, DOWNLOADING, DONE, FAILED
    }

    private final Path applicationDir;
    private final ProxyConfig proxy;
    private volatile State state = State.RESOLVING;
    private volatile long received;
    private volatile long total;
    private volatile String error = "";
    private volatile String sha1 = "";

    public MinecraftServerDownloadTask(Path applicationDir, ProxyConfig proxy) {
        this.applicationDir = applicationDir;
        this.proxy = proxy;
    }

    public void start() {
        Thread thread = new Thread(this, "RedTrace-Minecraft-server-download");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void run() {
        try {
            MinecraftServerInstaller.Artifact artifact = MinecraftServerInstaller.fetchArtifact(proxy);
            total = artifact.size();
            state = State.DOWNLOADING;
            Path jar = MinecraftServerInstaller.install(applicationDir, artifact, proxy, (now, size) -> {
                received = now;
                if (size > 0) total = size;
            });
            sha1 = artifact.sha1();
            state = State.DONE;
        } catch (Exception exception) {
            String detail = exception.getMessage();
            error = detail == null || detail.isBlank() ? exception.getClass().getSimpleName() : detail;
            state = State.FAILED;
        }
    }

    public State state() {
        return state;
    }

    public long received() {
        return received;
    }

    public long total() {
        return total;
    }

    public String error() {
        return error;
    }

    public String sha1() {
        return sha1;
    }

    public boolean active() {
        return state == State.RESOLVING || state == State.DOWNLOADING;
    }
}
