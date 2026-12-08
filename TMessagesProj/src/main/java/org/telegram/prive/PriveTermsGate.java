/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * 18+ terms step before phone entry (port of PriveTermsGate.swift, web UGC 1.2 wording):
 * two ticks ("I am 18 or older", "I agree to the Terms of Use and Privacy Policy"), both needed to continue.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class PriveTermsGate {
    private PriveTermsGate() {}

    public static final String CURRENT_VERSION = "1.2";
    private static final String KEY = "PriveTermsAcceptedVersion";

    public static boolean accepted() {
        return CURRENT_VERSION.equals(ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).getString(KEY, null));
    }

    private static void setAccepted() {
        ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).edit().putString(KEY, CURRENT_VERSION).apply();
    }

    /** Runs {@code onContinue} right away if already accepted, else after the user accepts. {@code onCancel} on "Not now". */
    public static void run(Activity activity, Runnable onContinue, Runnable onCancel) {
        if (accepted() || activity == null) { onContinue.run(); return; }
        final boolean dark = PriveBrand.isDark();
        final int bg = dark ? 0xFF0A0B12 : 0xFFFFFFFF;
        final int fg = dark ? 0xFFF3EDE2 : 0xFF0A0B12;
        final int muted = dark ? 0xFFA89F90 : 0xFF5B6475;
        final int gold = PriveBrand.gold();

        Dialog d = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(bg);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(48), dp(24), dp(24));
        scroll.addView(col, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView badge = new TextView(activity);
        badge.setText("18+");
        badge.setTypeface(AndroidUtilities.bold());
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        badge.setTextColor(PriveBrand.GOLD_TEXT);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable bb = new GradientDrawable();
        bb.setShape(GradientDrawable.OVAL);
        bb.setColor(gold);
        badge.setBackground(bb);
        col.addView(badge, LayoutHelper.createLinear(72, 72, Gravity.CENTER_HORIZONTAL));

        TextView title = new TextView(activity);
        title.setText("Before you continue");
        title.setTypeface(AndroidUtilities.bold());
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        title.setTextColor(fg);
        title.setGravity(Gravity.CENTER);
        col.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 20, 0, 0));

        TextView sub = new TextView(activity);
        sub.setText("By continuing you agree to the Terms of Use and Privacy Policy.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        sub.setTextColor(muted);
        sub.setGravity(Gravity.CENTER);
        col.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        LinearLayout links = new LinearLayout(activity);
        links.setGravity(Gravity.CENTER);
        links.addView(link(activity, "Terms of Use", "https://priveconnect.com/terms", gold));
        View sp = new View(activity);
        links.addView(sp, new LinearLayout.LayoutParams(dp(24), 1));
        links.addView(link(activity, "Privacy Policy", "https://priveconnect.com/privacy", gold));
        col.addView(links, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));

        TextView note = new TextView(activity);
        SpannableStringBuilder sb = new SpannableStringBuilder("Prive+ is for adults (18+) and has ");
        int s0 = sb.length();
        sb.append("zero tolerance for objectionable content and abusive users");
        sb.setSpan(new StyleSpan(Typeface.BOLD), s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(". We act on every report within 24 hours: we remove the objectionable content and ban the user who posted it from Prive+. To report or block, press and hold a message, or tap the chat's name, then More (\u22EE).");
        note.setText(sb);
        note.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        note.setTextColor(fg);
        note.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable nb = new GradientDrawable();
        nb.setCornerRadius(dp(14));
        nb.setColor(dark ? 0xFF15161F : 0xFFF4F1EA);
        nb.setStroke(1, (gold & 0x00FFFFFF) | 0x55000000);
        note.setBackground(nb);
        col.addView(note, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 22, 0, 0));

        final boolean[] ticks = new boolean[2];
        TextView cont = new TextView(activity);
        Runnable upd = () -> { boolean ok = ticks[0] && ticks[1]; cont.setEnabled(ok); cont.setAlpha(ok ? 1f : 0.45f); };
        col.addView(check(activity, "I am 18 or older", fg, gold, v -> { ticks[0] = v; upd.run(); }), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 0, 18, 0, 0));
        col.addView(check(activity, "I agree to the Terms of Use and Privacy Policy", fg, gold, v -> { ticks[1] = v; upd.run(); }), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 0, 4, 0, 0));

        cont.setText("Continue");
        cont.setTypeface(AndroidUtilities.bold());
        cont.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        cont.setTextColor(PriveBrand.GOLD_TEXT);
        cont.setGravity(Gravity.CENTER);
        GradientDrawable cb = new GradientDrawable();
        cb.setCornerRadius(dp(12));
        cb.setColor(gold);
        cont.setBackground(cb);
        upd.run();
        cont.setOnClickListener(v -> { if (!(ticks[0] && ticks[1])) return; setAccepted(); d.dismiss(); onContinue.run(); });
        col.addView(cont, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50, 0, 22, 0, 0));

        TextView back = new TextView(activity);
        back.setText("Not now");
        back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        back.setTextColor(muted);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> d.dismiss());
        col.addView(back, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 6, 0, 0));

        d.setOnDismissListener(x -> { if (!accepted() && onCancel != null) onCancel.run(); });
        // Android 15/16 edge-to-edge: keep the content out from under the status and navigation bars
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {
            android.graphics.Insets bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
        d.setContentView(scroll);
        Window w = d.getWindow();
        if (w != null) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
            w.getDecorView().setBackgroundColor(bg);
            w.setStatusBarColor(bg);
            w.setNavigationBarColor(bg);
            androidx.core.view.WindowInsetsControllerCompat c = new androidx.core.view.WindowInsetsControllerCompat(w, w.getDecorView());
            c.setAppearanceLightStatusBars(!dark);
            c.setAppearanceLightNavigationBars(!dark);
        }
        d.show();
    }

    private interface OnTick { void onTick(boolean checked); }

    private static View check(Context ctx, String text, int fg, int gold, OnTick cb) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView box = new TextView(ctx);
        box.setGravity(Gravity.CENTER);
        box.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        box.setTypeface(AndroidUtilities.bold());
        GradientDrawable off = new GradientDrawable();
        off.setCornerRadius(dp(6));
        off.setStroke(dp(2), gold);
        box.setBackground(off);
        row.addView(box, LayoutHelper.createLinear(26, 26));
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        t.setTextColor(fg);
        row.addView(t, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 14, 0, 0, 0));
        final boolean[] on = new boolean[1];
        row.setContentDescription(text);
        row.setOnClickListener(v -> {
            on[0] = !on[0];
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(6));
            if (on[0]) { g.setColor(gold); box.setText("\u2713"); box.setTextColor(PriveBrand.GOLD_TEXT); } else { g.setStroke(dp(2), gold); box.setText(""); }
            box.setBackground(g);
            cb.onTick(on[0]);
        });
        return row;
    }

    private static View link(Activity a, String text, String url, int gold) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        t.setTextColor(gold);
        t.setTypeface(AndroidUtilities.bold());
        t.setOnClickListener(v -> { try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignore) {} });
        return t;
    }
}
