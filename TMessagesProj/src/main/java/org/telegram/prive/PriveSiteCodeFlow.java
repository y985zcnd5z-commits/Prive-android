/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3007u: full-screen set / change / verify code flow (shared by the first-visit question and Settings).
 */
package org.telegram.prive;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.telegram.messenger.AndroidUtilities;

final class PriveSiteCodeFlow extends FrameLayout {
    static final int SET = 0, CHANGE = 1, VERIFY = 2;
    private static final int OLD = 0, ENTER = 1, CONFIRM = 2;

    private final Activity act;
    private final String key;
    private final int kind;
    private final String verifyTitle;
    private final PriveSiteCodeGate_Result done;
    private final PriveSiteCodeUi.Screen s;
    private int stage;
    private String first = "";
    private boolean finished;
    private Runnable ticker;

    interface PriveSiteCodeGate_Result { void done(boolean ok); }

    static void run(Activity a, String key, int kind, String verifyTitle, PriveSiteCodeGate_Result cb) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) { cb.done(false); return; }
        PriveSiteCodeFlow f = new PriveSiteCodeFlow(a, key, kind, verifyTitle, cb);
        content.addView(f, new FrameLayout.LayoutParams(-1, -1));
        f.setAlpha(0f);
        f.animate().alpha(1f).setDuration(180).start();
    }

    private PriveSiteCodeFlow(Activity a, String key, int kind, String verifyTitle, PriveSiteCodeGate_Result cb) {
        super(a);
        this.act = a; this.key = key; this.kind = kind; this.verifyTitle = verifyTitle; this.done = cb;
        this.stage = kind == SET ? ENTER : OLD;
        setClickable(true);
        s = new PriveSiteCodeUi.Screen(a);
        s.topReserve = AndroidUtilities.statusBarHeight;
        addView(s, new FrameLayout.LayoutParams(-1, -1));
        s.pad.listener = this::padChanged;
        s.primary.setOnClickListener(v -> primaryTapped());
        s.secondary.setOnClickListener(v -> secondaryTapped());
        configure();
    }

    private String tr(String n, String en) { return PriveSiteCodeUi.tr(act, n, en); }

    private void configure() {
        s.pad.reset();
        s.error.setText("");
        s.tertiary.setVisibility(View.GONE);
        s.pad.showBio = false;
        s.secondary.setVisibility(View.VISIBLE);
        if (stage == OLD) {
            s.pad.maxLen = PriveSiteCode.codeLength(key);
            s.pad.inputEnabled = PriveSiteCode.Throttle.remaining(key) == 0;
            s.title.setText(kind == VERIFY && verifyTitle != null ? verifyTitle : tr("enter_current", "Enter your code"));
            s.subtitle.setText(tr("current_subtitle", "Enter your current code first"));
            s.primary.setVisibility(View.GONE);
            s.secondary.setText(tr("cancel", "Cancel"));
            throttleText();
        } else {
            s.pad.maxLen = PriveSiteCode.MAX;
            s.pad.inputEnabled = true;
            boolean enter = stage == ENTER;
            s.title.setText(enter ? tr("choose_title", "Choose a code") : tr("again_title", "Enter it again"));
            s.subtitle.setText(enter ? String.format(tr("choose_subtitle", "%d to %d digits"), PriveSiteCode.MIN, PriveSiteCode.MAX) : tr("again_subtitle", "Confirm your code"));
            s.primary.setText(enter ? tr("continue", "Continue") : tr("set_code", "Set code"));
            s.primary.setVisibility(View.VISIBLE);
            s.primary.setEnabled(false); s.primary.setAlpha(0.4f);
            s.secondary.setText(enter ? tr("cancel", "Cancel") : tr("back", "Back"));
        }
        s.requestLayout();
    }

    private void throttleText() {
        int wait = PriveSiteCode.Throttle.remaining(key);
        if (wait > 0) {
            s.pad.inputEnabled = false;
            s.error.setText(String.format(tr("try_again_in", "Too many wrong tries. Try again in %d s"), wait));
            if (ticker == null) {
                ticker = new Runnable() { @Override public void run() {
                    if (finished) return;
                    if (PriveSiteCode.Throttle.remaining(key) == 0) { s.error.setText(""); s.pad.inputEnabled = true; ticker = null; return; }
                    throttleText(); AndroidUtilities.runOnUIThread(this, 1000);
                } };
                AndroidUtilities.runOnUIThread(ticker, 1000);
            }
        }
    }

    private void padChanged(String code) {
        if (stage == OLD) {
            if (code.length() != PriveSiteCode.codeLength(key)) return;
            int r = PriveSiteCode.verify(key, code);
            if (r == -1) {
                PriveSiteCode.Throttle.clear(key);
                if (kind == VERIFY) { finish(true); return; }
                stage = ENTER; configure();
            } else {
                s.pad.shake(); s.pad.reset();
                s.error.setText(r > 0 ? String.format(tr("wrong_left", "Wrong code. %d tries left"), r) : "");
                throttleText();
            }
        } else {
            boolean ok = code.length() >= PriveSiteCode.MIN;
            s.primary.setEnabled(ok); s.primary.setAlpha(ok ? 1f : 0.4f);
            s.error.setText("");
        }
    }

    private void primaryTapped() {
        String code = s.pad.code();
        if (!PriveSiteCode.valid(code) || !s.primary.isEnabled()) return;
        if (stage == ENTER) { first = code; stage = CONFIRM; configure(); return; }
        if (stage == CONFIRM) {
            if (!code.equals(first)) {
                s.pad.shake(); s.pad.reset();
                s.error.setText(tr("mismatch", "The codes do not match. Try again."));
                s.primary.setEnabled(false); s.primary.setAlpha(0.4f);
                return;
            }
            if (!PriveSiteCode.setCode(key, code)) { finish(false); return; }
            PriveDebugLog.log("sitecode: code set");
            offerBiometry();
        }
    }

    private void secondaryTapped() {
        if (stage == CONFIRM) { first = ""; stage = ENTER; configure(); } else finish(false);
    }

    private void offerBiometry() {
        if (!PriveSiteCodeUi.biometricAvailable(act) || PriveSiteCode.biometricOn(key)) { finish(true); return; }
        String name = tr("bio_name", "Face ID / fingerprint");
        PriveSiteCodeUi.Sheet sh = new PriveSiteCodeUi.Sheet(act, false, String.format(tr("bio_title", "Use %s too?"), name),
                String.format(tr("bio_body", "Unlock this website with %s. You can still use your code."), name));
        sh.addIcon();
        sh.add(String.format(tr("bio_use", "Use %s"), name), 0, "prive-code-bio-yes", () ->
                PriveSiteCodeUi.authenticate(act, tr("bio_reason_enable", "Turn on unlock for this website"), false, ok -> {
                    if (ok) { PriveSiteCode.setBiometric(key, true); PriveDebugLog.log("sitecode: biometrics on"); }
                    finish(true);
                }));
        sh.add(tr("code_only", "Code only"), 1, "prive-code-bio-no", () -> finish(true));
        sh.show(act);
    }

    private void finish(boolean ok) {
        if (finished) return;
        finished = true;
        animate().alpha(0f).setDuration(160).withEndAction(() -> {
            ViewGroup p = (ViewGroup) getParent();
            if (p != null) p.removeView(this);
            done.done(ok);
        }).start();
    }
}
