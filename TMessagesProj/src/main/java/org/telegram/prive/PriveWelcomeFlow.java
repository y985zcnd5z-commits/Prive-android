/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t2883u / t3000u / t3004u: first-launch welcome flow, 12 steps, same as Prive+ for iPhone (PriveWelcomeFlow.swift):
 *  1 Language (device language preselected; the whole app switches through Telegram's language packs)
 *  2 Welcome  3 18+ (required)  4 Telegram chats?  5 Password?  6 Panic button: what hiding does + mandatory guided "Try it now"
 *  7 Panic triggers (animated)  8 Discreet notifications (before / after)  9 Look (Day / Night)  10 Website account?
 *  11 Permissions primer -> system prompts  12 Done.
 * Every optional step has Skip / Not now and writes the real setting through Callbacks (PriveWelcomeHooks).
 * Plain Android framework only (no Telegram classes). Ruby palette: night #110C0D / #1C1416 / #FF7A8A, day #F8F4F4 / #FFFFFF / #C4193A.
 * Strings: PriveWelcomeStrings (generated, 30 languages).
 */
package org.telegram.prive;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import static org.telegram.prive.PriveWelcomeStrings.*;

public final class PriveWelcomeFlow {

    public interface Callbacks {
        boolean isSignedIn();
        /** Telegram language code currently applied (e.g. "en", "pt-br"). */
        String currentLanguage();
        /** Applies the language to the whole app (Telegram language pack); done runs on the UI thread. */
        void applyLanguage(String code, Runnable done);
        void ageConfirmed();
        void setTelegramShown(boolean shown);
        /** wants = "Yes, set a password"; fingerprint = the fingerprint switch. */
        void passcodeChoice(boolean wants, boolean fingerprint);
        void panicTriggers(boolean header, boolean shake, boolean flip, boolean tile);
        void discreetNotifications(boolean on);
        void theme(boolean dark);
        void connectWebsite(boolean wants);
        /** ask = Continue (system prompts follow); done runs when the prompts are answered (or at once). */
        void permissions(boolean ask, Runnable done);
        void finished();
    }

    static final int LANG = 0, WELCOME = 1, AGE = 2, TELEGRAM = 3, PASSWORD = 4, PANIC = 5, TRIGGERS = 6, DISCREET = 7,
            LOOK = 8, WEBSITE = 9, PERMS = 10, DONE = 11, COUNT = 12;

    private final Activity a;
    private final Callbacks cb;
    private final Dialog dialog;
    private final FrameLayout root;
    private boolean dark;
    private String lang;
    private String selectedLang;
    private int step = LANG;
    private boolean ageChecked, fingerprint = true, triedPanic;
    private boolean trHeader = true, trShake = true, trFlip = false, trTile = false, discreet = true;
    private final java.util.ArrayList<ValueAnimator> anims = new java.util.ArrayList<>();

    private int bg, surface, surface2, text, sub, gold, onGold, line;

    private static boolean showing;

    public static boolean isShowing() { return showing; }

    public static void show(Activity activity, boolean dark, Callbacks callbacks) {
        if (activity == null || activity.isFinishing() || showing) return;
        new PriveWelcomeFlow(activity, dark, callbacks).dialog.show();
        showing = true;
    }

    private void palette() {
        bg = dark ? 0xFF110C0D : 0xFFF8F4F4;
        surface = dark ? 0xFF1C1416 : 0xFFFFFFFF;
        surface2 = dark ? 0xFF2A1F22 : 0xFFF1E6E8;
        text = dark ? 0xFFF8F2F3 : 0xFF1C1315;
        sub = dark ? 0xFFB0A0A3 : 0xFF5D4F52;
        gold = dark ? PriveBrand.GOLD_NIGHT : PriveBrand.GOLD_DAY; // Ruby accent tokens (t2990u)
        onGold = dark ? 0xFF110C0D : 0xFFFFFFFF;
        line = dark ? 0xFF3E3033 : 0xFFEBDFE1;
    }

    private String s(int key) { return PriveWelcomeStrings.get(key, lang); }

    private boolean rtl() {
        String n = PriveWelcomeStrings.normalize(lang);
        return "ar".equals(n) || "fa".equals(n) || "he".equals(n);
    }

    private PriveWelcomeFlow(Activity activity, boolean dark, Callbacks callbacks) {
        this.a = activity;
        this.dark = dark;
        this.cb = callbacks;
        palette();
        String device = PriveWelcomeStrings.normalize(java.util.Locale.getDefault().getLanguage() + "-" + java.util.Locale.getDefault().getCountry());
        if (device == null) device = PriveWelcomeStrings.normalize(java.util.Locale.getDefault().getLanguage());
        String current = PriveWelcomeStrings.normalize(cb.currentLanguage());
        selectedLang = device != null ? device : (current != null ? current : "en");
        lang = selectedLang;

        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false); // back = previous step, never a silent skip
        root = new FrameLayout(activity);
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
                View demo = root.findViewWithTag("panicDemo");
                if (demo != null) { root.removeView(demo); return true; }
                if (step > LANG && step < DONE) go(step - 1, false);
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(d -> { showing = false; stopAnims(); });
        applyWindowColors();
        go(LANG, true);
    }

    private void applyWindowColors() {
        root.setBackgroundColor(bg);
        Window w = dialog.getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.getDecorView().setBackgroundColor(bg);
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        int flags = w.getDecorView().getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        flags = dark ? (flags & ~light) : (flags | light);
        w.getDecorView().setSystemUiVisibility(flags);
    }

    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

    private void stopAnims() {
        for (ValueAnimator v : anims) v.cancel();
        anims.clear();
    }

    private void go(int next, boolean forward) {
        stopAnims();
        step = next;
        root.setLayoutDirection(rtl() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        View old = root.getChildCount() > 0 ? root.getChildAt(root.getChildCount() - 1) : null;
        View page = page(next);
        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (old != null) {
            float dx = dp(40) * (forward ? 1 : -1) * (rtl() ? -1 : 1);
            page.setAlpha(0f);
            page.setTranslationX(dx);
            page.animate().alpha(1f).translationX(0).setDuration(220).start();
            old.animate().alpha(0f).translationX(-dx).setDuration(220).withEndAction(() -> root.removeView(old)).start();
        }
        page.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }

    /** Re-renders the current step in place (after a language or theme change). */
    private void redraw() {
        palette();
        applyWindowColors();
        stopAnims();
        root.removeAllViews();
        root.setLayoutDirection(rtl() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.addView(page(step), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void next() { if (step < DONE) go(step + 1, true); }

    // ---------------------------------------------------------------- page frame

    private LinearLayout body;
    private LinearLayout bottom;

    private View page(int s) {
        LinearLayout pageCol = new LinearLayout(a);
        pageCol.setOrientation(LinearLayout.VERTICAL);
        pageCol.setBackgroundColor(bg);
        pageCol.setTag("welcomeStep" + s);

        FrameLayout top = new FrameLayout(a);
        pageCol.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        if (s != LANG && s != WELCOME && s != DONE) {
            TextView back = new TextView(a);
            back.setText(rtl() ? "\u2192" : "\u2190");
            back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
            back.setTextColor(text);
            back.setGravity(Gravity.CENTER);
            back.setContentDescription(s(BACK));
            back.setTag("Prive.Welcome.Back");
            back.setOnClickListener(v -> go(step - 1, false));
            top.addView(back, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.TOP));
        }
        String topSkip = null;
        if (s == TELEGRAM || s == PASSWORD || s == WEBSITE || s == PERMS) topSkip = s(NOT_NOW);
        if (s == TRIGGERS || s == DISCREET || s == LOOK) topSkip = s(SKIP);
        if (topSkip != null) {
            TextView skip = new TextView(a);
            skip.setText(topSkip);
            skip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            skip.setTextColor(sub);
            skip.setGravity(Gravity.CENTER);
            skip.setPadding(dp(12), 0, dp(12), 0);
            skip.setTag("Prive.Welcome.TopSkip");
            skip.setOnClickListener(v -> skipStep());
            top.addView(skip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.END | Gravity.TOP));
        }
        // thin progress line, no capsule
        if (s != DONE) {
            View track = new View(a);
            track.setBackgroundColor(line);
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.BOTTOM);
            tp.leftMargin = dp(24); tp.rightMargin = dp(24);
            top.addView(track, tp);
            FrameLayout fillHost = new FrameLayout(a);
            FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.BOTTOM);
            fp.leftMargin = dp(24); fp.rightMargin = dp(24);
            top.addView(fillHost, fp);
            View fill = new View(a);
            fill.setBackgroundColor(gold);
            fillHost.post(() -> {
                int w = fillHost.getWidth() * (s + 1) / COUNT;
                fillHost.addView(fill, new FrameLayout.LayoutParams(w, dp(2), Gravity.START));
            });
        }

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(28), dp(12), dp(28), dp(12));
        scroll.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageCol.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottom = new LinearLayout(a);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(24), dp(8), dp(24), dp(16));
        pageCol.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        switch (s) {
            case LANG: pageLanguage(); break;
            case WELCOME: pageWelcome(); break;
            case AGE: pageAge(); break;
            case TELEGRAM: pageTelegram(); break;
            case PASSWORD: pagePassword(); break;
            case PANIC: pagePanic(); break;
            case TRIGGERS: pageTriggers(); break;
            case DISCREET: pageDiscreet(); break;
            case LOOK: pageLook(); break;
            case WEBSITE: pageWebsite(); break;
            case PERMS: pagePerms(); break;
            default: pageDone(); break;
        }
        return pageCol;
    }

    private void skipStep() {
        switch (step) {
            case TELEGRAM: cb.setTelegramShown(false); break;
            case PASSWORD: cb.passcodeChoice(false, false); break;
            case TRIGGERS: cb.panicTriggers(true, true, false, false); break; // defaults
            case WEBSITE: cb.connectWebsite(false); break;
            case PERMS: cb.permissions(false, null); break;
            default: break; // DISCREET / LOOK: leave the current setting as it is
        }
        next();
    }

    // ---------------------------------------------------------------- building blocks

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private TextView title(String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        v.setTextColor(text);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        body.addView(v, lp(0, 8));
        return v;
    }

    private TextView para(String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        v.setTextColor(sub);
        v.setLineSpacing(dp(2), 1f);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        body.addView(v, lp(8, 4));
        return v;
    }

    private LinearLayout.LayoutParams lp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        p.bottomMargin = dp(bottomDp);
        return p;
    }

    private void spacer(int d) { body.addView(new View(a), new LinearLayout.LayoutParams(1, dp(d))); }

    private TextView primary(String t, String tag, View.OnClickListener l) {
        TextView b = new TextView(a);
        b.setText(t);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(onGold);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(gold, dp(14)));
        b.setTag(tag);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        p.topMargin = dp(8);
        bottom.addView(b, p);
        return b;
    }

    private TextView secondary(String t, String tag, View.OnClickListener l) {
        TextView b = new TextView(a);
        b.setText(t);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(gold);
        b.setGravity(Gravity.CENTER);
        b.setTag(tag);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        p.topMargin = dp(4);
        bottom.addView(b, p);
        return b;
    }

    private void setEnabled(TextView b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.4f);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable g = round(surface, dp(16));
        g.setStroke(1, line);
        c.setBackground(g);
        return c;
    }

    private View switchRow(String t, String d, boolean on, String tag, java.util.function.Consumer<Boolean> change, View icon) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(round(surface, dp(14)));
        if (icon != null) {
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(52), dp(52));
            ip.setMarginEnd(dp(12));
            row.addView(icon, ip);
        }
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tt = new TextView(a);
        tt.setText(t);
        tt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        tt.setTextColor(text);
        col.addView(tt);
        if (d != null) {
            TextView dd = new TextView(a);
            dd.setText(d);
            dd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            dd.setTextColor(sub);
            col.addView(dd);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(a);
        sw.setChecked(on);
        sw.setTag(tag);
        sw.setContentDescription(t);
        tintSwitch(sw);
        sw.setOnCheckedChangeListener((v, c) -> { tintSwitch(sw); change.accept(c); });
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private void tintSwitch(Switch sw) {
        int thumb = sw.isChecked() ? (dark ? 0xFFFFDADD : 0xFFFFFFFF) : (dark ? 0xFFB0A0A3 : 0xFFFFFFFF);
        int track = sw.isChecked() ? gold : (dark ? 0xFF3E3033 : 0xFFD5C8CB);
        if (sw.getThumbDrawable() != null) sw.getThumbDrawable().setTint(thumb);
        if (sw.getTrackDrawable() != null) sw.getTrackDrawable().setTint(track);
    }

    /** step6fix: round accent badge with a filled "eye slash" glyph (same as iOS SF Symbol eye.slash.fill used in the onboarding). */
    private View eyeBadge(int fg, int fill) {
        View v = new View(a) {
            private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path outer = new Path(), inner = new Path(), pupil = new Path();
            @Override protected void onDraw(Canvas canvas) {
                float w = getWidth(), h = getHeight();
                bg.setColor(fill);
                canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, bg);
                float s = Math.min(w, h) * 0.56f / 24f;
                canvas.save();
                canvas.translate(w / 2f - 12f * s, h / 2f - 12f * s);
                canvas.scale(s, s);
                p.setColor(fg);
                p.setStyle(Paint.Style.FILL);
                outer.reset();
                outer.moveTo(1.2f, 12f);
                outer.cubicTo(5.5f, 5.2f, 18.5f, 5.2f, 22.8f, 12f);
                outer.cubicTo(18.5f, 18.8f, 5.5f, 18.8f, 1.2f, 12f);
                outer.close();
                inner.reset();
                inner.moveTo(3.9f, 12f);
                inner.cubicTo(7.2f, 7.6f, 16.8f, 7.6f, 20.1f, 12f);
                inner.cubicTo(16.8f, 16.4f, 7.2f, 16.4f, 3.9f, 12f);
                inner.close();
                outer.op(inner, Path.Op.DIFFERENCE);
                pupil.reset();
                pupil.addCircle(12f, 12f, 2.6f, Path.Direction.CW);
                outer.addPath(pupil);
                p.setStrokeCap(Paint.Cap.ROUND);
                // slash: clear a gap, then draw the diagonal line
                Path slashGap = new Path();
                slashGap.moveTo(4.6f, 3.6f); slashGap.lineTo(20.2f, 19.8f);
                Paint gap = new Paint(Paint.ANTI_ALIAS_FLAG);
                gap.setStyle(Paint.Style.STROKE); gap.setStrokeWidth(3.2f); gap.setStrokeCap(Paint.Cap.ROUND);
                gap.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
                int layer = canvas.saveLayer(0, 0, 24f, 24f, null);
                canvas.drawPath(outer, p);
                canvas.drawPath(slashGap, gap);
                canvas.restoreToCount(layer);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.9f);
                canvas.drawLine(4.6f, 3.6f, 20.2f, 19.8f, p);
                canvas.restore();
            }
        };
        v.setWillNotDraw(false);
        v.setLayerType(View.LAYER_TYPE_SOFTWARE, null); // PorterDuff CLEAR needs software rendering
        return v;
    }

    private TextView circle(String glyph, int sizeSp, int fg, int fill) {
        TextView v = new TextView(a);
        v.setText(glyph);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        v.setTextColor(fg);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        v.setBackground(g);
        return v;
    }

    private void loop(ValueAnimator va) {
        va.setRepeatCount(ValueAnimator.INFINITE);
        va.setRepeatMode(ValueAnimator.RESTART);
        anims.add(va);
        va.start();
    }

    // ---------------------------------------------------------------- 1 language

    private void pageLanguage() {
        title(s(LANG_TITLE));
        para(s(LANG_SUB));
        spacer(8);
        String device = PriveWelcomeStrings.normalize(java.util.Locale.getDefault().getLanguage() + "-" + java.util.Locale.getDefault().getCountry());
        if (device == null) device = PriveWelcomeStrings.normalize(java.util.Locale.getDefault().getLanguage());
        // phone language first, then the rest in Telegram's order
        java.util.ArrayList<String[]> list = new java.util.ArrayList<>();
        for (String[] l : LANGUAGES) if (l[0].equals(device)) list.add(l);
        for (String[] l : LANGUAGES) if (!l[0].equals(device)) list.add(l);
        LinearLayout group = new LinearLayout(a);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(round(surface, dp(16)));
        for (int i = 0; i < list.size(); i++) {
            String[] l = list.get(i);
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(12), dp(16), dp(12));
            row.setTag("Prive.Welcome.Lang." + l[0]);
            row.setContentDescription(l[1] + ", " + l[2]);
            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView n = new TextView(a);
            n.setText(l[1]);
            n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            n.setTextColor(text);
            col.addView(n);
            TextView e = new TextView(a);
            e.setText(l[0].equals(device) ? l[2] + " \u00b7 " + s(LANG_DEVICE) : l[2]);
            e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            e.setTextColor(sub);
            col.addView(e);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            boolean sel = l[0].equals(selectedLang);
            TextView mark = circle(sel ? "\u2713" : "", 13, onGold, sel ? gold : 0x00000000);
            GradientDrawable mg = (GradientDrawable) mark.getBackground();
            mg.setStroke(dp(2), sel ? gold : line);
            row.addView(mark, new LinearLayout.LayoutParams(dp(24), dp(24)));
            row.setOnClickListener(v -> {
                selectedLang = l[0];
                lang = l[0];        // the flow switches at once; the app follows on Continue
                redraw();
            });
            group.addView(row);
            if (i < list.size() - 1) {
                View div = new View(a);
                div.setBackgroundColor(line);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                dlp.setMarginStart(dp(16));
                group.addView(div, dlp);
            }
        }
        body.addView(group, lp(4, 4));
        primary(s(CONTINUE), "Prive.Welcome.LangContinue", v -> {
            setEnabled((TextView) v, false);
            cb.applyLanguage(selectedLang, () -> { lang = selectedLang; go(WELCOME, true); });
        });
    }

    // ---------------------------------------------------------------- 2 welcome

    private void pageWelcome() {
        spacer(24);
        TextView logo = circle("P+", 30, onGold, gold);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(88), dp(88));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(24);
        body.addView(logo, lp);
        title(s(W_TITLE)).setGravity(Gravity.CENTER);
        para(s(W_SUB)).setGravity(Gravity.CENTER);
        para(s(W_TIME)).setGravity(Gravity.CENTER);
        primary(s(GET_STARTED), "Prive.Welcome.Start", v -> next());
        LinearLayout links = new LinearLayout(a);
        links.setGravity(Gravity.CENTER);
        for (int i = 0; i < 2; i++) {
            TextView l = new TextView(a);
            l.setText(i == 0 ? s(TERMS) : s(PRIVACY));
            l.setTextColor(sub);
            l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            l.setPadding(dp(14), dp(12), dp(14), dp(4));
            l.setPaintFlags(l.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
            final String url = i == 0 ? "https://priveconnect.com/terms" : "https://priveconnect.com/privacy";
            l.setOnClickListener(v -> {
                try { a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))); } catch (Exception ignore) {}
            });
            links.addView(l);
        }
        bottom.addView(links);
    }

    // ---------------------------------------------------------------- 3 18+

    private void pageAge() {
        title(s(AGE_TITLE));
        para(s(AGE_SUB));
        spacer(16);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(round(surface, dp(14)));
        row.setTag("Prive.Welcome.AgeCheck");
        TextView box = new TextView(a);
        box.setGravity(Gravity.CENTER);
        box.setTextColor(onGold);
        box.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(box, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView t = new TextView(a);
        t.setText(s(AGE_CHECK));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(text);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(dp(12));
        row.addView(t, tp);
        body.addView(row, lp(0, 0));
        TextView cont = primary(s(CONTINUE), "Prive.Welcome.AgeContinue", v -> { cb.ageConfirmed(); next(); });
        Runnable refresh = () -> {
            GradientDrawable g = round(ageChecked ? gold : 0x00000000, dp(7));
            g.setStroke(dp(2), gold);
            box.setBackground(g);
            box.setText(ageChecked ? "\u2713" : "");
            row.setContentDescription(s(AGE_CHECK) + (ageChecked ? ", checked" : ", not checked"));
            setEnabled(cont, ageChecked);
        };
        row.setOnClickListener(v -> { ageChecked = !ageChecked; refresh.run(); });
        refresh.run();
    }

    // ---------------------------------------------------------------- 4 Telegram chats

    private void pageTelegram() {
        title(s(TG_TITLE));
        para(s(TG_SUB));
        primary(s(TG_YES), "Prive.Welcome.TelegramYes", v -> { cb.setTelegramShown(true); next(); });
        secondary(s(NOT_NOW), "Prive.Welcome.TelegramNo", v -> { cb.setTelegramShown(false); next(); });
    }

    // ---------------------------------------------------------------- 5 password

    private void pagePassword() {
        title(s(PW_TITLE));
        para(s(PW_SUB));
        spacer(16);
        body.addView(switchRow(s(PW_FINGERPRINT), s(PW_BIO_SUB), fingerprint, "Prive.Welcome.Biometrics", c -> fingerprint = c, null), lp(0, 0));
        primary(s(PW_YES), "Prive.Welcome.PasswordYes", v -> { cb.passcodeChoice(true, fingerprint); next(); });
        secondary(s(NOT_NOW), "Prive.Welcome.PasswordNo", v -> { cb.passcodeChoice(false, false); next(); });
    }

    // ---------------------------------------------------------------- 6 panic: what hiding does + guided try

    private void pagePanic() {
        title(s(PN_TITLE));
        para(s(PN_SUB));
        spacer(8);
        // before -> after picture, larger than the other steps
        LinearLayout pic = new LinearLayout(a);
        pic.setGravity(Gravity.CENTER_VERTICAL);
        pic.setContentDescription(s(HIDE_1) + " " + s(HIDE_2));
        View chats = miniChats(false, null);
        pic.addView(chats, new LinearLayout.LayoutParams(0, dp(200), 1f));
        TextView arrow = new TextView(a);
        arrow.setText(rtl() ? "\u2190" : "\u2192");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        arrow.setTypeface(Typeface.DEFAULT_BOLD);
        arrow.setTextColor(gold);
        arrow.setGravity(Gravity.CENTER);
        pic.addView(arrow, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
        View calc = new PrivePanicDemo(a, lang, null, null).miniCalculator();
        pic.addView(calc, new LinearLayout.LayoutParams(0, dp(200), 1f));
        body.addView(pic, lp(4, 8));
        ValueAnimator pulse = ObjectAnimator.ofFloat(arrow, "translationX", 0f, dp(rtl() ? -6 : 6));
        pulse.setDuration(700);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        anims.add(pulse);
        pulse.start();

        TextView h = new TextView(a);
        h.setText(s(HIDE_T));
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(text);
        body.addView(h, lp(8, 2));
        body.addView(numbered(1, s(HIDE_1)), lp(6, 0));
        body.addView(numbered(2, s(HIDE_2)), lp(6, 0));
        body.addView(numbered(3, s(PN_3D_FINGER)), lp(6, 0));

        // mandatory guided try
        LinearLayout tryCard = card();
        tryCard.setTag("Prive.Welcome.TryCard");
        GradientDrawable tg = round(surface, dp(16));
        tg.setStroke(dp(2), gold);
        tryCard.setBackground(tg);
        TextView tt = new TextView(a);
        tt.setText(s(TRY_T));
        tt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        tt.setTextColor(text);
        tryCard.addView(tt);
        TextView ts = new TextView(a);
        ts.setText(triedPanic ? s(TRY_OK) : s(TRY_SUB));
        ts.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        ts.setTextColor(triedPanic ? gold : sub);
        ts.setTag("Prive.Welcome.TryStatus");
        tryCard.addView(ts, lp(4, 10));
        View live = miniChats(true, v -> openDemo());
        tryCard.addView(live, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
        TextView pin = new TextView(a);
        pin.setText(s(PIN_DEMO));
        pin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pin.setTextColor(sub);
        pin.setGravity(Gravity.CENTER);
        tryCard.addView(pin, lp(8, 0));
        body.addView(tryCard, lp(18, 8));

        // t3024u: forgotten PIN -> hold C + biometrics (offered when the PIN is chosen on first use of the hide feature)
        TextView forgot = new TextView(a);
        forgot.setText(s(FORGOT_ANDROID));
        forgot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        forgot.setTextColor(sub);
        forgot.setGravity(Gravity.CENTER);
        forgot.setTag("Prive.Welcome.ForgotPin");
        body.addView(forgot, lp(2, 4));

        if (!triedPanic) {
            TextView req = new TextView(a);
            req.setText(s(TRY_REQ));
            req.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            req.setTextColor(sub);
            req.setGravity(Gravity.CENTER);
            req.setTag("Prive.Welcome.TryRequired");
            bottom.addView(req);
        }
        TextView cont = primary(s(CONTINUE), "Prive.Welcome.PanicContinue", v -> next());
        setEnabled(cont, triedPanic);
    }

    private View numbered(int n, String d) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView num = circle(String.valueOf(n), 13, onGold, gold);
        num.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(num, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView t = new TextView(a);
        t.setText(d);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(text);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMarginStart(dp(12));
        row.addView(t, p);
        return row;
    }

    /** Small chat list with the eye button (live = the eye opens the demo and pulses). Rows are blank bars: no real chats. */
    private View miniChats(boolean live, View.OnClickListener eyeTap) {
        LinearLayout chats = new LinearLayout(a);
        chats.setOrientation(LinearLayout.VERTICAL);
        chats.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable cg = round(live ? surface2 : surface, dp(14));
        cg.setStroke(1, line);
        chats.setBackground(cg);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = new TextView(a);
        h.setText(s(CHATS));
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, live ? 15 : 13);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(text);
        head.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View eye = eyeBadge(onGold, gold); // step6fix: real eye (eye.slash, like the iOS onboarding + the iPhone hide button)
        int es = live ? 40 : 22;
        head.addView(eye, new LinearLayout.LayoutParams(dp(es), dp(es)));
        if (live) {
            eye.setTag("Prive.Welcome.TryPanic");
            eye.setContentDescription(s(TRY_IT));
            eye.setOnClickListener(eyeTap);
            ValueAnimator p1 = ObjectAnimator.ofFloat(eye, "scaleX", 1f, 1.18f);
            ValueAnimator p2 = ObjectAnimator.ofFloat(eye, "scaleY", 1f, 1.18f);
            for (ValueAnimator p : new ValueAnimator[]{p1, p2}) {
                p.setDuration(650);
                p.setRepeatMode(ValueAnimator.REVERSE);
                p.setRepeatCount(ValueAnimator.INFINITE);
                anims.add(p);
                p.start();
            }
        }
        chats.addView(head);
        for (int i = 0; i < (live ? 3 : 4); i++) {
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(a);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(live ? surface : surface2);
            dot.setBackground(dg);
            r.addView(dot, new LinearLayout.LayoutParams(dp(live ? 26 : 18), dp(live ? 26 : 18)));
            View bar = new View(a);
            bar.setBackground(round(live ? surface : surface2, dp(3)));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(7), 1f);
            bp.setMarginStart(dp(8));
            r.addView(bar, bp);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.topMargin = dp(live ? 12 : 12);
            chats.addView(r, rp);
        }
        return chats;
    }

    private void openDemo() {
        PrivePanicDemo demo = new PrivePanicDemo(a, lang, () -> {
            // came back with the demo PIN: the guided try is complete
            View v = root.findViewWithTag("panicDemo");
            if (v != null) root.removeView(v);
            triedPanic = true;
            redraw();
        }, () -> {
            View v = root.findViewWithTag("panicDemo");
            if (v != null) root.removeView(v);
        });
        View dv = demo.view();
        dv.setTag("panicDemo");
        root.addView(dv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dv.setAlpha(0f);
        dv.animate().alpha(1f).setDuration(90).start(); // "instantly"
    }

    // ---------------------------------------------------------------- 7 triggers (animated)

    private void pageTriggers() {
        title(s(TR_TITLE));
        para(s(TR_SUB));
        spacer(8);
        body.addView(switchRow(s(TR_HEADER), s(TR_HEADER_D), trHeader, "Prive.Welcome.TrHeader", c -> trHeader = c, animIcon(0)), lp(6, 0));
        body.addView(switchRow(s(TR_SHAKE), s(TR_OPEN_D), trShake, "Prive.Welcome.TrShake", c -> trShake = c, animIcon(1)), lp(10, 0));
        body.addView(switchRow(s(TR_FLIP), s(TR_OPEN_D), trFlip, "Prive.Welcome.TrFlip", c -> trFlip = c, animIcon(2)), lp(10, 0));
        // triggers286: "Quick Settings tile" removed (Mark CHANGE OF PLAN 08:3x); shake + flip stay. panicTile key kept, always written false.
        primary(s(CONTINUE), "Prive.Welcome.TriggersContinue", v -> { cb.panicTriggers(trHeader, trShake, trFlip, trTile); next(); });
    }

    /** 0 = eye button tap (pulse), 1 = shake (wobble), 2 = flip face-down (rotateX), 3 = quick settings tile (slide down). */
    private View animIcon(int kind) {
        FrameLayout box = new FrameLayout(a);
        box.setBackground(round(surface2, dp(12)));
        box.setClipChildren(true);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (kind == 0) {
            View eye = eyeBadge(onGold, gold); // step6fix: real eye
            box.addView(eye, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
            ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(1400);
            va.addUpdateListener(an -> {
                float f = (float) an.getAnimatedValue();
                float sc = f < 0.15f ? 1f - f : (f < 0.3f ? 0.85f + (f - 0.15f) : 1f);
                eye.setScaleX(sc); eye.setScaleY(sc);
            });
            loop(va);
        } else {
            View phone = new View(a);
            GradientDrawable pg = round(gold, dp(5));
            phone.setBackground(pg);
            FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(18), dp(32), Gravity.CENTER);
            box.addView(phone, pp);
            if (kind == 1) {
                ValueAnimator va = ObjectAnimator.ofFloat(phone, "rotation", 0f, -18f, 18f, -18f, 18f, 0f, 0f, 0f);
                va.setDuration(1400);
                loop(va);
            } else if (kind == 2) {
                phone.setCameraDistance(dp(800));
                ValueAnimator va = ObjectAnimator.ofFloat(phone, "rotationX", 0f, 0f, 180f, 180f, 0f);
                va.setDuration(2400);
                va.setInterpolator(new AccelerateDecelerateInterpolator());
                loop(va);
            } else {
                View shade = new View(a);
                shade.setBackground(round(onGold, dp(2)));
                FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(12), dp(6), Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                sp.topMargin = dp(14);
                box.addView(shade, sp);
                ValueAnimator va = ObjectAnimator.ofFloat(shade, "translationY", -dp(10), dp(4), dp(4));
                va.setDuration(1600);
                loop(va);
            }
        }
        return box;
    }

    // ---------------------------------------------------------------- 8 discreet notifications (before / after)

    private void pageDiscreet() {
        title(s(DN_TITLE));
        para(s(DN_SUB));
        spacer(8);
        body.addView(lockPreview(false), lp(6, 0));
        body.addView(lockPreview(true), lp(12, 0));
        spacer(8);
        body.addView(switchRow(s(DN_TITLE), s(DN_TOGGLE_D), discreet, "Prive.Welcome.Discreet", c -> discreet = c, null), lp(10, 0));
        primary(s(CONTINUE), "Prive.Welcome.DiscreetContinue", v -> { cb.discreetNotifications(discreet); next(); });
    }

    /** Lock-screen style card: before = name + text (struck through), after = "Prive+ / New message". */
    private View lockPreview(boolean after) {
        LinearLayout c = card();
        TextView label = new TextView(a);
        label.setText((after ? s(DN_AFTER) : s(DN_BEFORE)) + " \u00b7 " + (after ? s(DN_DISCREET) : s(DN_NORMAL)));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(after ? gold : sub);
        c.addView(label);
        LinearLayout lock = new LinearLayout(a);
        lock.setOrientation(LinearLayout.VERTICAL);
        lock.setPadding(dp(12), dp(10), dp(12), dp(12));
        lock.setBackground(round(dark ? 0xFF0B0708 : 0xFFEFE8E9, dp(12)));
        TextView ls = new TextView(a);
        ls.setText(s(DN_LOCK) + "   09:41");
        ls.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        ls.setTextColor(sub);
        lock.addView(ls);
        LinearLayout n = new LinearLayout(a);
        n.setGravity(Gravity.CENTER_VERTICAL);
        n.setPadding(dp(10), dp(8), dp(10), dp(8));
        n.setBackground(round(surface, dp(10)));
        TextView ic = circle("P+", 9, onGold, gold);
        n.addView(ic, new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(a);
        t1.setText(after ? "Prive+" : s(DN_SAMPLE_NAME));
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        t1.setTextColor(text);
        TextView t2 = new TextView(a);
        t2.setText(after ? s(DN_NEW) : s(DN_SAMPLE_TEXT));
        t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t2.setTextColor(sub);
        if (!after) {
            t1.setPaintFlags(t1.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            t2.setPaintFlags(t2.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        }
        col.addView(t1);
        col.addView(t2);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cp.setMarginStart(dp(10));
        n.addView(col, cp);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(6);
        lock.addView(n, np);
        c.addView(lock, lp(8, 0));
        if (after) {
            n.setAlpha(0f);
            n.setTranslationY(-dp(10));
            ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(2600);
            va.addUpdateListener(an -> {
                float f = (float) an.getAnimatedValue();
                float k = f < 0.25f ? f / 0.25f : (f > 0.85f ? (1f - f) / 0.15f : 1f);
                n.setAlpha(k);
                n.setTranslationY(-dp(10) * (1f - Math.min(1f, f / 0.25f)));
            });
            loop(va);
        }
        return c;
    }

    // ---------------------------------------------------------------- 9 look

    private void pageLook() {
        title(s(LOOK_TITLE));
        para(s(LOOK_SUB));
        spacer(12);
        LinearLayout row = new LinearLayout(a);
        for (int i = 0; i < 2; i++) {
            final boolean cardDark = i == 1;
            LinearLayout c = new LinearLayout(a);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.CENTER_HORIZONTAL);
            c.setPadding(dp(10), dp(10), dp(10), dp(10));
            GradientDrawable g = round(surface, dp(16));
            g.setStroke(dp(cardDark == dark ? 3 : 1), cardDark == dark ? gold : line);
            c.setBackground(g);
            c.setTag(cardDark ? "Prive.Welcome.Night" : "Prive.Welcome.Day");
            c.setContentDescription((cardDark ? s(NIGHT) : s(DAY)) + (cardDark == dark ? ", selected" : ""));
            LinearLayout mock = new LinearLayout(a);
            mock.setOrientation(LinearLayout.VERTICAL);
            mock.setPadding(dp(8), dp(8), dp(8), dp(8));
            mock.setBackground(round(cardDark ? 0xFF110C0D : 0xFFF8F4F4, dp(10)));
            for (int k = 0; k < 4; k++) {
                View b = new View(a);
                b.setBackground(round(k == 0 ? (cardDark ? 0xFFFF7A8A : 0xFFC4193A) : (cardDark ? 0xFF2A1F22 : 0xFFFFFFFF), dp(3)));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(k == 0 ? dp(40) : ViewGroup.LayoutParams.MATCH_PARENT, dp(k == 0 ? 8 : 14));
                bp.topMargin = dp(6);
                mock.addView(b, bp);
            }
            c.addView(mock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));
            TextView t = new TextView(a);
            t.setText(cardDark ? s(NIGHT) : s(DAY));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(text);
            t.setPadding(0, dp(8), 0, 0);
            c.addView(t);
            c.setOnClickListener(v -> {
                if (dark == cardDark) return;
                dark = cardDark;
                cb.theme(dark);
                redraw();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i == 0) p.setMarginEnd(dp(8)); else p.setMarginStart(dp(8));
            row.addView(c, p);
        }
        body.addView(row, lp(0, 0));
        primary(s(CONTINUE), "Prive.Welcome.LookContinue", v -> { cb.theme(dark); next(); });
    }

    // ---------------------------------------------------------------- 10 website

    private void pageWebsite() {
        title(s(WEB_TITLE));
        para(s(WEB_SUB));
        if (!cb.isSignedIn()) para(s(WEB_AFTER));
        primary(s(CONNECT), "Prive.Welcome.Connect", v -> { cb.connectWebsite(true); next(); });
        secondary(s(NOT_NOW), "Prive.Welcome.ConnectNo", v -> { cb.connectWebsite(false); next(); });
    }

    // ---------------------------------------------------------------- 11 permissions

    private void pagePerms() {
        title(s(PERM_TITLE));
        para(s(PERM_SUB));
        spacer(12);
        body.addView(permRow("\uD83D\uDD14", s(PERM_N), s(PERM_N_D)), lp(0, 0));
        body.addView(permRow("\uD83D\uDC64", s(PERM_C), s(PERM_C_D)), lp(10, 0));
        para(s(PERM_FOOT));
        primary(s(CONTINUE), "Prive.Welcome.PermsContinue", v -> {
            setEnabled((TextView) v, false);
            cb.permissions(true, this::next);
        });
        secondary(s(NOT_NOW), "Prive.Welcome.PermsNo", v -> { cb.permissions(false, null); next(); });
    }

    private View permRow(String glyph, String t, String d) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(round(surface, dp(14)));
        TextView ic = circle(glyph, 18, text, surface2);
        row.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tt = new TextView(a);
        tt.setText(t);
        tt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        tt.setTextColor(text);
        TextView dd = new TextView(a);
        dd.setText(d);
        dd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dd.setTextColor(sub);
        col.addView(tt);
        col.addView(dd);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMarginStart(dp(12));
        row.addView(col, p);
        return row;
    }

    // ---------------------------------------------------------------- 12 done

    private void pageDone() {
        spacer(40);
        TextView ok = circle("\u2713", 40, onGold, gold);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(24);
        body.addView(ok, lp);
        title(s(DONE_TITLE)).setGravity(Gravity.CENTER);
        para(s(DONE_SUB)).setGravity(Gravity.CENTER);
        primary(s(START_CHATTING), "Prive.Welcome.Done", v -> {
            dialog.dismiss();
            cb.finished();
        });
    }
}
