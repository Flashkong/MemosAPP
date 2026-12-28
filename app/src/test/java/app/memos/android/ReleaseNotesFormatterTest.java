package app.memos.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ReleaseNotesFormatterTest {
    @Test
    public void formatsMarkdownIntoReadablePlainText() {
        String markdown = "<!-- release template -->\n"
                + "## What's new\n"
                + "- Fixed **dark** theme [details](https://example.com/theme)\n"
                + "- Improved `cache` handling\n"
                + "---\n"
                + "### 中文更新\n"
                + "- 修复 `主题` 跟随问题\n";
        String expected = "What's new\n"
                + "• Fixed dark theme details\n"
                + "• Improved cache handling\n"
                + "────────\n"
                + "中文更新\n"
                + "• 修复 主题 跟随问题";
        assertEquals(expected, ReleaseNotesFormatter.format(markdown));
    }

    @Test
    public void removesImagesAndHtmlAndCollapsesBlankLines() {
        String markdown = "Hi <b>there</b>  \n\n\n"
                + "![badge](https://example.com/a.png)\n"
                + "- __Bold__ and ~~old~~\n\n\n"
                + "- item";
        assertEquals("Hi there\n\n• Bold and old\n\n• item", ReleaseNotesFormatter.format(markdown));
    }

    @Test
    public void handlesEmptyMarkdown() {
        assertEquals("", ReleaseNotesFormatter.format(null));
        assertEquals("", ReleaseNotesFormatter.format("   "));
    }
}