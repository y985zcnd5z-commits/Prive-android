/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2914: ONE place for "an invite / connect link reached the app": from a chat message, the in-app browser, a Telegram startapp / t.me deep link,
 * priveplus://open?url=<encoded Prive link> or https://priveconnect.com/app/?connect=pcl_... opened from outside. Inside Prive+ such a link opens the
 * native Accept invite screen (PriveConsentActivity) and NEVER a mini app or a browser. Before sign-in the token is kept (7 days) and the screen is
 * shown right after the Telegram login. Ordinary links are not touched (handle returns false).
 */
package org.telegram.prive;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.telegram.messenger.ApplicationLoader;

public final class PriveInvite {
    private static final String PREFS = "prive", K_TOKEN = "PrivePendingClaim", K_AT = "PrivePendingClaimAt";
    private static final long KEEP_MS = 7L * 24 * 3600 * 1000;

    private PriveInvite() {}

    /** true = the link was an invite / connect link and is handled here (the caller must not open it). */
    public static boolean handle(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return false;
        if (PriveConsentActivity.useWebScreens()) return false; // pref PriveConsentWeb: the old web pages decide
        if (!PriveNativeApi.isInviteLink(uri)) return false;
        String token = PriveNativeApi.claimToken(uri);
        if (token == null) return false;
        openClaim(ctx, token);
        return true;
    }

    public static boolean handle(Context ctx, String url) {
        if (url == null || url.length() > 4000) return false;
        try { return handle(ctx, Uri.parse(url)); } catch (Exception e) { return false; }
    }

    /** Intent path (LaunchActivity.handleIntent, cold start included). */
    public static boolean handleIntent(Context ctx, Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return false;
        return handle(ctx, intent.getData());
    }

    /** The native Accept invite screen; before sign-in the token is kept and the Telegram login is shown first. */
    public static void openClaim(Context ctx, String token) {
        if (!PriveNativeApi.isLinked()) {
            save(token);
            PriveDebugLog.log("invite: kept until sign-in");
            try { Toast.makeText(ctx, "Sign in to Prive+ first. The invite opens right after.", Toast.LENGTH_LONG).show(); } catch (Exception ignore) {}
            try {
                Intent i = new Intent(ctx, org.telegram.ui.LaunchActivity.class);
                if (!(ctx instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Exception ignore) {}
            return;
        }
        PriveDebugLog.log("invite: native accept screen");
        PriveConsentActivity.open(ctx, token);
    }

    /** After login (LaunchActivity.onResume): shows the kept invite, once. */
    public static void onResume(Context ctx) {
        if (!PriveNativeApi.isLinked()) return;
        String t = take();
        if (t != null) { PriveDebugLog.log("invite: kept token shown after sign-in"); PriveConsentActivity.open(ctx, t); }
    }

    private static void save(String token) {
        ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_TOKEN, token).putLong(K_AT, System.currentTimeMillis()).apply();
    }

    private static String take() {
        android.content.SharedPreferences sp = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String t = sp.getString(K_TOKEN, null);
        long at = sp.getLong(K_AT, 0);
        if (t == null) return null;
        sp.edit().remove(K_TOKEN).remove(K_AT).apply();
        return System.currentTimeMillis() - at > KEEP_MS || !PriveNativeApi.validToken(t) ? null : t;
    }
}
