/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3007u: the fan's optional "website code" on the Website tab (Android). Same rules as the iPhone:
 *  - FANS AND CREATORS: the first time the signed-in role on the website is a fan or a creator, ask once whether to use a code on later visits.
 *    Admin (incl. moderators), guests and a site without a role are never asked (role = window.PriveNav.role / PriveNav.items().role).
 *  - Yes: 4 to 6 digits entered twice + optional Face ID / fingerprint. Every later opening of the Website tab (cold start, or back
 *    after more than 60 s in the background) shows the lock screen over the page. While the app is paused FLAG_SECURE hides the page
 *    from Recents (and the Recents screenshot is switched off on Android 13+).
 *  - 5 wrong tries: waiting time + "Forgot code" (phone screen lock / Face ID, then the website is signed out in Prive+ and the code removed).
 *  - Settings > Website code: turn on / off (needs the code), change code, Face ID.
 * Independent of the Telegram passcode and the panic features (a view over the Website tab only).
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;

import static org.telegram.messenger.AndroidUtilities.dp;

final class PriveSiteCodeGate {
    interface Host {
        int bottomReserve();                  // the dock stays visible under the lock
        void signOutAndReload(String key);    // "Forgot code": clear the website data and reload signed out
    }

    private static final String ROLE_JS = "(function(){try{var n=window.PriveNav;if(!n||typeof n.items!=='function')return '';var p=n.items();" +
            "var it=Array.isArray(p)?p:(p&&p.items)||[];var r=(p&&p.role)||n.role||(window.PriveApp&&window.PriveApp.role)||'';" +
            "return JSON.stringify({role:String(r||''),items:it.map(function(i){return {id:String(i.id||''),icon:String(i.icon||''),href:String(i.href||'')};})});}catch(e){return '';}})()";

    private final Activity act;
    private final WebView web;
    private final FrameLayout webArea;
    private final Host host;
    private final String key;
    private PriveSiteCodeUi.Screen lock;
    private boolean locked, wantsQuestion, questionShowing, bioTried, askedThisRun;
    private Runnable ticker;
    private boolean stopped;

    PriveSiteCodeGate(Activity a, WebView web, String siteUrl, Host host) {
        this.act = a;
        this.web = web;
        this.webArea = (FrameLayout) web.getParent();
        this.host = host;
        this.key = PriveSiteCode.key(siteUrl);
        PriveSiteCode.registerLifecycle(a.getApplication());
        if (key != null && PriveSiteCode.isEnabled(key) && !PriveSiteCode.isUnlockedNow(key)) {
            locked = true;
            showLock();
        }
        PriveDebugLog.log("sitecode: site " + key + " locked=" + locked);
        wasHidden = PriveHideMode.isHidden();
        AndroidUtilities.runOnUIThread(hideWatch, 1000);
    }

    // ---------------------------------------------------------------- hide mode (t3029u): the calculator wins
    // While Prive+ is hidden behind the calculator the website code shows nothing (no question, no fingerprint prompt).
    // Hiding also locks the website, so after the calculator PIN the Website tab still asks for its own code.
    private boolean wasHidden;
    private final Runnable hideWatch = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            boolean hidden = PriveHideMode.isHidden();
            if (hidden != wasHidden) {
                wasHidden = hidden;
                if (hidden) {
                    if (key != null && PriveSiteCode.isEnabled(key)) {
                        PriveSiteCode.markLocked(key);
                        if (!locked) { locked = true; bioTried = false; showLock(); }
                        PriveDebugLog.log("sitecode: Prive+ hidden (calculator), website locked");
                    }
                } else {
                    PriveDebugLog.log("sitecode: Prive+ shown again, locked=" + locked);
                    if (locked) tryBiometric(true);
                    evaluateQuestion();
                }
            }
            AndroidUtilities.runOnUIThread(this, 1000);
        }
    };

    boolean isLocked() { return locked; }

    void refreshInsets() { if (lock != null) lock.setPadding(0, 0, 0, host.bottomReserve()); }

    // ---------------------------------------------------------------- lifecycle

    void onResume() {
        if (key == null || stopped) return;
        if (Build_SDK() >= 33) { try { act.setRecentsScreenshotEnabled(true); } catch (Throwable ignore) {} }
        act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (PriveSiteCode.isEnabled(key) && !PriveSiteCode.isUnlockedNow(key) && !locked) {
            locked = true; bioTried = false;
            PriveDebugLog.log("sitecode: back after a long time, locked");
            showLock();
        } else if (locked) {
            tryBiometric(true);
        }
        evaluateQuestion();
    }

    void onPause() {
        if (key == null) return;
        if (PriveSiteCode.isEnabled(key)) {
            act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // the Recents snapshot is blank
            if (Build_SDK() >= 33) { try { act.setRecentsScreenshotEnabled(false); } catch (Throwable ignore) {} }
        }
    }

    void stop() { stopped = true; if (ticker != null) AndroidUtilities.cancelRunOnUIThread(ticker); AndroidUtilities.cancelRunOnUIThread(hideWatch); }

    private static int Build_SDK() { return android.os.Build.VERSION.SDK_INT; }

    // ---------------------------------------------------------------- role + first-visit question

    private String lastRole;
    private boolean holdQuestion;

    void probe() {
        if (key == null || web == null || stopped) return;
        web.evaluateJavascript(ROLE_JS, res -> {
            try {
                if (res == null || res.length() < 4) return;
                JSONObject o = new JSONObject(new org.json.JSONTokener(res).nextValue().toString());
                String role = roleOf(o.optString("role"), o.optJSONArray("items"));
                if (!role.equals(lastRole)) { lastRole = role; PriveDebugLog.log("sitecode: role " + role + " asked=" + PriveSiteCode.isAsked(key) + " enabled=" + PriveSiteCode.isEnabled(key)); }
                PriveSiteCode.setRole(key, role);
                if (!mayAsk(role)) holdQuestion = false; // signed out after "Forgot code": ask again only after the next sign-in
                if (mayAsk(role) && !holdQuestion) { wantsQuestion = true; evaluateQuestion(); } else wantsQuestion = false;
            } catch (Throwable ignore) {}
        });
    }

    /** The site's `role` (live since release 20261209-privnavrole): fan, creator, admin (incl. moderator) or guest. Nothing = "none". */
    static String roleOf(String declared, JSONArray items) {
        String d = declared == null ? "" : declared.trim().toLowerCase(java.util.Locale.ROOT);
        switch (d) {
            case "fan": case "creator": case "admin": case "guest": return d;
            case "moderator": return "admin";
            default: return "none";
        }
    }

    /** Fans and creators are offered the optional code; admin, guest and "no role" never are. */
    static boolean mayAsk(String role) { return "fan".equals(role) || "creator".equals(role); }

    private void evaluateQuestion() {
        if (!wantsQuestion || key == null || locked || questionShowing || askedThisRun || PriveSiteCode.isAsked(key) || stopped || act.isFinishing() || PriveHideMode.isHidden()) return;
        questionShowing = true;
        AndroidUtilities.runOnUIThread(() -> {
            if (!wantsQuestion || locked || PriveSiteCode.isAsked(key) || act.isFinishing() || stopped || PriveHideMode.isHidden()) { questionShowing = false; return; }
            PriveDebugLog.log("sitecode: first visit (fan or creator), asking");
            PriveSiteCodeUi.Sheet s = new PriveSiteCodeUi.Sheet(act, false, PriveSiteCodeUi.tr(act, "question_title", "Protect this website with a code?"),
                    PriveSiteCodeUi.tr(act, "question_body", "Open this website with a code on your later visits. Your code stays on this phone.\nYou can change this any time in Settings."));
            s.addIcon();
            s.add(PriveSiteCodeUi.tr(act, "use_code", "Use a code"), 0, "prive-code-question-yes", () ->
                    PriveSiteCodeFlow.run(act, key, PriveSiteCodeFlow.SET, null, ok -> {
                        questionShowing = false;
                        if (!ok) { askedThisRun = true; PriveDebugLog.log("sitecode: setup cancelled, asks again next time the website opens"); }
                        else PriveSiteCode.markUnlocked(key);
                    }));
            s.add(PriveSiteCodeUi.tr(act, "no_code", "Not now, open directly"), 1, "prive-code-question-no", () -> {
                PriveSiteCode.decline(key);
                questionShowing = false; wantsQuestion = false;
                PriveDebugLog.log("sitecode: said no");
            });
            s.show(act);
        }, 600);
    }

    // ---------------------------------------------------------------- lock screen

    private void showLock() {
        if (lock == null) {
            lock = new PriveSiteCodeUi.Screen(act);
            lock.pad.listener = this::codeChanged;
            lock.pad.onBiometric = () -> tryBiometric(false);
            lock.tertiary.setOnClickListener(v -> forgotTapped());
            webArea.addView(lock, new FrameLayout.LayoutParams(-1, -1));
        }
        lock.setPadding(0, 0, 0, host.bottomReserve());
        lock.setVisibility(View.VISIBLE);
        lock.bringToFront();
        lock.pad.maxLen = PriveSiteCode.codeLength(key);
        lock.pad.reset();
        lock.title.setText(PriveSiteCodeUi.tr(act, "lock_title", "Enter your code"));
        lock.subtitle.setText(PriveSiteCodeUi.tr(act, "lock_subtitle", "This website is locked"));
        lock.error.setText("");
        lock.pad.showBio = PriveSiteCode.biometricOn(key) && PriveSiteCodeUi.biometricAvailable(act);
        updateForgotAndThrottle();
        lock.requestLayout();
        tryBiometric(true);
    }

    private void updateForgotAndThrottle() {
        if (lock == null) return;
        int fails = PriveSiteCode.failedTries(key), wait = PriveSiteCode.Throttle.remaining(key);
        lock.tertiary.setText(PriveSiteCodeUi.tr(act, "forgot", "Forgot code"));
        lock.tertiary.setVisibility(fails >= PriveSiteCode.MAX_TRIES ? View.VISIBLE : View.GONE);
        if (wait > 0) {
            lock.pad.inputEnabled = false;
            lock.error.setText(String.format(PriveSiteCodeUi.tr(act, "try_again_in", "Too many wrong tries. Try again in %d s"), wait));
            if (ticker == null) {
                ticker = new Runnable() { @Override public void run() {
                    if (stopped || lock == null || !locked) { ticker = null; return; }
                    if (PriveSiteCode.Throttle.remaining(key) == 0) { lock.error.setText(""); PriveSiteCode.Throttle.clear(key); ticker = null; updateForgotAndThrottle(); return; }
                    updateForgotAndThrottle(); AndroidUtilities.runOnUIThread(this, 1000);
                } };
                AndroidUtilities.runOnUIThread(ticker, 1000);
            }
        } else {
            lock.pad.inputEnabled = true;
            if (fails >= PriveSiteCode.MAX_TRIES && lock.error.getText().length() == 0) lock.error.setText(PriveSiteCodeUi.tr(act, "too_many", "Too many wrong tries"));
        }
        lock.requestLayout();
    }

    private void codeChanged(String code) {
        if (!locked || code.length() != PriveSiteCode.codeLength(key)) return;
        int r = PriveSiteCode.verify(key, code);
        if (r == -1) { PriveDebugLog.log("sitecode: unlocked with the code"); unlock(); return; }
        lock.pad.shake();
        lock.pad.reset();
        lock.error.setText(r > 0 ? (r <= 3 ? String.format(PriveSiteCodeUi.tr(act, "wrong_left", "Wrong code. %d tries left"), r) : PriveSiteCodeUi.tr(act, "wrong", "Wrong code")) : "");
        PriveDebugLog.log("sitecode: wrong code, " + r + " left");
        updateForgotAndThrottle();
    }

    private void unlock() {
        locked = false;
        PriveSiteCode.markUnlocked(key);
        PriveSiteCode.Throttle.clear(key);
        if (lock != null) { lock.pad.reset(); lock.setVisibility(View.GONE); }
        evaluateQuestion();
    }

    private void tryBiometric(boolean auto) {
        if (!locked || !PriveSiteCode.biometricOn(key) || !PriveSiteCodeUi.biometricAvailable(act) || act.isFinishing() || PriveHideMode.isHidden()) return;
        if (auto) { if (bioTried) return; bioTried = true; }
        PriveSiteCodeUi.authenticate(act, PriveSiteCodeUi.tr(act, "bio_reason", "Unlock this website"), false, ok -> {
            if (!ok || !locked) return;
            PriveSiteCode.noteBiometricSuccess(key);
            PriveDebugLog.log("sitecode: unlocked with biometrics");
            unlock();
        });
    }

    // ---------------------------------------------------------------- forgot code

    private void forgotTapped() {
        PriveSiteCodeUi.Sheet s = new PriveSiteCodeUi.Sheet(act, true, PriveSiteCodeUi.tr(act, "forgot_title", "Forgot your code?"),
                PriveSiteCodeUi.tr(act, "forgot_body", "You will be signed out of this website in Prive+ and the code is removed. Then you can sign in again."));
        s.add(PriveSiteCodeUi.tr(act, "forgot_confirm", "Sign out and remove code"), 2, "prive-code-forgot-confirm", () ->
                PriveSiteCodeUi.authenticate(act, PriveSiteCodeUi.tr(act, "forgot_reason", "Confirm it is you to remove the code"), true, ok -> { if (ok) forgotConfirmed(); }));
        s.add(PriveSiteCodeUi.tr(act, "cancel", "Cancel"), 1, "prive-code-forgot-cancel", null);
        s.show(act);
    }

    private void forgotConfirmed() {
        PriveDebugLog.log("sitecode: forgot code confirmed, signing out");
        PriveSiteCode.forget(key);
        PriveSiteCode.holdSilentSignIn(key);
        PriveSiteCode.setRole(key, "guest");
        holdQuestion = true;
        locked = false; wantsQuestion = false;
        PriveSiteCode.markUnlocked(key);
        if (lock != null) lock.setVisibility(View.GONE);
        host.signOutAndReload(key);
    }

    // ---------------------------------------------------------------- Settings row

    static final class Settings {
        private Settings() {}
        static String key() {
            try { JSONArray a = PriveConfig.sites(); if (a != null && a.length() > 0) { JSONObject o = a.optJSONObject(0); return o == null ? null : PriveSiteCode.key(o.optString("url", null)); } } catch (Throwable ignore) {}
            return null;
        }
        /** The row is offered for a fan (role seen on this website) or when the fan already answered the question. */
        static boolean isAvailable() { String k = key(); return k != null && (PriveSiteCode.isAsked(k) || mayAsk(PriveSiteCode.getRole(k))); }
        static String status(Context c) { String k = key(); return k != null && PriveSiteCode.isEnabled(k) ? "On" : "Off"; }

        static void open(Activity a, Runnable changed) {
            final String k = key();
            if (k == null) return;
            final boolean on = PriveSiteCode.isEnabled(k);
            final PriveSiteCodeUi.Sheet s = new PriveSiteCodeUi.Sheet(a, true, PriveSiteCodeUi.tr(a, "settings_row", "Website code"), PriveSiteCodeUi.tr(a, "settings_body", "Locks this website when you open the tab."));
            final Runnable reopen = () -> { if (changed != null) changed.run(); AndroidUtilities.runOnUIThread(() -> open(a, changed), 50); };
            s.addRow(PriveSiteCodeUi.row(a, PriveSiteCodeUi.tr(a, "code_lock", "Code lock"), "prive-code-row-lock", on, v -> s.dismiss(() -> {
                if (v) PriveSiteCodeFlow.run(a, k, PriveSiteCodeFlow.SET, null, ok -> reopen.run());
                else PriveSiteCodeFlow.run(a, k, PriveSiteCodeFlow.VERIFY, PriveSiteCodeUi.tr(a, "enter_to_turn_off", "Enter your code to turn it off"), ok -> { if (ok) PriveSiteCode.disable(k); reopen.run(); });
            })));
            if (on) {
                s.addRow(PriveSiteCodeUi.row(a, PriveSiteCodeUi.tr(a, "change_code", "Change code"), "prive-code-row-change", null, v -> s.dismiss(() ->
                        PriveSiteCodeFlow.run(a, k, PriveSiteCodeFlow.CHANGE, null, ok -> reopen.run()))));
                if (PriveSiteCodeUi.biometricAvailable(a)) {
                    s.addRow(PriveSiteCodeUi.row(a, PriveSiteCodeUi.tr(a, "use_bio", "Use Face ID / fingerprint"), "prive-code-row-bio", PriveSiteCode.biometricOn(k), v -> {
                        if (v) PriveSiteCodeUi.authenticate(a, PriveSiteCodeUi.tr(a, "bio_reason_enable", "Turn on unlock for this website"), false, ok -> { if (ok) PriveSiteCode.setBiometric(k, true); s.dismiss(reopen); });
                        else { PriveSiteCode.setBiometric(k, false); s.dismiss(reopen); }
                    }));
                }
            }
            s.add(PriveSiteCodeUi.tr(a, "done", "Done"), 1, "prive-code-settings-done", null);
            s.show(a);
        }
    }
}
