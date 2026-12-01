package com.bugtraqapps.bugdeck.dork;

/**
 * Small Base64 decoder for the core module.
 *
 * <p>{@code java.util.Base64} is API 26+, but the app supports API 21 and the
 * core is shared with the JVM CLI. This keeps the decoder inside the core so
 * both builds use the same code without needing Android-only APIs or
 * core-library desugaring.
 */
final class Base64Lite {

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
                    .toCharArray();
    private static final int[] LOOKUP = new int[128];

    static {
        java.util.Arrays.fill(LOOKUP, -1);
        for (int i = 0; i < ALPHABET.length; i++) {
            LOOKUP[ALPHABET[i]] = i;
        }
    }

    /** Decode a padded or unpadded standard/URL-safe Base64 string. */
    static byte[] decode(String s) {
        if (s == null) throw new IllegalArgumentException("null Base64 input");
        String value = s.trim();
        int len = value.length();
        int pad = 0;
        while (len > 0 && value.charAt(len - 1) == '=') {
            pad++;
            len--;
        }
        if (pad > 2 || (len + pad) % 4 != 0 || len % 4 == 1) {
            throw new IllegalArgumentException("invalid Base64 length");
        }

        byte[] out = new byte[(len * 6) / 8];
        int outIndex = 0;
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c == '-') c = '+';
            else if (c == '_') c = '/';
            if (c >= LOOKUP.length || LOOKUP[c] < 0) {
                throw new IllegalArgumentException("invalid Base64 character");
            }
            buffer = (buffer << 6) | LOOKUP[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[outIndex++] = (byte) ((buffer >> bits) & 0xFF);
            }
        }
        return out;
    }

    private Base64Lite() {}
}
