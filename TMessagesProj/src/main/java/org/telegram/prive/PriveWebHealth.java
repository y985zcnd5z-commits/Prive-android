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
    // t3068 (b26): b25 killed the renderer on heavy pages (Mark's Oppo, admin Account page: the page's own scripts keep the renderer
    // busy for 10+ s while it loads; b25 took 2 missed 5 s pings or ONE system "unresponsive" signal as a hang -> terminate ->
    // rebuild -> load again -> busy again: slow Website, Account never shown). Now only a REAL hang is acted on: one probe at a time,
    // a new probe only after the last one answered; hung = the outstanding probe has had no answer for HUNG_MS (HUNG_LOAD_MS while a
    // page is still loading). A busy page answers late but answers, which resets everything. Chromium's "unresponsive" signal is only
    // logged. A page change (start / commit / finish) drops the outstanding probe (an answer can be lost to the page change).
    private static final long PERIOD = 5000, HUNG_MS = 20000, HUNG_LOAD_MS = 30000;
    private static long[] recent = new long[3];
    private static int recentIdx;

    private final Activity act;
    private final String tag;
    private WebView web;
    private boolean running;
    private int seq;
    private boolean terminated;
    private long probeSentAt; // 0 = no probe outstanding
    private int probeSeq;
    private boolean loading;

    /** A page started / committed: an answer lost to the page change is not a miss. */
    public void nav() { probeSentAt = 0; probeSeq++; loading = true; }

    /** The page became visible (may come after onPageFinished): drop the outstanding probe, keep the loading state. */
    public void committed() { probeSentAt = 0; probeSeq++; }

    /** The page finished loading. */
    public void loaded() { probeSentAt = 0; probeSeq++; loading = false; }

    public PriveWebHealth(Activity act, WebView web, String tag) {
        this.act = act; this.web = web; this.tag = tag;
        if (Build.VERSION.SDK_INT >= 29 && web != null) {
            try {
                web.setWebViewRenderProcessClient(new android.webkit.WebViewRenderProcessClient() {
                    @Override public void onRenderProcessUnresponsive(WebView view, android.webkit.WebViewRenderProcess r) {
                        PriveDebugLog.log("web(" + tag + "): renderer unresponsive (system signal, watching)"); // t3068: no kill on this alone
                    }
                    @Override public void onRenderProcessResponsive(WebView view, android.webkit.WebViewRenderProcess r) {
                        PriveDebugLog.log("web(" + tag + "): renderer responsive again");
                    }
                });
            } catch (Throwable ignore) {}
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running || web == null || act.isFinishing()) return;
            long now = SystemClock.elapsedRealtime();
            if (probeSentAt == 0) {
                final int my = ++probeSeq;
                final long sent = now;
                probeSentAt = sent;
                try {
                    web.evaluateJavascript("1", v -> {
                        if (my != probeSeq) return;
                        long took = SystemClock.elapsedRealtime() - sent;
                        if (took > 3000) PriveDebugLog.log("web(" + tag + "): renderer busy, answered after " + took + " ms");
                        probeSentAt = 0;
                    });
                } catch (Throwable t) { probeSentAt = 0; return; }
            } else {
                long waited = now - probeSentAt;
                long limit = loading ? HUNG_LOAD_MS : HUNG_MS;
                if (waited >= limit) {
                    PriveDebugLog.log("web(" + tag + "): renderer hung, no answer for " + waited + " ms (loading=" + loading + ")");
                    probeSentAt = 0; probeSeq++;
                    if (Build.VERSION.SDK_INT >= 29) terminate(web.getWebViewRenderProcess());
                    else act.recreate();
                    return;
                }
            }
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

    /** Back on screen: an old outstanding probe is not counted (the time in the background is not a hang). */
    public void start() { if (running) return; running = true; probeSentAt = 0; probeSeq++; AndroidUtilities.runOnUIThread(tick, 2500); }

    public void stop() { running = false; seq++; probeSentAt = 0; probeSeq++; AndroidUtilities.cancelRunOnUIThread(tick); }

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
