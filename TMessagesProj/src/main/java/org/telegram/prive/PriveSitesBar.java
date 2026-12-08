/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * Top of the chat list (DialogsActivity top panel), replacing Telegram Stories and folder tabs:
 *  1. website updates as a stories row: each followed website is a circle (icon, name below), gold ring when it has
 *     unseen updates; tap = full-screen story viewer (PriveWebsiteConnectActivity -> /app?stories=feed).
 *  2. four fixed filter tabs in one rounded pill (Telegram iOS style): All, Channels, Websites, Bots.
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveSitesBar extends LinearLayout {

    public interface VisibilityListener { void onVisibilityWanted(boolean visible); }
    public interface FilterListener { void onFilter(int filter); }

    public static final int FILTER_ALL = 0, FILTER_CHANNELS = 1, FILTER_BOTS = 2;
    private static final LruCache<String, Bitmap> ICONS = new LruCache<>(40);
    private static String cachedStories = null;

    private final HorizontalScrollView storiesScroll;
    private final LinearLayout storiesRow;
    private final LinearLayout pills;
    private final TextView[] pillViews = new TextView[4];
    private VisibilityListener listener;
    private FilterListener filterListener;
    private int filter = FILTER_ALL;
    private String lastJson = null;

    public PriveSitesBar(Context context) {
        super(context);
        setOrientation(VERTICAL);
        storiesScroll = new HorizontalScrollView(context);
        storiesScroll.setHorizontalScrollBarEnabled(false);
        storiesScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        storiesRow = new LinearLayout(context);
        storiesRow.setOrientation(HORIZONTAL);
        storiesRow.setPadding(dp(6), dp(6), dp(6), dp(2));
        storiesScroll.addView(storiesRow);

        pills = new LinearLayout(context);
        pills.setOrientation(HORIZONTAL);
        pills.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] labels = {"All", "Channels", "Websites", "Bots"};
        for (int i = 0; i < 4; i++) {
            TextView t = new TextView(context);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            t.setTypeface(AndroidUtilities.bold());
            final int idx = i;
            t.setOnClickListener(v -> onPill(idx));
            pills.addView(t, new LayoutParams(0, dp(32), 1f));
            pillViews[i] = t;
        }
        LayoutParams plp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(38));
        plp.setMargins(dp(10), dp(4), dp(10), dp(6));
        addView(pills, plp);
        addView(storiesScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        storiesScroll.setVisibility(GONE);
        styleAll();
    }

    public void setVisibilityListener(VisibilityListener l) { listener = l; if (l != null) l.onVisibilityWanted(true); }
    public void setFilterListener(FilterListener l) { filterListener = l; }
    public int getFilter() { return filter; }

    private void onPill(int idx) {
        if (idx == 2) { PriveWebsiteConnectActivity.open(getContext(), "websites"); return; } // Website Connect chats live in Websites
        int f = idx == 0 ? FILTER_ALL : idx == 1 ? FILTER_CHANNELS : FILTER_BOTS;
        if (f == filter) return;
        filter = f;
        styleAll();
        if (filterListener != null) filterListener.onFilter(f);
    }

    private void styleAll() {
        boolean light = PriveConfig.isLight();
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(19));
        bg.setColor(light ? 0x14000000 : 0x1FFFFFFF);
        pills.setBackground(bg);
        int sel = filter == FILTER_ALL ? 0 : filter == FILTER_CHANNELS ? 1 : 3;
        for (int i = 0; i < 4; i++) {
            TextView t = pillViews[i];
            if (i == sel) {
                GradientDrawable in = new GradientDrawable();
                in.setCornerRadius(dp(16));
                in.setColor(light ? 0xFFFFFFFF : 0x29FFFFFF);
                t.setBackground(in);
                t.setTextColor(light ? 0xFF0A0B12 : 0xFFF3EDE2);
            } else {
                t.setBackground(null);
                t.setTextColor(light ? 0xCC0A0B12 : 0xB3F3EDE2);
            }
        }
    }

    /** Rebuild from the cached list now, then refresh from the server in the background. */
    public void refresh() {
        styleAll();
        render();
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = PriveServer.api("GET", "/api/updates/stories", null);
            if (r == null || r.has("error")) return;
            JSONArray s = r.optJSONArray("sites");
            if (s != null) cachedStories = s.toString();
            JSONObject p = PriveServer.api("GET", "/api/prefs", null);
            if (p != null && p.optJSONArray("userSites") != null) PriveConfig.setSites(p.optJSONArray("userSites").toString());
            AndroidUtilities.runOnUIThread(this::render);
        });
    }

    public boolean wanted() { return true; }

    private void render() {
        if (listener != null) listener.onVisibilityWanted(true);
        String json = cachedStories == null ? "[]" : cachedStories;
        if ((json + PriveConfig.theme()).equals(lastJson)) return;
        lastJson = json + PriveConfig.theme();
        storiesRow.removeAllViews();
        JSONArray sites;
        try { sites = new JSONArray(json); } catch (Exception e) { sites = new JSONArray(); }
        for (int i = 0; i < sites.length(); i++) {
            JSONObject s = sites.optJSONObject(i);
            if (s == null) continue;
            String icon = s.optString("icon", "");
            storiesRow.addView(circle(s.optString("id"), s.optString("name", s.optString("host")), TextUtils.isEmpty(icon) || "null".equals(icon) ? null : icon, s.optInt("unread") > 0));
        }
        storiesScroll.setVisibility(sites.length() > 0 ? VISIBLE : GONE);
    }

    /** Telegram's stories row metrics: 56dp ring, 2dp gap, name 12sp below. Gold ring = unseen updates. */
    private View circle(String feedId, String name, String iconUrl, boolean unseen) {
        Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(4), 0, dp(4), 0);
        FrameLayout ring = new FrameLayout(c);
        GradientDrawable rg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                unseen ? new int[]{0xFFE6CF9B, 0xFFC9A86A, 0xFFA8894E} : new int[]{0x47C9A86A, 0x47C9A86A});
        rg.setShape(GradientDrawable.OVAL);
        ring.setBackground(rg);
        ring.setPadding(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f));
        FrameLayout gap = new FrameLayout(c);
        GradientDrawable gg = new GradientDrawable(); gg.setShape(GradientDrawable.OVAL); gg.setColor(PriveConfig.bg());
        gap.setBackground(gg);
        gap.setPadding(dp(2), dp(2), dp(2), dp(2));
        ImageView iv = new ImageView(c);
        GradientDrawable ib = new GradientDrawable(); ib.setShape(GradientDrawable.OVAL); ib.setColor(PriveConfig.isLight() ? 0xFFEFEBE3 : 0xFF141628);
        iv.setBackground(ib);
        iv.setClipToOutline(true);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        gap.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        TextView letter = new TextView(c);
        letter.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
        letter.setTextColor(0xFFC9A86A);
        letter.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        letter.setTypeface(AndroidUtilities.bold());
        letter.setGravity(Gravity.CENTER);
        gap.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ring.addView(gap, new FrameLayout.LayoutParams(-1, -1));
        col.addView(ring, new LayoutParams(dp(56), dp(56)));
        if (iconUrl != null) loadIcon(iv, iconUrl, letter);
        TextView tv = new TextView(c);
        tv.setText(name);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setMaxWidth(dp(64));
        tv.setTextColor(unseen ? PriveConfig.fg() : (PriveConfig.isLight() ? 0x990A0B12 : 0x99F3EDE2));
        LayoutParams tlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(3);
        col.addView(tv, tlp);
        col.setContentDescription(name + (unseen ? ", new updates" : ""));
        col.setOnClickListener(v -> PriveWebsiteConnectActivity.openStories(getContext(), feedId));
        col.setLayoutParams(new LayoutParams(dp(72), LayoutParams.WRAP_CONTENT));
        return col;
    }

    private static void loadIcon(ImageView iv, String url, View letter) {
        Bitmap cached = ICONS.get(url);
        if (cached != null) { iv.setImageBitmap(cached); letter.setVisibility(GONE); return; }
        if (!url.startsWith("https://")) return;
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream is = c.getInputStream()) {
                    Bitmap b = BitmapFactory.decodeStream(is);
                    if (b == null) return;
                    ICONS.put(url, b);
                    AndroidUtilities.runOnUIThread(() -> { iv.setImageBitmap(b); letter.setVisibility(GONE); });
                }
            } catch (Exception ignore) {
            } finally { if (c != null) c.disconnect(); }
        });
    }
}
