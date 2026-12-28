package app.memos.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

final class UpdateRelease {
    final String tagName;
    final String versionName;
    final String name;
    final String body;
    final String htmlUrl;
    final String apkName;
    final String apkUrl;
    final long apkSize;
    final String apkDigest;
    final String publishedAt;

    UpdateRelease(String tagName, String versionName, String name, String body, String htmlUrl,
            String apkName, String apkUrl, long apkSize, String apkDigest, String publishedAt) {
        this.tagName = tagName;
        this.versionName = versionName;
        this.name = name;
        this.body = body;
        this.htmlUrl = htmlUrl;
        this.apkName = apkName;
        this.apkUrl = apkUrl;
        this.apkSize = apkSize;
        this.apkDigest = apkDigest;
        this.publishedAt = publishedAt;
    }

    static UpdateRelease fromJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return fromJsonObject(new JSONObject(json));
        } catch (Exception e) {
            return null;
        }
    }

    private static UpdateRelease fromJsonObject(JSONObject root) {
        if (root == null) {
            return null;
        }
        String tag = root.optString("tag_name", "").trim();
        if (!tag.matches("^[vV]?\\d+(?:\\.\\d+)*$")) {
            return null;
        }
        String version = (tag.startsWith("v") || tag.startsWith("V")) ? tag.substring(1) : tag;
        JSONArray assets = root.optJSONArray("assets");
        if (assets == null) {
            return null;
        }
        JSONObject chosen = null;
        JSONObject fallback = null;
        String preferredName = "Memos-" + tag + ".apk";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String assetName = asset.optString("name", "");
            String url = asset.optString("browser_download_url", "").trim();
            if (!assetName.toLowerCase(Locale.ROOT).endsWith(".apk") || url.isEmpty()) {
                continue;
            }
            if (assetName.equalsIgnoreCase(preferredName)) {
                chosen = asset;
                break;
            }
            if (fallback == null) {
                fallback = asset;
            }
        }
        if (chosen == null) {
            chosen = fallback;
        }
        if (chosen == null) {
            return null;
        }
        String apkUrl = chosen.optString("browser_download_url", "").trim();
        if (apkUrl.isEmpty()) {
            return null;
        }
        long size = Math.max(0L, chosen.optLong("size", 0L));
        return new UpdateRelease(
                tag,
                version,
                root.optString("name", ""),
                root.optString("body", ""),
                root.optString("html_url", ""),
                chosen.optString("name", ""),
                apkUrl,
                size,
                chosen.optString("digest", ""),
                root.optString("published_at", ""));
    }

    static String formatSize(long bytes) {
        if (bytes <= 0L) {
            return "0 B";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    String toJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("tag_name", tagName);
            root.put("name", name);
            root.put("body", body);
            root.put("html_url", htmlUrl);
            root.put("published_at", publishedAt);
            JSONArray assets = new JSONArray();
            JSONObject asset = new JSONObject();
            asset.put("name", apkName);
            asset.put("size", apkSize);
            asset.put("digest", apkDigest);
            asset.put("browser_download_url", apkUrl);
            assets.put(asset);
            root.put("assets", assets);
            return root.toString();
        } catch (Exception e) {
            return "";
        }
    }
}