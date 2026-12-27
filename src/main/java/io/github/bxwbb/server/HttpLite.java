package io.github.bxwbb.server;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 仅用 JDK Socket 实现的最小 HTTP/HTTPS 客户端，支持直连、HTTP 代理 CONNECT 和 SOCKS5。 */
final class HttpLite {
    private static final int CONNECT_TIMEOUT_MILLIS = 15_000;
    private static final int READ_TIMEOUT_MILLIS = 30_000;
    private static final String USER_AGENT = "RedTrace/1.2.2 (Minecraft server installer)";

    private HttpLite() {
    }

    static byte[] getBytes(String url, ProxyConfig proxy) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        download(url, output, proxy, null);
        return output.toByteArray();
    }

    static void download(String url, Path target, ProxyConfig proxy,
                         MinecraftServerInstaller.ProgressListener listener) throws IOException {
        try (OutputStream output = Files.newOutputStream(target)) {
            download(url, output, proxy, listener);
        }
    }

    private static void download(String url, OutputStream output, ProxyConfig proxy,
                                 MinecraftServerInstaller.ProgressListener listener) throws IOException {
        URI current;
        try {
            current = new URI(url);
        } catch (java.net.URISyntaxException exception) {
            throw new IOException("invalid URL: " + url, exception);
        }
        for (int redirects = 0; redirects <= 6; redirects++) {
            Response response = open(current, proxy);
            try {
                if (response.status == 301 || response.status == 302 || response.status == 303
                        || response.status == 307 || response.status == 308) {
                    String location = response.headers.get("location");
                    if (location == null || location.isBlank()) {
                        throw new IOException("redirect without Location from " + current);
                    }
                    current = current.resolve(location.trim());
                    continue;
                }
                if (response.status != 200) {
                    throw new IOException("HTTP " + response.status + " while requesting " + current);
                }
                copyResponseBody(response, output, listener);
                return;
            } finally {
                response.close();
            }
        }
        throw new IOException("too many HTTP redirects");
    }

    private static void copyResponseBody(Response response, OutputStream output,
                                         MinecraftServerInstaller.ProgressListener listener) throws IOException {
        String encoding = response.headers.get("transfer-encoding");
        if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            long received = 0;
            while (true) {
                String line = readLine(response.input);
                if (line == null) throw new EOFException("unexpected EOF in chunked response");
                int semicolon = line.indexOf(';');
                String sizeText = (semicolon >= 0 ? line.substring(0, semicolon) : line).strip();
                long size;
                try {
                    size = Long.parseLong(sizeText, 16);
                } catch (NumberFormatException exception) {
                    throw new IOException("invalid HTTP chunk size: " + line, exception);
                }
                if (size == 0) {
                    String trailer;
                    while ((trailer = readLine(response.input)) != null && !trailer.isEmpty()) {
                        // discard trailers
                    }
                    break;
                }
                received = copyExactly(response.input, output, size, received, -1, listener);
                String crlf = readLine(response.input);
                if (crlf == null || !crlf.isEmpty()) throw new IOException("invalid HTTP chunk terminator");
            }
            if (listener != null) listener.update(received, received);
            return;
        }
        long length = -1;
        String lengthHeader = response.headers.get("content-length");
        if (lengthHeader != null) {
            try {
                length = Long.parseLong(lengthHeader.strip());
            } catch (NumberFormatException exception) {
                throw new IOException("invalid Content-Length: " + lengthHeader, exception);
            }
        }
        long received = 0;
        byte[] buffer = new byte[32 * 1024];
        int read;
        while ((read = response.input.read(buffer)) >= 0) {
            if (read == 0) continue;
            output.write(buffer, 0, read);
            received += read;
            if (listener != null) listener.update(received, length);
        }
        output.flush();
        if (length >= 0 && received != length) {
            throw new EOFException("HTTP body ended at " + received + " bytes, expected " + length);
        }
    }

    private static long copyExactly(InputStream input, OutputStream output, long bytes,
                                    long receivedBefore, long total,
                                    MinecraftServerInstaller.ProgressListener listener) throws IOException {
        byte[] buffer = new byte[32 * 1024];
        long remaining = bytes;
        long received = receivedBefore;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) throw new EOFException("unexpected EOF while reading HTTP body");
            output.write(buffer, 0, read);
            remaining -= read;
            received += read;
            if (listener != null) listener.update(received, total);
        }
        return received;
    }

    private static Response open(URI uri, ProxyConfig proxy) throws IOException {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IOException("unsupported URL scheme: " + scheme);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IOException("URL host is missing: " + uri);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        boolean tls = "https".equals(scheme);
        int port = uri.getPort() >= 0 ? uri.getPort() : (tls ? 443 : 80);
        String targetHost = host;
        Socket socket;
        if (proxy.direct()) {
            socket = openTarget(host, port, tls);
        } else if ("http".equals(proxy.scheme())) {
            Socket raw = connect(proxy.host(), proxy.port());
            if (tls) {
                BufferedInputStream rawInput = new BufferedInputStream(raw.getInputStream());
                String authority = (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
                String connect = "CONNECT " + authority + " HTTP/1.1\r\nHost: " + authority
                        + "\r\nUser-Agent: " + USER_AGENT + "\r\nProxy-Connection: Keep-Alive\r\n\r\n";
                raw.getOutputStream().write(connect.getBytes(StandardCharsets.ISO_8859_1));
                raw.getOutputStream().flush();
                String statusLine = readLine(rawInput);
                if (statusLine == null) throw new IOException("empty proxy CONNECT response");
                int status = parseStatus(statusLine);
                while (true) {
                    String header = readLine(rawInput);
                    if (header == null) throw new EOFException("incomplete proxy CONNECT response");
                    if (header.isEmpty()) break;
                }
                if (status != 200) throw new IOException("HTTP proxy CONNECT failed with status " + status);
                socket = wrapTls(raw, host, port);
            } else {
                socket = raw;
            }
        } else {
            Socket raw = connect(proxy.host(), proxy.port());
            socks5Connect(raw, host, port);
            socket = tls ? wrapTls(raw, host, port) : raw;
        }
        try {
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
            boolean absoluteForm = !proxy.direct() && "http".equals(proxy.scheme()) && !tls;
            String requestTarget = absoluteForm ? uri.toASCIIString() : path;
            String hostHeader = host.contains(":") ? "[" + host + "]" : host;
            if (port != (tls ? 443 : 80)) hostHeader += ":" + port;
            String request = "GET " + requestTarget + " HTTP/1.1\r\n"
                    + "Host: " + hostHeader + "\r\n"
                    + "User-Agent: " + USER_AGENT + "\r\n"
                    + "Accept: */*\r\n"
                    + "Accept-Encoding: identity\r\n"
                    + "Connection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            String statusLine = readLine(input);
            if (statusLine == null) throw new EOFException("empty HTTP response");
            int status = parseStatus(statusLine);
            Map<String, String> headers = new LinkedHashMap<>();
            while (true) {
                String line = readLine(input);
                if (line == null) throw new EOFException("incomplete HTTP response headers");
                if (line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).strip());
                }
            }
            return new Response(socket, input, status, headers);
        } catch (IOException | RuntimeException exception) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw exception;
        }
    }

    private static Socket openTarget(String host, int port, boolean tls) throws IOException {
        if (tls) return wrapTls(connect(host, port), host, port);
        return connect(host, port);
    }

    private static Socket connect(String host, int port) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS);
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        return socket;
    }

    private static Socket wrapTls(Socket raw, String host, int port) throws IOException {
        SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(raw, host, port, true);
        ssl.setSoTimeout(READ_TIMEOUT_MILLIS);
        try {
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setServerNames(List.of(new SNIHostName(host)));
            ssl.setSSLParameters(parameters);
        } catch (IllegalArgumentException ignored) {
            // IP 字面量不使用 SNI。
        }
        ssl.startHandshake();
        return ssl;
    }

    private static void socks5Connect(Socket socket, String host, int port) throws IOException {
        OutputStream output = socket.getOutputStream();
        InputStream input = socket.getInputStream();
        output.write(new byte[]{5, 1, 0});
        output.flush();
        int version = input.read();
        int method = input.read();
        if (version != 5 || method != 0) throw new IOException("SOCKS5 proxy rejected no-auth method");
        byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
        if (hostBytes.length > 255) throw new IOException("SOCKS5 host name is too long");
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(5);
        request.write(1);
        request.write(0);
        request.write(3);
        request.write(hostBytes.length);
        request.writeBytes(hostBytes);
        request.write((port >> 8) & 0xff);
        request.write(port & 0xff);
        output.write(request.toByteArray());
        output.flush();
        int replyVersion = input.read();
        int reply = input.read();
        if (replyVersion != 5 || reply != 0) throw new IOException("SOCKS5 proxy connect failed (code " + reply + ")");
        if (input.read() < 0) throw new EOFException("SOCKS5 reply truncated");
        int addressType = input.read();
        int skip;
        if (addressType == 1) skip = 4;
        else if (addressType == 3) {
            int length = input.read();
            if (length < 0) throw new EOFException("SOCKS5 reply truncated");
            skip = length;
        } else if (addressType == 4) skip = 16;
        else throw new IOException("invalid SOCKS5 reply address type");
        readFully(input, skip + 2);
    }

    private static void readFully(InputStream input, int bytes) throws IOException {
        for (int i = 0; i < bytes; i++) {
            if (input.read() < 0) throw new EOFException("SOCKS5 reply truncated");
        }
    }

    private static int parseStatus(String statusLine) throws IOException {
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            throw new IOException("invalid HTTP status line: " + statusLine);
        }
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException exception) {
            throw new IOException("invalid HTTP status code: " + statusLine, exception);
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int byteValue;
        boolean any = false;
        while ((byteValue = input.read()) >= 0) {
            any = true;
            if (byteValue == '\n') break;
            if (byteValue != '\r') line.write(byteValue);
            if (line.size() > 64 * 1024) throw new IOException("HTTP header line too long");
        }
        if (!any && byteValue < 0) return null;
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    private static final class Response implements AutoCloseable {
        private final Socket socket;
        private final BufferedInputStream input;
        private final int status;
        private final Map<String, String> headers;

        private Response(Socket socket, BufferedInputStream input, int status, Map<String, String> headers) {
            this.socket = socket;
            this.input = input;
            this.status = status;
            this.headers = headers;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
