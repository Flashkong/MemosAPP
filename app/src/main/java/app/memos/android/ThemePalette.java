package app.memos.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Native color palette mirrored from the running Memos page. The page reports the rendered
 * top-bar color plus its CSS theme tokens; missing or future tokens fall back to a readable
 * preset based on the resolved appearance.
 */
final class ThemePalette {
    final String appearance;
    final String scheme;
    final int barColor;
    final int canvasColor;
    final int surfaceColor;
    final int wellColor;
    final int lineColor;
    final int textColor;
    final int secondaryTextColor;
    final int primaryColor;
    final int onPrimaryColor;
    final int dangerColor;
    final int keyColor;

    private ThemePalette(String appearance, String scheme, int barColor, int canvasColor,
            int surfaceColor, int wellColor, int lineColor, int textColor,
            int secondaryTextColor, int primaryColor, int onPrimaryColor,
            int dangerColor, int keyColor) {
        this.appearance = appearance;
        this.scheme = scheme;
        this.barColor = barColor;
        this.canvasColor = canvasColor;
        this.surfaceColor = surfaceColor;
        this.wellColor = wellColor;
        this.lineColor = lineColor;
        this.textColor = textColor;
        this.secondaryTextColor = secondaryTextColor;
        this.primaryColor = primaryColor;
        this.onPrimaryColor = onPrimaryColor;
        this.dangerColor = dangerColor;
        this.keyColor = keyColor;
    }

    static ThemePalette fromSnapshot(String json) {
        String appearance = "";
        String scheme = "";
        Integer bar = null;
        JSONObject colors = null;
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONObject root = new JSONObject(json);
                appearance = root.optString("appearance", "").trim().toLowerCase(Locale.ROOT);
                scheme = root.optString("scheme", "").trim().toLowerCase(Locale.ROOT);
                bar = ThemeColor.parse(root.optString("bar", ""));
                colors = root.optJSONObject("palette");
            } catch (JSONException ignored) {
                colors = null;
            }
        }

        boolean known = "light".equals(appearance) || "dark".equals(appearance)
                || "paper".equals(appearance);
        ThemePalette base;
        if (known) {
            base = defaultsFor(appearance);
        } else {
            boolean darkBase = bar != null && ThemeColor.prefersLightIcons(bar);
            base = defaultsFor(darkBase ? "dark" : "light");
        }

        int canvas = colorFrom(colors, "canvas", 0);
        int barColor = bar != null ? bar : (canvas != 0 ? canvas : base.barColor);
        if (canvas == 0) {
            canvas = barColor;
        }
        String resolvedAppearance = appearance.isEmpty()
                ? (known ? appearance : base.appearance) : appearance;
        if (resolvedAppearance.isEmpty()) {
            resolvedAppearance = base.appearance;
        }
        String resolvedScheme = scheme.isEmpty() ? defaultScheme(resolvedAppearance) : scheme;

        return new ThemePalette(
                resolvedAppearance,
                resolvedScheme,
                barColor,
                canvas,
                colorFrom(colors, "surface", base.surfaceColor),
                colorFrom(colors, "well", base.wellColor),
                colorFrom(colors, "line", base.lineColor),
                colorFrom(colors, "text", base.textColor),
                colorFrom(colors, "secondary", base.secondaryTextColor),
                colorFrom(colors, "primary", base.primaryColor),
                colorFrom(colors, "onPrimary", base.onPrimaryColor),
                colorFrom(colors, "danger", base.dangerColor),
                colorFrom(colors, "key", base.keyColor));
    }

    static ThemePalette defaultsFor(String appearance) {
        String resolved = appearance == null ? "" : appearance.trim().toLowerCase(Locale.ROOT);
        if ("dark".equals(resolved)) {
            return new ThemePalette("dark", "default-dark",
                    0xFF0F0F0F, 0xFF0F0F0F, 0xFF1A1A1A, 0xFF252525, 0xFF343434,
                    0xFFEDEDED, 0xFFADADAD, 0xFFE6E6E6, 0xFF0F0F0F, 0xFFE57373, 0xFF343434);
        }
        if ("paper".equals(resolved)) {
            return new ThemePalette("paper", "paper",
                    0xFFF5EDE4, 0xFFF5EDE4, 0xFFFBF6F0, 0xFFE7DCCF, 0xFFE0D4C5,
                    0xFF2B2219, 0xFF5D5044, 0xFF2F251C, 0xFFFBF6F0, 0xFFB3261E, 0xFFFDF9F4);
        }
        String resolvedAppearance = "light".equals(resolved) ? "light"
                : (resolved.isEmpty() ? "light" : resolved);
        return new ThemePalette(resolvedAppearance, "light".equals(resolved) ? "default" : "",
                0xFFF9F8F4, 0xFFF9F8F4, 0xFFFFFFFF, 0xFFEEEEEE, 0xFFE5E5E5,
                0xFF1A1A1A, 0xFF5E5E5E, 0xFF1A1A1A, 0xFFFFFFFF, 0xFFB3261E, 0xFFFFFFFF);
    }

    static String toJson(ThemePalette palette) {
        if (palette == null) {
            return "";
        }
        try {
            JSONObject colors = new JSONObject();
            colors.put("canvas", toHex(palette.canvasColor));
            colors.put("surface", toHex(palette.surfaceColor));
            colors.put("well", toHex(palette.wellColor));
            colors.put("line", toHex(palette.lineColor));
            colors.put("text", toHex(palette.textColor));
            colors.put("secondary", toHex(palette.secondaryTextColor));
            colors.put("primary", toHex(palette.primaryColor));
            colors.put("onPrimary", toHex(palette.onPrimaryColor));
            colors.put("danger", toHex(palette.dangerColor));
            colors.put("key", toHex(palette.keyColor));
            JSONObject root = new JSONObject();
            root.put("appearance", palette.appearance);
            root.put("scheme", palette.scheme);
            root.put("bar", toHex(palette.barColor));
            root.put("palette", colors);
            return root.toString();
        } catch (JSONException e) {
            return "";
        }
    }

    private static int colorFrom(JSONObject colors, String key, int fallback) {
        if (colors == null) {
            return fallback;
        }
        Integer parsed = ThemeColor.parse(colors.optString(key, ""));
        return parsed == null ? fallback : parsed;
    }

    private static String defaultScheme(String appearance) {
        if ("light".equals(appearance)) {
            return "default";
        }
        if ("dark".equals(appearance)) {
            return "default-dark";
        }
        if ("paper".equals(appearance)) {
            return "paper";
        }
        return appearance;
    }

    static int pressedColor(int fill, int foreground) {
        return blend(fill, foreground, 0.12f);
    }

    static int disabledColor(int fill, int surface) {
        return blend(fill, surface, 0.5f);
    }

    private static int blend(int from, int to, float ratio) {
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * ratio);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * ratio);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * ratio);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static String toHex(int color) {
        return String.format(Locale.ROOT, "#%06x", color & 0xFFFFFF);
    }
}