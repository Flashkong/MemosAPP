package app.memos.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class MediaDiskCacheTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void storesLooksUpAndClearsImageEntries() throws Exception {
        File root = temporaryFolder.newFolder("media_cache");
        MediaDiskCache cache = new MediaDiskCache(root);
        String key = MediaDiskCache.keyFor("http://192.168.1.5:5230/",
                "/file/attachments/abc/photo.jpg?thumbnail=true", "theme=light; sid=abc");

        assertNull(cache.lookup(key));
        MediaDiskCache.Writer writer = cache.beginWrite(key, 5);
        assertNotNull(writer);
        writer.write("hello".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(writer.commit("image/jpeg", ""));

        MediaDiskCache.Entry entry = cache.lookup(key);
        assertNotNull(entry);
        assertEquals("image/jpeg", entry.contentType);
        assertEquals("", entry.contentEncoding);
        assertEquals(5L, entry.length);
        assertEquals("hello", readFile(entry.file));
        assertTrue(cache.totalBytes() > 0);

        String otherKey = MediaDiskCache.keyFor("http://192.168.1.5:5230/",
                "/file/attachments/abc/photo.jpg?thumbnail=true", "sid=other");
        assertNotEquals(key, otherKey);
        assertNull(cache.lookup(otherKey));

        cache.clear();
        assertNull(cache.lookup(key));
        assertEquals(0L, cache.totalBytes());
    }

    @Test
    public void ignoresAbortedWritesAndExpiredEntries() throws Exception {
        File root = temporaryFolder.newFolder("media_cache");
        MediaDiskCache cache = new MediaDiskCache(root);
        String abortedKey = MediaDiskCache.keyFor("http://host/", "/file/attachments/a.jpg", "sid=1");
        MediaDiskCache.Writer writer = cache.beginWrite(abortedKey, 4);
        assertNotNull(writer);
        writer.write("part".getBytes(StandardCharsets.UTF_8), 0, 4);
        writer.abort();
        assertNull(cache.lookup(abortedKey));

        String expiredKey = MediaDiskCache.keyFor("http://host/", "/file/attachments/b.jpg", "sid=1");
        MediaDiskCache.Writer expiredWriter = cache.beginWrite(expiredKey, 4);
        assertNotNull(expiredWriter);
        expiredWriter.write("full".getBytes(StandardCharsets.UTF_8), 0, 4);
        assertTrue(expiredWriter.commit("image/jpeg", ""));
        MediaDiskCache.Entry expired = cache.lookup(expiredKey);
        assertNotNull(expired);
        assertTrue(expired.file.setLastModified(System.currentTimeMillis()
                - 31L * 24L * 60L * 60L * 1000L));
        assertNull(cache.lookup(expiredKey));
    }

    @Test
    public void storesOnlyDownloadedRangeChunksUntilCoverageIsComplete() throws Exception {
        File root = temporaryFolder.newFolder("media_cache");
        MediaDiskCache cache = new MediaDiskCache(root);
        assertEquals(512L * 1024 * 1024, MediaDiskCache.MAX_CACHE_BYTES);

        String key = MediaDiskCache.keyFor("http://host/", "/file/attachments/a/clip.mp4", "sid=1");
        MediaDiskCache.RangeWriter prefix = cache.beginRangeWrite(key, "video/mp4", "", 1000L, 0L);
        assertNotNull(prefix);
        prefix.write("hello".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(prefix.finish());

        MediaDiskCache.RangeEntry partial = cache.lookupRange(key);
        assertNotNull(partial);
        assertEquals(1000L, partial.totalLength);
        assertEquals(5L, partial.cachedBytes);
        assertEquals(4L, partial.coveringEnd(0L));
        assertTrue(!partial.isComplete());
        assertEquals(5L, cache.totalBytes());

        MediaDiskCache.RangeWriter suffix = cache.beginRangeWrite(key, "video/mp4", "", 1000L, 995L);
        assertNotNull(suffix);
        suffix.write("world".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(suffix.finish());
        MediaDiskCache.RangeEntry suffixEntry = cache.lookupRange(key);
        assertNotNull(suffixEntry);
        assertEquals(999L, suffixEntry.coveringEnd(995L));
        assertEquals(10L, suffixEntry.cachedBytes);
        assertTrue(!suffixEntry.isComplete());
        // Sparse file length spans the suffix offset, but quota accounting counts only bytes downloaded.
        assertEquals(1000L, suffixEntry.file.length());
        assertEquals(10L, cache.totalBytes());

        String smallKey = MediaDiskCache.keyFor("http://host/", "/file/attachments/a/small.mp4", "sid=1");
        MediaDiskCache.RangeWriter firstHalf = cache.beginRangeWrite(smallKey, "video/mp4", "", 10L, 0L);
        assertNotNull(firstHalf);
        firstHalf.write("12345".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(firstHalf.finish());
        MediaDiskCache.RangeWriter secondHalf = cache.beginRangeWrite(smallKey, "video/mp4", "", 10L, 5L);
        assertNotNull(secondHalf);
        secondHalf.write("67890".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(secondHalf.finish());

        MediaDiskCache.RangeEntry complete = cache.lookupRange(smallKey);
        assertNotNull(complete);
        assertTrue(complete.isComplete());
        assertEquals(10L, complete.cachedBytes);
        assertEquals(9L, complete.coveringEnd(0L));
        assertEquals(20L, cache.totalBytes());

        cache.clear();
        assertNull(cache.lookupRange(key));
        assertEquals(0L, cache.totalBytes());
    }

    @Test
    public void rangeEntriesExpireAfterOneMonth() throws Exception {
        File root = temporaryFolder.newFolder("media_cache");
        MediaDiskCache cache = new MediaDiskCache(root);
        String key = MediaDiskCache.keyFor("http://host/", "/file/attachments/b/clip.mp4", "sid=1");
        MediaDiskCache.RangeWriter writer = cache.beginRangeWrite(key, "video/mp4", "", 5L, 0L);
        assertNotNull(writer);
        writer.write("abcde".getBytes(StandardCharsets.UTF_8), 0, 5);
        assertTrue(writer.finish());

        File meta = new File(root, key + ".stream.meta");
        assertTrue(meta.isFile());
        assertTrue(meta.setLastModified(System.currentTimeMillis()
                - 29L * 24L * 60L * 60L * 1000L));
        assertNotNull(cache.lookupRange(key));

        assertTrue(meta.setLastModified(System.currentTimeMillis()
                - 31L * 24L * 60L * 60L * 1000L));
        assertNull(cache.lookupRange(key));
        assertTrue(!new File(root, key + ".stream").exists());
    }

    private static String readFile(File file) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[16];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}