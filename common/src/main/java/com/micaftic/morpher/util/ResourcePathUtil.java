package com.micaftic.morpher.util;

/**
 * MC 1.20.1 helper for path validation where {@code ResourceLocation.isValidPath} is private.
 */
public final class ResourcePathUtil {
    private ResourcePathUtil() {
    }

    public static boolean isValidPath(String path) {
        if (path == null) {
            return false;
        }
        for (int i = 0; i < path.length(); i++) {
            if (!validPathChar(path.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean validPathChar(char c) {
        return c == '_' || c == '-' || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '/' || c == '.';
    }
}
