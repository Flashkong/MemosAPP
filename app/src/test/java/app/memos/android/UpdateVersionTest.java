package app.memos.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateVersionTest {
    @Test
    public void comparesNumericSegmentsWithVPrefix() {
        assertTrue(UpdateVersion.compare("v0.2.0", "0.1.0") > 0);
        assertTrue(UpdateVersion.compare("0.1.10", "0.1.2") > 0);
        assertEquals(0, UpdateVersion.compare("v1.0", "1.0.0"));
        assertEquals(0, UpdateVersion.compare("1.0.0", "v1.0"));
        assertTrue(UpdateVersion.compare("0.1.0", "v0.2.0") < 0);
    }

    @Test
    public void ignoresNonNumericSuffixAndHandlesInvalidInput() {
        assertEquals(0, UpdateVersion.compare("1.2.3-beta", "1.2.3"));
        assertTrue(UpdateVersion.compare("1.2.4-rc1", "1.2.3") > 0);
        assertEquals(0, UpdateVersion.compare("", "1.0.0"));
        assertEquals(0, UpdateVersion.compare("abc", "1.0.0"));
        assertEquals(0, UpdateVersion.compare(null, "1.0.0"));
        assertEquals(0, UpdateVersion.compare("1.0.0", null));
    }

    @Test
    public void detectsInstalledOrNewerDownloadedVersion() {
        assertTrue(UpdateVersion.isInstalled("0.2.0", "0.2.0"));
        assertTrue(UpdateVersion.isInstalled("v0.2.0", "0.1.0"));
        assertFalse(UpdateVersion.isInstalled("0.1.0", "0.2.0"));
        assertFalse(UpdateVersion.isInstalled("0.1.0", "bad"));
    }
}