package app.memos.android;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persistent on-device cache for private attachments. WebView's HTTP cache is small and evicts
 * large photo feeds quickly, so media responses are kept here and served through the loopback
 * proxy.
 *
 * <p>Two storage layouts are used:
 * <ul>
 *   <li>Complete image responses: {@code <key>.img} + {@code <key>.meta}.</li>
 *   <li>Byte-range video/audio responses: a sparse {@code <key>.stream} file plus
 *       {@code <key>.stream.meta}, recording the exact downloaded byte intervals. A video that was
 *       only scrolled past keeps just the buffered prefix; a fully played video ends up with the
 *       complete interval {@code 0..total-1} and is served entirely from disk afterwards.</li>
 * </ul>
 *
 * The cache lives under the app cache directory, is cleared by the settings "clear cache" action
 * and by clearing web data, and is bounded by the shared {@link #MAX_CACHE_BYTES} budget. Entries
 * older than {@link #MAX_AGE_MS} are discarded lazily.
 */
final class MediaDiskCache {
    static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024;
    static final long MAX_RANGE_ENTRY_BYTES = 512L * 1024 * 1024;
    static final long MAX_CACHE_BYTES = 512L * 1024 * 1024;
    private static final long MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L;
    private static final int COPY_BUFFER = 16 * 1024;
    private static final Object LOCK = new Object();
    /** Active range downloaders keyed by cache key; protects in-progress sparse files. */
    private static final Map<String, Integer> ACTIVE_RANGE_WRITES = new HashMap<>();

    private final File rootDir;

    MediaDiskCache(File rootDir) {
        this.rootDir = rootDir;
    }

    static String keyFor(String targetBaseUrl, String requestTarget, String cookieHeader) {
        String scope = targetBaseUrl == null ? "" : targetBaseUrl;
        String target = requestTarget == null ? "" : requestTarget;
        String cookie = normalizeCookie(cookieHeader);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((scope + "\n" + target + "\n" + cookie)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static String normalizeCookie(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }
        Collections.sort(parts);
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            builder.append(part).append(';');
        }
        return builder.toString();
    }

    Entry lookup(String key) {
        if (key == null || key.isEmpty() || rootDir == null) {
            return null;
        }
        synchronized (LOCK) {
            File body = bodyFile(key);
            File meta = metaFile(key);
            if (!body.isFile() || !meta.isFile()) {
                return null;
            }
            long age = System.currentTimeMillis() - body.lastModified();
            long length = body.length();
            if (Math.abs(age) > MAX_AGE_MS || length <= 0 || length > MAX_ENTRY_BYTES) {
                deleteEntry(body, meta);
                return null;
            }
            String contentType = null;
            String contentEncoding = "";
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(meta), StandardCharsets.UTF_8))) {
                contentType = reader.readLine();
                String encodingLine = reader.readLine();
                if (encodingLine != null) {
                    contentEncoding = encodingLine.trim();
                }
            } catch (IOException ignored) {
                deleteEntry(body, meta);
                return null;
            }
            if (contentType == null || contentType.trim().isEmpty()) {
                deleteEntry(body, meta);
                return null;
            }
            return new Entry(body, contentType.trim(), contentEncoding, length);
        }
    }

    Writer beginWrite(String key, long expectedLength) {
        if (key == null || key.isEmpty() || rootDir == null
                || expectedLength <= 0 || expectedLength > MAX_ENTRY_BYTES) {
            return null;
        }
        synchronized (LOCK) {
            if (!rootDir.exists() && !rootDir.mkdirs()) {
                return null;
            }
            File temp = new File(rootDir, key + ".tmp-" + System.nanoTime());
            try {
                OutputStream out = new BufferedOutputStream(new FileOutputStream(temp), COPY_BUFFER);
                return new Writer(key, temp, out, expectedLength);
            } catch (IOException e) {
                temp.delete();
                return null;
            }
        }
    }

    /**
     * Looks up a range-cached video/audio entry. Only committed byte intervals are visible, so a
     * partially downloaded stream is served at most up to the bytes already downloaded.
     */
    RangeEntry lookupRange(String key) {
        if (key == null || key.isEmpty() || rootDir == null) {
            return null;
        }
        synchronized (LOCK) {
            File data = streamFile(key);
            File meta = streamMetaFile(key);
            if (!data.isFile() || !meta.isFile()) {
                return null;
            }
            long age = Math.abs(System.currentTimeMillis() - meta.lastModified());
            RangeMeta rangeMeta = age > MAX_AGE_MS ? null : readRangeMeta(meta, data);
            if (rangeMeta == null) {
                if (!isRangeWriteActiveLocked(key)) {
                    deleteEntry(data, meta);
                }
                return null;
            }
            return new RangeEntry(data, rangeMeta.contentType, rangeMeta.contentEncoding,
                    rangeMeta.totalLength, rangeMeta.intervals, rangeMeta.downloadedBytes);
        }
    }

    /**
     * Starts recording a byte-range response beginning at {@code startOffset}. Bytes are written
     * directly at their absolute file offsets (producing a sparse file for mid-file ranges) and
     * only become visible after {@link RangeWriter#finish()} commits the downloaded interval.
     */
    RangeWriter beginRangeWrite(String key, String contentType, String contentEncoding,
            long totalLength, long startOffset) {
        if (key == null || key.isEmpty() || rootDir == null) {
            return null;
        }
        String safeType = sanitizeHeaderValue(contentType);
        String safeEncoding = sanitizeHeaderValue(contentEncoding);
        if (safeType.isEmpty() || totalLength <= 0 || totalLength > MAX_RANGE_ENTRY_BYTES
                || startOffset < 0 || startOffset >= totalLength) {
            return null;
        }
        synchronized (LOCK) {
            if (!rootDir.exists() && !rootDir.mkdirs()) {
                return null;
            }
            File data = streamFile(key);
            File meta = streamMetaFile(key);
            if (meta.isFile()) {
                long age = Math.abs(System.currentTimeMillis() - meta.lastModified());
                RangeMeta existing = data.isFile() && age <= MAX_AGE_MS
                        ? readRangeMeta(meta, data) : null;
                if (existing == null || existing.totalLength != totalLength
                        || !existing.contentType.equals(safeType)) {
                    // Remove stale metadata only; keep the sparse data file because another
                    // concurrent range request may still be writing to it.
                    meta.delete();
                }
            }
            try {
                RandomAccessFile raf = new RandomAccessFile(data, "rw");
                incrementRangeWriteLocked(key);
                return new RangeWriter(key, data, meta, raf, safeType, safeEncoding,
                        totalLength, startOffset);
            } catch (IOException e) {
                return null;
            }
        }
    }

    void clear() {
        if (rootDir == null) {
            return;
        }
        synchronized (LOCK) {
            deleteRecursively(rootDir);
        }
    }

    long totalBytes() {
        if (rootDir == null) {
            return 0L;
        }
        synchronized (LOCK) {
            long sum = 0L;
            File[] files = rootDir.listFiles();
            if (files == null) {
                return sum;
            }
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                String name = file.getName();
                if (name.endsWith(".img")) {
                    sum += file.length();
                } else if (name.endsWith(".stream")) {
                    File meta = new File(rootDir, name + ".meta");
                    if (meta.isFile()) {
                        RangeMeta rangeMeta = readRangeMeta(meta, file);
                        if (rangeMeta != null) {
                            sum += rangeMeta.downloadedBytes;
                        }
                    }
                }
            }
            return sum;
        }
    }

    private File bodyFile(String key) {
        return new File(rootDir, key + ".img");
    }

    private File metaFile(String key) {
        return new File(rootDir, key + ".meta");
    }

    private File streamFile(String key) {
        return new File(rootDir, key + ".stream");
    }

    private File streamMetaFile(String key) {
        return new File(rootDir, key + ".stream.meta");
    }

    private static void deleteEntry(File body, File meta) {
        body.delete();
        meta.delete();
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

    private static void incrementRangeWriteLocked(String key) {
        Integer current = ACTIVE_RANGE_WRITES.get(key);
        ACTIVE_RANGE_WRITES.put(key, current == null ? 1 : current + 1);
    }

    private static int decrementRangeWriteLocked(String key) {
        Integer current = ACTIVE_RANGE_WRITES.get(key);
        if (current == null || current <= 1) {
            ACTIVE_RANGE_WRITES.remove(key);
            return 0;
        }
        int remaining = current - 1;
        ACTIVE_RANGE_WRITES.put(key, remaining);
        return remaining;
    }

    private static boolean isRangeWriteActiveLocked(String key) {
        Integer current = ACTIVE_RANGE_WRITES.get(key);
        return current != null && current > 0;
    }

    private static void addInterval(List<long[]> intervals, long start, long end) {
        if (start < 0 || end < start) {
            return;
        }
        intervals.add(new long[]{start, end});
        Collections.sort(intervals, Comparator.comparingLong((long[] a) -> a[0]));
        List<long[]> merged = new ArrayList<>();
        for (long[] interval : intervals) {
            if (merged.isEmpty()) {
                merged.add(new long[]{interval[0], interval[1]});
                continue;
            }
            long[] last = merged.get(merged.size() - 1);
            if (interval[0] <= last[1] || (last[1] != Long.MAX_VALUE && interval[0] == last[1] + 1)) {
                if (interval[1] > last[1]) {
                    last[1] = interval[1];
                }
            } else {
                merged.add(new long[]{interval[0], interval[1]});
            }
        }
        intervals.clear();
        intervals.addAll(merged);
    }

    private static long sumIntervals(List<long[]> intervals) {
        long total = 0L;
        for (long[] interval : intervals) {
            total += interval[1] - interval[0] + 1;
        }
        return total;
    }

    private static String formatIntervals(List<long[]> intervals) {
        StringBuilder builder = new StringBuilder();
        for (long[] interval : intervals) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(interval[0]).append('-').append(interval[1]);
        }
        return builder.toString();
    }

    private static List<long[]> parseIntervals(String line, long totalLength) {
        List<long[]> intervals = new ArrayList<>();
        if (line == null || line.trim().isEmpty()) {
            return intervals;
        }
        for (String token : line.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int dash = trimmed.indexOf('-');
            if (dash <= 0 || dash == trimmed.length() - 1) {
                return null;
            }
            try {
                long start = Long.parseLong(trimmed.substring(0, dash).trim());
                long end = Long.parseLong(trimmed.substring(dash + 1).trim());
                if (start < 0 || end < start || end >= totalLength) {
                    return null;
                }
                addInterval(intervals, start, end);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return intervals;
    }

    private static RangeMeta readRangeMeta(File meta, File data) {
        if (meta == null || data == null || !meta.isFile() || !data.isFile()) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(meta), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null && lines.size() < 8) {
                lines.add(line);
            }
        } catch (IOException ignored) {
            return null;
        }
        if (lines.size() < 6 || !"v1".equals(lines.get(0).trim())) {
            return null;
        }
        String contentType = lines.get(1).trim();
        String contentEncoding = lines.get(2).trim();
        if (contentType.isEmpty()) {
            return null;
        }
        long totalLength;
        try {
            totalLength = Long.parseLong(lines.get(3).trim());
            Long.parseLong(lines.get(4).trim()); // kept for readability; recomputed below
        } catch (NumberFormatException e) {
            return null;
        }
        if (totalLength <= 0 || totalLength > MAX_RANGE_ENTRY_BYTES) {
            return null;
        }
        List<long[]> intervals = parseIntervals(lines.get(5), totalLength);
        if (intervals == null || intervals.isEmpty()) {
            return null;
        }
        long downloaded = sumIntervals(intervals);
        if (downloaded <= 0 || downloaded > totalLength) {
            return null;
        }
        long dataLength = data.length();
        if (dataLength <= 0) {
            return null;
        }
        for (long[] interval : intervals) {
            if (interval[1] >= dataLength) {
                return null;
            }
        }
        return new RangeMeta(contentType, contentEncoding, totalLength, intervals, downloaded);
    }

    private boolean writeRangeMeta(File meta, String contentType, String contentEncoding,
            long totalLength, long downloaded, List<long[]> intervals) {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            return false;
        }
        File metaTemp = new File(rootDir, meta.getName() + ".tmp-" + System.nanoTime());
        String payload = "v1\n" + sanitizeHeaderValue(contentType) + "\n"
                + sanitizeHeaderValue(contentEncoding) + "\n"
                + totalLength + "\n" + downloaded + "\n"
                + formatIntervals(intervals) + "\n";
        try (OutputStream out = new FileOutputStream(metaTemp)) {
            out.write(payload.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            metaTemp.delete();
            return false;
        }
        if (meta.exists()) {
            meta.delete();
        }
        if (!metaTemp.renameTo(meta)) {
            metaTemp.delete();
            return false;
        }
        return true;
    }

    private void trimLocked() {
        File[] files = rootDir.listFiles();
        if (files == null) {
            return;
        }
        Map<String, File> imageMetas = new HashMap<>();
        Map<String, File> streamMetas = new HashMap<>();
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            String name = file.getName();
            if (name.endsWith(".stream.meta")) {
                streamMetas.put(name.substring(0, name.length() - ".stream.meta".length()), file);
            } else if (name.endsWith(".meta")) {
                imageMetas.put(name.substring(0, name.length() - ".meta".length()), file);
            }
        }
        long now = System.currentTimeMillis();
        long total = 0L;
        List<Evictable> items = new ArrayList<>();
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            String name = file.getName();
            if (name.endsWith(".img")) {
                String key = name.substring(0, name.length() - ".img".length());
                File meta = imageMetas.get(key);
                if (meta == null || !meta.isFile()) {
                    file.delete();
                    continue;
                }
                long age = Math.abs(now - file.lastModified());
                if (age > MAX_AGE_MS) {
                    deleteEntry(file, meta);
                    continue;
                }
                long size = file.length();
                total += size;
                items.add(new Evictable(file, meta, size,
                        Math.max(file.lastModified(), meta.lastModified()), false));
            } else if (name.endsWith(".stream")) {
                String key = name.substring(0, name.length() - ".stream".length());
                File meta = streamMetas.get(key);
                boolean active = isRangeWriteActiveLocked(key);
                if (meta == null || !meta.isFile()) {
                    if (!active) {
                        file.delete();
                    }
                    continue;
                }
                RangeMeta rangeMeta = readRangeMeta(meta, file);
                long age = Math.abs(now - meta.lastModified());
                if (rangeMeta == null || age > MAX_AGE_MS) {
                    if (!active) {
                        deleteEntry(file, meta);
                    }
                    continue;
                }
                long size = rangeMeta.downloadedBytes;
                total += size;
                items.add(new Evictable(file, meta, size,
                        Math.max(file.lastModified(), meta.lastModified()), active));
            } else if (name.endsWith(".stream.meta")) {
                // Handled together with its .stream data file; never treat as an orphan image meta.
                continue;
            } else if (name.endsWith(".meta")) {
                // Orphan image metadata is cleaned after both maps are built.
                String key = name.substring(0, name.length() - ".meta".length());
                if (!imageMetas.containsKey(key) && !new File(rootDir, key + ".img").isFile()) {
                    file.delete();
                }
            } else if (name.contains(".tmp-") && now - file.lastModified() > 60L * 60 * 1000) {
                file.delete();
            }
        }
        for (Map.Entry<String, File> entry : imageMetas.entrySet()) {
            if (!bodyFile(entry.getKey()).isFile() && entry.getValue().isFile()) {
                entry.getValue().delete();
            }
        }
        for (Map.Entry<String, File> entry : streamMetas.entrySet()) {
            if (!streamFile(entry.getKey()).isFile() && entry.getValue().isFile()) {
                entry.getValue().delete();
            }
        }
        if (total <= MAX_CACHE_BYTES) {
            return;
        }
        Collections.sort(items, Comparator.comparingLong((Evictable item) -> item.time));
        for (Evictable item : items) {
            if (total <= MAX_CACHE_BYTES) {
                break;
            }
            if (item.active) {
                continue;
            }
            deleteEntry(item.data, item.meta);
            total -= item.size;
        }
    }

    private static String sanitizeHeaderValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r", "").replace("\n", "").trim();
    }

    static final class Entry {
        final File file;
        final String contentType;
        final String contentEncoding;
        final long length;

        Entry(File file, String contentType, String contentEncoding, long length) {
            this.file = file;
            this.contentType = contentType;
            this.contentEncoding = contentEncoding;
            this.length = length;
        }
    }

    static final class RangeEntry {
        final File file;
        final String contentType;
        final String contentEncoding;
        final long totalLength;
        final List<long[]> intervals;
        final long cachedBytes;

        RangeEntry(File file, String contentType, String contentEncoding, long totalLength,
                List<long[]> intervals, long cachedBytes) {
            this.file = file;
            this.contentType = contentType;
            this.contentEncoding = contentEncoding;
            this.totalLength = totalLength;
            List<long[]> copy = new ArrayList<>();
            for (long[] interval : intervals) {
                copy.add(new long[]{interval[0], interval[1]});
            }
            this.intervals = Collections.unmodifiableList(copy);
            this.cachedBytes = cachedBytes;
        }

        boolean isComplete() {
            return intervals.size() == 1 && intervals.get(0)[0] == 0
                    && intervals.get(0)[1] == totalLength - 1;
        }

        /** Returns the inclusive end of the cached interval covering {@code position}, or -1. */
        long coveringEnd(long position) {
            for (long[] interval : intervals) {
                if (position >= interval[0] && position <= interval[1]) {
                    return interval[1];
                }
                if (interval[0] > position) {
                    break;
                }
            }
            return -1L;
        }
    }

    private static final class RangeMeta {
        final String contentType;
        final String contentEncoding;
        final long totalLength;
        final List<long[]> intervals;
        final long downloadedBytes;

        RangeMeta(String contentType, String contentEncoding, long totalLength,
                List<long[]> intervals, long downloadedBytes) {
            this.contentType = contentType;
            this.contentEncoding = contentEncoding;
            this.totalLength = totalLength;
            this.intervals = intervals;
            this.downloadedBytes = downloadedBytes;
        }
    }

    private static final class Evictable {
        final File data;
        final File meta;
        final long size;
        final long time;
        final boolean active;

        Evictable(File data, File meta, long size, long time, boolean active) {
            this.data = data;
            this.meta = meta;
            this.size = size;
            this.time = time;
            this.active = active;
        }
    }

    final class Writer {
        private final String key;
        private final File tempFile;
        private final OutputStream out;
        private final long expectedLength;
        private long written;
        private boolean finished;

        Writer(String key, File tempFile, OutputStream out, long expectedLength) {
            this.key = key;
            this.tempFile = tempFile;
            this.out = out;
            this.expectedLength = expectedLength;
        }

        void write(byte[] buffer, int offset, int length) throws IOException {
            if (finished) {
                return;
            }
            out.write(buffer, offset, length);
            written += length;
        }

        boolean commit(String contentType, String contentEncoding) {
            if (finished) {
                return false;
            }
            finished = true;
            try {
                out.close();
            } catch (IOException e) {
                tempFile.delete();
                return false;
            }
            if (written <= 0 || written != expectedLength) {
                tempFile.delete();
                return false;
            }
            String safeType = sanitizeHeaderValue(contentType);
            if (safeType.isEmpty()) {
                tempFile.delete();
                return false;
            }
            String safeEncoding = sanitizeHeaderValue(contentEncoding);
            File metaTemp = new File(rootDir, key + ".meta.tmp-" + System.nanoTime());
            try (OutputStream metaOut = new FileOutputStream(metaTemp)) {
                metaOut.write((safeType + "\n" + safeEncoding + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                tempFile.delete();
                metaTemp.delete();
                return false;
            }
            synchronized (LOCK) {
                File body = bodyFile(key);
                File meta = metaFile(key);
                if (!rootDir.exists() && !rootDir.mkdirs()) {
                    tempFile.delete();
                    metaTemp.delete();
                    return false;
                }
                if (body.exists()) {
                    body.delete();
                }
                if (!tempFile.renameTo(body)) {
                    tempFile.delete();
                    metaTemp.delete();
                    return false;
                }
                if (meta.exists()) {
                    meta.delete();
                }
                if (!metaTemp.renameTo(meta)) {
                    body.delete();
                    metaTemp.delete();
                    return false;
                }
                body.setLastModified(System.currentTimeMillis());
                trimLocked();
                return true;
            }
        }

        void abort() {
            if (finished) {
                return;
            }
            finished = true;
            try {
                out.close();
            } catch (IOException ignored) {
                // best effort
            }
            tempFile.delete();
        }
    }

    /**
     * Writes one byte-range response directly at its absolute offset in the sparse stream file.
     * {@link #finish()} commits however many bytes were actually received, so a client abort in
     * the middle of a range still preserves only the downloaded prefix/chunk rather than the full
     * media file.
     */
    final class RangeWriter {
        private final String key;
        private final File dataFile;
        private final File metaFile;
        private final RandomAccessFile raf;
        private final FileChannel channel;
        private final String contentType;
        private final String contentEncoding;
        private final long totalLength;
        private final long startOffset;
        private long written;
        private boolean finished;

        RangeWriter(String key, File dataFile, File metaFile, RandomAccessFile raf,
                String contentType, String contentEncoding, long totalLength, long startOffset) {
            this.key = key;
            this.dataFile = dataFile;
            this.metaFile = metaFile;
            this.raf = raf;
            this.channel = raf.getChannel();
            this.contentType = contentType;
            this.contentEncoding = contentEncoding;
            this.totalLength = totalLength;
            this.startOffset = startOffset;
        }

        void write(byte[] buffer, int offset, int length) throws IOException {
            if (finished || length <= 0) {
                return;
            }
            ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, offset, length);
            long position = startOffset + written;
            while (byteBuffer.hasRemaining()) {
                int writtenNow = channel.write(byteBuffer, position);
                if (writtenNow <= 0) {
                    throw new IOException("range cache write stalled");
                }
                position += writtenNow;
            }
            written += length;
        }

        boolean finish() {
            if (finished) {
                return false;
            }
            finished = true;
            closeQuietly();
            synchronized (LOCK) {
                boolean committed = false;
                long usable = Math.min(written, totalLength - startOffset);
                try {
                    if (usable > 0 && dataFile.isFile()) {
                        RangeMeta existing = metaFile.isFile()
                                ? readRangeMeta(metaFile, dataFile) : null;
                        List<long[]> intervals = new ArrayList<>();
                        if (existing != null && existing.totalLength == totalLength
                                && existing.contentType.equals(contentType)) {
                            for (long[] interval : existing.intervals) {
                                intervals.add(new long[]{interval[0], interval[1]});
                            }
                        }
                        addInterval(intervals, startOffset, startOffset + usable - 1);
                        long downloaded = sumIntervals(intervals);
                        if (writeRangeMeta(metaFile, contentType, contentEncoding,
                                totalLength, downloaded, intervals)) {
                            long now = System.currentTimeMillis();
                            dataFile.setLastModified(now);
                            metaFile.setLastModified(now);
                            committed = true;
                        }
                    }
                } finally {
                    decrementRangeWriteLocked(key);
                    if (!metaFile.isFile() && dataFile.isFile() && dataFile.length() == 0) {
                        dataFile.delete();
                    }
                }
                if (committed) {
                    trimLocked();
                    return true;
                }
                return false;
            }
        }

        void abort() {
            if (finished) {
                return;
            }
            finished = true;
            closeQuietly();
            synchronized (LOCK) {
                int remaining = decrementRangeWriteLocked(key);
                if (remaining == 0 && !metaFile.isFile() && dataFile.isFile()
                        && dataFile.length() == 0) {
                    dataFile.delete();
                }
            }
        }

        private void closeQuietly() {
            try {
                channel.close();
            } catch (IOException ignored) {
                // best effort
            }
            try {
                raf.close();
            } catch (IOException ignored) {
                // best effort
            }
        }
    }
}