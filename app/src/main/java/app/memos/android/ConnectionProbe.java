package app.memos.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import javax.net.ssl.SSLException;

/** Performs a blocking Memos instance check; callers must run this off the main thread. */
public final class ConnectionProbe {
    private static final int CONNECT_TIMEOUT_MS = 6000;
    private static final int READ_TIMEOUT_MS = 8000;
    private static final int MAX_BODY_CHARS = 256 * 1024;
    private static final int MAX_REDIRECTS = 4;

    private ConnectionProbe() {
    }

    public static final class Result {
        public final boolean ok;
        public final String version;
        public final String message;

        private Result(boolean ok, String version, String message) {
            this.ok = ok;
            this.version = version;
            this.message = message;
        }

        static Result ok(String version) {
            return new Result(true, version, "");
        }

        static Result error(String message) {
            return new Result(false, "", message);
        }
    }

    public static Result check(String baseUrl) {
        String base = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        try {
            HttpResponse profile = get(base + "api/instance/profile");
            if (profile.code == 200) {
                String version = extractVersion(profile.body);
                if (version != null) {
                    return Result.ok(version);
                }
                return Result.error("未找到 Memos 服务，请检查地址");
            }

            // Memos versions before the new API expose /api/v1/status instead.
            if (profile.code == 404 || profile.code == 410) {
                HttpResponse legacy = get(base + "api/v1/status");
                if (legacy.code == 200) {
                    String version = extractVersion(legacy.body);
                    if (version != null) {
                        return Result.ok(version);
                    }
                    return Result.error("未找到 Memos 服务，请检查地址");
                }
                return Result.error("未找到 Memos 服务，请检查地址");
            }

            return Result.error("无法连接到服务器，请检查地址");
        } catch (UnknownHostException e) {
            return Result.error("地址不正确，请检查后重试");
        } catch (SocketTimeoutException e) {
            return Result.error("连接超时，请检查服务器地址和网络");
        } catch (ConnectException e) {
            return Result.error("无法连接到服务器，请检查地址和端口");
        } catch (SSLException e) {
            return Result.error("无法安全连接，请检查服务器地址");
        } catch (IOException e) {
            return Result.error("连接失败，请检查服务器地址和网络");
        }
    }

    private static String extractVersion(String body) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(body);
            String version = stringValue(json, "version");
            if (version != null) {
                return version;
            }
            JSONObject profile = json.optJSONObject("profile");
            if (profile != null) {
                return stringValue(profile, "version");
            }
        } catch (JSONException e) {
            return null;
        }
        return null;
    }

    private static String stringValue(JSONObject json, String key) {
        Object value = json.opt(key);
        if (value instanceof String) {
            String text = ((String) value).trim();
            return text.isEmpty() ? null : text;
        }
        return null;
    }

    private static final class HttpResponse {
        final int code;
        final String body;

        HttpResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static HttpResponse get(String urlString) throws IOException {
        URL current = new URL(urlString);
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            ensureHttp(current);
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "MemosAndroid/1.0");
            connection.setUseCaches(false);

            int code;
            try {
                code = connection.getResponseCode();
                if (isRedirect(code)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty()) {
                        return new HttpResponse(code, "");
                    }
                    URL next = new URL(current, location);
                    ensureHttp(next);
                    current = next;
                    continue;
                }
                InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                String body = stream == null ? "" : readBody(stream);
                return new HttpResponse(code, body);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("重定向次数过多");
    }

    private static void ensureHttp(URL url) throws IOException {
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        if (!protocol.equals("http") && !protocol.equals("https")) {
            throw new IOException("不支持的协议");
        }
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static String readBody(InputStream stream) throws IOException {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1 && builder.length() < MAX_BODY_CHARS) {
                int remaining = MAX_BODY_CHARS - builder.length();
                builder.append(buffer, 0, Math.min(read, remaining));
            }
        }
        return builder.toString();
    }
}