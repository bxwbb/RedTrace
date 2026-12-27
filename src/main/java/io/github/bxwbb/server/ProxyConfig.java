package io.github.bxwbb.server;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** 无认证 HTTP 代理或 SOCKS5 代理；空配置表示直连。 */
public record ProxyConfig(String scheme, String host, int port) {
    public static final ProxyConfig DIRECT = new ProxyConfig("", "", 0);

    public static ProxyConfig parse(String raw) {
        if (raw == null || raw.isBlank()) return DIRECT;
        String value = raw.strip();
        if (!value.contains("://")) value = "http://" + value;
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("invalid proxy URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ("socks".equals(scheme)) scheme = "socks5";
        if (!"http".equals(scheme) && !"socks5".equals(scheme)) {
            throw new IllegalArgumentException("proxy scheme must be http or socks5");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("proxy authentication is not supported");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IllegalArgumentException("proxy host is missing");
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        int port = uri.getPort();
        if (port < 1 || port > 65535) throw new IllegalArgumentException("proxy port must be 1..65535");
        String path = uri.getRawPath();
        if ((path != null && !path.isEmpty() && !path.equals("/"))
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("proxy URL must not contain a path, query or fragment");
        }
        return new ProxyConfig(scheme, host, port);
    }

    public boolean direct() {
        return scheme.isEmpty();
    }

    public String display() {
        if (direct()) return "";
        String shownHost = host.contains(":") ? "[" + host + "]" : host;
        return scheme + "://" + shownHost + ":" + port;
    }
}
