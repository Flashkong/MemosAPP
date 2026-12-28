package app.memos.android;

import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UpdateVersion {
    private static final Pattern NUMERIC_PREFIX = Pattern.compile("^(\\d+(?:\\.\\d+)*)");

    private UpdateVersion() {
    }

    static int compare(String left, String right) {
        BigInteger[] a = parse(left);
        BigInteger[] b = parse(right);
        if (a == null || b == null) {
            return 0;
        }
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            BigInteger av = i < a.length ? a[i] : BigInteger.ZERO;
            BigInteger bv = i < b.length ? b[i] : BigInteger.ZERO;
            int cmp = av.compareTo(bv);
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    static boolean isInstalled(String currentVersionName, String downloadedVersionName) {
        BigInteger[] current = parse(currentVersionName);
        BigInteger[] downloaded = parse(downloadedVersionName);
        if (current == null || downloaded == null) {
            return false;
        }
        return compare(currentVersionName, downloadedVersionName) >= 0;
    }

    private static BigInteger[] parse(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.charAt(0) == 'v' || value.charAt(0) == 'V') {
            value = value.substring(1);
        }
        Matcher matcher = NUMERIC_PREFIX.matcher(value);
        if (!matcher.find()) {
            return null;
        }
        String[] parts = matcher.group(1).split("\\.");
        BigInteger[] result = new BigInteger[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                result[i] = new BigInteger(parts[i]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return result;
    }
}