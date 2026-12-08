/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2886u: reliable Telegram notifications while Prive+ is closed.
 * Telegram has no FCM sender credentials for Prive+'s own api_id / Firebase project, so the stock FCM registration
 * (token_type 2) is accepted but Telegram can't deliver to it. Instead Prive+ registers the Prive push relay as a Web Push
 * endpoint (token_type 10): Telegram -> relay (Web Push) -> FCM high priority -> GcmPushListenerService -> stock
 * PushListenerController.processRemoteMessage (same "p" blob as a normal Telegram FCM push).
 * Privacy: the secret given to Telegram is this device's pushAuthKey (the stock one), so the relay only sees ciphertext;
 * no Telegram session, content, sender or chat ever reaches the server. The relay device id is the only credential.
 * "Show Telegram chats" off -> tgHidden: the relay accepts and drops Telegram pushes for this device (same as the iPhone).
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class PriveTgPush {
    private PriveTgPush() {}

    private static final long REFRESH_MS = 20L * 3600 * 1000; // Telegram asks for a re-registration at least daily
    private static volatile boolean busy;
    private static boolean listening;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive_tgpush", Context.MODE_PRIVATE);
    }

    /** Call on app start / FCM token change / account change. Cheap when nothing changed. */
    public static void refresh(String reason, boolean force) {
        if (!listening) {
            listening = true;
            PriveTelegramVisibility.addListener(PriveTgPush::visibilityChanged);
        }
        Utilities.globalQueue.postRunnable(() -> refreshNow(reason, force));
    }

    private static void refreshNow(String reason, boolean force) {
        if (busy) return;
        String fcm = SharedConfig.pushString;
        TLRPC.User me = PriveServer.currentTelegramUser();
        if (TextUtils.isEmpty(fcm) || SharedConfig.pushType != PushListenerController.PUSH_TYPE_FIREBASE || me == null) {
            PriveDebugLog.log("tgpush: skipped (" + reason + "): token " + !TextUtils.isEmpty(fcm) + ", account " + (me != null));
            return;
        }
        final int account = UserConfig.selectedAccount;
        String stamp = me.id + ":" + Integer.toHexString(fcm.hashCode());
        SharedPreferences p = prefs();
        if (!force && stamp.equals(p.getString("stamp", "")) && System.currentTimeMillis() - p.getLong("at", 0) < REFRESH_MS && p.getString("id_" + me.id, null) != null) return;
        busy = true;
        try {
            JSONObject b = new JSONObject();
            b.put("platform", "fcm");
            b.put("fcm", fcm);
            b.put("tgUserId", String.valueOf(me.id));
            b.put("tgHidden", !PriveTelegramVisibility.isShown());
            JSONArray others = new JSONArray();
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                UserConfig c = UserConfig.getInstance(a);
                if (c.isClientActivated()) others.put(String.valueOf(c.getClientUserId()));
            }
            b.put("others", others);
            String name = me.first_name == null ? "" : me.first_name;
            if (!name.isEmpty()) b.put("label", name.length() > 32 ? name.substring(0, 32) : name);
            int[] st = new int[1];
            JSONObject r = post("/api/push/apns/register", b, st);
            JSONObject sub = r == null ? null : r.optJSONObject("subscription");
            String id = r == null ? null : r.optString("id", null);
            if (st[0] != 200 || sub == null || TextUtils.isEmpty(id)) {
                PriveDebugLog.log("tgpush: relay register failed (" + reason + ") status " + st[0]);
                busy = false;
                return;
            }
            p.edit().putString("id_" + me.id, id).apply();
            registerWithTelegram(account, me.id, sub.toString(), stamp, reason);
        } catch (Throwable t) {
            PriveDebugLog.log("tgpush: error " + t.getClass().getSimpleName());
            busy = false;
        }
    }

    private static void registerWithTelegram(int account, long uid, String subscriptionJson, String stamp, String reason) {
        if (SharedConfig.pushAuthKey == null) {
            SharedConfig.pushAuthKey = new byte[256];
            Utilities.random.nextBytes(SharedConfig.pushAuthKey);
            SharedConfig.saveConfig();
        }
        TL_account.registerDevice req = new TL_account.registerDevice();
        req.token_type = 10; // Web Push
        req.token = subscriptionJson;
        req.no_muted = true; // muted chats are not pushed (same as the Prive+ iPhone app)
        req.secret = SharedConfig.pushAuthKey; // end-to-end: only this device can decrypt
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig c = UserConfig.getInstance(a);
            if (a != account && c.isClientActivated()) req.other_uids.add(c.getClientUserId());
        }
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.TL_boolTrue) {
                prefs().edit().putString("stamp", stamp).putLong("at", System.currentTimeMillis()).apply();
                PriveDebugLog.log("tgpush: telegram web push registered (" + reason + ")");
            } else {
                prefs().edit().remove("stamp").apply();
                PriveDebugLog.log("tgpush: telegram web push registration failed (" + (error == null ? "?" : error.text) + ")");
            }
            busy = false;
        });
    }

    /** "Show Telegram chats" switched: tell the relay at once. */
    private static void visibilityChanged() {
        Utilities.globalQueue.postRunnable(() -> {
            TLRPC.User me = PriveServer.currentTelegramUser();
            String id = me == null ? null : prefs().getString("id_" + me.id, null);
            if (id == null) { refreshNow("telegram shown", true); return; }
            try {
                JSONObject b = new JSONObject();
                b.put("id", id);
                b.put("tgHidden", !PriveTelegramVisibility.isShown());
                int[] st = new int[1];
                post("/api/push/apns/prefs", b, st);
                PriveDebugLog.log("tgpush: telegram " + (PriveTelegramVisibility.isShown() ? "shown" : "hidden") + " -> relay " + st[0]);
                if (st[0] == 404) { prefs().edit().remove("id_" + me.id).apply(); refreshNow("relay forgot us", true); }
            } catch (Throwable ignore) {}
        });
    }

    /** Relay calls need no Prive account (the random device id is the credential). */
    private static JSONObject post(String path, JSONObject body, int[] status) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(PriveServer.baseUrl() + path).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            status[0] = c.getResponseCode();
            InputStream is = status[0] >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while (is != null && (n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(bos.size() > 0 ? bos.toString("UTF-8") : "{}");
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
