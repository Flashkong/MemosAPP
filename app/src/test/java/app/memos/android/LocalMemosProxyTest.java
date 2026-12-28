package app.memos.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * JVM-level tests for the loopback reverse proxy. A raw socket upstream is used instead of a
 * framework server so redirects, chunked streams and cookie headers can be controlled precisely.
 */
public class LocalMemosProxyTest {

    @BeforeClass
    public static void allowRestrictedJvmHeaders() {
        // The desktop JDK HttpURLConnection silently drops Origin/Referer-like restricted headers
        // unless this flag is set; Android's implementation forwards them directly.
        System.setProperty("sun.net.http.allowRestrictedHeaders", "true");
    }

    @Test
    public void forwardsGetAndRewritesProxyHeaders() throws Exception {
        final AtomicReference<String> requestLine = new AtomicReference<>();
        final AtomicReference<Map<String, String>> requestHeaders = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            requestLine.set(method + " " + path);
            requestHeaders.set(headers);
            String responseBody = "world";
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/plain\r\n"
                    + "Set-Cookie: sid=abc; Path=/; Domain=192.168.1.5; Secure; SameSite=None\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try {
            RawResponse response = request(proxy.getPort(),
                    "GET /hello?x=1 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + proxy.getPort() + "\r\n"
                            + "Origin: http://127.0.0.1:" + proxy.getPort() + "\r\n"
                            + "Referer: http://127.0.0.1:" + proxy.getPort() + "/memo\r\n"
                            + "Cookie: sid=abc\r\n"
                            + "\r\n");

            assertEquals("GET /hello?x=1", requestLine.get());
            Map<String, String> seen = requestHeaders.get();
            assertEquals(upstream.authority(), seen.get("host"));
            assertEquals(upstream.baseUrlNoSlash(), seen.get("origin"));
            assertEquals(upstream.baseUrlNoSlash() + "/memo", seen.get("referer"));
            assertEquals("sid=abc", seen.get("cookie"));

            assertEquals(200, response.status);
            assertEquals("world", response.body);
            String cookie = response.headers.get("set-cookie");
            assertNotNull(cookie);
            assertEquals("sid=abc; Path=/; SameSite=Lax", cookie);
            assertTrue(!cookie.toLowerCase(Locale.ROOT).contains("secure"));
            assertTrue(!cookie.toLowerCase(Locale.ROOT).contains("domain"));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void rewritesAbsoluteRedirectsToBrowserOriginAndKeepsRelativeOnes() throws Exception {
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if ("/relative".equals(path)) {
                out.write(("HTTP/1.1 302 Found\r\nLocation: /auth?redirect=%2F\r\n"
                        + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] bodyBytes = "moved".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 301 Moved Permanently\r\n"
                    + "Location: " + upstreamBaseHolder[0] + "auth?redirect=%2F\r\n"
                    + "Content-Length: " + bodyBytes.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(bodyBytes);
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        upstreamBaseHolder[0] = upstream.baseUrl();
        proxy.start();
        try {
            RawResponse absolute = request(proxy.getPort(), "GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
            assertEquals(301, absolute.status);
            assertEquals("http://127.0.0.1:" + proxy.getPort() + "/auth?redirect=%2F",
                    absolute.headers.get("location"));
            assertEquals("moved", absolute.body);

            RawResponse relative = request(proxy.getPort(), "GET /relative HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
            assertEquals(302, relative.status);
            assertEquals("/auth?redirect=%2F", relative.headers.get("location"));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    private final String[] upstreamBaseHolder = new String[1];

    @Test
    public void forwardsPostBodyAndStatus() throws Exception {
        final AtomicReference<String> seenMethod = new AtomicReference<>();
        final AtomicReference<String> seenPath = new AtomicReference<>();
        final AtomicReference<String> seenBody = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            seenMethod.set(method);
            seenPath.set(path);
            seenBody.set(body);
            byte[] bytes = "created".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 201 Created\r\nContent-Type: text/plain\r\nContent-Length: "
                    + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try {
            String payload = "hello=world";
            RawResponse response = request(proxy.getPort(),
                    "POST /api/memo?u=1 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\n"
                            + "Content-Type: application/x-www-form-urlencoded\r\n"
                            + "Content-Length: " + payload.getBytes(StandardCharsets.UTF_8).length + "\r\n"
                            + "\r\n" + payload);
            assertEquals("POST", seenMethod.get());
            assertEquals("/api/memo?u=1", seenPath.get());
            assertEquals(payload, seenBody.get());
            assertEquals(201, response.status);
            assertEquals("created", response.body);
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void streamsUnknownLengthResponseWithoutBuffering() throws Exception {
        final CountDownLatch releaseSecondChunk = new CountDownLatch(1);
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n"
                    + "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write("data: one\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                releaseSecondChunk.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            out.write("data: two\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), proxy.getPort())) {
            socket.setSoTimeout(1500);
            OutputStream out = socket.getOutputStream();
            out.write("GET /api/sse HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept: text/event-stream\r\n\r\n"
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();

            InputStream in = new BufferedInputStream(socket.getInputStream());
            String first = readUntilContains(in, "data: one", 1200);
            assertTrue("headers/body should include first event without waiting for EOF: " + first,
                    first.contains("data: one"));
            assertTrue("unknown length responses must be chunked",
                    first.toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked"));
            releaseSecondChunk.countDown();
            String rest = first + readAll(in);
            assertTrue(rest.contains("data: two"));
        } finally {
            releaseSecondChunk.countDown();
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void forwardsChunkedRequestBody() throws Exception {
        final AtomicReference<String> seenBody = new AtomicReference<>();
        final AtomicReference<String> seenTransferEncoding = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            seenBody.set(body);
            seenTransferEncoding.set(headers.get("transfer-encoding"));
            byte[] bytes = "ok".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try {
            RawResponse response = request(proxy.getPort(),
                    "POST /upload HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\n\r\n"
                            + "5\r\nhello\r\n6\r\n world\r\n0\r\n\r\n");
            assertEquals("hello world", seenBody.get());
            assertEquals(200, response.status);
            assertEquals("ok", response.body);
            // HttpURLConnection may either keep the request chunked or buffer it, both are valid.
            assertTrue(seenTransferEncoding.get() == null || "chunked".equalsIgnoreCase(seenTransferEncoding.get()));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void cachesPrivateAttachmentResponsesAndDropsRangeHeaders() throws Exception {
        final AtomicReference<Map<String, String>> seenHeaders = new AtomicReference<>();
        final AtomicReference<String> seenPath = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            seenPath.set(path);
            seenHeaders.set(headers);
            byte[] bytes = "jpeg-bytes".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: image/jpeg\r\n"
                    + "Cache-Control: no-store, private\r\n"
                    + "Pragma: no-cache\r\n"
                    + "Expires: 0\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try {
            RawResponse response = request(proxy.getPort(),
                    "GET /file/attachments/abc/photo.jpg?thumbnail=true HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + proxy.getPort() + "\r\n"
                            + "Range: bytes=0-99\r\n"
                            + "If-Range: \"etag\"\r\n"
                            + "Cookie: sid=abc\r\n\r\n");

            assertEquals("/file/attachments/abc/photo.jpg?thumbnail=true", seenPath.get());
            assertTrue("range must be dropped to cache the complete media body",
                    !seenHeaders.get().containsKey("range"));
            assertTrue("if-range must be dropped with range",
                    !seenHeaders.get().containsKey("if-range"));
            assertEquals("sid=abc", seenHeaders.get().get("cookie"));

            assertEquals(200, response.status);
            assertEquals("jpeg-bytes", response.body);
            assertEquals("private, max-age=2592000", response.headers.get("cache-control"));
            assertTrue(!response.headers.containsKey("pragma"));
            assertTrue(!response.headers.containsKey("expires"));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void preservesRangeAndNoStoreForVideoAttachments() throws Exception {
        final AtomicReference<Map<String, String>> seenHeaders = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            seenHeaders.set(headers);
            byte[] bytes = "video-part".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 206 Partial Content\r\n"
                    + "Content-Type: video/mp4\r\n"
                    + "Content-Range: bytes 0-9/1000\r\n"
                    + "Cache-Control: private, no-store\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl());
        proxy.start();
        try {
            RawResponse response = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + proxy.getPort() + "\r\n"
                            + "Range: bytes=0-9\r\n"
                            + "If-Range: \"etag\"\r\n\r\n");

            assertEquals("bytes=0-9", seenHeaders.get().get("range"));
            assertEquals("\"etag\"", seenHeaders.get().get("if-range"));
            assertEquals(206, response.status);
            assertEquals("video-part", response.body);
            assertEquals("private, no-store", response.headers.get("cache-control"));
            assertEquals("bytes 0-9/1000", response.headers.get("content-range"));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    @Test
    public void servesCachedImagesFromDiskAndKeepsVideosStreaming() throws Exception {
        final AtomicInteger imageHits = new AtomicInteger();
        final AtomicInteger videoHits = new AtomicInteger();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if (path.startsWith("/file/attachments/") && path.contains(".jpg")) {
                imageHits.incrementAndGet();
                byte[] bytes = "jpeg-bytes".getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\n"
                        + "Cache-Control: private, no-store\r\nContent-Length: " + bytes.length
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(bytes);
                out.flush();
                return;
            }
            if (path.endsWith(".mp4")) {
                videoHits.incrementAndGet();
                byte[] bytes = "part".getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\n"
                        + "Content-Range: bytes 0-3/100\r\nCache-Control: private, no-store\r\n"
                        + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.write(bytes);
                out.flush();
            }
        });
        File cacheDir = Files.createTempDirectory("memos-media-cache-test").toFile();
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl(), 0, cacheDir);
        proxy.start();
        try {
            RawResponse first = request(proxy.getPort(),
                    "GET /file/attachments/abc/photo.jpg?thumbnail=true HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\n\r\n");
            assertEquals(200, first.status);
            assertEquals("jpeg-bytes", first.body);
            assertNull(first.headers.get("x-memos-cache"));
            assertEquals(1, imageHits.get());

            RawResponse second = request(proxy.getPort(),
                    "GET /file/attachments/abc/photo.jpg?thumbnail=true HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-3\r\n\r\n");
            assertEquals(200, second.status);
            assertEquals("jpeg-bytes", second.body);
            assertEquals("HIT", second.headers.get("x-memos-cache"));
            assertEquals("private, max-age=2592000", second.headers.get("cache-control"));
            assertEquals(1, imageHits.get());

            RawResponse otherSession = request(proxy.getPort(),
                    "GET /file/attachments/abc/photo.jpg?thumbnail=true HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=other\r\n\r\n");
            assertEquals("jpeg-bytes", otherSession.body);
            assertNull(otherSession.headers.get("x-memos-cache"));
            assertEquals(2, imageHits.get());

            RawResponse videoOne = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-3\r\n\r\n");
            assertEquals(206, videoOne.status);
            assertEquals("part", videoOne.body);
            assertNull(videoOne.headers.get("x-memos-cache"));
            assertEquals(1, videoHits.get());

            RawResponse videoTwo = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-3\r\n\r\n");
            assertEquals(206, videoTwo.status);
            assertEquals("part", videoTwo.body);
            assertEquals("HIT", videoTwo.headers.get("x-memos-cache"));
            assertEquals("no-store", videoTwo.headers.get("cache-control"));
            assertEquals(1, videoHits.get());
        } finally {
            proxy.stop();
            upstream.close();
            deleteRecursively(cacheDir);
        }
    }

    @Test
    public void cachesVideoRangeChunksAndOnlyServesFullFileAfterCoverageCompletes() throws Exception {
        final String all = buildAsciiBody(300);
        final AtomicInteger videoHits = new AtomicInteger();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if (!path.endsWith(".mp4")) {
                return;
            }
            videoHits.incrementAndGet();
            String range = headers.get("range");
            if (range == null) {
                byte[] bytes = all.getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\n"
                        + "Cache-Control: private, no-store\r\nAccept-Ranges: bytes\r\n"
                        + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.write(bytes);
                out.flush();
                return;
            }
            assertTrue("unexpected range: " + range, range.startsWith("bytes="));
            String spec = range.substring(6);
            int dash = spec.indexOf('-');
            int start = Integer.parseInt(spec.substring(0, dash));
            int end = dash == spec.length() - 1 ? all.length() - 1 : Integer.parseInt(spec.substring(dash + 1));
            if (end >= all.length()) {
                end = all.length() - 1;
            }
            byte[] bytes = all.substring(start, end + 1).getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\n"
                    + "Content-Range: bytes " + start + "-" + end + "/" + all.length() + "\r\n"
                    + "Cache-Control: private, no-store\r\nAccept-Ranges: bytes\r\n"
                    + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        File cacheDir = Files.createTempDirectory("memos-video-range-cache-test").toFile();
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl(), 0, cacheDir);
        proxy.start();
        try {
            RawResponse first = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-99\r\n\r\n");
            assertEquals(206, first.status);
            assertEquals(all.substring(0, 100), first.body);
            assertNull(first.headers.get("x-memos-cache"));
            assertEquals("bytes 0-99/300", first.headers.get("content-range"));
            assertEquals(1, videoHits.get());

            RawResponse cachedChunk = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-99\r\n\r\n");
            assertEquals(206, cachedChunk.status);
            assertEquals(all.substring(0, 100), cachedChunk.body);
            assertEquals("HIT", cachedChunk.headers.get("x-memos-cache"));
            assertEquals("no-store", cachedChunk.headers.get("cache-control"));
            assertEquals("bytes 0-99/300", cachedChunk.headers.get("content-range"));
            assertEquals(1, videoHits.get());

            RawResponse middle = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=100-199\r\n\r\n");
            assertEquals(206, middle.status);
            assertEquals(all.substring(100, 200), middle.body);
            assertNull(middle.headers.get("x-memos-cache"));
            assertEquals(2, videoHits.get());

            RawResponse partialOpenEnded = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-\r\n\r\n");
            assertEquals(206, partialOpenEnded.status);
            assertEquals(all.substring(0, 200), partialOpenEnded.body);
            assertEquals("HIT", partialOpenEnded.headers.get("x-memos-cache"));
            assertEquals("bytes 0-199/300", partialOpenEnded.headers.get("content-range"));
            assertEquals(2, videoHits.get());

            RawResponse tail = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=200-299\r\n\r\n");
            assertEquals(206, tail.status);
            assertEquals(all.substring(200, 300), tail.body);
            assertNull(tail.headers.get("x-memos-cache"));
            assertEquals(3, videoHits.get());

            RawResponse completeRange = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-\r\n\r\n");
            assertEquals(206, completeRange.status);
            assertEquals(all, completeRange.body);
            assertEquals("HIT", completeRange.headers.get("x-memos-cache"));
            assertEquals("bytes 0-299/300", completeRange.headers.get("content-range"));
            assertEquals(3, videoHits.get());

            RawResponse completeFull = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\n\r\n");
            assertEquals(200, completeFull.status);
            assertEquals(all, completeFull.body);
            assertEquals("HIT", completeFull.headers.get("x-memos-cache"));
            assertEquals("no-store", completeFull.headers.get("cache-control"));
            assertEquals(3, videoHits.get());

            RawResponse completeSlice = request(proxy.getPort(),
                    "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=250-299\r\n\r\n");
            assertEquals(206, completeSlice.status);
            assertEquals(all.substring(250, 300), completeSlice.body);
            assertEquals("HIT", completeSlice.headers.get("x-memos-cache"));
            assertEquals("bytes 250-299/300", completeSlice.headers.get("content-range"));
            assertEquals(3, videoHits.get());
        } finally {
            proxy.stop();
            upstream.close();
            deleteRecursively(cacheDir);
        }
    }

    @Test
    public void keepsOnlyDownloadedPrefixWhenClientStopsMidVideoRange() throws Exception {
        final String all = buildAsciiBody(122880);
        final AtomicInteger videoHits = new AtomicInteger();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if (!path.endsWith(".mp4")) {
                return;
            }
            videoHits.incrementAndGet();
            out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\n"
                    + "Content-Range: bytes 0-" + (all.length() - 1) + "/" + all.length() + "\r\n"
                    + "Cache-Control: private, no-store\r\nAccept-Ranges: bytes\r\n"
                    + "Content-Length: " + all.length() + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            byte[] bytes = all.getBytes(StandardCharsets.UTF_8);
            int offset = 0;
            while (offset < bytes.length) {
                int length = Math.min(2048, bytes.length - offset);
                out.write(bytes, offset, length);
                out.flush();
                offset += length;
                try {
                    Thread.sleep(15);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        });
        File cacheDir = Files.createTempDirectory("memos-video-abort-cache-test").toFile();
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl(), 0, cacheDir);
        proxy.start();
        try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), proxy.getPort())) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            out.write(("GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                    + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String headers = readUntilContains(in, "\r\n\r\n", 2000);
            assertTrue("missing response headers: " + headers, headers.contains("\r\n\r\n"));
            byte[] firstBytes = new byte[64];
            int read = 0;
            while (read < firstBytes.length) {
                int n = in.read(firstBytes, read, firstBytes.length - read);
                if (n <= 0) {
                    break;
                }
                read += n;
            }
            // Closing the client socket after buffering a small prefix simulates scrolling past
            // a video without playing it to completion.
        }

        Thread.sleep(350);
        RawResponse replay = request(proxy.getPort(),
                "GET /file/attachments/abc/clip.mp4 HTTP/1.1\r\n"
                        + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-\r\n\r\n");
        assertEquals(206, replay.status);
        assertEquals("HIT", replay.headers.get("x-memos-cache"));
        assertEquals(1, videoHits.get());
        String contentRange = replay.headers.get("content-range");
        assertNotNull(contentRange);
        assertTrue("expected a partial prefix range, got " + contentRange,
                contentRange.startsWith("bytes 0-"));
        assertTrue("partial cached range must not cover the whole video: " + contentRange,
                !contentRange.endsWith("/" + all.length())
                        || replay.body.length() < all.length());
        assertTrue(replay.body.length() > 0 && replay.body.length() < all.length());
        assertEquals(all.substring(0, replay.body.length()), replay.body);
    }

    @Test
    public void capsOpenEndedVideoRangeRequestsToBoundedChunks() throws Exception {
        final int total = 1024 * 1024;
        final AtomicReference<String> seenRange = new AtomicReference<>();
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if (!path.endsWith(".mp4")) {
                return;
            }
            String range = headers.get("range");
            seenRange.set(range);
            int start = 0;
            int end = total - 1;
            if (range != null && range.startsWith("bytes=")) {
                String spec = range.substring(6);
                int dash = spec.indexOf('-');
                start = Integer.parseInt(spec.substring(0, dash));
                end = Math.min(total - 1, Integer.parseInt(spec.substring(dash + 1)));
            }
            int length = end - start + 1;
            StringBuilder payload = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                payload.append((char) ('a' + ((start + i) % 26)));
            }
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\n"
                    + "Content-Range: bytes " + start + "-" + end + "/" + total + "\r\n"
                    + "Cache-Control: private, no-store\r\nAccept-Ranges: bytes\r\n"
                    + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        });
        File cacheDir = Files.createTempDirectory("memos-video-cap-test").toFile();
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl(), 0, cacheDir);
        proxy.start();
        try {
            RawResponse openEnded = request(proxy.getPort(),
                    "GET /file/attachments/abc/long.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=0-\r\n\r\n");
            assertEquals("bytes=0-524287", seenRange.get());
            assertEquals(206, openEnded.status);
            assertEquals("bytes 0-524287/1048576", openEnded.headers.get("content-range"));
            assertEquals(524288, openEnded.body.length());
            assertNull(openEnded.headers.get("x-memos-cache"));

            RawResponse later = request(proxy.getPort(),
                    "GET /file/attachments/abc/long.mp4 HTTP/1.1\r\n"
                            + "Host: 127.0.0.1\r\nCookie: sid=abc\r\nRange: bytes=600000-\r\n\r\n");
            assertEquals("bytes=600000-1124287", seenRange.get());
            assertEquals(206, later.status);
            assertEquals("bytes 600000-1048575/1048576", later.headers.get("content-range"));
            assertEquals(448576, later.body.length());
            assertNull(later.headers.get("x-memos-cache"));
        } finally {
            proxy.stop();
            upstream.close();
            deleteRecursively(cacheDir);
        }
    }

    private static String buildAsciiBody(int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append((char) ('a' + (i % 26)));
        }
        return builder.toString();
    }

    @Test
    public void cachesAvatarResponsesButKeepsNoStoreForErrorsAndApi() throws Exception {
        FakeUpstream upstream = new FakeUpstream((method, path, headers, body, out) -> {
            if (path.endsWith("/avatar")) {
                byte[] bytes = "avatar".getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\n"
                        + "Cache-Control: private, no-store\r\nContent-Length: " + bytes.length
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(bytes);
                return;
            }
            if (path.contains("/file/attachments/")) {
                byte[] bytes = "missing".getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Type: application/json\r\n"
                        + "Cache-Control: private, no-store\r\nContent-Length: " + bytes.length
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(bytes);
                return;
            }
            byte[] bytes = "api".getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                    + "Cache-Control: no-cache, no-store, must-revalidate\r\nContent-Length: "
                    + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
        });
        LocalMemosProxy proxy = new LocalMemosProxy(upstream.baseUrl() + "memos/");
        proxy.start();
        try {
            RawResponse avatar = request(proxy.getPort(),
                    "GET /memos/file/users/tester/avatar HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
            assertEquals(200, avatar.status);
            assertEquals("avatar", avatar.body);
            assertEquals("private, max-age=2592000", avatar.headers.get("cache-control"));

            RawResponse missing = request(proxy.getPort(),
                    "GET /memos/file/attachments/missing/photo.jpg HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
            assertEquals(404, missing.status);
            assertEquals("private, no-store", missing.headers.get("cache-control"));

            RawResponse api = request(proxy.getPort(),
                    "GET /memos/api/profile HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n");
            assertEquals(200, api.status);
            assertEquals("no-cache, no-store, must-revalidate", api.headers.get("cache-control"));
        } finally {
            proxy.stop();
            upstream.close();
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    private static String readUntilContains(InputStream in, String needle, long timeoutMs) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        byte[] chunk = new byte[1024];
        while (System.currentTimeMillis() < deadline) {
            int read = in.read(chunk);
            if (read == -1) {
                break;
            }
            buffer.write(chunk, 0, read);
            String text = buffer.toString(StandardCharsets.UTF_8);
            if (text.contains(needle)) {
                return text;
            }
            if (in.available() == 0) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static RawResponse request(int port, String rawRequest) throws IOException {
        try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), port)) {
            socket.setSoTimeout(8000);
            OutputStream out = socket.getOutputStream();
            out.write(rawRequest.getBytes(StandardCharsets.UTF_8));
            out.flush();
            byte[] raw = readAllBytes(socket.getInputStream());
            String text = new String(raw, StandardCharsets.UTF_8);
            int split = text.indexOf("\r\n\r\n");
            assertTrue("missing header terminator: " + text, split >= 0);
            String[] lines = text.substring(0, split).split("\r\n");
            String[] statusParts = lines[0].split(" ");
            RawResponse response = new RawResponse();
            response.status = Integer.parseInt(statusParts[1]);
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    response.headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(colon + 1).trim());
                }
            }
            String body = text.substring(split + 4);
            response.body = "chunked".equalsIgnoreCase(response.headers.get("transfer-encoding"))
                    ? decodeChunked(body)
                    : body;
            return response;
        }
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static String decodeChunked(String body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int cursor = 0;
        while (cursor < body.length()) {
            int lineEnd = body.indexOf("\r\n", cursor);
            if (lineEnd < 0) {
                throw new IOException("bad chunk header: " + body);
            }
            String sizeText = body.substring(cursor, lineEnd).trim();
            int semi = sizeText.indexOf(';');
            if (semi >= 0) {
                sizeText = sizeText.substring(0, semi);
            }
            int size = Integer.parseInt(sizeText, 16);
            cursor = lineEnd + 2;
            if (size == 0) {
                break;
            }
            byte[] bytes = body.substring(cursor, cursor + size).getBytes(StandardCharsets.UTF_8);
            out.write(bytes);
            cursor += size + 2;
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static final class RawResponse {
        int status;
        final Map<String, String> headers = new LinkedHashMap<>();
        String body;
    }

    /**
     * Minimal raw HTTP/1.1 upstream. Reads a request (fixed length or chunked body) and lets the
     * lambda write the response bytes directly so streaming behavior can be tested.
     */
    private static final class FakeUpstream {
        private final ServerSocket serverSocket;
        private final Thread thread;

        interface Handler {
            void handle(String method, String path, Map<String, String> headers, String body, OutputStream out)
                    throws IOException;
        }

        FakeUpstream(Handler handler) throws IOException {
            serverSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(() -> {
                while (!serverSocket.isClosed()) {
                    try (Socket socket = serverSocket.accept()) {
                        socket.setSoTimeout(5000);
                        InputStream in = new BufferedInputStream(socket.getInputStream());
                        String requestLine = readLine(in);
                        if (requestLine == null) {
                            continue;
                        }
                        String[] parts = requestLine.split(" ");
                        Map<String, String> headers = new LinkedHashMap<>();
                        String line;
                        while ((line = readLine(in)) != null && !line.isEmpty()) {
                            int colon = line.indexOf(':');
                            if (colon > 0) {
                                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                                        line.substring(colon + 1).trim());
                            }
                        }
                        String body = "";
                        String te = headers.get("transfer-encoding");
                        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
                            body = readChunkedBody(in);
                        } else if (headers.containsKey("content-length")) {
                            int length = Integer.parseInt(headers.get("content-length"));
                            byte[] buf = new byte[length];
                            int read = 0;
                            while (read < length) {
                                int n = in.read(buf, read, length - read);
                                if (n == -1) {
                                    break;
                                }
                                read += n;
                            }
                            body = new String(buf, 0, read, StandardCharsets.UTF_8);
                        }
                        handler.handle(parts[0], parts[1], headers, body, socket.getOutputStream());
                        socket.getOutputStream().flush();
                    } catch (IOException ignored) {
                        // Upstream closes when the proxy is stopped.
                    }
                }
            }, "fake-upstream");
            thread.setDaemon(true);
            thread.start();
        }

        String authority() {
            return "127.0.0.1:" + serverSocket.getLocalPort();
        }

        String baseUrlNoSlash() {
            return "http://" + authority();
        }

        String baseUrl() {
            return baseUrlNoSlash() + "/";
        }

        void close() throws IOException {
            serverSocket.close();
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int previous = -1;
            int current;
            while ((current = in.read()) != -1) {
                if (previous == '\r' && current == '\n') {
                    byte[] bytes = buf.toByteArray();
                    return new String(bytes, 0, Math.max(0, bytes.length - 1), StandardCharsets.UTF_8);
                }
                buf.write(current);
                previous = current;
            }
            return buf.size() == 0 ? null : buf.toString(StandardCharsets.UTF_8);
        }

        private static String readChunkedBody(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) {
                    break;
                }
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) {
                    sizeLine = sizeLine.substring(0, semi);
                }
                int size = Integer.parseInt(sizeLine.trim(), 16);
                if (size == 0) {
                    // Consume trailing headers until an empty line.
                    String trailer;
                    while ((trailer = readLine(in)) != null && !trailer.isEmpty()) {
                        // ignore
                    }
                    break;
                }
                byte[] chunk = new byte[size];
                int read = 0;
                while (read < size) {
                    int n = in.read(chunk, read, size - read);
                    if (n == -1) {
                        break;
                    }
                    read += n;
                }
                out.write(chunk, 0, read);
                readLine(in);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }
}