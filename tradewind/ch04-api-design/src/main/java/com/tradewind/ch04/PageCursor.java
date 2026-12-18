package com.tradewind.ch04;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Opaque cursor. Clients must treat it as a black box so the server can change what is inside (add a
 * sort key, switch to a timestamp) without a breaking change. A versioned prefix makes that migration
 * detectable. NOTE: base64 is obfuscation, not security; the cursor carries no secret, and the owner
 * filter is applied server-side on every request, so a forged cursor can never reveal another user's rows.
 */
public final class PageCursor {

    private static final String PREFIX = "c1:";

    private PageCursor() {
    }

    public static String encode(long seq) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((PREFIX + seq).getBytes(StandardCharsets.UTF_8));
    }

    public static long decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (!raw.startsWith(PREFIX)) throw new IllegalArgumentException("bad prefix");
            return Long.parseLong(raw.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) { // NumberFormatException is a subclass
            throw new InvalidCursorException();
        }
    }

    public static class InvalidCursorException extends RuntimeException {
        public InvalidCursorException() {
            super("Malformed cursor");
        }
    }
}
