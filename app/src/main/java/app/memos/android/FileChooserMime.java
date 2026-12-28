package app.memos.android;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Converts an HTML file input's accept list into an Android Storage Access Framework MIME plan.
 *
 * <p>An empty accept value becomes {@code * / *}, which lets a user pick an Apple Live Photo's
 * still image and video together (the Memos web editor pairs files with the same name stem) and
 * select embedded Android motion photos without filtering or transcoding them.</p>
 */
public final class FileChooserMime {
    private static final String ANY_MIME = "*/*";
    private static final Pattern MIME_PATTERN = Pattern.compile("^[a-z0-9.+#_-]+/(?:\\*|[a-z0-9.+#_-]+)$");
    private static final Map<String, String> EXTENSION_TO_MIME = Map.ofEntries(
            Map.entry(".jpg", "image/jpeg"),
            Map.entry(".jpeg", "image/jpeg"),
            Map.entry(".png", "image/png"),
            Map.entry(".gif", "image/gif"),
            Map.entry(".webp", "image/webp"),
            Map.entry(".heic", "image/heic"),
            Map.entry(".heif", "image/heif"),
            Map.entry(".bmp", "image/bmp"),
            Map.entry(".mov", "video/quicktime"),
            Map.entry(".mp4", "video/mp4"),
            Map.entry(".m4v", "video/mp4"),
            Map.entry(".mkv", "video/x-matroska"),
            Map.entry(".webm", "video/webm"),
            Map.entry(".3gp", "video/3gpp"),
            Map.entry(".mp3", "audio/mpeg"),
            Map.entry(".m4a", "audio/mp4"),
            Map.entry(".wav", "audio/wav"),
            Map.entry(".ogg", "audio/ogg"),
            Map.entry(".amr", "audio/amr"),
            Map.entry(".flac", "audio/flac"),
            Map.entry(".pdf", "application/pdf"),
            Map.entry(".txt", "text/plain"),
            Map.entry(".md", "text/markdown"),
            Map.entry(".json", "application/json"),
            Map.entry(".zip", "application/zip")
    );

    private FileChooserMime() {
    }

    public static final class Plan {
        public final String baseMime;
        public final String[] extraMimes;

        Plan(String baseMime, String[] extraMimes) {
            this.baseMime = baseMime;
            this.extraMimes = extraMimes;
        }
    }

    public static Plan plan(String[] acceptTypes) {
        boolean acceptAny = false;
        Set<String> mimes = new LinkedHashSet<>();

        if (acceptTypes != null) {
            for (String accept : acceptTypes) {
                if (accept == null) {
                    continue;
                }
                for (String token : accept.split(",")) {
                    String normalized = token.trim().toLowerCase(Locale.ROOT);
                    if (normalized.isEmpty()) {
                        continue;
                    }
                    if (ANY_MIME.equals(normalized)) {
                        acceptAny = true;
                    } else if (normalized.startsWith(".")) {
                        String mapped = EXTENSION_TO_MIME.get(normalized);
                        if (mapped != null) {
                            mimes.add(mapped);
                        }
                    } else if (MIME_PATTERN.matcher(normalized).matches()) {
                        mimes.add(normalized);
                    }
                }
            }
        }

        if (acceptAny || mimes.isEmpty()) {
            return new Plan(ANY_MIME, new String[0]);
        }
        if (mimes.size() == 1) {
            return new Plan(mimes.iterator().next(), new String[0]);
        }
        return new Plan(ANY_MIME, mimes.toArray(new String[0]));
    }

    public static String describe(Plan plan) {
        return plan.extraMimes.length == 0 ? plan.baseMime : Arrays.toString(plan.extraMimes);
    }
}