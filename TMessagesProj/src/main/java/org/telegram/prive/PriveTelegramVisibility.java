/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * "Show Telegram chats" (Settings). Default OFF: the chat list shows website chats only, like Prive+ for iPhone
 * (PriveTelegramVisibility.swift). Search, deep links, notifications and the Channels filter keep working.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.util.concurrent.CopyOnWriteArrayList;

public final class PriveTelegramVisibility {
    private PriveTelegramVisibility() {}

    private static final String KEY = "showTelegramChats";
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE);
    }

    public static boolean isShown() {
        try { return prefs().getBoolean(KEY, false); } catch (Throwable t) { return false; }
    }

    public static void setShown(boolean shown) {
        prefs().edit().putBoolean(KEY, shown).apply();
        AndroidUtilities.runOnUIThread(() -> { for (Runnable r : listeners) r.run(); });
    }

    public static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
    public static void removeListener(Runnable r) { listeners.remove(r); }
}
