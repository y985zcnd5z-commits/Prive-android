/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3029u: the cover shown while Prive+ is hidden: a plain working calculator (same neutral look as the welcome-flow demo, PrivePanicDemo),
 * no hint and no app name. Typing the PIN (digits in a row, no "=") unlocks; long-press C = fingerprint / face unlock when enabled.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PriveHideCalculator {
    private static final String[][] ROWS = {{"C", "(", ")", "/"}, {"7", "8", "9", "x"}, {"4", "5", "6", "-"}, {"1", "2", "3", "+"}, {"0", ".", "DEL", "="}};

    final FrameLayout root;
    Object backCallback;
    private final Activity a;
    private final TextView display;
    private String entry = "", digits = "";
    private Double acc;
    private String op;
    private int savedSystemUi = -1, savedStatusColor, savedNavColor;

    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

    private static GradientDrawable round(int c, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(r); return g; }

    @SuppressLint("ClickableViewAccessibility")
    PriveHideCalculator(Activity a) {
        this.a = a;
        root = new FrameLayout(a);
        root.setTag(PriveHideMode.COVER_TAG);
        root.setContentDescription("Calculator");
        root.setBackgroundColor(PrivePanicDemo.BG);
        root.setClickable(true);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= 26) root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(8));
        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            col.setPadding(dp(16), dp(8) + insets.getSystemWindowInsetTop(), dp(16), dp(8) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        display = new TextView(a);
        display.setTag("Prive.Hide.Display");
        display.setText("0");
        display.setTextColor(PrivePanicDemo.FG);
        display.setTextSize(TypedValue.COMPLEX_UNIT_SP, 60);
        display.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        display.setGravity(Gravity.END | Gravity.BOTTOM);
        display.setSingleLine(true);
        col.addView(display, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.2f));
        int gap = dp(6);
        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (String[] r : ROWS) {
            LinearLayout row = new LinearLayout(a);
            for (String k : r) {
                TextView b = new TextView(a);
                b.setText(k);
                b.setTextColor(PrivePanicDemo.FG);
                b.setGravity(Gravity.CENTER);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, "DEL".equals(k) ? 18 : 28);
                if ("=".equals(k)) b.setTypeface(Typeface.DEFAULT_BOLD);
                boolean isOp = "C".equals(k) || "/".equals(k) || "x".equals(k) || "-".equals(k) || "+".equals(k) || "DEL".equals(k);
                b.setBackground(round("=".equals(k) ? PrivePanicDemo.EQ : isOp ? PrivePanicDemo.OP : PrivePanicDemo.KEY, dp(16)));
                b.setTag("Prive.Hide.Key." + k);
                b.setOnClickListener(v -> key(k));
                if ("C".equals(k)) b.setOnLongClickListener(v -> { forgot(); return true; });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                p.setMargins(gap, gap, gap, gap);
                row.addView(b, p);
            }
            grid.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        col.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3.6f));
    }

    /** Light status / navigation bar icons on the dark calculator while it is shown. */
    @SuppressWarnings("deprecation")
    void onAttached(Window w) {
        if (w == null) return;
        View d = w.getDecorView();
        savedSystemUi = d.getSystemUiVisibility();
        int flags = savedSystemUi;
        if (Build.VERSION.SDK_INT >= 23) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(flags);
        savedStatusColor = w.getStatusBarColor();
        savedNavColor = w.getNavigationBarColor();
        w.setNavigationBarColor(PrivePanicDemo.BG);
        root.requestApplyInsets();
    }

    @SuppressWarnings("deprecation")
    void onDetached(Window w) {
        if (w == null || savedSystemUi == -1) return;
        w.getDecorView().setSystemUiVisibility(savedSystemUi);
        w.setStatusBarColor(savedStatusColor);
        w.setNavigationBarColor(savedNavColor);
    }

    private void forgot() {
        // forgot PIN: biometrics when enabled; otherwise nothing visible (it stays a plain calculator)
        if (!PriveHideMode.biometricsEnabled()) return;
        PriveHideMode.authenticate(a, ok -> {
            if (ok) { PriveDebugLog.log("hidemode: biometric unlock"); PriveHideMode.unlock(a, true); }
        });
    }

    private static double val(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return 0; } }

    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "Error";
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        // t3029u: 10 significant digits, no trailing zeros (9/4 = 2.25, like iOS)
        java.math.BigDecimal d = new java.math.BigDecimal(v).round(new java.math.MathContext(10)).stripTrailingZeros();
        if (Math.abs(v) >= 1e15 || (v != 0 && Math.abs(v) < 1e-9)) return String.format(java.util.Locale.US, "%.6e", v);
        return d.toPlainString();
    }

    private static double apply(double x, String o, double y) {
        switch (o) {
            case "+": return x + y;
            case "-": return x - y;
            case "x": return x * y;
            case "/": return y == 0 ? Double.NaN : x / y;
            default: return y;
        }
    }

    private void key(String k) {
        switch (k) {
            case "C": entry = ""; digits = ""; acc = null; op = null; display.setText("0"); break;
            case "DEL":
                if (!entry.isEmpty()) entry = entry.substring(0, entry.length() - 1);
                if (!digits.isEmpty()) digits = digits.substring(0, digits.length() - 1);
                display.setText(entry.isEmpty() ? "0" : entry);
                break;
            case "+": case "-": case "x": case "/": {
                digits = "";
                double cur = val(entry);
                if (acc != null && op != null && !entry.isEmpty()) acc = apply(acc, op, cur);
                else if (acc == null || !entry.isEmpty()) acc = cur;
                op = k; entry = ""; display.setText(fmt(acc)); break;
            }
            case "=": // a normal calculator key
                digits = "";
                if (acc != null && op != null) { display.setText(fmt(apply(acc, op, val(entry)))); entry = ""; acc = null; op = null; }
                break;
            case "(": case ")": break; // shown for the look only
            default:
                if (".".equals(k)) {
                    if (entry.contains(".")) return;
                    digits = "";
                } else {
                    digits = digits + k;
                    if (digits.length() > 6) digits = digits.substring(digits.length() - 6);
                }
                if (entry.length() < 15) entry += k;
                display.setText(entry);
                // as soon as the digits typed in a row end with the PIN, the app comes back (no "=")
                if (!".".equals(k) && PriveHideMode.digitsEndWithPin(digits)) {
                    entry = ""; digits = ""; acc = null; op = null; display.setText("0");
                    PriveHideMode.unlock(a, false);
                }
        }
    }
}
