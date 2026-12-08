/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * DEBUG BUILDS ONLY: offline UI demo for screenshots/regression on an emulator without a Telegram login code.
 * Enabled only when the developer creates files/prive_demo.json inside the app's private storage (adb run-as),
 * e.g. {"server":"http://10.0.2.2:8787"}. It installs a local placeholder user (no Telegram session, no network auth)
 * and points the Prive server calls at the given test server. Never active in release builds.
 */
package org.telegram.prive;

import android.content.Context;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;

public final class PriveDemo {
    private PriveDemo() {}

    public static final long DEMO_USER_ID = 990000001L;
    private static Boolean on;
    private static String server;

    public static boolean enabled() {
        if (!BuildConfig.DEBUG) return false;
        if (on == null) {
            on = false;
            try {
                File f = new File(ApplicationLoader.applicationContext.getFilesDir(), "prive_demo.json");
                if (f.exists()) {
                    byte[] b = new byte[(int) Math.min(f.length(), 4096)];
                    try (FileInputStream in = new FileInputStream(f)) { int n = in.read(b); JSONObject j = new JSONObject(new String(b, 0, Math.max(n, 0), "UTF-8")); server = j.optString("server", null); }
                    on = true;
                }
            } catch (Throwable ignore) {}
        }
        return on;
    }

    public static String serverOverride() { return enabled() ? server : null; }

    /** Called from LaunchActivity before the "is logged in" check. */
    public static void maybeInstall(int account) {
        if (!enabled()) return;
        UserConfig cfg = UserConfig.getInstance(account);
        if (cfg.isClientActivated()) return;
        TLRPC.TL_user u = new TLRPC.TL_user();
        u.id = DEMO_USER_ID;
        u.first_name = "Test";
        u.last_name = "Demo";
        u.self = true;
        u.flags |= 1 | 2 | 1024;
        u.status = new TLRPC.TL_userStatusEmpty();
        cfg.setCurrentUser(u);
        cfg.saveConfig(true);
        ApplicationLoader.applicationContext.getSharedPreferences("prive_server", Context.MODE_PRIVATE).edit().putString("token_" + DEMO_USER_ID, "demo-token").apply();
        PriveDebugLog.log("demo: placeholder user installed (debug only)");
    }
}
