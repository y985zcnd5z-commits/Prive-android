/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Debug-build-only step log (logcat tag "PrivePlus"). Never log tokens, phone numbers or message text.
 */
package org.telegram.prive;

import android.util.Log;

import org.telegram.messenger.BuildConfig;

public final class PriveDebugLog {
    private PriveDebugLog() {}
    public static void log(String s) {
        if (BuildConfig.DEBUG) Log.i("PrivePlus", s);
    }
}
