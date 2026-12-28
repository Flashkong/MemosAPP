package app.memos.android;

import java.util.ArrayList;
import java.util.List;

final class ReleaseNotesFormatter {
    private ReleaseNotesFormatter() {
    }

    static String format(String markdown) {
        if (markdown == null) {
            return "";
        }
        String text = markdown.replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("(?s)<!--.*?-->", "");
        text = text.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        text = text.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("<[^>]+>", "");
        text = text.replace("`", "").replace("**", "").replace("__", "").replace("~~", "");

        String[] rawLines = text.split("\n", -1);
        List<String> lines = new ArrayList<>();
        for (String raw : rawLines) {
            String line = raw.trim();
            if (line.matches("^([-*_])(\\s*\\1){2,}$")) {
                lines.add("────────");
                continue;
            }
            line = line.replaceFirst("^#{1,6}\\s+", "");
            line = line.replaceFirst("^[-*+]\\s+", "• ");
            if (line.isEmpty()) {
                if (!lines.isEmpty() && !lines.get(lines.size() - 1).isEmpty()) {
                    lines.add("");
                }
            } else {
                lines.add(line);
            }
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return String.join("\n", lines);
    }
}