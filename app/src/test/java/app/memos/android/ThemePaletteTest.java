package app.memos.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ThemePaletteTest {
    @Test
    public void parsesFullSnapshotFromWebView() {
        String json = "{"
                + "\"appearance\":\"paper\","
                + "\"scheme\":\"paper\","
                + "\"bar\":\"#f5ede4\","
                + "\"palette\":{"
                + "\"canvas\":\"#f5ede4\","
                + "\"surface\":\"#fbf6f0\","
                + "\"well\":\"#e7dccf\","
                + "\"line\":\"#e0d4c5\","
                + "\"text\":\"#2b2219\","
                + "\"secondary\":\"#5d5044\","
                + "\"primary\":\"#2f251c\","
                + "\"onPrimary\":\"#fbf6f0\","
                + "\"danger\":\"#b3261e\","
                + "\"key\":\"#fdf9f4\""
                + "}}";

        ThemePalette palette = ThemePalette.fromSnapshot(json);

        assertNotNull(palette);
        assertEquals("paper", palette.appearance);
        assertEquals("paper", palette.scheme);
        assertEquals(0xFFF5EDE4, palette.barColor);
        assertEquals(0xFFF5EDE4, palette.canvasColor);
        assertEquals(0xFFFBF6F0, palette.surfaceColor);
        assertEquals(0xFFE7DCCF, palette.wellColor);
        assertEquals(0xFFE0D4C5, palette.lineColor);
        assertEquals(0xFF2B2219, palette.textColor);
        assertEquals(0xFF5D5044, palette.secondaryTextColor);
        assertEquals(0xFF2F251C, palette.primaryColor);
        assertEquals(0xFFFBF6F0, palette.onPrimaryColor);
        assertEquals(0xFFB3261E, palette.dangerColor);
        assertEquals(0xFFFDF9F4, palette.keyColor);
    }

    @Test
    public void usesBarAsCanvasWhenPaletteCanvasIsMissing() {
        ThemePalette palette = ThemePalette.fromSnapshot(
                "{\"appearance\":\"light\",\"scheme\":\"system\",\"bar\":\"#f9f8f4\",\"palette\":{\"surface\":\"#ffffff\"}}");

        assertNotNull(palette);
        assertEquals("system", palette.scheme);
        assertEquals(0xFFF9F8F4, palette.barColor);
        assertEquals(0xFFF9F8F4, palette.canvasColor);
        assertEquals(0xFFFFFFFF, palette.surfaceColor);
        assertEquals(0xFF1A1A1A, palette.textColor);
    }

    @Test
    public void fallsBackToPresetForKnownAppearanceWithMissingOrInvalidColors() {
        ThemePalette light = ThemePalette.fromSnapshot(
                "{\"appearance\":\"light\",\"scheme\":\"default\",\"bar\":\"#f9f8f4\",\"palette\":{\"surface\":\"not-a-color\"}}");
        ThemePalette dark = ThemePalette.fromSnapshot(
                "{\"appearance\":\"dark\",\"scheme\":\"default-dark\",\"bar\":\"#0f0f0f\"}");
        ThemePalette paper = ThemePalette.fromSnapshot(
                "{\"appearance\":\"paper\",\"bar\":\"#f5ede4\"}");

        assertEquals(0xFFFFFFFF, light.surfaceColor);
        assertEquals(0xFF0F0F0F, dark.barColor);
        assertEquals(0xFF1A1A1A, dark.surfaceColor);
        assertEquals(0xFFEDEDED, dark.textColor);
        assertEquals(0xFFFBF6F0, paper.surfaceColor);
        assertEquals(0xFF2B2219, paper.textColor);
    }

    @Test
    public void unknownAppearanceUsesReadableBaseChosenByBarLuminance() {
        ThemePalette darkFuture = ThemePalette.fromSnapshot(
                "{\"appearance\":\"nord\",\"scheme\":\"nord\",\"bar\":\"#111827\"}");
        ThemePalette lightFuture = ThemePalette.fromSnapshot(
                "{\"appearance\":\"nord\",\"scheme\":\"nord\",\"bar\":\"#f7f7f2\"}");

        assertEquals("nord", darkFuture.appearance);
        assertTrue(ThemeColor.prefersLightIcons(darkFuture.barColor));
        assertFalse(ThemeColor.prefersLightIcons(darkFuture.textColor));
        assertFalse(ThemeColor.prefersLightIcons(lightFuture.barColor));
        assertTrue(ThemeColor.prefersLightIcons(lightFuture.textColor));
    }

    @Test
    public void defaultsForFutureUsesNeutralReadableColors() {
        ThemePalette future = ThemePalette.defaultsFor("future");

        assertNotNull(future);
        assertEquals("future", future.appearance);
        assertEquals(0xFFFFFFFF, future.surfaceColor);
        assertEquals(0xFF1A1A1A, future.textColor);
        assertTrue(future.dangerColor != 0);
        assertTrue(future.surfaceColor != future.textColor);
    }

    @Test
    public void serializesSnapshotThatRoundTrips() {
        ThemePalette original = ThemePalette.defaultsFor("paper");
        ThemePalette parsed = ThemePalette.fromSnapshot(ThemePalette.toJson(original));

        assertEquals(original.appearance, parsed.appearance);
        assertEquals(original.barColor, parsed.barColor);
        assertEquals(original.surfaceColor, parsed.surfaceColor);
        assertEquals(original.primaryColor, parsed.primaryColor);
        assertEquals(original.onPrimaryColor, parsed.onPrimaryColor);
        assertEquals(original.dangerColor, parsed.dangerColor);
    }

    @Test
    public void derivesPressedAndDisabledColorsDeterministically() {
        assertEquals(0xFF2E3D4B, ThemePalette.pressedColor(0xFF112233, 0xFFFFFFFF));
        assertEquals(0xFF889199, ThemePalette.disabledColor(0xFF112233, 0xFFFFFFFF));
        assertEquals(0xFF8D8D8D, ThemePalette.disabledColor(0xFF1A1A1A, 0xFFFFFFFF));
    }

    @Test
    public void invalidSnapshotFallsBackSafely() {
        ThemePalette palette = ThemePalette.fromSnapshot("not json");
        ThemePalette empty = ThemePalette.fromSnapshot("");

        assertNotNull(palette);
        assertNotNull(empty);
        assertEquals("light", palette.appearance);
        assertEquals("light", empty.appearance);
        assertTrue(ThemeColor.prefersLightIcons(empty.barColor) == false);
    }
}