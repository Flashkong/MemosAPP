package app.memos.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

public class UrlNormalizerTest {
    @Test
    public void addsHttpSchemeAndTrailingSlashForHostAndPort() {
        assertEquals("http://192.168.1.10:5230/", UrlNormalizer.normalize("192.168.1.10:5230"));
    }

    @Test
    public void trimsWhitespaceAndAddsTrailingSlash() {
        assertEquals("http://192.168.1.10:5230/", UrlNormalizer.normalize("  http://192.168.1.10:5230  "));
    }

    @Test
    public void stripsQueryAndFragment() {
        assertEquals("https://demo.usememos.com/", UrlNormalizer.normalize("https://demo.usememos.com?x=1#section"));
    }

    @Test
    public void preservesBaseSubPathAndNormalizesItsTrailingSlash() {
        assertEquals("http://192.168.1.10:5230/memos/", UrlNormalizer.normalize("http://192.168.1.10:5230/memos"));
        assertEquals("http://192.168.1.10:5230/memos/",
                UrlNormalizer.normalize("http://192.168.1.10:5230/memos/?a=1#b"));
    }

    @Test
    public void lowercasesSchemeAndAuthorityButKeepsPathCase() {
        assertEquals("http://example.com:5230/Memos/", UrlNormalizer.normalize("HTTP://Example.COM:5230/Memos"));
    }

    @Test
    public void supportsIpv6Loopback() {
        assertEquals("http://[::1]:5230/", UrlNormalizer.normalize("http://[::1]:5230"));
    }

    @Test
    public void supportsLocalhostWithoutScheme() {
        assertEquals("http://localhost:5230/", UrlNormalizer.normalize("localhost:5230"));
    }

    @Test
    public void rejectsMissingAndMalformedAddresses() {
        assertRejected(null);
        assertRejected("");
        assertRejected("   ");
        assertRejected("ftp://example.com");
        assertRejected("javascript:alert(1)");
        assertRejected("http://");
        assertRejected("http://exa mple.com");
        assertRejected("http://user:pass@example.com");
        assertRejected("http://host:99999");
        assertRejected("http://host:abc");
    }

    private static void assertRejected(String input) {
        try {
            String normalized = UrlNormalizer.normalize(input);
            fail("Expected rejection for <" + input + "> but got " + normalized);
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }
}