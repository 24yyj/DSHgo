package com.dsh.remote;

import java.net.URI;
import java.net.URLDecoder;
import java.util.Locale;

/**
 * Parsed target for campus/LAN direct mode. Pure Java so the policy can be
 * unit-tested without Android. Direct HTTP is limited to loopback/private LAN
 * addresses by {@link EndpointPolicy}; HTTPS keeps normal certificate checks.
 */
public final class DirectConfig {
    public final String url;
    public final String host;
    public final int port;
    public final boolean secure;
    public final String token;

    private DirectConfig(String url, String host, int port, boolean secure, String token) {
        this.url = url;
        this.host = host;
        this.port = port;
        this.secure = secure;
        this.token = token;
    }

    public static DirectConfig parse(String value) {
        if (value == null) return null;
        String raw = value.trim();
        if (raw.isEmpty()) return null;
        try {
            URI uri = new URI(raw);
            String scheme = uri.getScheme();
            if (scheme == null) return null;
            scheme = scheme.toLowerCase(Locale.ROOT);
            final boolean secure;
            if ("https".equals(scheme)) secure = true;
            else if ("http".equals(scheme)) secure = false;
            else return null;
            if (uri.getRawUserInfo() != null) return null;
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;
            if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
            if (host.isEmpty()) return null;
            if (!secure && !EndpointPolicy.allowsCleartext(raw)) return null;
            int port = uri.getPort();
            if (port <= 0) port = secure ? 443 : 80;
            if (port > 65535) return null;
            String token = "";
            String query = uri.getRawQuery();
            if (query != null) {
                for (String part : query.split("&")) {
                    int eq = part.indexOf('=');
                    String name = eq >= 0 ? part.substring(0, eq) : part;
                    if (!"dsh_direct".equals(URLDecoder.decode(name, "UTF-8"))) continue;
                    token = eq >= 0 ? URLDecoder.decode(part.substring(eq + 1), "UTF-8") : "";
                    break;
                }
            }
            // Keep the token safe to place in a Cookie header. The desktop
            // pairing token is base64url; reject whitespace/control characters.
            if (!token.isEmpty() && !token.matches("[A-Za-z0-9._~-]{16,}")) return null;
            return new DirectConfig(raw, host, port, secure, token);
        } catch (Exception e) {
            return null;
        }
    }

    public boolean hasToken() {
        return token != null && !token.isEmpty();
    }
}
