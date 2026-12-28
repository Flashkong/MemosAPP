package app.memos.android;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses page colors and decides whether system bar icons need a light foreground. */
public final class ThemeColor {
    private static final Pattern RGB_PATTERN = Pattern.compile(
            "^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})"
                    + "(?:\\s*,\\s*(\\d*\\.?\\d+))?\\s*\\)$");

    private ThemeColor() {
    }

    /** Returns an opaque ARGB color, or {@code null} when the value is not a usable CSS color. */
    public static Integer parse(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return null;
        }
        if (text.charAt(0) == '#') {
            return parseHex(text);
        }
        Matcher matcher = RGB_PATTERN.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        int red = parseChannel(matcher.group(1));
        int green = parseChannel(matcher.group(2));
        int blue = parseChannel(matcher.group(3));
        if (red < 0 || green < 0 || blue < 0) {
            return null;
        }
        String alphaText = matcher.group(4);
        if (alphaText != null) {
            double alpha = Double.parseDouble(alphaText);
            if (alpha <= 0.0) {
                return null;
            }
            if (alpha > 1.0) {
                return null;
            }
        }
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    private static Integer parseHex(String text) {
        String hex = text.substring(1);
        if (hex.length() == 3) {
            hex = "" + hex.charAt(0) + hex.charAt(0)
                    + hex.charAt(1) + hex.charAt(1)
                    + hex.charAt(2) + hex.charAt(2);
        }
        if (hex.length() != 6) {
            return null;
        }
        try {
            return 0xFF000000 | Integer.parseInt(hex, 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseChannel(String value) {
        int channel = Integer.parseInt(value);
        return channel >= 0 && channel <= 255 ? channel : -1;
    }

    /** Uses WCAG relative luminance so dark canvases get light status/navigation bar icons. */
    public static boolean prefersLightIcons(int color) {
        double red = linear((color >> 16) & 0xFF);
        double green = linear((color >> 8) & 0xFF);
        double blue = linear(color & 0xFF);
        double luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue;
        return luminance < 0.4;
    }

    private static double linear(int channel) {
        double normalized = channel / 255.0;
        return normalized <= 0.03928 ? normalized / 12.92 : Math.pow((normalized + 0.055) / 1.055, 2.4);
    }
}