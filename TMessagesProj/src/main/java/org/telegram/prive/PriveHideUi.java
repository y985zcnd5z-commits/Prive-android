/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3029u: "Hide with calculator" screens: choose / confirm / enter the PIN, the fingerprint / face unlock backup question, Settings.
 * Ruby look from the theme tokens (PriveTheme.gold / onGold / cMuted, Telegram theme keys), Day and Night. No hex of its own.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

public final class PriveHideUi {
    private PriveHideUi() {}

    // ---- Ruby tokens
    private static boolean dark() { return Theme.isCurrentThemeDark(); }
    private static int bg() { return Theme.getColor(Theme.key_windowBackgroundWhite); }
    private static int surface() { return Theme.getColor(Theme.key_dialogBackground); }
    private static int text() { return Theme.getColor(Theme.key_windowBackgroundWhiteBlackText); }
    private static int muted() { return PriveTheme.cMuted(dark()); }
    private static int gold() { return PriveTheme.gold(dark()); }
    private static int onGold() { return PriveTheme.onGold(dark()); }

    private static int dp(Activity a, float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

    private static GradientDrawable round(int c, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(r); return g; }

    @SuppressWarnings("deprecation")
    private static Dialog fullScreen(Activity a, View content) {
        Dialog d = new Dialog(a, android.R.style.Theme_Material_NoActionBar);
        d.setContentView(content);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(bg());
            w.setNavigationBarColor(bg());
            int f = w.getDecorView().getSystemUiVisibility();
            if (Build.VERSION.SDK_INT >= 23) f = dark() ? (f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            if (Build.VERSION.SDK_INT >= 26) f = dark() ? (f & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            w.getDecorView().setSystemUiVisibility(f);
        }
        return d;
    }

    private static TextView label(Activity a, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static TextView button(Activity a, String s, boolean primary, View.OnClickListener l) {
        TextView b = label(a, s, primary ? 17 : 16, primary ? onGold() : gold(), primary);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(a, primary ? 54 : 48));
        b.setPadding(dp(a, 12), 0, dp(a, 12), 0);
        b.setBackground(primary ? round(gold(), dp(a, 14)) : round(surface(), dp(a, 14)));
        b.setOnClickListener(l);
        return b;
    }

    private static TextView topBarButton(Activity a, String s, View.OnClickListener l) {
        TextView t = label(a, s, 16, gold(), false);
        t.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        t.setOnClickListener(l);
        return t;
    }

    // ---- PIN screen

    private static final int FIRST = 0, CONFIRM = 1, VERIFY = 2, BIO = 3, INFO = 4;

    private static final class Pin {
        final Activity a;
        final boolean setup;
        final PriveHideMode.Result cb;
        final String firstTitle;
        int phase;
        String entry = "", first = "";
        boolean finished;
        Dialog dialog;
        LinearLayout body;
        TextView title, sub, error, cont;
        LinearLayout dots;

        Pin(Activity a, boolean setup, String firstTitle, PriveHideMode.Result cb) {
            this.a = a; this.setup = setup; this.firstTitle = firstTitle; this.cb = cb;
            phase = setup ? FIRST : VERIFY;
        }

        String s(int k) { return PriveHideMode.str(k); }

        void show() {
            LinearLayout root = new LinearLayout(a);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(bg());
            root.setFitsSystemWindows(true);
            root.setTag("Prive.Hide.Pin");
            TextView cancel = topBarButton(a, s(PriveHideStrings.CANCEL), v -> finish(setup && (phase == BIO || phase == INFO)));
            cancel.setTag("Prive.Hide.Pin.Cancel");
            root.addView(cancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            body = new LinearLayout(a);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(a, 24), dp(a, 8), dp(a, 24), dp(a, 16));
            root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            dialog = fullScreen(a, root);
            dialog.setOnCancelListener(d -> finish(setup && (phase == BIO || phase == INFO)));
            render();
            dialog.show();
        }

        void render() {
            body.removeAllViews();
            cont = null;
            title = label(a, "", 24, text(), true);
            title.setGravity(Gravity.CENTER);
            title.setTag("Prive.Hide.Pin.Title");
            sub = label(a, "", 15, muted(), false);
            sub.setGravity(Gravity.CENTER);
            error = label(a, "", 14, gold(), true);
            error.setGravity(Gravity.CENTER);
            error.setTag("Prive.Hide.Pin.Error");
            body.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(a, 10);
            body.addView(sub, sp);
            if (phase == FIRST || phase == CONFIRM || phase == VERIFY) {
                title.setText(phase == FIRST ? firstTitle : phase == CONFIRM ? s(PriveHideStrings.CONFIRM) : s(PriveHideStrings.ENTER_PIN));
                sub.setText(phase == VERIFY ? "" : s(PriveHideStrings.CHOOSE_SUB));
                sub.setVisibility(phase == VERIFY ? View.GONE : View.VISIBLE);
                dots = new LinearLayout(a);
                dots.setGravity(Gravity.CENTER);
                dots.setTag("Prive.Hide.Pin.Dots");
                LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 30));
                dp1.topMargin = dp(a, 24);
                body.addView(dots, dp1);
                body.addView(error, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 40)));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                keypad();
                if (phase != VERIFY) {
                    cont = button(a, s(PriveHideStrings.CONT), true, v -> continueTapped());
                    cont.setTag("Prive.Hide.Pin.Continue");
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cp.topMargin = dp(a, 12);
                    body.addView(cont, cp);
                }
                updateDots();
            } else if (phase == BIO) {
                title.setText(s(PriveHideStrings.BIO_Q_AND));
                sub.setText(s(PriveHideStrings.BIO_SUB));
                body.addView(error, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 40)));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                TextView use = button(a, s(PriveHideStrings.USE), true, v -> PriveHideMode.authenticate(a, ok -> {
                    PriveHideMode.setBiometrics(ok);
                    phase = INFO;
                    render();
                }));
                use.setTag("Prive.Hide.Bio.Use");
                body.addView(use, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView later = button(a, s(PriveHideStrings.NOT_NOW), false, v -> { PriveHideMode.setBiometrics(false); phase = INFO; render(); });
                later.setTag("Prive.Hide.Bio.NotNow");
                later.setBackground(null);
                body.addView(later, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                title.setText(s(PriveHideStrings.TITLE));
                sub.setText(PriveHideMode.biometricsEnabled() ? s(PriveHideStrings.HOW) : s(PriveHideStrings.HOW) + "\n\n" + s(PriveHideStrings.LAST_RESORT));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                TextView b = button(a, s(PriveHideStrings.CONT), true, v -> finish(true));
                b.setTag("Prive.Hide.Info.Continue");
                body.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        void keypad() {
            String bioKey = phase == VERIFY && PriveHideMode.biometricsEnabled() ? "bio" : "";
            String[][] rows = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {bioKey, "0", "del"}};
            for (String[] r : rows) {
                LinearLayout row = new LinearLayout(a);
                for (String k : r) {
                    View v;
                    if ("del".equals(k) || "bio".equals(k)) {
                        ImageView iv = new ImageView(a);
                        iv.setImageResource("del".equals(k) ? R.drawable.msg_delete : R.drawable.fingerprint);
                        iv.setScaleType(ImageView.ScaleType.CENTER);
                        iv.setImageTintList(ColorStateList.valueOf("del".equals(k) ? text() : gold()));
                        iv.setContentDescription("del".equals(k) ? "Delete" : s(PriveHideStrings.UNLOCK_REASON));
                        v = iv;
                    } else {
                        TextView t = label(a, k, 28, text(), false);
                        t.setGravity(Gravity.CENTER);
                        if (!k.isEmpty()) t.setBackground(round(surface(), dp(a, 14)));
                        v = t;
                    }
                    v.setTag("Prive.Hide.Pin.Key." + (k.isEmpty() ? "none" : k));
                    if (!k.isEmpty()) v.setOnClickListener(x -> key(k));
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(a, 58), 1f);
                    p.setMargins(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
                    row.addView(v, p);
                }
                body.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        void updateDots() {
            if (dots == null) return;
            dots.removeAllViews();
            int n = phase == VERIFY ? Math.max(PriveHideMode.pinLength(), 4) : phase == CONFIRM ? first.length() : Math.max(4, Math.min(6, entry.length() + (entry.length() < 6 ? 1 : 0)));
            for (int i = 0; i < n; i++) {
                View d = new View(a);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setStroke(dp(a, 1.5f), gold());
                g.setColor(i < entry.length() ? gold() : 0);
                d.setBackground(g);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(a, 14), dp(a, 14));
                p.setMargins(dp(a, 8), 0, dp(a, 8), 0);
                dots.addView(d, p);
            }
            dots.setContentDescription(String.valueOf(entry.length()));
            if (cont != null) {
                boolean ok = PriveHideMode.isValidNewPin(entry);
                cont.setEnabled(ok);
                cont.setAlpha(ok ? 1f : 0.45f);
            }
        }

        void key(String k) {
            if ("bio".equals(k)) { PriveHideMode.authenticate(a, ok -> { if (ok) finish(true); }); return; }
            if ("del".equals(k)) { if (!entry.isEmpty()) entry = entry.substring(0, entry.length() - 1); }
            else { if (entry.length() >= 6) return; entry += k; error.setText(""); }
            updateDots();
            if (phase == CONFIRM && entry.length() == first.length()) confirmCheck();
            else if (phase == VERIFY) {
                int len = PriveHideMode.pinLength();
                if (len > 0 && entry.length() == len) {
                    if (PriveHideMode.verify(entry)) finish(true); else fail(s(PriveHideStrings.WRONG));
                }
            }
        }

        void continueTapped() {
            if (phase == FIRST) {
                if (!PriveHideMode.isValidNewPin(entry)) return;
                first = entry; entry = ""; phase = CONFIRM; render();
            } else if (phase == CONFIRM) confirmCheck();
        }

        void confirmCheck() {
            if (!entry.equals(first)) { first = ""; phase = FIRST; render(); fail(s(PriveHideStrings.MISMATCH)); return; }
            if (!PriveHideMode.setPin(entry)) { fail(s(PriveHideStrings.MISMATCH)); return; }
            entry = ""; first = "";
            PriveHideMode.setBiometrics(false);
            phase = PriveHideMode.biometricsAvailable(a) ? BIO : INFO;
            render();
        }

        void fail(String msg) {
            entry = "";
            if (error != null) error.setText(msg);
            updateDots();
            if (dots != null) dots.animate().translationX(dp(a, 10)).setDuration(60).withEndAction(() -> dots.animate().translationX(-dp(a, 10)).setDuration(60).withEndAction(() -> dots.animate().translationX(0).setDuration(60).start()).start()).start();
        }

        void finish(boolean ok) {
            if (finished) return;
            finished = true;
            try { dialog.dismiss(); } catch (Throwable ignore) {}
            if (cb != null) cb.done(ok);
        }
    }

    /** Choose a PIN (twice), then the fingerprint / face unlock question. ok = a PIN was saved. */
    static void pinSetup(Activity a, String title, PriveHideMode.Result cb) { new Pin(a, true, title, cb).show(); }

    /** The current PIN (or fingerprint / face unlock when enabled). */
    static void pinVerify(Activity a, PriveHideMode.Result cb) { new Pin(a, false, null, cb).show(); }

    static void offerNewPin(Activity a) {
        if (a == null || a.isFinishing()) return;
        // onboarding-t2883u 10:1x: Telegram's own dialog, so it follows the in-app theme (dark in Night/Ruby, light in Day), not the standard light system dialog
        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setTitle(PriveHideMode.str(PriveHideStrings.NEW_PIN_Q));
        b.setPositiveButton(PriveHideMode.str(PriveHideStrings.NEW_PIN), (d, w) -> pinSetup(a, PriveHideMode.str(PriveHideStrings.NEW_PIN), ok -> {}));
        b.setNegativeButton(PriveHideMode.str(PriveHideStrings.NOT_NOW), null);
        b.show();
    }

    // ---- Settings > Hide with calculator

    /** Settings row 916. */
    public static void openSettingsFrom(org.telegram.ui.ActionBar.BaseFragment f, Runnable onClose) {
        if (f != null && f.getParentActivity() != null) openSettings(f.getParentActivity(), onClose);
    }

    static void openSettings(Activity a, Runnable onClose) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg());
        root.setFitsSystemWindows(true);
        root.setTag("Prive.Hide.Settings");
        final Dialog[] dlg = new Dialog[1];
        FrameLayout bar = new FrameLayout(a);
        TextView t = label(a, PriveHideMode.str(PriveHideStrings.TITLE), 18, text(), true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 52), Gravity.CENTER));
        TextView done = topBarButton(a, PriveHideMode.str(PriveHideStrings.CONT), v -> dlg[0].dismiss());
        done.setText(a.getString(android.R.string.ok));
        done.setTag("Prive.Hide.Settings.Done");
        bar.addView(done, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 52)));
        ScrollView sv = new ScrollView(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 24));
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dlg[0] = fullScreen(a, root);
        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            list.removeAllViews();
            list.addView(switchRow(a, PriveHideMode.str(PriveHideStrings.TITLE), PriveHideMode.str(PriveHideStrings.SUB), PriveHideMode.isEnabled(), "Prive.Hide.Settings.Enabled",
                    on -> PriveHideMode.setEnabled(a, on, ok -> reload[0].run())));
            if (PriveHideMode.isEnabled()) {
                if (PriveHideMode.hasPin()) {
                    TextView change = button(a, PriveHideMode.str(PriveHideStrings.CHANGE_PIN), false, v -> pinVerify(a, ok -> {
                        if (ok) pinSetup(a, PriveHideMode.str(PriveHideStrings.NEW_PIN), ok2 -> reload[0].run());
                    }));
                    change.setTag("Prive.Hide.Settings.ChangePin");
                    list.addView(change, gapParams(a));
                    if (PriveHideMode.biometricsAvailable(a) || PriveHideMode.biometricsEnabled()) {
                        list.addView(switchRow(a, PriveHideMode.str(PriveHideStrings.BIO_ROW_AND), PriveHideMode.str(PriveHideStrings.BIO_SUB), PriveHideMode.biometricsEnabled(), "Prive.Hide.Settings.Biometrics",
                                on -> {
                                    if (on) PriveHideMode.authenticate(a, ok -> { PriveHideMode.setBiometrics(ok); reload[0].run(); });
                                    else { PriveHideMode.setBiometrics(false); reload[0].run(); }
                                }), gapParams(a));
                    }
                }
                TextView hide = button(a, PriveHideMode.str(PriveHideStrings.HIDE_NOW), true, v -> { dlg[0].dismiss(); PriveHideMode.hideRequested(a); });
                hide.setTag("Prive.Hide.Settings.HideNow");
                list.addView(hide, gapParams(a));
            }
            TextView note = label(a, PriveHideMode.str(PriveHideStrings.HOW) + "\n\n" + PriveHideMode.str(PriveHideStrings.LAST_RESORT), 13, muted(), false);
            list.addView(note, gapParams(a));
        };
        reload[0].run();
        dlg[0].setOnDismissListener(d -> { if (onClose != null) onClose.run(); });
        dlg[0].show();
    }

    private static LinearLayout.LayoutParams gapParams(Activity a) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(a, 12);
        return p;
    }

    interface Toggle { void changed(boolean on); }

    private static View switchRow(Activity a, String title, String subtitle, boolean on, String tag, Toggle t) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        row.setBackground(round(surface(), dp(a, 14)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(label(a, title, 17, text(), true));
        col.addView(label(a, subtitle, 14, muted(), false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(a);
        sw.setChecked(on);
        sw.setTag(tag);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{gold(), muted()}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{(gold() & 0x00FFFFFF) | 0x80000000, (muted() & 0x00FFFFFF) | 0x60000000}));
        sw.setOnCheckedChangeListener((b, v) -> t.changed(v));
        row.addView(sw, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }
}
