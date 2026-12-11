/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3217 (b28): Mark's choice (16 Oct 2026): the Europe proxy is the default connection, and if the proxy is down or
 * can't be reached from the phone's network, Prive+ falls back to a direct connection and shows a small indicator.
 * Telegram's own proxy code never does that (it waits at "Connecting to proxy" forever), so this guard does:
 *  - proxy on (PriveSecureConnection.isOn) and not connected for FALLBACK_AFTER_MS (network present) -> native proxy off,
 *    the user's switch (proxy_enabled) stays ON, a small "Direct connection" pill shows;
 *  - every RETRY_MS (and when the app comes to the front) the proxy is probed (checkProxy, a real handshake);
 *    when it answers the proxy is switched back on and the pill goes away;
 *  - a restart within RESTART_SKIP_MS of a fallback starts direct straight away (no 8 s wait), the probe goes on.
 * The user turning the switch off in Settings ends the guard.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;

public final class PriveProxyGuard implements NotificationCenter.NotificationCenterDelegate {
    private PriveProxyGuard() {}

    static final long FALLBACK_AFTER_MS = 8000;
    static final long RETRY_MS = 3 * 60 * 1000;
    static final long RESTART_SKIP_MS = 10 * 60 * 1000;
    private static final String PREF_AT = "prive_proxy_fallback_at";
    private static final PriveProxyGuard I = new PriveProxyGuard();
    private static boolean started, fallback, probing;
    private static int overrideState = -1; // test hook (debug): force "not connected"

    /** Called once from ApplicationLoader.onCreate (after ConnectionsManager classes are usable). */
    public static void start() {
        if (started || !PriveSecureConnection.configured()) return;
        started = true;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) NotificationCenter.getInstance(a).addObserver(I, NotificationCenter.didUpdateConnectionState);
        NotificationCenter.getGlobalInstance().addObserver(I, NotificationCenter.proxySettingsChanged);
        if (startedDirect()) { fallback = true; AndroidUtilities.runOnUIThread(PriveProxyGuard::enterFallbackUi, 1500); scheduleRetry(30 * 1000); }
        try {
            ((Application) ApplicationLoader.applicationContext).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityResumed(Activity a) { attachPill(a); if (fallback) probeSoon(); else check(); }
                @Override public void onActivityPaused(Activity a) { }
                @Override public void onActivityCreated(Activity a, Bundle b) { }
                @Override public void onActivityStarted(Activity a) { }
                @Override public void onActivityStopped(Activity a) { }
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
                @Override public void onActivityDestroyed(Activity a) { }
            });
        } catch (Throwable ignore) { }
    }

    public static boolean inFallback() { return fallback; }

    /** ConnectionsManager.init: start without the proxy when we fell back a moment ago. */
    public static boolean startedDirect() {
        if (!PriveSecureConnection.isOn()) return false;
        long at = prefs().getLong(PREF_AT, 0);
        return at > 0 && System.currentTimeMillis() - at < RESTART_SKIP_MS && System.currentTimeMillis() >= at;
    }

    private static SharedPreferences prefs() { return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE); }

    // ---- watching the connection ----
    private static long badSince;
    private static final Runnable CHECK = PriveProxyGuard::check;

    @Override public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.proxySettingsChanged) {
            if (!PriveSecureConnection.isOn() && fallback) { leaveFallback(false); } // the user switched the secure connection off: done
            return;
        }
        if (account == UserConfig.selectedAccount) check();
    }

    static boolean connectedNow() {
        if (overrideState >= 0) return overrideState == ConnectionsManager.ConnectionStateConnected;
        int s = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
        return s == ConnectionsManager.ConnectionStateConnected || s == ConnectionsManager.ConnectionStateUpdating;
    }
    static boolean noNetwork() {
        if (overrideState >= 0) return false;
        return ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState() == ConnectionsManager.ConnectionStateWaitingForNetwork || !ApplicationLoader.isNetworkOnline();
    }

    static void check() {
        AndroidUtilities.cancelRunOnUIThread(CHECK);
        if (fallback || !PriveSecureConnection.isOn()) { badSince = 0; return; }
        if (connectedNow() || noNetwork()) { badSince = 0; return; }
        long now = SystemClock.elapsedRealtime();
        if (badSince == 0) badSince = now;
        long left = FALLBACK_AFTER_MS - (now - badSince);
        if (left > 0) { AndroidUtilities.runOnUIThread(CHECK, left + 50); return; }
        enterFallback();
    }

    private static void enterFallback() {
        fallback = true; badSince = 0;
        prefs().edit().putLong(PREF_AT, System.currentTimeMillis()).apply();
        PriveDebugLog.log("secure connection: proxy not reachable, falling back to a direct connection");
        ConnectionsManager.setProxySettings(false, null); // native side only: the user's switch (proxy_enabled) stays on
        enterFallbackUi();
        scheduleRetry(RETRY_MS);
    }

    private static void enterFallbackUi() {
        refreshPills();
        try { NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged); } catch (Throwable ignore) { }
        // Settings > 'Secure connection' row listens to newSuggestionsAvailable (adapter.update) - reuse it to refresh its text
        try { NotificationCenter.getInstance(UserConfig.selectedAccount).postNotificationName(NotificationCenter.newSuggestionsAvailable); } catch (Throwable ignore) { }
    }

    private static void leaveFallback(boolean backToProxy) {
        if (!fallback) return;
        fallback = false; badSince = 0;
        prefs().edit().remove(PREF_AT).apply();
        AndroidUtilities.cancelRunOnUIThread(RETRY);
        if (backToProxy && PriveSecureConnection.isOn()) {
            PriveDebugLog.log("secure connection: proxy answers again, switching back");
            ConnectionsManager.setProxySettings(true, PriveSecureConnection.settings());
        }
        enterFallbackUi(); // refreshes pills + the Settings row (name kept: it just re-posts proxySettingsChanged)
    }

    // ---- probing the proxy while direct ----
    private static final Runnable RETRY = PriveProxyGuard::probe;
    private static void scheduleRetry(long ms) { AndroidUtilities.cancelRunOnUIThread(RETRY); AndroidUtilities.runOnUIThread(RETRY, ms); }
    private static long lastProbe;
    private static void probeSoon() { if (SystemClock.elapsedRealtime() - lastProbe > 20000) scheduleRetry(1500); }
    private static void probe() {
        if (!fallback) return;
        if (!PriveSecureConnection.isOn()) { leaveFallback(false); return; }
        if (probing) { scheduleRetry(RETRY_MS); return; }
        probing = true; lastProbe = SystemClock.elapsedRealtime();
        try {
            ConnectionsManager.getInstance(UserConfig.selectedAccount).checkProxy(PriveSecureConnection.settings(), time -> AndroidUtilities.runOnUIThread(() -> {
                probing = false;
                if (time != -1 && fallback) leaveFallback(true); else scheduleRetry(RETRY_MS);
            }));
        } catch (Throwable t) { probing = false; scheduleRetry(RETRY_MS); }
    }

    // ---- the small indicator ----
    private static final java.util.ArrayList<java.lang.ref.WeakReference<TextView>> PILLS = new java.util.ArrayList<>();
    private static void refreshPills() {
        for (java.lang.ref.WeakReference<TextView> w : new java.util.ArrayList<>(PILLS)) {
            TextView t = w.get();
            if (t == null) { PILLS.remove(w); continue; }
            t.setVisibility(fallback ? View.VISIBLE : View.GONE);
        }
    }
    static void attachPill(Activity a) {
        try {
            if (!(a instanceof org.telegram.ui.LaunchActivity)) return;
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || content.findViewWithTag("prive_direct_pill") != null) { refreshPills(); return; }
            TextView t = new TextView(a);
            t.setTag("prive_direct_pill");
            t.setText("Direct connection");
            t.setTextSize(10.5f);
            t.setTextColor(0xFFFFFFFF);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(2), AndroidUtilities.dp(8), AndroidUtilities.dp(2));
            GradientDrawable bg = new GradientDrawable(); bg.setColor(0xCC5A4A4C); bg.setCornerRadius(AndroidUtilities.dp(9));
            t.setBackground(bg);
            t.setContentDescription("Direct connection: the secure connection is unavailable right now");
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            // in the status bar, right of the camera cut-out and left of the system icons (clock/cut-out/icons stay clear)
            lp.topMargin = Math.max(0, (AndroidUtilities.statusBarHeight - AndroidUtilities.dp(16)) / 2);
            lp.rightMargin = AndroidUtilities.dp(104);
            t.setVisibility(fallback ? View.VISIBLE : View.GONE);
            t.setClickable(false); t.setFocusable(false);
            ((FrameLayout) content).addView(t, lp);
            PILLS.add(new java.lang.ref.WeakReference<>(t));
        } catch (Throwable ignore) { }
    }

    /** Settings row text. */
    public static String settingsText() {
        if (fallback) return "On \u00b7 unavailable right now, using a direct connection (retrying)";
        return "On \u00b7 Telegram sees Prive+'s server in Europe, not your IP";
    }

    /** Debug builds: prive://... tests set the fake state (emulator tests only). */
    public static void debugForce(boolean notConnected) { overrideState = notConnected ? ConnectionsManager.ConnectionStateConnectingToProxy : -1; check(); }
}
