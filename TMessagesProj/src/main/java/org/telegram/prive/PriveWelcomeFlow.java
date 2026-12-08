/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t2883u: first-launch welcome flow (6 steps, Mark approved 2026-12-08), same as Prive+ for iPhone (PriveWelcomeFlow.swift):
 * Welcome -> 18+ (required tick) -> Add your Telegram chats? (Yes / Not now) -> Set a password? (Yes / Not now, fingerprint option)
 * -> Panic button explained (Try it = demo) -> Done.
 * Plain Android framework only (no Telegram classes) so it can be tested on its own; the app wiring is in PriveWelcomeHooks.
 * Fan palette: night #1A140C + gold #F0C060, day cream #FFF8EA + gold #A87508. No highlight capsule. Generic text only.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public final class PriveWelcomeFlow {

    public interface Callbacks {
        boolean isSignedIn();
        void setTelegramShown(boolean shown);
        /** wants = "Yes, set a password"; fingerprint = the fingerprint switch. */
        void passcodeChoice(boolean wants, boolean fingerprint);
        void ageConfirmed();
        void finished();
    }

    private static final int WELCOME = 0, AGE = 1, TELEGRAM = 2, PASSWORD = 3, PANIC = 4, DONE = 5;

    private final Activity a;
    private final boolean dark;
    private final Callbacks cb;
    private final Dialog dialog;
    private final FrameLayout root;
    private int step = WELCOME;
    private boolean ageChecked, fingerprint = true, chosePassword;

    // palette
    private final int bg, surface, surface2, text, sub, gold, onGold, line;

    private static boolean showing;

    public static boolean isShowing() { return showing; }

    public static void show(Activity activity, boolean dark, Callbacks callbacks) {
        if (activity == null || activity.isFinishing() || showing) return;
        new PriveWelcomeFlow(activity, dark, callbacks).dialog.show();
        showing = true;
    }

    private PriveWelcomeFlow(Activity activity, boolean dark, Callbacks callbacks) {
        this.a = activity;
        this.dark = dark;
        this.cb = callbacks;
        bg = dark ? 0xFF1A140C : 0xFFFFF8EA;
        surface = dark ? 0xFF2A2014 : 0xFFF4E8CE;
        surface2 = dark ? 0xFF36291A : 0xFFEADCBB;
        text = dark ? 0xFFF5E9D0 : 0xFF2A200F;
        sub = dark ? 0xFFB5A386 : 0xFF6E5B39;
        gold = dark ? 0xFFF0C060 : 0xFFA87508;
        onGold = dark ? 0xFF1A140C : 0xFFFFFFFF;
        line = dark ? 0xFF4A3B26 : 0xFFD9C79E;

        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false); // back = previous step, never a silent skip
        root = new FrameLayout(activity);
        root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
            return ins.consumeSystemWindowInsets();
        });
        dialog.setContentView(root);
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (root.findViewWithTag("panicDemo") != null) { root.removeView(root.findViewWithTag("panicDemo")); return true; }
                if (step > WELCOME && step < DONE) go(step - 1, false);
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(d -> showing = false);
        Window w = dialog.getWindow();
        if (w != null) {
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
            w.getDecorView().setBackgroundColor(bg);
            w.setStatusBarColor(bg);
            w.setNavigationBarColor(bg);
            int flags = w.getDecorView().getSystemUiVisibility();
            if (!dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
            w.getDecorView().setSystemUiVisibility(flags);
        }
        go(WELCOME, true);
    }

    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

    private void go(int next, boolean forward) {
        step = next;
        View old = root.getChildCount() > 0 ? root.getChildAt(root.getChildCount() - 1) : null;
        View page = page(next);
        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (old != null) {
            float dx = dp(40) * (forward ? 1 : -1);
            page.setAlpha(0f);
            page.setTranslationX(dx);
            page.animate().alpha(1f).translationX(0).setDuration(220).start();
            old.animate().alpha(0f).translationX(-dx).setDuration(220).withEndAction(() -> root.removeView(old)).start();
        }
        page.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }

    private View page(int s) {
        LinearLayout pageCol = new LinearLayout(a);
        pageCol.setOrientation(LinearLayout.VERTICAL);
        pageCol.setBackgroundColor(bg);

        // top bar: back arrow, Not now, thin progress line (no capsule)
        FrameLayout top = new FrameLayout(a);
        pageCol.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        if (s != WELCOME && s != DONE) {
            TextView back = new TextView(a);
            back.setText("\u2190");
            back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
            back.setTextColor(text);
            back.setGravity(Gravity.CENTER);
            back.setContentDescription("Back");
            back.setOnClickListener(v -> go(step - 1, false));
            top.addView(back, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.TOP));
            if (s == TELEGRAM || s == PASSWORD) {
                TextView skip = new TextView(a);
                skip.setText("Not now");
                skip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
                skip.setTypeface(Typeface.DEFAULT_BOLD);
                skip.setTextColor(gold);
                skip.setGravity(Gravity.CENTER);
                skip.setPadding(dp(16), 0, dp(16), 0);
                skip.setOnClickListener(v -> { if (s == TELEGRAM) telegram(false); else password(false); });
                top.addView(skip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.END | Gravity.TOP));
            }
            FrameLayout track = new FrameLayout(a);
            track.setBackground(round(line, dp(2)));
            View fill = new View(a);
            fill.setBackground(round(gold, dp(2)));
            track.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
            track.post(() -> { ViewGroup.LayoutParams lp = fill.getLayoutParams(); lp.width = track.getWidth() * s / 5; fill.setLayoutParams(lp); });
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM);
            tlp.leftMargin = dp(28);
            tlp.rightMargin = dp(28);
            top.addView(track, tlp);
        }

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(28), dp(8), dp(28), dp(8));
        scroll.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageCol.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(a);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(24), dp(8), dp(24), dp(16));
        pageCol.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        float topWeight = s == PANIC ? 0.1f : 0.55f;
        body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, topWeight));
        switch (s) {
            case WELCOME:
                body.addView(circle("P+", 112, true, 44));
                body.addView(title("Welcome to Prive+"));
                body.addView(para("Private chats with a built-in panic button that hides the app in a second.", 17));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                body.addView(para("Takes about a minute.", 15));
                bottom.addView(primary("Get started", v -> go(AGE, true)));
                break;
            case AGE: {
                body.addView(circle("18+", 112, false, 38));
                body.addView(title("Are you 18 or older?"));
                body.addView(para("Prive+ is for adults only.", 17));
                TextView cont = primary("Continue", v -> { if (!ageChecked) return; cb.ageConfirmed(); go(TELEGRAM, true); });
                Runnable upd = () -> { cont.setEnabled(ageChecked); cont.setAlpha(ageChecked ? 1f : 0.45f); };
                body.addView(check("I confirm that I am 18 or older.", v -> { ageChecked = !ageChecked; upd.run(); }), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 20));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                upd.run();
                bottom.addView(cont);
                break;
            }
            case TELEGRAM:
                body.addView(bubbleIcon());
                body.addView(title("Add your Telegram chats?"));
                body.addView(para("Your Telegram chats stay hidden in Prive+ unless you add them. You can add them later in Settings.", 17));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                bottom.addView(primary("Yes, add my chats", v -> telegram(true)));
                bottom.addView(secondary("Not now", v -> telegram(false)), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12));
                break;
            case PASSWORD:
                body.addView(lockIcon());
                body.addView(title("Set a password?"));
                body.addView(para("Ask for a password when Prive+ opens.", 17));
                body.addView(switchRow("Use fingerprint", "Unlock without typing"), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 20));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                bottom.addView(primary("Yes, set a password", v -> password(true)));
                bottom.addView(secondary("Not now", v -> password(false)), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12));
                break;
            case PANIC:
                body.addView(title("Panic button"));
                body.addView(para("Hide the app in a second. Free for everyone.", 16));
                body.addView(panicPicture(), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(160), 16));
                body.addView(numbered("1", "Trigger it", "Tap the eye button at the top, use the Quick Settings tile, shake the phone, or flip it face-down."), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 16));
                body.addView(numbered("2", "It becomes a calculator", "Your chats are covered and notifications are cleared."), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 14));
                body.addView(numbered("3", "Get back in", "Type your PIN, then \"=\". Or hold the display for your fingerprint."), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 14));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                bottom.addView(secondary("Try it", v -> tryPanic()));
                bottom.addView(primary("Continue", v -> go(DONE, true)), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12));
                break;
            case DONE: {
                body.addView(circle("\u2713", 112, true, 52));
                body.addView(title("You're all set"));
                boolean signedIn = cb.isSignedIn();
                String t = "Everything here can be changed later in Settings.";
                if (!signedIn) t = chosePassword ? "Next, sign in with your phone number. Then you can choose your password." : "Next, sign in with your phone number.";
                body.addView(para(t, 17));
                body.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1f));
                bottom.addView(primary(signedIn ? "Start chatting" : "Continue to sign in", v -> { dialog.dismiss(); cb.finished(); }));
                break;
            }
        }
        return pageCol;
    }

    private void telegram(boolean yes) { cb.setTelegramShown(yes); go(PASSWORD, true); }

    private void password(boolean yes) { chosePassword = yes; cb.passcodeChoice(yes, yes && fingerprint); go(PANIC, true); }

    private void tryPanic() {
        PrivePanicDemo demo = new PrivePanicDemo(a, () -> {
            View d = root.findViewWithTag("panicDemo");
            if (d != null) d.animate().alpha(0f).setDuration(180).withEndAction(() -> root.removeView(d)).start();
        });
        View v = demo.view();
        v.setTag("panicDemo");
        root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ---- pieces

    private LinearLayout.LayoutParams lp(int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topDp);
        return p;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private TextView circle(String t, int size, boolean filled, int textSp) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (filled) { g.setColor(gold); v.setTextColor(onGold); } else { g.setStroke(dp(4), gold); v.setTextColor(gold); }
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return v;
    }

    /** Chat bubble with three dots, drawn with views (no Telegram drawables). */
    private View bubbleIcon() {
        FrameLayout f = new FrameLayout(a);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        View bubble = new View(a);
        bubble.setBackground(round(gold, dp(34)));
        f.addView(bubble, new FrameLayout.LayoutParams(dp(112), dp(84), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        View tail = new View(a);
        tail.setBackground(round(gold, dp(4)));
        tail.setRotation(45f);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
        tl.leftMargin = dp(22);
        tl.topMargin = dp(70);
        f.addView(tail, tl);
        LinearLayout dots = new LinearLayout(a);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < 3; i++) {
            View d = new View(a);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(bg);
            d.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(14), dp(14));
            p.leftMargin = p.rightMargin = dp(5);
            dots.addView(d, p);
        }
        f.addView(dots, new FrameLayout.LayoutParams(dp(112), dp(84), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(100)));
        return f;
    }

    /** Padlock drawn with views. */
    private View lockIcon() {
        FrameLayout f = new FrameLayout(a);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        View shackle = new View(a);
        GradientDrawable sh = new GradientDrawable();
        sh.setStroke(dp(10), gold);
        sh.setCornerRadius(dp(30));
        shackle.setBackground(sh);
        f.addView(shackle, new FrameLayout.LayoutParams(dp(60), dp(70), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        View body = new View(a);
        body.setBackground(round(gold, dp(12)));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(88), dp(66), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bl.topMargin = dp(38);
        f.addView(body, bl);
        View hole = new View(a);
        GradientDrawable hg = new GradientDrawable();
        hg.setShape(GradientDrawable.OVAL);
        hg.setColor(bg);
        hole.setBackground(hg);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hl.topMargin = dp(62);
        f.addView(hole, hl);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(100), dp(108)));
        return f;
    }

    private TextView title(String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(text);
        v.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(18);
        v.setLayoutParams(p);
        return v;
    }

    private TextView para(String t, int sp) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(sub);
        v.setGravity(Gravity.CENTER);
        v.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        v.setLayoutParams(p);
        return v;
    }

    private TextView primary(String t, View.OnClickListener l) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(onGold);
        v.setGravity(Gravity.CENTER);
        v.setBackground(round(gold, dp(14)));
        v.setOnClickListener(l);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return v;
    }

    private TextView secondary(String t, View.OnClickListener l) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(gold);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setStroke(dp(2), gold);
        v.setBackground(g);
        v.setOnClickListener(l);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return v;
    }

    private View check(String t, View.OnClickListener onToggle) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        TextView box = new TextView(a);
        box.setGravity(Gravity.CENTER);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        box.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(box, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView label = new TextView(a);
        label.setText(t);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        label.setTextColor(text);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.leftMargin = dp(12);
        row.addView(label, p);
        Runnable paint = () -> {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(7));
            if (ageChecked) { g.setColor(gold); box.setText("\u2713"); box.setTextColor(onGold); } else { g.setStroke(dp(2), gold); box.setText(""); }
            box.setBackground(g);
            row.setContentDescription(t + (ageChecked ? ", checked" : ", not checked"));
        };
        paint.run();
        row.setOnClickListener(v -> { onToggle.onClick(v); paint.run(); });
        return row;
    }

    private View switchRow(String title, String subtitle) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(round(surface, dp(14)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(text);
        col.addView(t);
        TextView s = new TextView(a);
        s.setText(subtitle);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        s.setTextColor(sub);
        col.addView(s);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(a);
        sw.setChecked(fingerprint);
        sw.setContentDescription(title);
        tintSwitch(sw);
        sw.setOnCheckedChangeListener((b, on) -> { fingerprint = on; tintSwitch(sw); });
        row.addView(sw);
        return row;
    }

    private void tintSwitch(Switch sw) {
        int track = sw.isChecked() ? gold : line;
        int thumb = sw.isChecked() ? (dark ? 0xFFFFF4DA : 0xFFFFFFFF) : (dark ? 0xFFB5A386 : 0xFFFFFFFF);
        sw.setTrackTintList(android.content.res.ColorStateList.valueOf(track));
        sw.setThumbTintList(android.content.res.ColorStateList.valueOf(thumb));
    }

    private View numbered(String n, String title, String desc) {
        LinearLayout row = new LinearLayout(a);
        TextView badge = new TextView(a);
        badge.setText(n);
        badge.setGravity(Gravity.CENTER);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(onGold);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(gold);
        badge.setBackground(g);
        row.addView(badge, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(text);
        col.addView(t);
        TextView d = new TextView(a);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        d.setTextColor(sub);
        col.addView(d);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.leftMargin = dp(12);
        row.addView(col, p);
        row.setContentDescription(n + ". " + title + ". " + desc);
        return row;
    }

    /** Chat list with the eye button -> arrow -> neutral calculator. */
    private View panicPicture() {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setContentDescription("Picture: the chat list turns into a calculator");
        LinearLayout chats = new LinearLayout(a);
        chats.setOrientation(LinearLayout.VERTICAL);
        chats.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(surface);
        cg.setCornerRadius(dp(14));
        cg.setStroke(1, line);
        chats.setBackground(cg);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = new TextView(a);
        h.setText("Chats");
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(text);
        head.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView eye = circleSmall();
        head.addView(eye, new LinearLayout.LayoutParams(dp(20), dp(20)));
        chats.addView(head);
        for (int i = 0; i < 3; i++) {
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(a);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(surface2);
            dot.setBackground(dg);
            r.addView(dot, new LinearLayout.LayoutParams(dp(18), dp(18)));
            View bar = new View(a);
            bar.setBackground(round(surface2, dp(3)));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(6), 1f);
            bp.leftMargin = dp(8);
            r.addView(bar, bp);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.topMargin = dp(12);
            chats.addView(r, rp);
        }
        row.addView(chats, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        TextView arrow = new TextView(a);
        arrow.setText("\u2192");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        arrow.setTypeface(Typeface.DEFAULT_BOLD);
        arrow.setTextColor(gold);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
        View calc = new PrivePanicDemo(a, null).miniCalculator();
        row.addView(calc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return row;
    }

    private TextView circleSmall() {
        TextView v = new TextView(a);
        v.setText("\u25CE");
        v.setGravity(Gravity.CENTER);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        v.setTextColor(onGold);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(gold);
        v.setBackground(g);
        return v;
    }

    @SuppressWarnings("unused")
    private static int alpha(int color, int a) { return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)); }
}
