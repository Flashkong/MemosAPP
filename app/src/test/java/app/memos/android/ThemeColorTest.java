package app.memos.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ThemeColorTest {
    @Test
    public void parsesMemosThemeHexColors() {
        assertEquals(Integer.valueOf(0xFF0F0F0F), ThemeColor.parse("#0f0f0f"));
        assertEquals(Integer.valueOf(0xFFFAFAFA), ThemeColor.parse("#fafafa"));
        assertEquals(Integer.valueOf(0xFFF5EDE4), ThemeColor.parse("#f5ede4"));
    }

    @Test
    public void parsesShortHexAndRgbNotation() {
        assertEquals(Integer.valueOf(0xFFAABBCC), ThemeColor.parse("#abc"));
        assertEquals(Integer.valueOf(0xFF0F0F0F), ThemeColor.parse("rgb(15, 15, 15)"));
        assertEquals(Integer.valueOf(0xFFFAFAFA), ThemeColor.parse("rgba(250, 250, 250, 0.9)"));
    }

    @Test
    public void rejectsInvalidOrTransparentColors() {
        assertNull(ThemeColor.parse(null));
        assertNull(ThemeColor.parse(""));
        assertNull(ThemeColor.parse("transparent"));
        assertNull(ThemeColor.parse("#12345"));
        assertNull(ThemeColor.parse("rgb(300, 0, 0)"));
        assertNull(ThemeColor.parse("rgba(15, 15, 15, 0)"));
    }

    @Test
    public void selectsIconBrightnessFromBackgroundLuminance() {
        assertTrue(ThemeColor.prefersLightIcons(0xFF0F0F0F));
        assertTrue(ThemeColor.prefersLightIcons(0xFF202020));
        assertFalse(ThemeColor.prefersLightIcons(0xFFFAFAFA));
        assertFalse(ThemeColor.prefersLightIcons(0xFFF5EDE4));
        assertFalse(ThemeColor.prefersLightIcons(0xFFD0D0D0));
    }
}