/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u native website, slice 3: the website's Messages list (manifest screens.chats) and Account page
 * (screens.account), drawn natively over the Website tab. Generic: every text, count and link comes from the connected
 * website's endpoint; every row opens its web page until it gets a native screen too. Off by default (PriveNativeSite
 * switch). Same as the iPhone PriveNativeSitePanel.swift.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.WindowInsetsControllerCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;
import java.util.ArrayList;
import java.util.List;

import static org.telegram.prive.PriveNativeSiteView.*;

@SuppressLint("ViewConstructor")
public class PriveNativeSitePanel extends PriveNativeSiteView.Screen {
    static final int DANGER = 0xFFE5484D;
    final boolean isAccount;
    ScrollView scroll;
    LinearLayout content;
    JSONObject data;
    String filter = "all";
    String query = "";
    final List<Object[]> threadRows = new ArrayList<>(); // {View row, String name}
    TextView emptyView;
    EditText searchField;

    PriveNativeSitePanel(PriveNativeSiteView host, boolean account) {
        super(host, account ? "account" : "chats");
        isAccount = account;
        Context c = getContext();
        list.setVisibility(GONE);
        scroll = new ScrollView(c);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, 0, new LayoutParams(-1, -1));
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> updateBar());
        back.setVisibility(account ? GONE : VISIBLE);
        roundBack = !account;
        applyInsets();
        applyTheme();
    }

    @Override String logName() { return isAccount ? "account" : "chats"; }

    String screenId() { return isAccount ? "account" : "chats"; }

    @Override void applyInsets() {
        super.applyInsets();
        if (scroll == null) return;
        FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) title.getLayoutParams();
        tl.leftMargin = isAccount ? dp(16) : dp(56);
        title.setLayoutParams(tl);
        scroll.setPadding(0, host.topInset + (isAccount ? dp(4) : dp(52)), 0, host.bottomInset); // t290: no title bar
    }

    @Override void applyTheme() {
        super.applyTheme();
        if (scroll == null) return;
        if (data != null) build(data);
        updateBar();
    }

    @Override void load() {
        PriveSiteManifest m = host.manifest;
        JSONObject sc = m.screens.optJSONObject(screenId());
        String t = sc != null ? sc.optString("endpoint", null) : null;
        webUrl = PriveNativeSite.webUrl(m, screenId(), null);
        error.setVisibility(GONE);
        if (t == null) { showError("This page is not available in the app."); return; }
        final String ep = PriveSiteManifest.resolve(m.origin, t.replace("{filter}", android.net.Uri.encode(filter)));
        if (data == null) spinner.setVisibility(VISIBLE);
        Utilities.globalQueue.postRunnable(() -> {
            final JSONObject r = PriveNativeSite.fetch(host.manifest, ep);
            AndroidUtilities.runOnUIThread(() -> {
                spinner.setVisibility(GONE);
                JSONObject d = r != null && r.optBoolean("ok") ? r.optJSONObject("data") : null;
                if (d == null) {
                    PriveDebugLog.log("nativesite: " + logName() + " load failed");
                    JSONObject err = r != null ? r.optJSONObject("error") : null;
                    String w = err != null ? resolve(err.optString("web_url", null)) : null;
                    if (w != null) { host.openWeb(w, logName() + " needs the website"); return; }
                    showError("Couldn't load this page.\nTap to retry.");
                    return;
                }
                String w = resolve(d.optString("web_url", null));
                if (w != null) webUrl = w;
                data = d;
                build(d);
                applyStatus();
                postDelayed(this::applyStatus, 800);
                JSONArray secs = d.optJSONArray("sections");
                int n = 0;
                for (int i = 0; secs != null && i < secs.length(); i++) {
                    JSONObject s = secs.optJSONObject(i);
                    if (s != null && "threads".equals(s.optString("type")) && s.optJSONArray("items") != null) n += s.optJSONArray("items").length();
                }
                PriveDebugLog.log("nativesite: " + logName() + " loaded, " + (secs != null ? secs.length() : 0) + " sections" + (isAccount ? "" : ", " + n + " chats (filter " + filter + ")"));
            });
        });
    }

    void open(String url, String reason) {
        PriveDebugLog.log("nativesite: " + logName() + " tap " + reason);
        host.openWeb(url != null ? url : webUrl, logName() + " " + reason);
    }

    String webOf(JSONObject o) {
        if (o == null) return null;
        JSONObject op = o.optJSONObject("open");
        String w = op != null ? op.optString("web", null) : null;
        if (w == null) w = o.optString("web_url", null);
        return resolve(w);
    }

    int surface(boolean d) { return d ? 0xFF1A140C : 0xFFFFFFFF; }
    int cardLine(boolean d) { return d ? 0x12FFFFFF : 0x0F000000; }
    int sepColor(boolean d) { return d ? 0x12FFFFFF : 0x12000000; }

    // ---------------- build

    void build(JSONObject d) {
        content.removeAllViews();
        threadRows.clear();
        emptyView = null;
        searchField = null;
        final Context c = getContext();
        final boolean dk = host.dark;
        final int side = dp(16);
        String ttl = d.optString("title", isAccount ? "Account" : "Messages");
        title.setText(ttl);
        TextView big = text(c, ttl, 30, true, text(dk), 0, false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(40));
        bl.leftMargin = side; bl.rightMargin = side; bl.topMargin = dp(4); bl.bottomMargin = dp(14);
        big.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(big, bl);
        JSONArray secs = d.optJSONArray("sections");
        String prev = null;
        for (int i = 0; secs != null && i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            if (s == null) continue;
            String t = s.optString("type");
            View v;
            switch (t) {
                case "search": v = search(c, s, dk); break;
                case "chips": v = chips(c, s, dk); break;
                case "threads": v = threads(c, s, dk); break;
                case "me": v = me(c, s, dk); break;
                case "cards": v = cards(c, s, dk); break;
                case "group": v = group(c, s, dk); break;
                case "note": {
                    TextView n = text(c, s.optString("text"), 12, false, muted(dk), 0, false);
                    n.setGravity(Gravity.CENTER);
                    v = n;
                    break;
                }
                default: continue; // unknown section types are skipped
            }
            int gap = 22;
            if (prev == null) gap = 0;
            else if ("search".equals(prev) && "chips".equals(t)) gap = 12;
            else if ("chips".equals(prev) && "threads".equals(t)) gap = 10;
            else if ("me".equals(prev) || "cards".equals(prev)) gap = 14;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            boolean full = "chips".equals(t);
            lp.leftMargin = full ? 0 : side; lp.rightMargin = full ? 0 : side; lp.topMargin = dp(gap);
            content.addView(v, lp);
            prev = t;
        }
        View pad = new View(c);
        content.addView(pad, new LinearLayout.LayoutParams(-1, dp(24)));
        applyQuery();
    }

    View search(Context c, JSONObject s, boolean dk) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(rounded(field(dk), dp(12), line(dk)));
        Icon ic = new Icon(c, "search", muted(dk));
        ic.setPadding(dp(2), dp(2), dp(2), dp(2));
        f.addView(ic, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.START | Gravity.CENTER_VERTICAL) {{ leftMargin = dp(12); }});
        EditText e = new EditText(c);
        e.setBackground(null);
        e.setSingleLine(true);
        e.setHint(s.optString("placeholder", "Search"));
        e.setHintTextColor(muted(dk));
        e.setTextColor(text(dk));
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        e.setPadding(0, 0, dp(12), 0);
        e.setContentDescription(s.optString("placeholder", "Search"));
        e.setText(query);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int x, int y) {}
            @Override public void onTextChanged(CharSequence a, int b, int x, int y) {}
            @Override public void afterTextChanged(Editable a) { query = a.toString(); applyQuery(); }
        });
        searchField = e;
        f.addView(e, new FrameLayout.LayoutParams(-1, -1) {{ leftMargin = dp(40); }});
        f.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(44)));
        f.setMinimumHeight(dp(44));
        FrameLayout wrap = new FrameLayout(c);
        wrap.addView(f, new FrameLayout.LayoutParams(-1, dp(44)));
        return wrap;
    }

    View chips(Context c, JSONObject s, boolean dk) {
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(c);
        row.setPadding(dp(16), 0, dp(16), 0);
        JSONArray it = s.optJSONArray("items");
        for (int k = 0; it != null && k < it.length(); k++) {
            JSONObject ch = it.optJSONObject(k);
            final String id = ch.optString("id");
            boolean sel = ch.optBoolean("selected");
            String label = ch.optString("label", id);
            int cnt = ch.optInt("count", 0);
            TextView b = text(c, cnt > 0 ? label + "  " + cnt : label, 13, true, sel ? INK : text(dk), 0, false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(sel ? goldFill(dp(16)) : rounded(dk ? 0x0AFFFFFF : 0x0A000000, dp(16), line(dk)));
            b.setContentDescription(label);
            b.setOnClickListener(x -> {
                if (id.equals(filter)) return;
                PriveDebugLog.log("nativesite: " + logName() + " filter " + id);
                filter = id;
                load();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
            if (k > 0) lp.leftMargin = dp(8);
            row.addView(b, lp);
        }
        hs.addView(row);
        return hs;
    }

    /** Round avatar: the site's image, else a gold initial on a soft disc; optional green online dot. */
    static class Avatar extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bitmap bmp;
        final String initial;
        final boolean online, dark;
        Avatar(Context c, String url, String initial, boolean online, boolean dark) {
            super(c);
            this.initial = initial; this.online = online; this.dark = dark;
            if (url != null) {
                android.widget.ImageView probe = new android.widget.ImageView(c) {
                    @Override public void setImageBitmap(Bitmap b) { bmp = b; Avatar.this.invalidate(); }
                };
                loadImage(url, probe);
            }
        }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()), r = s / 2f;
            if (bmp != null) {
                BitmapShader sh = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                float sc = Math.max(s / bmp.getWidth(), s / bmp.getHeight());
                Matrix m = new Matrix();
                m.setScale(sc, sc);
                m.postTranslate((s - bmp.getWidth() * sc) / 2f, (s - bmp.getHeight() * sc) / 2f);
                sh.setLocalMatrix(m);
                p.setShader(sh);
                c.drawCircle(r, r, r, p);
                p.setShader(null);
            } else {
                p.setColor(dark ? 0xFF2A2014 : 0xFFEFE6D2);
                c.drawCircle(r, r, r, p);
                p.setColor(goldText(dark));
                p.setTextSize(s * 0.42f);
                p.setFakeBoldText(true);
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText(initial, r, r - (p.descent() + p.ascent()) / 2f, p);
            }
            if (online) {
                float d = Math.max(dp(10), s * 0.24f);
                ring.setColor(bg(dark));
                c.drawCircle(s - d / 2f + 1, s - d / 2f + 1, d / 2f + dp(2), ring);
                dot.setColor(0xFF34C759);
                c.drawCircle(s - d / 2f + 1, s - d / 2f + 1, d / 2f, dot);
            }
        }
    }

    View threads(Context c, JSONObject s, boolean dk) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray it = s.optJSONArray("items");
        for (int k = 0; it != null && k < it.length(); k++) {
            final JSONObject th = it.optJSONObject(k);
            String name = th.optString("name");
            int unread = th.optInt("unread", 0);
            FrameLayout row = new FrameLayout(c);
            row.setBackground(org.telegram.ui.ActionBar.Theme.getSelectorDrawable(false));
            row.addView(new Avatar(c, resolve(th.optString("avatar", null)), name.isEmpty() ? "" : name.substring(0, 1).toUpperCase(), th.optBoolean("online"), dk),
                    new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.START | Gravity.CENTER_VERTICAL));
            SpannableStringBuilder nm = new SpannableStringBuilder(name);
            TextView n = text(c, nm, 15.5f, true, text(dk), 0, false);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(n, new LinearLayout.LayoutParams(0, -2, 1f) {{ }});
            if (th.optBoolean("verified")) {
                n.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
                top.addView(new Icon(c, "verified", ACCENT), new LinearLayout.LayoutParams(dp(14), dp(14)) {{ leftMargin = dp(4); }});
                top.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
            }
            TextView tm = text(c, th.optString("time"), 12, unread > 0, unread > 0 ? goldText(dk) : muted(dk), 0, false);
            top.addView(tm, new LinearLayout.LayoutParams(-2, -2) {{ leftMargin = dp(10); }});
            LinearLayout bot = new LinearLayout(c);
            bot.setGravity(Gravity.CENTER_VERTICAL);
            TextView pv = text(c, th.optString("preview"), 13.5f, false, muted(dk), 0, false);
            pv.setSingleLine(true);
            pv.setEllipsize(TextUtils.TruncateAt.END);
            bot.addView(pv, new LinearLayout.LayoutParams(0, -2, 1f));
            if (th.optBoolean("pinned")) bot.addView(new Icon(c, "pin", muted(dk)), new LinearLayout.LayoutParams(dp(14), dp(14)) {{ leftMargin = dp(6); }});
            if (unread > 0) {
                TextView b = text(c, unread > 99 ? "99+" : String.valueOf(unread), 12, true, INK, 0, false);
                b.setGravity(Gravity.CENTER);
                b.setMinWidth(dp(20));
                b.setPadding(dp(6), 0, dp(6), 0);
                b.setBackground(rounded(0xFFF0C060, dp(10), 0));
                bot.addView(b, new LinearLayout.LayoutParams(-2, dp(20)) {{ leftMargin = dp(8); }});
            }
            LinearLayout txt = new LinearLayout(c);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.addView(top, new LinearLayout.LayoutParams(-1, dp(22)));
            txt.addView(bot, new LinearLayout.LayoutParams(-1, dp(22)) {{ topMargin = dp(3); }});
            row.addView(txt, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL) {{ leftMargin = dp(66); }});
            View sep = new View(c);
            sep.setBackgroundColor(sepColor(dk));
            row.addView(sep, new FrameLayout.LayoutParams(-1, 1, Gravity.BOTTOM) {{ leftMargin = dp(66); }});
            row.setContentDescription(name);
            final String id = th.optString("id");
            final JSONObject thOpen = th.optJSONObject("open");
            row.setOnClickListener(x -> { // t290: open.chat (else the row id) -> the app's own chat; web only when the list lacks it
                String cid = thOpen != null && thOpen.has("chat") ? thOpen.optString("chat") : id;
                if (host.openNativeChat(cid, "chats row")) return;
                open(webOf(th), "chat " + id);
            });
            col.addView(row, new LinearLayout.LayoutParams(-1, dp(76)));
            threadRows.add(new Object[]{row, name.toLowerCase()});
        }
        TextView e = text(c, s.optString("empty", ""), 14, false, muted(dk), 0, false);
        e.setGravity(Gravity.CENTER);
        e.setPadding(0, dp(30), 0, dp(30));
        emptyView = e;
        col.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return col;
    }

    void applyQuery() {
        String q = query == null ? "" : query.trim().toLowerCase();
        int shown = 0;
        for (Object[] r : threadRows) {
            boolean on = q.isEmpty() || ((String) r[1]).contains(q);
            ((View) r[0]).setVisibility(on ? VISIBLE : GONE);
            if (on) shown++;
        }
        if (emptyView != null) emptyView.setVisibility(shown == 0 ? VISIBLE : GONE);
    }

    void debugSearch(String q) {
        query = q;
        if (searchField != null) searchField.setText(q);
        applyQuery();
    }

    View card(Context c, boolean dk, float r) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(rounded(surface(dk), dp(r), cardLine(dk)));
        return f;
    }

    View me(Context c, JSONObject s, boolean dk) {
        FrameLayout f = (FrameLayout) card(c, dk, 20);
        String name = s.optString("name");
        String ini = s.optString("initials", name.isEmpty() ? "" : name.substring(0, 1).toUpperCase());
        f.addView(new Avatar(c, resolve(s.optString("avatar", null)), ini, false, dk), new FrameLayout.LayoutParams(dp(64), dp(64)) {{ leftMargin = dp(18); topMargin = dp(20); }});
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView n = text(c, name, 21, true, text(dk), 0, false);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(n);
        TextView h = text(c, s.optString("handle"), 13.5f, false, muted(dk), 0, false);
        col.addView(h, new LinearLayout.LayoutParams(-2, -2) {{ topMargin = dp(4); }});
        String tier = s.optString("tier_label", "");
        if (!tier.isEmpty()) {
            TextView t = text(c, tier.toUpperCase(), 10, true, INK, 0.8f, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(8), 0, dp(8), 0);
            t.setBackground(rounded(0xFFE6CF9B, dp(9), 0));
            col.addView(t, new LinearLayout.LayoutParams(-2, dp(18)) {{ topMargin = dp(6); }});
        }
        f.addView(col, new FrameLayout.LayoutParams(-1, -2) {{ leftMargin = dp(96); topMargin = dp(22); rightMargin = dp(16); }});
        TextView since = text(c, s.optString("since_label"), 12, false, muted(dk), 0, false);
        f.addView(since, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START) {{ leftMargin = dp(18); bottomMargin = dp(26); }});
        final JSONObject a = s.optJSONObject("action");
        if (a != null) {
            TextView b = text(c, a.optString("label"), 13, true, text(dk), 0, false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(rounded(dk ? 0x0AFFFFFF : 0x08000000, dp(17), line(dk)));
            b.setContentDescription(a.optString("label"));
            b.setOnClickListener(x -> open(webOf(a), "edit profile"));
            f.addView(b, new FrameLayout.LayoutParams(-2, dp(34), Gravity.BOTTOM | Gravity.END) {{ rightMargin = dp(16); bottomMargin = dp(18); }});
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(156)));
        FrameLayout wrap = new FrameLayout(c);
        wrap.addView(f, new FrameLayout.LayoutParams(-1, dp(156)));
        return wrap;
    }

    View cards(Context c, JSONObject s, boolean dk) {
        LinearLayout row = new LinearLayout(c);
        JSONArray it = s.optJSONArray("items");
        for (int k = 0; it != null && k < it.length() && k < 2; k++) {
            final JSONObject o = it.optJSONObject(k);
            LinearLayout f = new LinearLayout(c);
            f.setOrientation(LinearLayout.VERTICAL);
            f.setPadding(dp(14), dp(16), dp(14), dp(14));
            f.setBackground(rounded(surface(dk), dp(18), cardLine(dk)));
            f.addView(text(c, o.optString("eyebrow"), 9.5f, true, ACCENT, 1.6f, true));
            TextView v = text(c, o.optString("value"), 19, true, goldText(dk), 0, false);
            v.setSingleLine(true);
            v.setEllipsize(TextUtils.TruncateAt.END);
            f.addView(v, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(8); }});
            TextView dt = text(c, o.optString("detail"), 12, false, muted(dk), 0, false);
            dt.setSingleLine(true);
            dt.setEllipsize(TextUtils.TruncateAt.END);
            f.addView(dt, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(4); }});
            final JSONObject a = o.optJSONObject("action");
            if (a != null) {
                boolean pr = a.optBoolean("primary");
                TextView b = text(c, a.optString("label"), 13, true, pr ? INK : text(dk), 0, false);
                b.setGravity(Gravity.CENTER);
                b.setBackground(pr ? goldFill(dp(17)) : rounded(0, dp(17), line(dk)));
                b.setContentDescription(a.optString("label"));
                final String id = o.optString("id", "card");
                b.setOnClickListener(x -> open(webOf(a), id));
                f.addView(b, new LinearLayout.LayoutParams(-1, dp(34)) {{ topMargin = dp(12); }});
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(140), 1f);
            if (k > 0) lp.leftMargin = dp(10);
            row.addView(f, lp);
        }
        return row;
    }

    View group(Context c, JSONObject s, boolean dk) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        String t = s.optString("title", "");
        if (!t.isEmpty()) col.addView(text(c, t, 9.5f, true, ACCENT, 1.9f, true), new LinearLayout.LayoutParams(-2, dp(14)) {{ leftMargin = dp(4); bottomMargin = dp(10); }});
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(rounded(surface(dk), dp(18), cardLine(dk)));
        box.setClipToOutline(true);
        JSONArray rows = s.optJSONArray("rows");
        for (int k = 0; rows != null && k < rows.length(); k++) {
            final JSONObject r = rows.optJSONObject(k);
            boolean danger = "danger".equals(r.optString("tone"));
            if (k > 0) {
                View sp = new View(c);
                sp.setBackgroundColor(sepColor(dk));
                box.addView(sp, new LinearLayout.LayoutParams(-1, 1) {{ leftMargin = dp(56); }});
            }
            FrameLayout row = new FrameLayout(c);
            row.setBackground(org.telegram.ui.ActionBar.Theme.getSelectorDrawable(false));
            Icon ic = new Icon(c, r.optString("icon", "next"), danger ? DANGER : goldText(dk));
            ic.setPadding(dp(8), dp(8), dp(8), dp(8));
            ic.setBackground(new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.OvalShape()) {{ getPaint().setColor(danger ? 0x1FE5484D : (dk ? 0x24E09A3A : 0x1FE09A3A)); }});
            ic.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(ic, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START | Gravity.CENTER_VERTICAL) {{ leftMargin = dp(14); }});
            TextView l = text(c, r.optString("label"), 15, false, danger ? DANGER : text(dk), 0, false);
            l.setSingleLine(true);
            l.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(l, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL) {{ leftMargin = dp(56); }});
            LinearLayout right = new LinearLayout(c);
            right.setGravity(Gravity.CENTER_VERTICAL);
            String val = r.optString("value", "");
            if (!val.isEmpty()) right.addView(text(c, val, 14, false, muted(dk), 0, false));
            Icon ch = new Icon(c, "next", (muted(dk) & 0x00FFFFFF) | 0xB3000000);
            ch.setPadding(dp(3), dp(3), dp(3), dp(3));
            right.addView(ch, new LinearLayout.LayoutParams(dp(16), dp(16)) {{ leftMargin = dp(8); }});
            row.addView(right, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL) {{ rightMargin = dp(14); }});
            row.setContentDescription(r.optString("label"));
            final String id = r.optString("id", "row");
            row.setOnClickListener(x -> open(webOf(r), id));
            box.addView(row, new LinearLayout.LayoutParams(-1, dp(54)));
        }
        col.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return col;
    }

    // ---------------- bar / status bar

    void updateBar() {
        if (scroll == null) return;
        float t = Math.max(0f, Math.min(1f, (scroll.getScrollY() - dp(30)) / (float) dp(24)));
        title.setAlpha(t);
        setScrim(scroll.getScrollY() / (float) dp(24)); // t3232: page under the clock, fade only once scrolled
    }

    @Override void setActive(boolean on) {
        active = on;
        if (on && host.getVisibility() == VISIBLE) {
            host.setNativeStatus(!host.dark);
        }
    }

    @Override void updateVideos() {}

    @Override void debugScroll(int y) {
        if (scroll != null) scroll.scrollTo(0, dp(y));
        updateBar();
    }
}
