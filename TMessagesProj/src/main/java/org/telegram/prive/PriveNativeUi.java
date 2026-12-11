/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0): shared look for the native Prive+ screens (invite consent, Connect your website, website screens):
 * fan palette — night #110C0D with gold #FF7A8A, day cream #F8F4F4 with gold #C4193A; pink #FF5CAA for creator / team
 * screens. Grouped cards, rows, chips, badges, buttons, toasts and a small image loader. No highlight capsule.
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class PriveNativeUi {
    private PriveNativeUi() {}

    public static boolean dark() { return PriveBrand.isDark(); }
    public static int bg() { return dark() ? PriveBrand.FAN_DARK : 0xFFF8F4F4; }
    public static int bar() { return dark() ? PriveBrand.FAN_DARK : 0xFFF8F4F4; }
    public static int card() { return dark() ? 0xFF2A1F22 : 0xFFFFFFFF; }
    public static int text() { return dark() ? 0xFFF8F2F3 : 0xFF110C0D; }
    public static int secondary() { return dark() ? 0x99F8F2F3 : 0x99110C0D; }
    public static int divider() { return dark() ? 0x1FF8F2F3 : 0x14110C0D; }
    public static int pill() { return dark() ? 0x24F8F2F3 : 0x12110C0D; }
    public static int gold() { return PriveBrand.gold(); }
    public static final int PINK = PriveBrand.PINK;
    /** Ink on a pink / gold fill. */
    public static final int INK = 0xFF110C0D;

    /** "team" and "creator" screens use the creator pink; "fan" screens the gold. */
    public static int accent(String audience) { return "fan".equals(audience) ? gold() : PINK; }

    /** Named tag colours: gold, red, green, pink/vip/accent, blue, grey (default). */
    public static int tagColor(String name, int accent) {
        if (name == null) return secondary();
        switch (name) {
            case "gold": case "warn": return gold();
            case "red": case "bad": return dark() ? 0xFFFF6B6B : 0xFFC72424;
            case "green": case "good": return dark() ? 0xFF73D98C : 0xFF1A8038;
            case "pink": case "vip": case "accent": return accent;
            case "blue": return dark() ? 0xFF80B8FF : 0xFF1A59BF;
            default: return secondary();
        }
    }

    public static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    public static android.graphics.drawable.Drawable pressable(int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(dark() ? 0x22FFFFFF : 0x15000000), round(color, radiusDp), round(0xFFFFFFFF, radiusDp));
    }

    public static TextView label(Context c, CharSequence s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(AndroidUtilities.bold());
        return t;
    }

    /** Small grey section title above a card. */
    public static TextView header(Context c, String s) {
        TextView t = label(c, s, 14, secondary(), false);
        t.setPadding(dp(32), dp(18), dp(32), dp(6));
        return t;
    }

    public static TextView footer(Context c, String s) {
        TextView t = label(c, s, 12.5f, secondary(), false);
        t.setPadding(dp(32), dp(6), dp(32), dp(4));
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    /** A rounded card that holds rows (dividers between them are added by addRow). */
    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(card(), 12));
        l.setClipToOutline(true);
        return l;
    }

    public static LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = lp.rightMargin = dp(16);
        return lp;
    }

    public static void addRow(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View d = new View(card.getContext());
            d.setBackgroundColor(divider());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
            lp.leftMargin = dp(16);
            card.addView(d, lp);
        }
        card.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** A row: optional leading view, title, optional subtitle (and tags line), optional trailing view; chevron when tappable. */
    public static LinearLayout row(Context c, View leading, CharSequence title, CharSequence subtitle, CharSequence tags, View trailing, View.OnClickListener click, boolean chevron) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(48));
        r.setPadding(dp(16), dp(10), dp(12), dp(10));
        if (leading != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
            lp.rightMargin = dp(14);
            r.addView(leading, lp);
        }
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        if (title != null) {
            TextView t = label(c, title, 16, text(), false);
            t.setTag("title");
            texts.addView(t);
        }
        if (!TextUtils.isEmpty(subtitle)) {
            TextView s = label(c, subtitle, 13, secondary(), false);
            s.setPadding(0, dp(1), 0, 0);
            texts.addView(s);
        }
        if (!TextUtils.isEmpty(tags)) {
            TextView s = label(c, tags, 12, secondary(), false);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (trailing != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(8);
            r.addView(trailing, lp);
        }
        if (chevron) {
            TextView ch = label(c, "\u203A", 24, secondary(), false);
            ch.setPadding(dp(8), 0, dp(4), dp(3));
            r.addView(ch);
        }
        if (click != null) {
            r.setOnClickListener(click);
            r.setBackground(pressable(0, 0));
        }
        return r;
    }

    /** Value cell: label left, value right (grey). */
    public static LinearLayout valueRow(Context c, String label, String value, View.OnClickListener click) {
        TextView v = label(c, value == null ? "" : value, 15, secondary(), false);
        v.setMaxLines(2);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setGravity(Gravity.END);
        v.setMaxWidth(dp(190));
        return row(c, null, label, null, null, v, click, click != null);
    }

    public static TextView badge(Context c, int n, int accent) {
        if (n <= 0) return null;
        TextView b = label(c, n > 99 ? "99+" : String.valueOf(n), 13, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(24));
        b.setPadding(dp(7), dp(2), dp(7), dp(2));
        b.setBackground(round(accent, 12));
        return b;
    }

    /** Tags as one line: coloured dots before short labels. */
    public static CharSequence tags(java.util.List<Object[]> tags) {
        if (tags.isEmpty()) return null;
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) sb.append("   ");
            int start = sb.length();
            sb.append("\u25CF ").append((String) tags.get(i)[0]);
            sb.setSpan(new android.text.style.ForegroundColorSpan((Integer) tags.get(i)[1]), start, sb.length(), 0);
            sb.setSpan(new android.text.style.RelativeSizeSpan(0.75f), start, start + 1, 0);
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), start + 2, sb.length(), 0);
        }
        return sb;
    }

    public static TextView primaryButton(Context c, String s, int accent, View.OnClickListener l) {
        TextView b = label(c, s, 17, dark() || accent == PINK ? INK : 0xFFFFFFFF, true); // day: white on the deep gold
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(50));
        b.setBackground(pressable(accent, 12));
        b.setOnClickListener(l);
        return b;
    }

    public static TextView secondaryButton(Context c, String s, View.OnClickListener l) {
        TextView b = label(c, s, 17, text(), false);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(50));
        b.setBackground(pressable(card(), 12));
        b.setOnClickListener(l);
        return b;
    }

    /** Text action inside a card (accent colour, bold). */
    public static LinearLayout actionRow(Context c, String s, int accent, boolean enabled, View.OnClickListener l) {
        LinearLayout r = row(c, null, s, null, null, null, enabled ? l : null, false);
        TextView t = r.findViewWithTag("title");
        if (t != null) { t.setTextColor(enabled ? accent : secondary()); t.setTypeface(AndroidUtilities.bold()); }
        return r;
    }

    public static TextView chip(Context c, String s, boolean selected, int accent, View.OnClickListener l) {
        TextView b = label(c, s, 14, selected ? INK : text(), selected);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setBackground(pressable(selected ? accent : pill(), 16));
        b.setOnClickListener(l);
        return b;
    }

    public static void toast(Activity a, String s) {
        if (a == null || a.isFinishing() || s == null) return;
        Toast.makeText(a, s, Toast.LENGTH_SHORT).show();
    }

    /** Leading icon for a hub tile: manifest icon names (SF Symbols) mapped to app icons by keyword. */
    public static ImageView icon(Context c, String name, int tint) {
        int res = R.drawable.msg_media;
        String n = name == null ? "" : name;
        if (n.contains("ellipsis")) res = R.drawable.ic_ab_other;
        else if (n.contains("video")) res = R.drawable.msg_videocall;
        else if (n.contains("question") || n.contains("help")) res = R.drawable.msg_help;
        else if (n.contains("person.2") || n.contains("group")) res = R.drawable.msg_groups;
        else if (n.contains("photo")) res = R.drawable.msg_gallery;
        else if (n.contains("creditcard") || n.contains("dollar")) res = R.drawable.msg_payment_card;
        else if (n.contains("person")) res = R.drawable.msg_contacts;
        else if (n.contains("gift")) res = R.drawable.msg_gift_premium;
        else if (n.contains("bubble") || n.contains("message")) res = R.drawable.msg_message;
        else if (n.contains("link")) res = R.drawable.msg_link;
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setColorFilter(tint);
        v.setScaleType(ImageView.ScaleType.CENTER);
        return v;
    }

    // ---- images (round avatars / thumbnails), memory cache ----

    private static final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    /** Avatar: first letter on a tinted circle until the image loads. */
    public static FrameLayout avatar(Context c, String url, String title, int sizeDp, boolean circle, int accent) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor((accent & 0x00FFFFFF) | 0x33000000);
        if (circle) g.setShape(GradientDrawable.OVAL); else g.setCornerRadius(dp(8));
        f.setBackground(g);
        f.setClipToOutline(true);
        TextView l = label(c, title == null || title.isEmpty() ? "?" : title.substring(0, 1).toUpperCase(), sizeDp * 0.42f, accent, true);
        l.setGravity(Gravity.CENTER);
        f.addView(l, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        load(iv, url);
        return f;
    }

    public static void load(ImageView iv, String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return;
        Bitmap b = images.get(url);
        if (b != null) { iv.setImageBitmap(b); return; }
        iv.setTag(url);
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap bm = null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                if (conn.getResponseCode() == 200) {
                    try (InputStream is = conn.getInputStream()) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = 1;
                        bm = BitmapFactory.decodeStream(is, null, o);
                    }
                }
            } catch (Throwable ignore) {
            } finally { if (conn != null) conn.disconnect(); }
            if (bm == null) return;
            images.put(url, bm);
            final Bitmap fb = bm;
            AndroidUtilities.runOnUIThread(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(fb); });
        });
    }
}
