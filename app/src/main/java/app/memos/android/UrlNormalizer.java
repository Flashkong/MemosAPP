package app.memos.android;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normalizes and validates the base URL of a self-hosted Memos server. */
public final class UrlNormalizer {
    private static final Pattern EXPLICIT_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*://.*");

    private UrlNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("请输入服务器地址");
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("请输入服务器地址");
        }
        if (!EXPLICIT_SCHEME.matcher(value).matches()) {
            value = "http://" + value;
        }

        final URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("地址格式不正确");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("仅支持 http:// 或 https:// 地址");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("地址中不能包含账号信息");
        }

        String authority = uri.getRawAuthority();
        if (authority == null || authority.isEmpty() || uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException("地址格式不正确");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new IllegalArgumentException("端口号不正确");
        }

        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        } else if (!path.startsWith("/")) {
            path = "/" + path;
        }
        if (!path.endsWith("/")) {
            path = path + "/";
        }

        return scheme + "://" + authority.toLowerCase(Locale.ROOT) + path;
    }
}