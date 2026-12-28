package app.memos.android;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Loopback HTTP reverse proxy that lets the WebView talk to a plain-HTTP Memos server from a
 * secure localhost origin. Chromium exposes geolocation, getUserMedia and other platform APIs
 * only to secure contexts; a LAN address such as http://192.168.1.10:5230 is not one, while
 * http://127.0.0.1:<port> is. The proxy forwards requests verbatim (streaming uploads and
 * responses), rewrites Origin/Referer/Host-facing headers, and normalizes cookies and redirects
 * so the browser sees one consistent localhost origin.
 */
public final class LocalMemosProxy {
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int REQUEST_READ_TIMEOUT_MS = 30000;
    private static final int MAX_LINE_BYTES = 16 * 1024;
    private static final int MAX_HEADER_COUNT = 200;
    private static final int MAX_HEADERS_BYTES = 128 * 1024;
    private static final int COPY_BUFFER = 16 * 1024;
    /** Memos marks private image attachments no-store; keep them on-device for fast reopening. */
    private static final String MEDIA_CACHE_CONTROL = "private, max-age=2592000";
    /** Video/audio range responses are cached by us; keep WebView's small HTTP cache for images. */
    private static final String RANGE_MEDIA_CACHE_CONTROL = "no-store";
    /** Cap each video/audio range response; preload="auto" poster capture must not fetch a whole movie. */
    private static final long MAX_RANGE_CHUNK_BYTES = 512L * 1024L;
    private static final String[] CACHEABLE_IMAGE_SUFFIXES = {
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".heic", ".heif"
    };
    private static final String[] RANGE_CAPABLE_MEDIA_SUFFIXES = {
            ".mp4", ".m4v", ".webm", ".mov", ".mkv", ".avi", ".3gp", ".mpeg", ".mpg", ".ogv", ".ts",
            ".mp3", ".m4a", ".wav", ".ogg", ".flac", ".aac", ".opus"
    };

    private final String targetBaseUrl;
    private final int preferredPort;
    private final String targetOrigin;
    private final String targetBasePath;
    private final String targetAuthority;

    private final Object lifecycleLock = new Object();
    private ServerSocket serverSocket;
    private ExecutorService executor;
    private Thread acceptThread;
    private volatile boolean running;
    private int port = -1;
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private final Set<HttpURLConnection> activeConnections = ConcurrentHashMap.newKeySet();
    private final MediaDiskCache mediaCache;
    private volatile Runnable onSetCookieListener;

    public LocalMemosProxy(String targetBaseUrl) {
        this(targetBaseUrl, 0, null);
    }

    /**
     * @param preferredPort loopback port to reuse from a previous run (preserves the browser
     *                      origin and its cookies); 0 or a busy port falls back to an ephemeral
     *                      port.
     */
    public LocalMemosProxy(String targetBaseUrl, int preferredPort) {
        this(targetBaseUrl, preferredPort, null);
    }

    /**
     * @param mediaCacheDir optional app-owned directory for persistent image media caching.
     */
    public LocalMemosProxy(String targetBaseUrl, int preferredPort, File mediaCacheDir) {
        if (targetBaseUrl == null) {
            throw new IllegalArgumentException("targetBaseUrl == null");
        }
        this.mediaCache = mediaCacheDir == null ? null : new MediaDiskCache(mediaCacheDir);
        this.preferredPort = preferredPort > 0 && preferredPort <= 65535 ? preferredPort : 0;
        String normalized = targetBaseUrl.trim();
        if (!normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        this.targetBaseUrl = normalized;
        try {
            URI uri = new URI(normalized);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new IllegalArgumentException("unsupported scheme");
            }
            if (uri.getHost() == null || uri.getHost().isEmpty()) {
                throw new IllegalArgumentException("missing host");
            }
            int effectivePort = uri.getPort() != -1 ? uri.getPort() : (scheme.equals("https") ? 443 : 80);
            boolean defaultPort = (scheme.equals("http") && effectivePort == 80)
                    || (scheme.equals("https") && effectivePort == 443);
            this.targetAuthority = defaultPort ? uri.getHost() : uri.getHost() + ":" + effectivePort;
            this.targetOrigin = scheme + "://" + targetAuthority;
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            this.targetBasePath = path.endsWith("/") ? path : path + "/";
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid target base url", e);
        }
    }

    public synchronized void start() throws IOException {
        synchronized (lifecycleLock) {
            if (running) {
                return;
            }
            ServerSocket socket = null;
            if (preferredPort > 0) {
                try {
                    socket = bindLoopback(preferredPort);
                } catch (IOException busyOrDenied) {
                    socket = null;
                }
            }
            if (socket == null) {
                socket = bindLoopback(0);
            }
            serverSocket = socket;
            port = socket.getLocalPort();
            AtomicInteger counter = new AtomicInteger();
            ThreadFactory factory = runnable -> {
                Thread thread = new Thread(runnable, "memos-proxy-" + counter.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            };
            executor = Executors.newCachedThreadPool(factory);
            running = true;
            acceptThread = new Thread(this::acceptLoop, "memos-proxy-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }
    }

    /** Called after a response carrying Set-Cookie is forwarded to the WebView. */
    public void setOnSetCookieListener(Runnable listener) {
        this.onSetCookieListener = listener;
    }

    public String getBrowserBaseUrl() {
        int currentPort = port;
        if (currentPort <= 0) {
            throw new IllegalStateException("proxy not started");
        }
        return "http://127.0.0.1:" + currentPort + "/";
    }

    public int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running;
    }

    public void stop() {
        ServerSocket toClose;
        ExecutorService toShutdown;
        synchronized (lifecycleLock) {
            if (!running && serverSocket == null) {
                return;
            }
            running = false;
            toClose = serverSocket;
            toShutdown = executor;
            serverSocket = null;
            executor = null;
            acceptThread = null;
        }
        if (toClose != null) {
            try {
                toClose.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
        for (HttpURLConnection connection : activeConnections) {
            try {
                connection.disconnect();
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
        activeConnections.clear();
        for (Socket socket : activeSockets) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // best effort
            }
        }
        activeSockets.clear();
        if (toShutdown != null) {
            toShutdown.shutdownNow();
        }
    }

    private static ServerSocket bindLoopback(int requestedPort) throws IOException {
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 64);
            return socket;
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
    }

    private void acceptLoop() {
        while (running) {
            Socket client;
            try {
                ServerSocket socket = serverSocket;
                if (socket == null) {
                    break;
                }
                client = socket.accept();
            } catch (IOException e) {
                if (running) {
                    // A transient accept failure (for example EMFILE) should not kill the proxy.
                    continue;
                }
                break;
            }
            activeSockets.add(client);
            ExecutorService pool = executor;
            if (pool == null) {
                closeQuietly(client);
                activeSockets.remove(client);
                break;
            }
            try {
                pool.execute(() -> {
                    try {
                        handleClient(client);
                    } catch (Throwable ignored) {
                        // Per-connection failures must never crash the proxy accept/shared pool.
                    } finally {
                        activeSockets.remove(client);
                        closeQuietly(client);
                    }
                });
            } catch (RuntimeException rejected) {
                activeSockets.remove(client);
                closeQuietly(client);
            }
        }
    }

    private static final class RequestHead {
        String method;
        String target;
        int versionMinor = 1;
        final Map<String, List<String>> headers = new LinkedHashMap<>();
        BodyMode bodyMode = BodyMode.NONE;
        long contentLength = -1;
        boolean expectContinue;

        String first(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }

        String combined(String name, String separator) {
            List<String> values = headers.get(name);
            if (values == null || values.isEmpty()) {
                return null;
            }
            if (values.size() == 1) {
                return values.get(0);
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    builder.append(separator);
                }
                builder.append(values.get(i));
            }
            return builder.toString();
        }
    }

    private enum BodyMode {
        NONE,
        FIXED,
        CHUNKED
    }

    private void handleClient(Socket client) throws IOException {
        client.setTcpNoDelay(true);
        client.setSoTimeout(REQUEST_READ_TIMEOUT_MS);
        InputStream clientIn = new BufferedInputStream(client.getInputStream(), 16 * 1024);
        OutputStream clientOut = new BufferedOutputStream(client.getOutputStream(), 16 * 1024);

        RequestHead request;
        try {
            request = readRequestHead(clientIn);
        } catch (BadRequestException e) {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Bad Request", false);
            return;
        }
        if (request == null) {
            return;
        }
        if (!isSupportedMethod(request.method)) {
            writeSimpleResponse(clientOut, 405, "Method Not Allowed", "Method Not Allowed", false);
            return;
        }
        if (request.expectContinue) {
            clientOut.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            clientOut.flush();
        }

        boolean cacheableMedia = isCacheableMediaRequest(request);
        boolean rangeCacheableMedia = !cacheableMedia && isRangeCacheableMediaRequest(request);
        boolean capMediaRange = rangeCacheableMedia && isVideoOrAudioAttachmentPath(request.target);
        String cacheKey = null;
        if ((cacheableMedia || rangeCacheableMedia) && mediaCache != null) {
            cacheKey = MediaDiskCache.keyFor(targetBaseUrl, request.target,
                    request.combined("cookie", "; "));
            if (cacheableMedia) {
                MediaDiskCache.Entry cached = mediaCache.lookup(cacheKey);
                if (cached != null) {
                    serveCachedMedia(clientOut, request, cached);
                    return;
                }
            } else if (tryServeRangeCache(clientOut, request, cacheKey)) {
                return;
            }
        }

        boolean responseStarted = false;
        HttpURLConnection connection = null;
        try {
            String targetUrl = buildTargetUrl(request.target);
            URL url = new URL(targetUrl);
            connection = (HttpURLConnection) url.openConnection();
            activeConnections.add(connection);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(0);
            connection.setUseCaches(false);
            connection.setRequestMethod(request.method);

            String browserBase = getBrowserBaseUrl();
            copyRequestHeaders(connection, request, browserBase, cacheableMedia, capMediaRange);

            boolean hasBody = request.bodyMode != BodyMode.NONE
                    || (request.contentLength >= 0 && request.bodyMode == BodyMode.FIXED);
            boolean attemptOutput = hasBody
                    || ("POST".equals(request.method) || "PUT".equals(request.method)
                    || "PATCH".equals(request.method));
            // Output must be configured before connect/getResponseCode.
            if (attemptOutput) {
                connection.setDoOutput(true);
                if (request.bodyMode == BodyMode.CHUNKED) {
                    connection.setChunkedStreamingMode(COPY_BUFFER);
                } else if (request.contentLength >= 0) {
                    connection.setFixedLengthStreamingMode(request.contentLength);
                } else if (request.bodyMode == BodyMode.FIXED) {
                    connection.setFixedLengthStreamingMode(0L);
                } else {
                    connection.setChunkedStreamingMode(COPY_BUFFER);
                }
                try (OutputStream upstreamOut = connection.getOutputStream()) {
                    if (request.bodyMode == BodyMode.FIXED) {
                        copyFixedLength(clientIn, upstreamOut, request.contentLength);
                    } else if (request.bodyMode == BodyMode.CHUNKED) {
                        copyChunkedRequestBody(clientIn, upstreamOut);
                    }
                    upstreamOut.flush();
                }
            }

            int status = connection.getResponseCode();
            if (status < 0) {
                throw new IOException("invalid upstream HTTP response");
            }
            String reason = connection.getResponseMessage();
            if (reason == null || reason.isEmpty()) {
                reason = defaultReason(status);
            }

            boolean nobody = "HEAD".equals(request.method) || status == 204 || status == 304
                    || (status >= 100 && status < 200);
            long upstreamLength = -1;
            if (!nobody) {
                String lengthHeader = connection.getHeaderField("Content-Length");
                if (lengthHeader != null) {
                    try {
                        long parsed = Long.parseLong(lengthHeader.trim());
                        if (parsed >= 0) {
                            upstreamLength = parsed;
                        }
                    } catch (NumberFormatException ignored) {
                        upstreamLength = -1;
                    }
                }
            }

            boolean overrideCacheHeaders = cacheableMedia
                    && (status == 200 || status == 206 || status == 304);
            boolean forwardedSetCookie = false;
            StringBuilder head = new StringBuilder();
            head.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
            Map<String, List<String>> responseHeaders = connection.getHeaderFields();
            if (responseHeaders != null) {
                for (Map.Entry<String, List<String>> entry : responseHeaders.entrySet()) {
                    String name = entry.getKey();
                    if (name == null || entry.getValue() == null) {
                        continue;
                    }
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (isHopByHopResponseHeader(lower) || lower.equals("content-length")) {
                        continue;
                    }
                    if (overrideCacheHeaders && (lower.equals("cache-control")
                            || lower.equals("pragma") || lower.equals("expires"))) {
                        continue;
                    }
                    for (String rawValue : entry.getValue()) {
                        if (rawValue == null) {
                            continue;
                        }
                        String value = rawValue;
                        if (lower.equals("set-cookie")) {
                            value = rewriteSetCookie(value);
                            if (value != null) {
                                forwardedSetCookie = true;
                            }
                        } else if (lower.equals("location")) {
                            value = rewriteLocation(value, targetBaseUrl, browserBase);
                        }
                        head.append(name).append(": ").append(sanitizeHeaderValue(value)).append("\r\n");
                    }
                }
            }
            if (overrideCacheHeaders) {
                head.append("Cache-Control: ").append(MEDIA_CACHE_CONTROL).append("\r\n");
            }
            if (!nobody && upstreamLength >= 0) {
                head.append("Content-Length: ").append(upstreamLength).append("\r\n");
            }
            if (!nobody && upstreamLength < 0) {
                head.append("Transfer-Encoding: chunked\r\n");
            }
            head.append("Connection: close\r\n\r\n");

            clientOut.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            clientOut.flush();
            responseStarted = true;
            if (forwardedSetCookie) {
                Runnable listener = onSetCookieListener;
                if (listener != null) {
                    try {
                        listener.run();
                    } catch (RuntimeException ignored) {
                        // cookie persistence notification is best effort
                    }
                }
            }

            if (nobody) {
                return;
            }
            InputStream upstreamIn = null;
            try {
                upstreamIn = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            } catch (IOException e) {
                upstreamIn = connection.getErrorStream();
            }
            if (upstreamIn == null) {
                if (upstreamLength >= 0) {
                    // Declared a body that does not exist; close the connection so the browser
                    // does not hang waiting for missing bytes.
                    return;
                }
                if (upstreamLength < 0) {
                    clientOut.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    clientOut.flush();
                }
                return;
            }
            String contentType = connection.getContentType();
            String contentEncoding = connection.getHeaderField("Content-Encoding");
            long rangeStart = -1L;
            long rangeTotal = -1L;
            if (rangeCacheableMedia && mediaCache != null && cacheKey != null
                    && isVideoOrAudioContentType(contentType)) {
                if (status == 206) {
                    long[] contentRange = parseContentRange(connection.getHeaderField("Content-Range"));
                    if (contentRange != null) {
                        rangeStart = contentRange[0];
                        rangeTotal = contentRange[1];
                    }
                } else if (status == 200 && upstreamLength > 0
                        && upstreamLength <= MediaDiskCache.MAX_RANGE_ENTRY_BYTES) {
                    rangeStart = 0L;
                    rangeTotal = upstreamLength;
                }
            }
            boolean shouldCacheResponse = mediaCache != null && cacheKey != null
                    && cacheableMedia && status == 200 && !nobody
                    && upstreamLength > 0 && upstreamLength <= MediaDiskCache.MAX_ENTRY_BYTES
                    && isImageContentType(contentType);
            try (InputStream bodyStream = upstreamIn) {
                MediaDiskCache.Writer cacheWriter = shouldCacheResponse
                        ? mediaCache.beginWrite(cacheKey, upstreamLength) : null;
                MediaDiskCache.RangeWriter rangeWriter = rangeStart >= 0 && rangeTotal > 0
                        ? mediaCache.beginRangeWrite(cacheKey, contentType, contentEncoding,
                                rangeTotal, rangeStart) : null;
                try {
                    byte[] buffer = new byte[COPY_BUFFER];
                    int read;
                    while ((read = bodyStream.read(buffer)) != -1) {
                        if (read == 0) {
                            continue;
                        }
                        if (cacheWriter != null) {
                            cacheWriter.write(buffer, 0, read);
                        }
                        if (rangeWriter != null) {
                            try {
                                rangeWriter.write(buffer, 0, read);
                            } catch (IOException cacheError) {
                                rangeWriter.abort();
                                rangeWriter = null;
                            }
                        }
                        if (upstreamLength >= 0) {
                            clientOut.write(buffer, 0, read);
                        } else {
                            clientOut.write((Integer.toHexString(read) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                            clientOut.write(buffer, 0, read);
                            clientOut.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        clientOut.flush();
                    }
                    if (upstreamLength < 0) {
                        clientOut.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    }
                    clientOut.flush();
                    if (cacheWriter != null) {
                        cacheWriter.commit(contentType, contentEncoding);
                        cacheWriter = null;
                    }
                } finally {
                    if (cacheWriter != null) {
                        cacheWriter.abort();
                    }
                    if (rangeWriter != null) {
                        // Keep whatever bytes were actually received; a client disconnect after
                        // buffering a small prefix must not force a full video download.
                        rangeWriter.finish();
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!responseStarted) {
                try {
                    writeUnavailablePage(clientOut);
                } catch (IOException ignored) {
                    // client already gone
                }
            }
        } finally {
            if (connection != null) {
                activeConnections.remove(connection);
                try {
                    connection.disconnect();
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
        }
    }

    private void serveCachedMedia(OutputStream clientOut, RequestHead request,
            MediaDiskCache.Entry entry) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 200 OK\r\n");
        head.append("Content-Type: ").append(sanitizeHeaderValue(entry.contentType)).append("\r\n");
        if (entry.contentEncoding != null && !entry.contentEncoding.isEmpty()) {
            head.append("Content-Encoding: ").append(sanitizeHeaderValue(entry.contentEncoding)).append("\r\n");
        }
        head.append("Content-Length: ").append(entry.length).append("\r\n");
        head.append("Cache-Control: ").append(MEDIA_CACHE_CONTROL).append("\r\n");
        head.append("X-Memos-Cache: HIT\r\n");
        head.append("Connection: close\r\n\r\n");
        clientOut.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        clientOut.flush();
        if ("HEAD".equals(request.method)) {
            return;
        }
        try (InputStream input = new BufferedInputStream(new FileInputStream(entry.file), COPY_BUFFER)) {
            byte[] buffer = new byte[COPY_BUFFER];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (read > 0) {
                    clientOut.write(buffer, 0, read);
                }
            }
            clientOut.flush();
        }
    }

    private static boolean isImageContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        return contentType.trim().toLowerCase(Locale.ROOT).startsWith("image/");
    }

    private static boolean isVideoOrAudioContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String lower = contentType.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("video/") || lower.startsWith("audio/");
    }

    /**
     * Serves video/audio range requests from the partial-or-complete stream cache. A merely
     * buffered video only has its downloaded prefix cached, so an open-ended browser request
     * (bytes=0-) may be answered with the cached prefix as a 206 sub-range; Chrome then asks for
     * the next range only when playback actually needs it.
     */
    private boolean tryServeRangeCache(OutputStream clientOut, RequestHead request, String cacheKey)
            throws IOException {
        MediaDiskCache.RangeEntry entry = mediaCache.lookupRange(cacheKey);
        if (entry == null) {
            return false;
        }
        String rangeHeader = request.first("range");
        if (rangeHeader == null) {
            if (!entry.isComplete()) {
                return false;
            }
            serveRangeMedia(clientOut, request, entry, 0L, entry.totalLength - 1, false);
            return true;
        }
        ParsedRange requested = parseSingleByteRange(rangeHeader, entry.totalLength);
        if (requested == null) {
            return false;
        }
        long servedEnd;
        if (entry.isComplete()) {
            servedEnd = requested.end;
        } else {
            long coveredEnd = entry.coveringEnd(requested.start);
            if (coveredEnd < requested.start) {
                return false;
            }
            servedEnd = Math.min(requested.end, coveredEnd);
        }
        if (servedEnd < requested.start) {
            return false;
        }
        long chunkEnd = requested.start + MAX_RANGE_CHUNK_BYTES - 1;
        if (servedEnd > chunkEnd) {
            servedEnd = chunkEnd;
        }
        serveRangeMedia(clientOut, request, entry, requested.start, servedEnd, true);
        return true;
    }

    private void serveRangeMedia(OutputStream clientOut, RequestHead request,
            MediaDiskCache.RangeEntry entry, long start, long end, boolean partial)
            throws IOException {
        long length = end - start + 1;
        StringBuilder head = new StringBuilder();
        head.append(partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
        head.append("Content-Type: ").append(sanitizeHeaderValue(entry.contentType)).append("\r\n");
        if (entry.contentEncoding != null && !entry.contentEncoding.isEmpty()) {
            head.append("Content-Encoding: ")
                    .append(sanitizeHeaderValue(entry.contentEncoding)).append("\r\n");
        }
        head.append("Content-Length: ").append(length).append("\r\n");
        if (partial) {
            head.append("Content-Range: bytes ").append(start).append('-').append(end)
                    .append('/').append(entry.totalLength).append("\r\n");
        }
        head.append("Accept-Ranges: bytes\r\n");
        head.append("Cache-Control: ").append(RANGE_MEDIA_CACHE_CONTROL).append("\r\n");
        head.append("X-Memos-Cache: HIT\r\n");
        head.append("Connection: close\r\n\r\n");
        clientOut.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        clientOut.flush();
        if ("HEAD".equals(request.method)) {
            return;
        }
        try (RandomAccessFile raf = new RandomAccessFile(entry.file, "r")) {
            raf.seek(start);
            byte[] buffer = new byte[COPY_BUFFER];
            long remaining = length;
            while (remaining > 0) {
                int read = raf.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read <= 0) {
                    break;
                }
                clientOut.write(buffer, 0, read);
                remaining -= read;
            }
            clientOut.flush();
        }
    }

    private static long[] parseContentRange(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "bytes ", 0, 6)) {
            return null;
        }
        String rest = value.substring(6).trim();
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash >= rest.length() - 1) {
            return null;
        }
        String rangePart = rest.substring(0, slash).trim();
        String totalPart = rest.substring(slash + 1).trim();
        if ("*".equals(totalPart)) {
            return null;
        }
        int dash = rangePart.indexOf('-');
        if (dash <= 0 || dash >= rangePart.length() - 1) {
            return null;
        }
        try {
            long start = Long.parseLong(rangePart.substring(0, dash).trim());
            long end = Long.parseLong(rangePart.substring(dash + 1).trim());
            long total = Long.parseLong(totalPart);
            if (start < 0 || end < start || total <= 0 || end >= total || start >= total) {
                return null;
            }
            return new long[]{start, total};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ParsedRange parseSingleByteRange(String header, long totalLength) {
        if (header == null || totalLength <= 0) {
            return null;
        }
        String value = header.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "bytes=", 0, 6)) {
            return null;
        }
        String spec = value.substring(6).trim();
        if (spec.isEmpty() || spec.indexOf(',') >= 0) {
            return null;
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        String first = spec.substring(0, dash).trim();
        String second = spec.substring(dash + 1).trim();
        try {
            if (first.isEmpty()) {
                long suffixLength = Long.parseLong(second);
                if (suffixLength <= 0) {
                    return null;
                }
                long start = Math.max(0L, totalLength - suffixLength);
                return new ParsedRange(start, totalLength - 1);
            }
            long start = Long.parseLong(first);
            if (start < 0 || start >= totalLength) {
                return null;
            }
            long end = second.isEmpty() ? totalLength - 1 : Long.parseLong(second);
            if (end < start) {
                return null;
            }
            if (end >= totalLength) {
                end = totalLength - 1;
            }
            return new ParsedRange(start, end);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean isRangeCacheableMediaRequest(RequestHead request) {
        if (!"GET".equals(request.method) && !"HEAD".equals(request.method)) {
            return false;
        }
        String path;
        try {
            path = new URI(buildTargetUrl(request.target)).getPath();
        } catch (Exception e) {
            return false;
        }
        if (path == null || !path.startsWith(targetBasePath)) {
            return false;
        }
        return path.substring(targetBasePath.length()).startsWith("file/attachments/");
    }

    private boolean isVideoOrAudioAttachmentPath(String rawTarget) {
        String path;
        try {
            path = new URI(buildTargetUrl(rawTarget)).getPath();
        } catch (Exception e) {
            return false;
        }
        if (path == null) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        for (String suffix : RANGE_CAPABLE_MEDIA_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Rewrites an open-ended or oversized byte range into a bounded chunk so a video element with
     * preload="auto" (used by the web client only to capture a poster frame) cannot pull a whole
     * movie in a single response. The player simply asks for the next chunk when it needs more.
     */
    private static String capMediaRangeHeader(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "bytes=", 0, 6)) {
            return header;
        }
        String spec = value.substring(6).trim();
        if (spec.isEmpty() || spec.indexOf(',') >= 0) {
            return header;
        }
        int dash = spec.indexOf('-');
        if (dash <= 0) {
            return header;
        }
        String first = spec.substring(0, dash).trim();
        String second = spec.substring(dash + 1).trim();
        if (first.isEmpty()) {
            return header;
        }
        try {
            long start = Long.parseLong(first);
            if (start < 0) {
                return header;
            }
            long requestedEnd = second.isEmpty() ? Long.MAX_VALUE : Long.parseLong(second);
            if (requestedEnd < start) {
                return header;
            }
            long maxEnd = start + MAX_RANGE_CHUNK_BYTES - 1;
            if (requestedEnd <= maxEnd) {
                return header;
            }
            return "bytes=" + start + "-" + maxEnd;
        } catch (NumberFormatException e) {
            return header;
        }
    }

    private boolean isCacheableMediaRequest(RequestHead request) {
        if (!"GET".equals(request.method) && !"HEAD".equals(request.method)) {
            return false;
        }
        String path;
        try {
            path = new URI(buildTargetUrl(request.target)).getPath();
        } catch (Exception e) {
            return false;
        }
        if (path == null || !path.startsWith(targetBasePath)) {
            return false;
        }
        String relative = path.substring(targetBasePath.length());
        if (relative.startsWith("file/attachments/")) {
            // Only complete image responses are safe to cache. Videos and audio use byte-range
            // streaming; forcing them into the HTTP cache breaks seeking and can evict photos.
            String lower = relative.toLowerCase(Locale.ROOT);
            for (String suffix : CACHEABLE_IMAGE_SUFFIXES) {
                if (lower.endsWith(suffix)) {
                    return true;
                }
            }
            return hasQueryParameter(request.target, "thumbnail", "true");
        }
        return relative.startsWith("file/users/") && relative.endsWith("/avatar");
    }

    private static boolean hasQueryParameter(String target, String expectedName, String expectedValue) {
        if (target == null) {
            return false;
        }
        int queryStart = target.indexOf('?');
        if (queryStart < 0 || queryStart + 1 >= target.length()) {
            return false;
        }
        String query = target.substring(queryStart + 1);
        int hash = query.indexOf('#');
        if (hash >= 0) {
            query = query.substring(0, hash);
        }
        for (String part : query.split("&")) {
            int equals = part.indexOf('=');
            String name = equals >= 0 ? part.substring(0, equals) : part;
            String value = equals >= 0 ? part.substring(equals + 1) : "";
            if (expectedName.equalsIgnoreCase(name) && expectedValue.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private void copyRequestHeaders(HttpURLConnection connection, RequestHead request,
            String browserBase, boolean cacheableMedia, boolean capMediaRange) {
        for (Map.Entry<String, List<String>> entry : request.headers.entrySet()) {
            String name = entry.getKey();
            if (isHopByHopRequestHeader(name) || name.equals("host") || name.equals("content-length")
                    || name.equals("expect")) {
                continue;
            }
            if (cacheableMedia && (name.equals("range") || name.equals("if-range")
                    || name.equals("if-none-match") || name.equals("if-modified-since"))) {
                // Cache complete image responses once so later opens do not re-fetch chunks.
                continue;
            }
            String separator = name.equals("cookie") ? "; " : ", ";
            String value = request.combined(name, separator);
            if (value == null) {
                continue;
            }
            if (capMediaRange && name.equals("range")) {
                value = capMediaRangeHeader(value);
            }
            if (name.equals("origin") || name.equals("referer")) {
                value = rewriteOrigin(value, browserBase, targetOrigin);
            }
            connection.setRequestProperty(name, value);
        }
    }

    private static boolean isHopByHopRequestHeader(String lowerName) {
        switch (lowerName) {
            case "connection":
            case "keep-alive":
            case "proxy-authenticate":
            case "proxy-authorization":
            case "proxy-connection":
            case "te":
            case "trailer":
            case "transfer-encoding":
            case "upgrade":
                return true;
            default:
                return false;
        }
    }

    private static boolean isHopByHopResponseHeader(String lowerName) {
        switch (lowerName) {
            case "connection":
            case "keep-alive":
            case "proxy-authenticate":
            case "proxy-authorization":
            case "proxy-connection":
            case "te":
            case "trailer":
            case "transfer-encoding":
            case "upgrade":
                return true;
            default:
                return false;
        }
    }

    private static boolean isSupportedMethod(String method) {
        switch (method) {
            case "GET":
            case "POST":
            case "PUT":
            case "PATCH":
            case "DELETE":
            case "HEAD":
            case "OPTIONS":
                return true;
            default:
                return false;
        }
    }

    private RequestHead readRequestHead(InputStream in) throws IOException, BadRequestException {
        String requestLine = readHeaderLine(in, 0);
        if (requestLine == null || requestLine.isEmpty()) {
            return null;
        }
        String[] parts = requestLine.split(" ");
        if (parts.length < 3 || !parts[2].startsWith("HTTP/")) {
            throw new BadRequestException("bad request line");
        }
        RequestHead request = new RequestHead();
        request.method = parts[0].toUpperCase(Locale.ROOT);
        request.target = parts[1];
        int headerCount = 0;
        int headerBytes = 0;
        String line;
        while ((line = readHeaderLine(in, MAX_LINE_BYTES)) != null) {
            if (line.isEmpty()) {
                break;
            }
            headerBytes += line.length();
            if (++headerCount > MAX_HEADER_COUNT || headerBytes > MAX_HEADERS_BYTES) {
                throw new BadRequestException("too many headers");
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            request.headers.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
        }
        String transferEncoding = request.combined("transfer-encoding", ",");
        String contentLength = request.first("content-length");
        if (contentLength != null) {
            try {
                long parsed = Long.parseLong(contentLength.trim());
                if (parsed < 0) {
                    throw new BadRequestException("negative content length");
                }
                request.contentLength = parsed;
            } catch (NumberFormatException e) {
                throw new BadRequestException("bad content length");
            }
        }
        if (transferEncoding != null && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            request.bodyMode = BodyMode.CHUNKED;
            request.contentLength = -1;
        } else if (request.contentLength > 0) {
            request.bodyMode = BodyMode.FIXED;
        } else {
            request.bodyMode = BodyMode.NONE;
        }
        String expect = request.first("expect");
        request.expectContinue = expect != null && expect.equalsIgnoreCase("100-continue");
        return request;
    }

    private static String readHeaderLine(InputStream in, int limit) throws IOException, BadRequestException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(128);
        int previous = -1;
        while (true) {
            int current = in.read();
            if (current == -1) {
                if (buffer.size() == 0) {
                    return null;
                }
                break;
            }
            if (current == '\n') {
                byte[] bytes = buffer.toByteArray();
                int length = bytes.length;
                if (length > 0 && bytes[length - 1] == '\r') {
                    length--;
                }
                return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
            }
            if (current == '\r') {
                previous = current;
                continue;
            }
            if (previous == '\r') {
                buffer.write('\r');
            }
            previous = current;
            buffer.write(current);
            if (limit > 0 && buffer.size() > limit) {
                throw new BadRequestException("header line too long");
            }
        }
        byte[] bytes = buffer.toByteArray();
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static void copyFixedLength(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER];
        long remaining = length;
        while (remaining > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read == -1) {
                throw new EOFException("client closed during request body");
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static void copyChunkedRequestBody(InputStream in, OutputStream out) throws IOException {
        while (true) {
            String sizeLine = readHeaderLine(in, MAX_LINE_BYTES);
            if (sizeLine == null) {
                throw new EOFException("unexpected end of chunked request");
            }
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) {
                sizeLine = sizeLine.substring(0, semi);
            }
            sizeLine = sizeLine.trim();
            long chunkSize;
            try {
                chunkSize = Long.parseLong(sizeLine, 16);
            } catch (NumberFormatException e) {
                throw new IOException("bad chunk size");
            }
            if (chunkSize < 0) {
                throw new IOException("negative chunk size");
            }
            if (chunkSize == 0) {
                // Consume trailers up to the terminating empty line.
                String trailer;
                while ((trailer = readHeaderLine(in, MAX_LINE_BYTES)) != null && !trailer.isEmpty()) {
                    // ignored
                }
                return;
            }
            long remaining = chunkSize;
            byte[] buffer = new byte[COPY_BUFFER];
            while (remaining > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read == -1) {
                    throw new EOFException("unexpected end of chunk data");
                }
                out.write(buffer, 0, read);
                remaining -= read;
            }
            // Each chunk is followed by CRLF.
            String crlf = readHeaderLine(in, 8);
            if (crlf == null) {
                throw new EOFException("missing chunk terminator");
            }
        }
    }

    private String buildTargetUrl(String rawTarget) throws BadRequestException {
        String pathAndQuery = rawTarget;
        if (rawTarget.startsWith("http://") || rawTarget.startsWith("https://")) {
            try {
                URI uri = new URI(rawTarget);
                String rawPath = uri.getRawPath();
                String rawQuery = uri.getRawQuery();
                pathAndQuery = (rawPath == null || rawPath.isEmpty() ? "/" : rawPath)
                        + (rawQuery != null ? "?" + rawQuery : "");
            } catch (Exception e) {
                throw new BadRequestException("bad absolute target");
            }
        }
        if (!pathAndQuery.startsWith("/")) {
            throw new BadRequestException("bad request target");
        }
        if (targetBasePath.equals("/")) {
            return targetOrigin + pathAndQuery;
        }
        String baseNoTrailingSlash = targetBasePath.substring(0, targetBasePath.length() - 1);
        if (pathAndQuery.startsWith(targetBasePath) || pathAndQuery.equals(baseNoTrailingSlash)) {
            return targetOrigin + pathAndQuery;
        }
        return targetOrigin + baseNoTrailingSlash + pathAndQuery;
    }

    private static String defaultReason(int status) {
        switch (status) {
            case 200: return "OK";
            case 201: return "Created";
            case 204: return "No Content";
            case 301: return "Moved Permanently";
            case 302: return "Found";
            case 303: return "See Other";
            case 304: return "Not Modified";
            case 307: return "Temporary Redirect";
            case 308: return "Permanent Redirect";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            case 503: return "Service Unavailable";
            default: return "Status";
        }
    }

    private static String trimTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    /** Rewrites Origin/Referer values that point at the loopback proxy to the real server. */
    static String rewriteOrigin(String value, String browserBaseUrl, String targetOrigin) {
        if (value == null) {
            return null;
        }
        String browserOrigin = trimTrailingSlash(browserBaseUrl);
        if (value.equalsIgnoreCase(browserOrigin)) {
            return targetOrigin;
        }
        if (value.length() > browserOrigin.length()
                && value.regionMatches(true, 0, browserOrigin, 0, browserOrigin.length())) {
            char next = value.charAt(browserOrigin.length());
            if (next == '/' || next == '?' || next == '#') {
                return targetOrigin + value.substring(browserOrigin.length());
            }
        }
        return value;
    }

    /** Rewrites an upstream redirect pointing at the real server to the loopback origin. */
    static String rewriteLocation(String location, String targetBaseUrl, String browserBaseUrl) {
        if (location == null) {
            return null;
        }
        String trimmed = location.trim();
        String targetOrigin = trimTrailingSlash(targetBaseUrl);
        String proxyOrigin = trimTrailingSlash(browserBaseUrl);
        if (trimmed.equalsIgnoreCase(targetOrigin)) {
            return proxyOrigin + "/";
        }
        if (trimmed.length() > targetOrigin.length()
                && trimmed.regionMatches(true, 0, targetOrigin, 0, targetOrigin.length())) {
            char next = trimmed.charAt(targetOrigin.length());
            if (next == '/' || next == '?' || next == '#') {
                return proxyOrigin + trimmed.substring(targetOrigin.length());
            }
        }
        return location;
    }

    /**
     * Rewrites a Set-Cookie header so it is accepted on the loopback http origin: drop Domain
     * (IP addresses cannot be cookie domains and localhost is not the upstream host), drop
     * Secure (the loopback hop is plain HTTP), and downgrade SameSite=None to Lax when needed.
     */
    static String rewriteSetCookie(String header) {
        if (header == null) {
            return null;
        }
        String[] parts = header.split(";");
        List<String> kept = new ArrayList<>();
        for (String rawPart : parts) {
            String part = rawPart.trim();
            if (part.isEmpty()) {
                continue;
            }
            String lower = part.toLowerCase(Locale.ROOT);
            if (lower.startsWith("domain=") || lower.equals("secure")) {
                continue;
            }
            if (lower.startsWith("samesite=")) {
                String value = part.substring(part.indexOf('=') + 1).trim();
                if (value.equalsIgnoreCase("none")) {
                    kept.add("SameSite=Lax");
                } else {
                    kept.add(part);
                }
                continue;
            }
            kept.add(part);
        }
        return String.join("; ", kept);
    }

    private static String sanitizeHeaderValue(String value) {
        return value.replace("\r", "").replace("\n", "");
    }

    private static void writeUnavailablePage(OutputStream out) throws IOException {
        String html = "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"theme-color\" content=\"#fafafa\">"
                + "<title>Memos</title>"
                + "<style>html,body{height:100%;margin:0;background:#fafafa;color:#1f2a23;"
                + "font-family:sans-serif}body{display:flex;align-items:center;justify-content:center;"
                + "text-align:center;padding:24px;box-sizing:border-box}</style></head><body>"
                + "<p>无法连接到 Memos 服务器，请检查服务器地址或网络。</p>"
                + "<script>try{if(window.MemosAndroid&&window.MemosAndroid.onBackendUnavailable)"
                + "{window.MemosAndroid.onBackendUnavailable();}}catch(e){}</script>"
                + "</body></html>";
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 502 Bad Gateway\r\n");
        head.append("Content-Type: text/html; charset=utf-8\r\n");
        head.append("Content-Length: ").append(body.length).append("\r\n");
        head.append("Cache-Control: no-store\r\n");
        head.append("Connection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static void writeSimpleResponse(OutputStream out, int status, String reason, String message,
            boolean chunked) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        head.append("Content-Type: text/plain; charset=utf-8\r\n");
        head.append("Content-Length: ").append(body.length).append("\r\n");
        head.append("Connection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // best effort
        }
    }

    private static final class BadRequestException extends IOException {
        BadRequestException(String message) {
            super(message);
        }
    }

    private static final class ParsedRange {
        final long start;
        final long end;

        ParsedRange(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }
}