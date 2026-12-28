package app.memos.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class UpdateReleaseTest {
    private static final String RELEASE_JSON = "{"
            + "\"tag_name\":\"v0.2.0\","
            + "\"name\":\"Memos Android v0.2.0\","
            + "\"body\":\"## Highlights\\n- Faster media cache\","
            + "\"html_url\":\"https://github.com/Flashkong/MemosAPP/releases/tag/v0.2.0\","
            + "\"published_at\":\"2026-12-28T08:00:00Z\","
            + "\"assets\":["
            + "{\"name\":\"SHA256SUMS.txt\",\"size\":120,\"browser_download_url\":\"https://example.com/SHA256SUMS.txt\"},"
            + "{\"name\":\"Memos-v0.2.0.apk\",\"size\":123456,\"digest\":\"sha256:abc123\",\"browser_download_url\":\"https://example.com/Memos-v0.2.0.apk\"}"
            + "]}";

    @Test
    public void parsesReleaseAndPreferredApkAsset() {
        UpdateRelease release = UpdateRelease.fromJson(RELEASE_JSON);
        assertNotNull(release);
        assertEquals("v0.2.0", release.tagName);
        assertEquals("0.2.0", release.versionName);
        assertEquals("Memos Android v0.2.0", release.name);
        assertEquals("## Highlights\n- Faster media cache", release.body);
        assertEquals("https://github.com/Flashkong/MemosAPP/releases/tag/v0.2.0", release.htmlUrl);
        assertEquals("2026-12-28T08:00:00Z", release.publishedAt);
        assertEquals("Memos-v0.2.0.apk", release.apkName);
        assertEquals("https://example.com/Memos-v0.2.0.apk", release.apkUrl);
        assertEquals(123456L, release.apkSize);
        assertEquals("sha256:abc123", release.apkDigest);
    }

    @Test
    public void selectsFirstApkWhenPreferredNameMissing() {
        String json = "{\"tag_name\":\"0.3.0\",\"assets\":["
                + "{\"name\":\"other.txt\",\"size\":1,\"browser_download_url\":\"https://example.com/a.txt\"},"
                + "{\"name\":\"custom-release.apk\",\"size\":99,\"browser_download_url\":\"https://example.com/custom.apk\"}"
                + "]}";
        UpdateRelease release = UpdateRelease.fromJson(json);
        assertNotNull(release);
        assertEquals("0.3.0", release.versionName);
        assertEquals("custom-release.apk", release.apkName);
        assertEquals(99L, release.apkSize);
    }

    @Test
    public void rejectsInvalidReleaseJson() {
        assertNull(UpdateRelease.fromJson(null));
        assertNull(UpdateRelease.fromJson(""));
        assertNull(UpdateRelease.fromJson("not json"));
        assertNull(UpdateRelease.fromJson("{\"tag_name\":\"bad-tag\",\"assets\":[{\"name\":\"Memos-bad-tag.apk\",\"browser_download_url\":\"https://example.com/a.apk\"}]}"));
        assertNull(UpdateRelease.fromJson("{\"tag_name\":\"v0.2.0\",\"assets\":[{\"name\":\"SHA256SUMS.txt\",\"browser_download_url\":\"https://example.com/a.txt\"}]}"));
        assertNull(UpdateRelease.fromJson("{\"tag_name\":\"v0.2.0\",\"assets\":[{\"name\":\"Memos-v0.2.0.apk\",\"browser_download_url\":\"\"}]}"));
    }

    @Test
    public void formatsAssetSizesForDisplay() {
        assertEquals("0 B", UpdateRelease.formatSize(0));
        assertEquals("0 B", UpdateRelease.formatSize(-10));
        assertEquals("512 B", UpdateRelease.formatSize(512));
        assertEquals("1.0 KB", UpdateRelease.formatSize(1024));
        assertEquals("120.6 KB", UpdateRelease.formatSize(123456));
        assertEquals("1.0 MB", UpdateRelease.formatSize(1048576));
        assertEquals("11.8 MB", UpdateRelease.formatSize(12345678));
    }

    @Test
    public void serializesAndRoundTripsRelease() {
        UpdateRelease release = UpdateRelease.fromJson(RELEASE_JSON);
        assertNotNull(release);
        UpdateRelease reparsed = UpdateRelease.fromJson(release.toJson());
        assertNotNull(reparsed);
        assertEquals(release.tagName, reparsed.tagName);
        assertEquals(release.versionName, reparsed.versionName);
        assertEquals(release.body, reparsed.body);
        assertEquals(release.apkUrl, reparsed.apkUrl);
        assertEquals(release.apkSize, reparsed.apkSize);
        assertEquals(release.apkDigest, reparsed.apkDigest);
        assertEquals(release.publishedAt, reparsed.publishedAt);
    }
}