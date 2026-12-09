/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t2883u / t3004u: guided "Try it now" demo of the panic cover for the welcome flow. The real panic feature is not built yet;
 * this only shows the neutral calculator. Example PIN 1234, typed alone, comes back; no "=" needed (t3024u). Graphite keys, blue-grey operators
 * (deliberately not the app colours and not a copy of any phone maker's calculator). Plain Android framework only.
 */
package org.telegram.prive;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PrivePanicDemo {
    static final int BG = 0xFF22242C, KEY = 0xFF3A3E4A, OP = 0xFF4E5882, EQ = 0xFF808EE2, FG = 0xFFF2F4F8, HINT = 0xFFC8CCD8; // t3029u: shared with the real cover (PriveHideCalculator)
    static final String EXAMPLE_PIN = "1234"; // t3024u: onboarding demo only
    private static final String[][] ROWS = {{"C", "(", ")", "/"}, {"7", "8", "9", "x"}, {"4", "5", "6", "-"}, {"1", "2", "3", "+"}, {"0", ".", "DEL", "="}};

    private final Activity a;
    private final Runnable onExit, onUnlocked;
    private final String lang;
    private TextView display;
    private String entry = "";
    private Double acc;
    private String op;

    /** onUnlocked = came back with the demo PIN (the guided try is complete); onExit = "Exit demo" (does not count). */
    PrivePanicDemo(Activity a, String lang, Runnable onUnlocked, Runnable onExit) { this.a = a; this.lang = lang; this.onUnlocked = onUnlocked; this.onExit = onExit; }

    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

    private GradientDrawable round(int c, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(r); return g; }

    /** Small static picture for the panic step. */
    View miniCalculator() {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable g = round(BG, dp(14));
        g.setStroke(1, 0xFF5A5E6C);
        col.setBackground(g);
        col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView d = new TextView(a);
        d.setText("2580");
        d.setTextColor(FG);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        d.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        col.addView(d, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.3f));
        grid(col, true);
        return col;
    }

    /** Full-screen demo. */
    View view() {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG);
        col.setClickable(true);
        col.setPadding(dp(16), dp(8), dp(16), dp(8));
        TextView hint = new TextView(a);
        hint.setText(PriveWelcomeStrings.get(PriveWelcomeStrings.DEMO_HINT, lang));
        hint.setTag("Prive.PanicDemo.Hint");
        hint.setTextColor(HINT);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hint.setGravity(Gravity.CENTER);
        col.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));
        display = new TextView(a);
        display.setTag("Prive.PanicDemo.Display");
        display.setText("0");
        display.setTextColor(FG);
        display.setTextSize(TypedValue.COMPLEX_UNIT_SP, 60);
        display.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        display.setGravity(Gravity.END | Gravity.BOTTOM);
        display.setSingleLine(true);
        col.addView(display, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.2f));
        grid(col, false);
        TextView exit = new TextView(a);
        exit.setText(PriveWelcomeStrings.get(PriveWelcomeStrings.DEMO_EXIT, lang));
        exit.setTag("Prive.PanicDemo.Exit");
        exit.setTextColor(HINT);
        exit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        exit.setGravity(Gravity.CENTER);
        exit.setOnClickListener(v -> { if (onExit != null) onExit.run(); });
        col.addView(exit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return col;
    }

    private void grid(LinearLayout col, boolean mini) {
        int gap = mini ? dp(2) : dp(6);
        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (String[] r : ROWS) {
            LinearLayout row = new LinearLayout(a);
            for (String k : r) {
                TextView b = new TextView(a);
                b.setText(k);
                b.setTextColor(FG);
                b.setGravity(Gravity.CENTER);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, mini ? ("DEL".equals(k) ? 6 : 9) : ("DEL".equals(k) ? 18 : 28));
                if ("=".equals(k)) b.setTypeface(Typeface.DEFAULT_BOLD);
                boolean isOp = "C".equals(k) || "/".equals(k) || "x".equals(k) || "-".equals(k) || "+".equals(k) || "DEL".equals(k);
                b.setBackground(round("=".equals(k) ? EQ : isOp ? OP : KEY, mini ? dp(4) : dp(16)));
                if (!mini) { b.setTag("Prive.PanicDemo.Key." + k); b.setOnClickListener(v -> key(k)); }
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                p.setMargins(gap, gap, gap, gap);
                row.addView(b, p);
            }
            grid.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        col.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, mini ? 4f : 3.6f));
    }

    private static double val(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return 0; } }

    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "Error";
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        return String.format(java.util.Locale.US, "%.8g", v);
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
            case "C": entry = ""; acc = null; op = null; display.setText("0"); break;
            case "DEL": if (!entry.isEmpty()) entry = entry.substring(0, entry.length() - 1); display.setText(entry.isEmpty() ? "0" : entry); break;
            case "+": case "-": case "x": case "/": {
                double cur = val(entry);
                if (acc != null && op != null && !entry.isEmpty()) acc = apply(acc, op, cur);
                else if (acc == null || !entry.isEmpty()) acc = cur;
                op = k; entry = ""; display.setText(fmt(acc)); break;
            }
            case "=": // plain calculator "=" (the PIN unlock happens as soon as the PIN is typed)
                if (acc != null && op != null) { display.setText(fmt(apply(acc, op, val(entry)))); entry = ""; acc = null; op = null; }
                break;
            case "(": case ")": break; // shown for the look only
            default:
                if (".".equals(k) && entry.contains(".")) return;
                if (entry.length() < 15) entry += k;
                display.setText(entry);
                // t3024u: typing the example PIN 1234 alone brings the chats back (no "=" needed)
                if (acc == null && op == null && EXAMPLE_PIN.equals(entry)) {
                    entry = "";
                    if (onUnlocked != null) onUnlocked.run(); else if (onExit != null) onExit.run();
                }
        }
    }
}
