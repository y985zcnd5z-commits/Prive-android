/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3056: all WebViews of an Android app share ONE web renderer process. When a page hangs that renderer (a script that never
 * returns), every other in-app page stops too: the Website tab stays blank, website chats stay on "Connecting...", until the app
 * is killed. This watches the renderer while a Prive web screen is on screen: a trivial script must answer within a few seconds;
 * two missed answers in a row (or Chromium's own "unresponsive" signal) = hung -> the renderer is terminated and the screen
 * rebuilds itself with a fresh one (see onGone). Also keeps a renderer crash from closing the whole app.
 */
package org.telegram.prive;

import android.app.Activity;
import android.os.Build;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.webkit.WebView;

import org.telegram.messenger.AndroidUtilities;

public final class PriveWebHealth {
    private static final long PERIOD = 8000, ANSWER = 5000;
    private static long[] recent = new long[3];
    private static int recentIdx;

    private final Activity act;
    private final String tag;
    private WebView web;
    private boolean running;
    private int misses, seq;
    private boolean terminated;
    private int navEpoch;

    /** A page started / committed: an answer lost to the page change is not a miss. */
    public void nav() { navEpoch++; }

    public PriveWebHealth(Activity act, WebView web, String tag) {
        this.act = act; this.web = web; this.tag = tag;
        if (Build.VERSION.SDK_INT >= 29 && web != null) {
            try {
                web.setWebViewRenderProcessClient(new android.webkit.WebViewRenderProcessClient() {
                    @Override public void onRenderProcessUnresponsive(WebView view, android.webkit.WebViewRenderProcess r) {
                        PriveDebugLog.log("web(" + tag + "): renderer unresponsive (system signal)");
                        terminate(r);
                    }
                    @Override public void onRenderProcessResponsive(WebView view, android.webkit.WebViewRenderProcess r) {}
                });
            } catch (Throwable ignore) {}
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running || web == null || act.isFinishing()) return;
            final int my = ++seq;
            final boolean[] answered = {false};
            final int ep = navEpoch;
            try { web.evaluateJavascript("1", v -> { answered[0] = true; misses = 0; }); } catch (Throwable t) { return; }
            AndroidUtilities.runOnUIThread(() -> {
                if (!running || my != seq || answered[0] || web == null) return;
                if (ep != navEpoch) return; // the page changed meanwhile
                misses++;
                PriveDebugLog.log("web(" + tag + "): renderer did not answer (" + misses + ")");
                if (misses >= 2) {
                    if (Build.VERSION.SDK_INT >= 29) terminate(web.getWebViewRenderProcess());
                    else act.recreate();
                }
            }, ANSWER);
            AndroidUtilities.runOnUIThread(this, PERIOD);
        }
    };

    private void terminate(Object renderer) {
        if (terminated || renderer == null || Build.VERSION.SDK_INT < 29) return;
        terminated = true;
        try {
            boolean ok = ((android.webkit.WebViewRenderProcess) renderer).terminate();
            PriveDebugLog.log("web(" + tag + "): hung renderer terminated=" + ok);
            if (!ok) terminated = false;
        } catch (Throwable t) { terminated = false; }
    }

    public void start() { if (running) return; running = true; misses = 0; AndroidUtilities.runOnUIThread(tick, 2500); }

    public void stop() { running = false; seq++; AndroidUtilities.cancelRunOnUIThread(tick); }

    /** WebViewClient.onRenderProcessGone: drop the dead page and rebuild the screen (a few times a minute at most, then close it). */
    public static boolean onGone(Activity act, WebView view, android.webkit.RenderProcessGoneDetail d, String tag) {
        boolean crash = d != null && Build.VERSION.SDK_INT >= 26 && d.didCrash();
        PriveDebugLog.log("web(" + tag + "): renderer gone crash=" + crash + ", rebuilding the screen");
        try { if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view); } catch (Throwable ignore) {}
        try { view.destroy(); } catch (Throwable ignore) {}
        if (act.isFinishing() || act.isDestroyed()) return true;
        long now = SystemClock.elapsedRealtime();
        long oldest = recent[recentIdx];
        recent[recentIdx] = now; recentIdx = (recentIdx + 1) % recent.length;
        if (oldest != 0 && now - oldest < 60000) { PriveDebugLog.log("web(" + tag + "): renderer lost too often, closing the screen"); act.finish(); return true; }
        AndroidUtilities.runOnUIThread(() -> { if (!act.isFinishing() && !act.isDestroyed()) act.recreate(); });
        return true;
    }
}
