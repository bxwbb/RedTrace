package io.github.bxwbb.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerSettingsAndDownloadTest {
    @TempDir
    Path tempDir;

    @Test
    void proxyConfigAcceptsDirectHttpAndSocks5AndRejectsUnsupportedForms() {
        assertTrue(ProxyConfig.parse("").direct());
        assertEquals("http://127.0.0.1:7890", ProxyConfig.parse("127.0.0.1:7890").display());
        ProxyConfig socks = ProxyConfig.parse("socks://localhost:1080");
        assertEquals("socks5", socks.scheme());
        assertEquals("socks5://localhost:1080", socks.display());
        assertThrows(IllegalArgumentException.class, () -> ProxyConfig.parse("ftp://127.0.0.1:21"));
        assertThrows(IllegalArgumentException.class, () -> ProxyConfig.parse("http://user:pass@127.0.0.1:8080"));
        assertThrows(IllegalArgumentException.class, () -> ProxyConfig.parse("http://127.0.0.1"));
        assertThrows(IllegalArgumentException.class, () -> ProxyConfig.parse("http://127.0.0.1:8080/path"));
        assertTrue(MinecraftServerJava.versionAtLeast25("openjdk version \"25.0.1\" 2026-10-20"));
        assertTrue(MinecraftServerJava.versionAtLeast25("java version \"26.3\" 2026-12-01"));
        assertFalse(MinecraftServerJava.versionAtLeast25("openjdk version \"21.0.3\" 2024-04-16"));
    }

    @Test
    void javaDetectionScansNestedJdkRootsAndSkipsOlderVersions() throws IOException {
        String executableName = javaExecutableName();
        Path olderDirect = fakeJava(tempDir.resolve("direct-jdk21"), "21.0.3", executableName);
        Path roots = tempDir.resolve("jdks");
        fakeJava(roots.resolve("corretto-17"), "17.0.11", executableName);
        Path jdk26 = fakeJava(roots.resolve("openjdk-26.0.2.1"), "26.0.2.1", executableName);

        assertEquals(jdk26.toRealPath().toString(),
                MinecraftServerJava.detectCandidates(List.of(olderDirect), List.of(roots), executableName));
    }

    @Test
    void javaDetectionParsesReleaseMetadataAndLegacyVersionNumbers() throws IOException {
        String executableName = javaExecutableName();
        Path java8 = fakeJava(tempDir.resolve("jre8"), "1.8.0_411", executableName);
        Path java25 = fakeJava(tempDir.resolve("jdk25"), "25.0.1", executableName);

        assertEquals(8, MinecraftServerJava.javaMajorVersion(java8));
        assertEquals(25, MinecraftServerJava.javaMajorVersion(java25));
        assertTrue(MinecraftServerJava.versionAtLeast25("openjdk version \"25-ea\" 2026-01-01"));
        assertFalse(MinecraftServerJava.versionAtLeast25("java version \"1.8.0_411\""));
        assertFalse(MinecraftServerJava.versionAtLeast25("openjdk version \"24.0.2\""));
    }

    @Test
    void registryCandidatesExpandEnvironmentVariables() {
        String output = "    JavaHome    REG_SZ    C:\\Java\\jdk25\n"
                + "    Path    REG_EXPAND_SZ    %ProgramFiles%\\Eclipse Adoptium\\jdk-25\n";
        List<Path> candidates = MinecraftServerJava.parseRegistryCandidates(
                output, "java.exe", Map.of("ProgramFiles", "C:\\Program Files"));

        assertTrue(candidates.contains(Path.of("C:\\Java\\jdk25", "bin", "java.exe")), candidates.toString());
        assertTrue(candidates.contains(Path.of("C:\\Program Files\\Eclipse Adoptium\\jdk-25")
                .resolve("bin").resolve("java.exe")), candidates.toString());
    }

    @Test
    void settingsRoundTripPreservesExistingIniLinesAndEulaDefaultsFalse() throws IOException {
        Path config = tempDir.resolve("RedTrace.ini");
        Files.writeString(config, "# keep this\nlanguage=zh_cn\ncustom=value\n", StandardCharsets.UTF_8);
        assertFalse(MinecraftServerSettings.load(tempDir).eulaAccepted());
        MinecraftServerSettings settings = new MinecraftServerSettings(
                "10.0.0.5", 25566, "C:\\Java25\\bin\\java.exe", "socks5://127.0.0.1:1080", true,
                "client-cache");
        settings.save(tempDir);
        assertEquals(settings, MinecraftServerSettings.load(tempDir));
        String text = Files.readString(config, StandardCharsets.UTF_8);
        assertTrue(text.contains("language=zh_cn"));
        assertTrue(text.contains("custom=value"));
        assertTrue(text.contains("mc_server_ip=10.0.0.5"));
        assertTrue(text.contains("mc_server_port=25566"));
        assertTrue(text.contains("mc_server_eula=true"));
        assertTrue(text.contains("mc_client_dir=client-cache"));
        assertEquals("client-cache", MinecraftServerSettings.load(tempDir).clientDirectory());
    }

    @Test
    void resolvesOfficialStyleManifestDownloadsAndVerifiesSha1AndProgress() throws IOException {
        byte[] payload = new byte[200_000];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 31);
        String sha1 = sha1(payload);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/manifest.json", exchange -> respond(exchange,
                ("{\"versions\":[{\"id\":\"26.3\",\"url\":\"http://127.0.0.1:" + server.getAddress().getPort()
                        + "/26.3.json\"}]}").getBytes(StandardCharsets.UTF_8), "application/json"));
        server.createContext("/26.3.json", exchange -> respond(exchange,
                ("{\"javaVersion\":{\"majorVersion\":25},\"downloads\":{\"server\":{"
                        + "\"url\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/server.jar\","
                        + "\"sha1\":\"" + sha1 + "\",\"size\":" + payload.length + "}}}")
                        .getBytes(StandardCharsets.UTF_8), "application/json"));
        server.createContext("/server.jar", exchange -> respond(exchange, payload, "application/java-archive"));
        server.start();
        try {
            String manifestUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/manifest.json";
            MinecraftServerInstaller.Artifact artifact = MinecraftServerInstaller.fetchArtifact(
                    manifestUrl, "26.3", ProxyConfig.DIRECT);
            assertEquals("26.3", artifact.version());
            assertEquals(25, artifact.requiredJava());
            assertEquals(sha1, artifact.sha1());
            assertEquals(payload.length, artifact.size());
            assertEquals("http://127.0.0.1:" + server.getAddress().getPort() + "/server.jar", artifact.url());

            AtomicLong lastReceived = new AtomicLong();
            AtomicLong lastTotal = new AtomicLong();
            Path jar = MinecraftServerInstaller.install(tempDir, artifact, ProxyConfig.DIRECT,
                    (received, total) -> {
                        lastReceived.set(received);
                        lastTotal.set(total);
                    });
            assertEquals(payload.length, Files.size(jar));
            assertEquals(sha1, MinecraftServerInstaller.sha1(jar));
            assertEquals(payload.length, lastReceived.get());
            assertEquals(payload.length, lastTotal.get());
            assertTrue(MinecraftServerInstaller.isInstalled(tempDir));
            assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.jar.part")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void checksumMismatchRemovesPartialDownloadAndDoesNotInstall() throws IOException {
        byte[] payload = "not-the-real-server".getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/server.jar", exchange -> respond(exchange, payload, "application/java-archive"));
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/server.jar";
            MinecraftServerInstaller.Artifact bad = new MinecraftServerInstaller.Artifact(
                    "26.3", url, "0000000000000000000000000000000000000000", payload.length, 25);
            assertThrows(IOException.class,
                    () -> MinecraftServerInstaller.install(tempDir, bad, ProxyConfig.DIRECT, null));
            assertFalse(Files.exists(MinecraftServerInstaller.serverJar(tempDir)));
            assertFalse(Files.exists(MinecraftServerInstaller.serverDirectory(tempDir).resolve("server.jar.part")));
            assertFalse(MinecraftServerInstaller.isInstalled(tempDir));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void eulaFileIsOnlyWrittenWithExplicitTrueOrFalseAcceptance() throws IOException {
        assertFalse(Files.exists(MinecraftServerInstaller.eulaFile(tempDir)));
        MinecraftServerInstaller.writeEula(tempDir, false);
        assertFalse(Files.exists(MinecraftServerInstaller.eulaFile(tempDir)));
        MinecraftServerInstaller.writeEula(tempDir, true);
        String accepted = Files.readString(MinecraftServerInstaller.eulaFile(tempDir), StandardCharsets.UTF_8);
        assertTrue(accepted.contains("eula=true"));
        assertTrue(accepted.contains("https://aka.ms/MinecraftEULA"));
        MinecraftServerInstaller.writeEula(tempDir, false);
        String declined = Files.readString(MinecraftServerInstaller.eulaFile(tempDir), StandardCharsets.UTF_8);
        assertTrue(declined.contains("eula=false"));
    }

    @Test
    void httpProxyAndSocks5ProxyDownloadPathsForwardTraffic() throws IOException {
        byte[] payload = "proxy-download-payload-26.3".getBytes(StandardCharsets.UTF_8);
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/ping", exchange -> respond(exchange, payload, "text/plain"));
        target.start();
        try (ProxyServer httpProxy = startHttpProxy(); ProxyServer socksProxy = startSocks5Proxy()) {
            String url = "http://127.0.0.1:" + target.getAddress().getPort() + "/ping";
            assertEquals(new String(payload, StandardCharsets.UTF_8),
                    new String(HttpLite.getBytes(url, new ProxyConfig("http", "127.0.0.1", httpProxy.port())),
                            StandardCharsets.UTF_8));
            assertEquals(new String(payload, StandardCharsets.UTF_8),
                    new String(HttpLite.getBytes(url, new ProxyConfig("socks5", "127.0.0.1", socksProxy.port())),
                            StandardCharsets.UTF_8));
        } finally {
            target.stop(0);
        }
    }

    private record ProxyServer(ServerSocket socket, Thread thread) implements AutoCloseable {
        int port() {
            return socket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            socket.close();
            try {
                thread.join(2000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static ProxyServer startHttpProxy() throws IOException {
        ServerSocket listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            while (!listener.isClosed()) {
                try (Socket client = listener.accept()) {
                    client.setSoTimeout(5000);
                    BufferedInputStream input = new BufferedInputStream(client.getInputStream());
                    String requestLine = readHeaderLine(input);
                    if (requestLine == null) continue;
                    String[] parts = requestLine.split(" ");
                    URI uri = URI.create(parts[1]);
                    StringBuilder headers = new StringBuilder();
                    String header;
                    while ((header = readHeaderLine(input)) != null && !header.isEmpty()) {
                        headers.append(header).append("\r\n");
                    }
                    String path = uri.getRawPath();
                    if (path == null || path.isEmpty()) path = "/";
                    if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                    try (Socket upstream = new Socket(uri.getHost(),
                            uri.getPort() >= 0 ? uri.getPort() : 80)) {
                        OutputStream out = upstream.getOutputStream();
                        out.write((parts[0] + " " + path + " " + parts[2] + "\r\n" + headers + "\r\n")
                                .getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                        upstream.getInputStream().transferTo(client.getOutputStream());
                        client.getOutputStream().flush();
                    }
                } catch (IOException ignored) {
                    if (listener.isClosed()) break;
                }
            }
        }, "test-http-proxy");
        thread.setDaemon(true);
        thread.start();
        return new ProxyServer(listener, thread);
    }

    private static ProxyServer startSocks5Proxy() throws IOException {
        ServerSocket listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            while (!listener.isClosed()) {
                try (Socket client = listener.accept()) {
                    client.setSoTimeout(5000);
                    DataInputStream input = new DataInputStream(client.getInputStream());
                    OutputStream output = client.getOutputStream();
                    int version = input.readUnsignedByte();
                    int methods = input.readUnsignedByte();
                    input.skipNBytes(methods);
                    if (version != 5) continue;
                    output.write(new byte[]{5, 0});
                    output.flush();
                    input.readUnsignedByte();
                    int command = input.readUnsignedByte();
                    input.readUnsignedByte();
                    int addressType = input.readUnsignedByte();
                    String host;
                    if (addressType == 1) {
                        host = InetAddress.getByAddress(input.readNBytes(4)).getHostAddress();
                    } else if (addressType == 3) {
                        int length = input.readUnsignedByte();
                        host = new String(input.readNBytes(length), StandardCharsets.UTF_8);
                    } else if (addressType == 4) {
                        host = InetAddress.getByAddress(input.readNBytes(16)).getHostAddress();
                    } else {
                        continue;
                    }
                    int port = input.readUnsignedShort();
                    if (command != 1) continue;
                    try (Socket upstream = new Socket(host, port)) {
                        output.write(new byte[]{5, 0, 0, 1, 127, 0, 0, 1, 0, 0});
                        output.flush();
                        ByteArrayOutputStream request = new ByteArrayOutputStream();
                        int b;
                        while ((b = client.getInputStream().read()) >= 0) {
                            request.write(b);
                            if (request.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) break;
                        }
                        upstream.getOutputStream().write(request.toByteArray());
                        upstream.getOutputStream().flush();
                        upstream.getInputStream().transferTo(client.getOutputStream());
                        client.getOutputStream().flush();
                    }
                } catch (IOException ignored) {
                    if (listener.isClosed()) break;
                }
            }
        }, "test-socks5-proxy");
        thread.setDaemon(true);
        thread.start();
        return new ProxyServer(listener, thread);
    }

    private static String readHeaderLine(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = input.read()) >= 0) {
            if (b == '\n') break;
            if (b != '\r') line.write(b);
        }
        if (b < 0 && line.size() == 0) return null;
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    private static String sha1(byte[] payload) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(payload));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IOException(exception);
        }
    }

    private static String javaExecutableName() {
        return System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
    }

    private static Path fakeJava(Path home, String version, String executableName) throws IOException {
        Path bin = home.resolve("bin");
        Files.createDirectories(bin);
        Path executable = bin.resolve(executableName);
        Files.writeString(executable, "", StandardCharsets.UTF_8);
        Files.writeString(home.resolve("release"), "JAVA_VERSION=\"" + version + "\"\n", StandardCharsets.UTF_8);
        return executable;
    }

    private static void respond(HttpExchange exchange, byte[] body, String contentType) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
