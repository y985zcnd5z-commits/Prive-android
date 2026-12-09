/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3007u: public entry for the Settings row "Website code" (fans only).
 */
package org.telegram.prive;

import android.app.Activity;

public final class PriveSiteCodeSettings {
    private PriveSiteCodeSettings() {}
    /** Offered for a fan (role seen on the connected website) or once the first-visit question was answered. */
    public static boolean isAvailable() { return PriveSiteCodeGate.Settings.isAvailable(); }
    public static String status() { return PriveSiteCodeGate.Settings.status(null); }
    public static void open(Activity a, Runnable changed) { if (a != null) PriveSiteCodeGate.Settings.open(a, changed); }
}
