/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Absolute https URL for a Prive server media path such as /media/av/... (https only).
 */
package org.telegram.prive;

public final class PriveServerMedia {
    private PriveServerMedia() {}
    public static String url(String path) {
        if (path == null || path.isEmpty()) return null;
        if (path.startsWith("https://")) return path;
        if (path.startsWith("/")) return PriveServer.baseUrl() + path;
        return null;
    }
}
