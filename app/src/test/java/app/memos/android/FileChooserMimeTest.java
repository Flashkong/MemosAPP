package app.memos.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FileChooserMimeTest {
    @Test
    public void emptyAcceptAllowsAnyFile() {
        assertPlan(FileChooserMime.plan(null), "*/*");
        assertPlan(FileChooserMime.plan(new String[0]), "*/*");
        assertPlan(FileChooserMime.plan(new String[] {""}), "*/*");
        assertPlan(FileChooserMime.plan(new String[] {"*/*"}), "*/*");
    }

    @Test
    public void singleImageWildcardKeepsImageFilter() {
        assertPlan(FileChooserMime.plan(new String[] {"image/*"}), "image/*");
    }

    @Test
    public void mixedImageAndVideoUsesAnyBaseWithExtraMimeTypes() {
        FileChooserMime.Plan plan = FileChooserMime.plan(new String[] {"image/*", "video/*"});
        assertEquals("*/*", plan.baseMime);
        assertArrayEquals(new String[] {"image/*", "video/*"}, plan.extraMimes);
    }

    @Test
    public void mapsLivePhotoExtensionsToMimeTypes() {
        FileChooserMime.Plan plan = FileChooserMime.plan(new String[] {".HEIC", ".mov"});
        assertEquals("*/*", plan.baseMime);
        assertArrayEquals(new String[] {"image/heic", "video/quicktime"}, plan.extraMimes);
    }

    @Test
    public void splitsCompoundAcceptAndDeduplicates() {
        FileChooserMime.Plan plan = FileChooserMime.plan(
                new String[] {"image/jpeg, video/mp4", "image/jpeg", ".unknown"});
        assertEquals("*/*", plan.baseMime);
        assertArrayEquals(new String[] {"image/jpeg", "video/mp4"}, plan.extraMimes);
    }

    @Test
    public void ignoresEmptyEntriesWhenAValidTypeExists() {
        assertPlan(FileChooserMime.plan(new String[] {"image/png", ""}), "image/png");
    }

    private static void assertPlan(FileChooserMime.Plan plan, String expectedBase) {
        assertEquals(expectedBase, plan.baseMime);
        assertEquals(0, plan.extraMimes.length);
    }
}