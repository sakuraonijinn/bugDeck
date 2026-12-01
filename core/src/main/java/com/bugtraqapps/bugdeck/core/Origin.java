package com.bugtraqapps.bugdeck.core;

import java.net.URI;

/**
 * Pure URL-origin comparison.
 *
 * <p>An origin is scheme + host + effective port. Comparing only the host (as
 * the Frida WebView guard did) lets a redirect from {@code https://a/} to
 * {@code http://a:8080/} keep an authenticated context, and comparing only the
 * authority misses explicit default ports. Keep this free of Android classes
 * so both the core HTTP client and the app can use the same rule.
 */
public final class Origin {

    private Origin() {}

    /** True when both URLs have the same scheme, host and effective port. */
    public static boolean same(String a, String b) {
        if (a == null || b == null) return false;
        try {
            URI ua = URI.create(a.trim());
            URI ub = URI.create(b.trim());
            String schemeA = lower(ua.getScheme());
            String schemeB = lower(ub.getScheme());
            if (schemeA == null || !schemeA.equals(schemeB)) return false;
            String hostA = lower(ua.getHost());
            String hostB = lower(ub.getHost());
            if (hostA == null || !hostA.equals(hostB)) return false;
            return port(ua, schemeA) == port(ub, schemeB);
        } catch (RuntimeException badUrl) {
            return false;
        }
    }

    private static int port(URI uri, String scheme) {
        int p = uri.getPort();
        if (p != -1) return p;
        if ("http".equals(scheme)) return 80;
        if ("https".equals(scheme)) return 443;
        return -1;
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(java.util.Locale.ROOT);
    }
}
