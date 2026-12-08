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
        if (cfg.isClientActivated()) { if (cfg.getCurrentUser() != null && cfg.getCurrentUser().id == DEMO_USER_ID) applyDemoPhoto(cfg.getCurrentUser()); return; }
        TLRPC.TL_user u = new TLRPC.TL_user();
        u.id = DEMO_USER_ID;
        u.first_name = "Test";
        u.last_name = "Demo";
        u.self = true;
        u.flags |= 1 | 2 | 1024;
        u.status = new TLRPC.TL_userStatusEmpty();
        applyDemoPhoto(u);
        cfg.setCurrentUser(u);
        cfg.saveConfig(true);
        ApplicationLoader.applicationContext.getSharedPreferences("prive_server", Context.MODE_PRIVATE).edit().putString("token_" + DEMO_USER_ID, "demo-token").apply();
        PriveDebugLog.log("demo: placeholder user installed (debug only)");
    }

    /** DEBUG only: files/prive_demo_tgphoto.jpg = a made-up Telegram profile photo for the placeholder user (dock Account avatar test). */
    private static void applyDemoPhoto(TLRPC.User u) {
        try {
            File ph = new File(ApplicationLoader.applicationContext.getFilesDir(), "prive_demo_tgphoto.jpg");
            if (!ph.exists()) return;
            File dir = org.telegram.messenger.FileLoader.getDirectory(org.telegram.messenger.FileLoader.MEDIA_DIR_CACHE);
            for (int id = 1; id <= 2; id++) {
                File dst = new File(dir, DEMO_USER_ID + "_" + id + ".jpg");
                if (!dst.exists()) java.nio.file.Files.copy(ph.toPath(), dst.toPath());
            }
            TLRPC.TL_userProfilePhoto p = new TLRPC.TL_userProfilePhoto();
            p.photo_id = DEMO_USER_ID; p.dc_id = 2;
            p.photo_small = new TLRPC.TL_fileLocationToBeDeprecated(); p.photo_small.volume_id = DEMO_USER_ID; p.photo_small.local_id = 1;
            p.photo_big = new TLRPC.TL_fileLocationToBeDeprecated(); p.photo_big.volume_id = DEMO_USER_ID; p.photo_big.local_id = 2;
            u.photo = p; u.flags |= 32; u.access_hash = 1L; PriveDebugLog.log("demo: telegram photo set");
        } catch (Throwable t) { PriveDebugLog.log("demo: photo failed " + t); }
    }

    /** DEBUG only: made-up Telegram chats (channels, groups, bots, people) and two made-up folders, for the Channels / Unread / Bots filter tests. files/prive_seed_tg marks it on. */
    public static void seedTelegram(int account) {
        if (!enabled() || !new File(ApplicationLoader.applicationContext.getFilesDir(), "prive_seed_tg").exists()) return;
        org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
            org.telegram.messenger.MessagesController mc = org.telegram.messenger.MessagesController.getInstance(account);
            java.util.ArrayList<TLRPC.User> users = new java.util.ArrayList<>();
            java.util.ArrayList<TLRPC.Chat> chats = new java.util.ArrayList<>();
            java.util.ArrayList<TLRPC.Dialog> ds = new java.util.ArrayList<>();
            int now = (int) (System.currentTimeMillis() / 1000);
            // kind: 0 channel, 1 group, 2 bot, 3 person
            String[] names = {"Seed News", "Seed Music", "Seed Sports", "Seed Team", "Seed Club", "Seed Helper", "Seed Weather", "Seed Ann", "Seed Ben", "Seed Cleo"};
            int[] kinds = {0, 0, 0, 1, 1, 2, 2, 3, 3, 3};
            int[] unread = {2, 0, 1, 3, 0, 1, 0, 0, 4, 0};
            for (int i = 0; i < names.length; i++) {
                long id = 880000001L + i;
                TLRPC.Dialog d = new TLRPC.TL_dialog();
                d.notify_settings = new TLRPC.TL_peerNotifySettings();
                d.unread_count = unread[i];
                d.last_message_date = now - i * 600;
                d.top_message = 1000 + i;
                if (kinds[i] <= 1) {
                    TLRPC.TL_channel c = new TLRPC.TL_channel();
                    c.id = id; c.title = names[i]; c.date = now; c.photo = new TLRPC.TL_chatPhotoEmpty();
                    c.broadcast = kinds[i] == 0; c.megagroup = kinds[i] == 1; c.access_hash = 1;
                    c.participants_count = 5;
                    chats.add(c);
                    d.id = -id;
                    d.peer = new TLRPC.TL_peerChannel(); d.peer.channel_id = id;
                } else {
                    TLRPC.TL_user u = new TLRPC.TL_user();
                    u.id = id; u.first_name = names[i]; u.access_hash = 1; u.bot = kinds[i] == 2; u.contact = kinds[i] == 3;
                    u.status = new TLRPC.TL_userStatusEmpty();
                    users.add(u);
                    d.id = id;
                    d.peer = new TLRPC.TL_peerUser(); d.peer.user_id = id;
                }
                ds.add(d);
            }
            java.util.ArrayList<org.telegram.messenger.MessagesController.DialogFilter> fs = new java.util.ArrayList<>();
            org.telegram.messenger.MessagesController.DialogFilter all = new org.telegram.messenger.MessagesController.DialogFilter();
            all.id = 0; all.name = "All chats"; all.flags = org.telegram.messenger.MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS; fs.add(all);
            org.telegram.messenger.MessagesController.DialogFilter a = new org.telegram.messenger.MessagesController.DialogFilter();
            a.id = 2; a.name = "Alpha"; a.flags = org.telegram.messenger.MessagesController.DIALOG_FILTER_FLAG_CHANNELS | org.telegram.messenger.MessagesController.DIALOG_FILTER_FLAG_GROUPS; fs.add(a);
            org.telegram.messenger.MessagesController.DialogFilter b = new org.telegram.messenger.MessagesController.DialogFilter();
            b.id = 3; b.name = "Beta"; b.flags = org.telegram.messenger.MessagesController.DIALOG_FILTER_FLAG_BOTS | org.telegram.messenger.MessagesController.DIALOG_FILTER_FLAG_CONTACTS; fs.add(b);
            mc.priveDebugSeed(users, chats, ds, fs);
            PriveDebugLog.log("demo: seeded " + ds.size() + " made-up telegram chats + 2 folders");
        });
    }
}
