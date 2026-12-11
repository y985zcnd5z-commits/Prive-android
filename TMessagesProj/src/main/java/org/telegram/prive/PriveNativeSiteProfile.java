/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u native website, slice 2: the native profile page (overlay of the Website tab). Generic: all content comes from
 * the connected website's GET <screens.profile.endpoint>; layout measured on the website's profile page
 * (preview-profile/PROFILE-MEASUREMENTS.md). Same as the iPhone PriveNativeSiteProfile.swift.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
public class PriveNativeSiteProfile extends PriveNativeSiteView.Screen {
    final String profileId;
    ScrollView scroll;
    LinearLayout content;
    final List<PVid> vids = new ArrayList<>();
    JSONObject data;
    String name = "";
    boolean coverUnderStatus;
    boolean hasCover;
    boolean scrollToVideos; // t290: opened from a card's HOT VIDEOS pill
    View videosAnchor;

    PriveNativeSiteProfile(PriveNativeSiteView host, String id) {
        super(host, "profile:" + id);
        profileId = id;
        Context c = getContext();
        list.setVisibility(GONE);
        scroll = new ScrollView(c);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(true);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, 0, new LayoutParams(-1, -1));
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> { updateBar(); updateVideos(); if (active) host.dockScroll(y - oy, y, Math.max(0, content.getHeight() - scroll.getHeight())); });
        back.setVisibility(VISIBLE);
        applyInsets();
        applyTheme();
    }

    @Override String logName() { return "profile " + profileId; }

    void applyInsetsScrimOnly() {
        FrameLayout.LayoutParams sl = (FrameLayout.LayoutParams) statusBg.getLayoutParams();
        sl.height = host.topInset + scrimExtra;
        statusBg.setLayoutParams(sl);
        applyScrim();
    }

    @Override void applyInsets() {
        super.applyInsets();
        if (scroll == null) return;
        FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) title.getLayoutParams();
        tl.leftMargin = dp(56);
        title.setLayoutParams(tl);
        scroll.setPadding(0, 0, 0, host.bottomInset);
        if (data != null) build(data);
    }

    @Override void applyTheme() {
        super.applyTheme();
        if (scroll == null) return;
        // bar buttons are dark glass over the cover (like the site's cover buttons), white icons in both themes
        for (Icon ic : new Icon[]{back, globe}) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0x940C0905);
            ic.setBackground(new android.graphics.drawable.InsetDrawable(g, dp(6)));
            ic.setPadding(dp(14), dp(14), dp(14), dp(14)); // after setBackground (it resets padding to the inset)
            ic.color = 0xFFFFFFFF;
            ic.invalidate();
        }
        if (data != null) build(data);
        updateBar();
    }

    @Override void load() {
        final String ep = PriveNativeSite.endpoint(host.manifest, "profile", profileId);
        webUrl = PriveNativeSite.webUrl(host.manifest, "profile", profileId);
        error.setVisibility(GONE);
        spinner.setVisibility(VISIBLE);
        if (ep == null) { showError("This page is not available in the app."); return; }
        Utilities.globalQueue.postRunnable(() -> {
            final JSONObject r = PriveNativeSite.fetch(host.manifest, ep);
            AndroidUtilities.runOnUIThread(() -> {
                spinner.setVisibility(GONE);
                JSONObject d = r != null && r.optBoolean("ok") ? r.optJSONObject("data") : null;
                if (d == null) {
                    PriveDebugLog.log("nativesite: " + logName() + " load failed");
                    JSONObject err = r != null ? r.optJSONObject("error") : null;
                    String w = err != null ? resolve(err.optString("web_url", null)) : null;
                    if (w != null) { host.openWeb(w, "profile needs the website"); return; }
                    showError("Couldn't load this page.\nTap to retry.");
                    return;
                }
                String w = resolve(d.optString("web_url", null));
                if (w != null) webUrl = w;
                data = d;
                build(d);
                int media = 0, locked = 0;
                JSONArray secs = d.optJSONArray("sections");
                for (int i = 0; secs != null && i < secs.length(); i++) {
                    JSONObject s = secs.optJSONObject(i);
                    if (s == null || !"media".equals(s.optString("type"))) continue;
                    JSONArray it = s.optJSONArray("items");
                    for (int k = 0; it != null && k < it.length(); k++) { media++; if (it.optJSONObject(k).optBoolean("locked")) locked++; }
                }
                PriveDebugLog.log("nativesite: " + logName() + " loaded, " + (secs != null ? secs.length() : 0) + " sections, " + media + " media (" + locked + " locked)");
            });
        });
    }

    void open(String url, String reason) {
        PriveDebugLog.log("nativesite: " + logName() + " tap " + reason);
        host.openWeb(url != null ? url : webUrl, reason);
    }

    String webOf(JSONObject o) {
        if (o == null) return null;
        JSONObject op = o.optJSONObject("open");
        String w = op != null ? op.optString("web", null) : null;
        if (w == null) w = o.optString("web_url", null);
        return resolve(w);
    }

    // ---------------- build

    void scrollToAnchor() {
        if (videosAnchor == null) return;
        scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, videosAnchor.getTop() - host.topInset - dp(56))));
    }

    void build(JSONObject d) {
        videosAnchor = null;
        for (PVid v : vids) v.stop();
        vids.clear();
        content.removeAllViews();
        hasCover = false;
        final Context c = getContext();
        final boolean dk = host.dark;
        final int side = dp(16);
        final int inner = Math.max(0, (getWidth() > 0 ? getWidth() : AndroidUtilities.displaySize.x) - side * 2);
        final int chipText = dk ? 0xFFF3E3C0 : 0xFF3A2A10;
        final int softBG = dk ? 0x0AFFFFFF : 0x0A000000;
        final int softLine = dk ? 0x1AFFFFFF : 0x1A000000;
        JSONArray secs = d.optJSONArray("sections");
        String prev = null;
        for (int i = 0; secs != null && i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            if (s == null) continue;
            String t = s.optString("type");
            View v = null;
            int gap = 16;
            switch (prev == null ? "" : prev + ">" + t) {
                case "head>actions": gap = 0; break;
                case "actions>about": gap = 18; break;
                case "about>hot": gap = 19; break;
                case "hot>album": case "hot>media": gap = 12; break;
                case "album>media": case "media>media": gap = 8; break;
                case "": gap = 0; break;
            }
            switch (t) {
                case "cover": {
                    hasCover = true;
                    FrameLayout f = new FrameLayout(c);
                    f.setBackgroundColor(0xFF0C0A06);
                    View ph = new View(c);
                    ph.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF3A2A1A, 0xFF0C0A06}));
                    f.addView(ph, new FrameLayout.LayoutParams(-1, -1));
                    JSONObject m = s.optJSONObject("media");
                    String poster = m != null ? resolve(m.optString("poster", null)) : null;
                    String video = m != null && "video".equals(m.optString("kind")) ? resolve(m.optString("video", null)) : null;
                    PVid pv = new PVid(c, poster, video);
                    f.addView(pv, new FrameLayout.LayoutParams(-1, -1));
                    if (video != null) vids.add(pv);
                    View fade = new View(c);
                    int b = bg(dk);
                    fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{b & 0x00FFFFFF, b & 0x00FFFFFF, (b & 0x00FFFFFF) | 0x8C000000, b}));
                    f.addView(fade, new FrameLayout.LayoutParams(-1, -1));
                    boolean fav = s.optBoolean("favorite");
                    FrameLayout heart = new FrameLayout(c);
                    GradientDrawable hg = new GradientDrawable();
                    hg.setShape(GradientDrawable.OVAL);
                    hg.setColor(0x940C0905);
                    heart.setBackground(hg);
                    heart.addView(new Icon(c, fav ? "heartfill" : "heart", fav ? 0xFFF0C060 : 0xEBFFFFFF), new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
                    heart.setContentDescription("Favorite");
                    final String fu = webOf(s.optJSONObject("favorite_action"));
                    final boolean[] favOn = {fav};
                    // t3232 (Mark 10:54): native heart toggle (the site's favorites list), never the web page
                    heart.setOnClickListener(x -> PriveNativeSiteActions.toggle(host, "fav", profileId, favOn[0], on -> {
                        favOn[0] = on; heart.removeAllViews();
                        heart.addView(new Icon(getContext(), on ? "heartfill" : "heart", on ? 0xFFF0C060 : 0xEBFFFFFF), new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
                        heart.setContentDescription(on ? "Favorite, on" : "Favorite");
                    }));
                    FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(29), dp(29), Gravity.END | Gravity.BOTTOM);
                    hl.rightMargin = side;
                    hl.bottomMargin = dp(124 - 29);
                    f.addView(heart, hl);
                    v = f;
                    // t3232 (Mark 10:54): the website's tall cover: 68% of the screen (260..760 px, never over 1.5x the width), from the very top
                    int sw = getResources().getDisplayMetrics().widthPixels, shh = getResources().getDisplayMetrics().heightPixels;
                    int coverH = Math.min(Math.round(sw * 1.5f), Math.max(dp(260), Math.min(dp(760), Math.round(shh * 0.68f))));
                    content.addView(f, new LinearLayout.LayoutParams(-1, coverH));
                    break;
                }
                case "head": {
                    LinearLayout col = new LinearLayout(c);
                    col.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout nr = new LinearLayout(c);
                    nr.setGravity(Gravity.CENTER_VERTICAL);
                    TextView nm = text(c, s.optString("name"), 19, true, text(dk), 0, false);
                    name = s.optString("name");
                    nr.addView(nm);
                    if (s.optBoolean("verified")) {
                        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(dp(16), dp(16));
                        vl.leftMargin = dp(5);
                        nr.addView(new Icon(c, "verified", ACCENT), vl);
                    }
                    col.addView(nr, new LinearLayout.LayoutParams(-2, dp(24)));
                    LinearLayout mr = new LinearLayout(c);
                    mr.setGravity(Gravity.CENTER_VERTICAL);
                    String ol = s.optString("online_label", "");
                    if (!ol.isEmpty()) {
                        LinearLayout pill = new LinearLayout(c);
                        pill.setGravity(Gravity.CENTER_VERTICAL);
                        pill.setPadding(dp(6), 0, dp(8), 0);
                        pill.setBackground(rounded(0xCC0C0A06, dp(8.5f), 0));
                        View dot = new View(c);
                        GradientDrawable dg = new GradientDrawable();
                        dg.setShape(GradientDrawable.OVAL);
                        dg.setColor(0xFF3DDC84);
                        dot.setBackground(dg);
                        pill.addView(dot, new LinearLayout.LayoutParams(dp(6), dp(6)));
                        TextView ot = text(c, ol, 9, true, 0xFFF8F0DC, 0, false);
                        LinearLayout.LayoutParams otl = new LinearLayout.LayoutParams(-2, -2);
                        otl.leftMargin = dp(4);
                        pill.addView(ot, otl);
                        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, dp(17));
                        pl.rightMargin = dp(8);
                        mr.addView(pill, pl);
                    }
                    // t3232: the website's line: [ONLINE]  Verified creator  📍 Country
                    String meta = s.optBoolean("verified") ? "Verified creator" : "";
                    String country = PriveNativeSiteLegacy.country(s);
                    if (country == null || country.isEmpty()) country = s.optString("place", "");
                    if (!country.isEmpty()) meta += (meta.isEmpty() ? "" : "   ") + "📍 " + country;
                    if (meta.isEmpty()) meta = s.optString("meta", "");
                    mr.addView(text(c, meta, 11, false, muted(dk), 0, false));
                    LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, dp(17));
                    ml.topMargin = dp(6);
                    col.addView(mr, ml);
                    JSONArray chips = s.optJSONArray("chips");
                    if (chips != null && chips.length() > 0) {
                        LinearLayout cr = new LinearLayout(c);
                        for (int k = 0; k < chips.length(); k++) {
                            JSONObject ch = chips.optJSONObject(k);
                            LinearLayout b = new LinearLayout(c);
                            b.setGravity(Gravity.CENTER_VERTICAL);
                            b.setPadding(dp(14), 0, dp(14), 0);
                            b.setBackground(rounded(softBG, dp(16), softLine));
                            b.addView(new Icon(c, ch.optString("icon", "plus"), goldText(dk)), new LinearLayout.LayoutParams(dp(13), dp(13)));
                            String chl = ch.optString("label");
                            if ("tip".equals(ch.optString("id")) && "Tip".equals(chl)) chl = "Send tip"; // the website's label
                            TextView bt = text(c, chl, 12.5f, true, chipText, 0, false);
                            LinearLayout.LayoutParams btl = new LinearLayout.LayoutParams(-2, -2);
                            btl.leftMargin = dp(6);
                            b.addView(bt, btl);
                            b.setContentDescription(ch.optString("label"));
                            final String u = webOf(ch);
                            final String id = ch.optString("id");
                            final boolean[] folOn = {"Following".equalsIgnoreCase(ch.optString("label")) || ch.optBoolean("on")};
                            b.setOnClickListener(x -> {
                                // t3232 (Mark 10:54): Tip = native tip sheet, Follow = native toggle
                                if ("tip".equals(id)) { PriveNativeSiteActions.tip(host, profileId, (name == null || name.isEmpty() ? profileId : name)); return; }
                                if ("follow".equals(id)) {
                                    PriveNativeSiteActions.toggle(host, "follow", profileId, folOn[0], on -> { folOn[0] = on; bt.setText(on ? "Following" : "Follow"); b.setContentDescription(on ? "Following" : "Follow"); });
                                    return;
                                }
                                open(u, "chip " + id);
                            });
                            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, dp(32));
                            bl.rightMargin = dp(8);
                            cr.addView(b, bl);
                        }
                        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, dp(32));
                        cl.topMargin = dp(9);
                        col.addView(cr, cl);
                    }
                    v = col;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.leftMargin = side; lp.rightMargin = side;
                    lp.topMargin = hasCover ? -dp(76) : host.topInset + dp(56 + 12);
                    content.addView(col, lp);
                    break;
                }
                case "actions": {
                    LinearLayout row = new LinearLayout(c);
                    JSONArray items = s.optJSONArray("items");
                    for (int k = 0; items != null && k < items.length(); k++) {
                        JSONObject it = items.optJSONObject(k);
                        boolean primary = it.optBoolean("primary");
                        FrameLayout cell = new FrameLayout(c);
                        cell.setClipChildren(false);
                        FrameLayout b = new FrameLayout(c);
                        b.setBackground(primary ? goldFill(dp(14)) : rounded(softBG, dp(14), softLine));
                        int col = primary ? 0xFF120D05 : chipText;
                        b.addView(new Icon(c, it.optString("icon", "chat"), primary ? col : goldText(dk)), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER_HORIZONTAL | Gravity.TOP) {{ topMargin = dp(9); }});
                        TextView lt = text(c, it.optString("label"), 11, true, col, 0, false);
                        lt.setGravity(Gravity.CENTER_HORIZONTAL);
                        b.addView(lt, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP) {{ topMargin = dp(31); }});
                        b.setContentDescription(it.optString("label"));
                        final String u = webOf(it);
                        final String id = it.optString("id");
                        final JSONObject aop = it.optJSONObject("open");
                        final boolean isChat = "chat".equals(id) || (aop != null && ("chat".equals(aop.optString("native")) || aop.has("chat")));
                        b.setOnClickListener(x -> {
                            // t290: Chat -> the app's own chat (open.chat id), pushed over the Website tab; web only when the app's list lacks it
                            // t3232 (b29): the live site sends only the web route (/#/chat/<slug>): native chat by the creator's slug too
                            if (isChat && host.openModelChat(aop != null ? aop.optString("chat", "") : "", u, profileId, logName() + " chat")) return;
                            // t3232 (Mark 10:54): Video call / Call = native call sheets (the call itself only after the fan confirms)
                            if ("video".equals(id) || "live".equals(id)) { PriveNativeSiteActions.call(host, profileId, (name == null || name.isEmpty() ? profileId : name), false); return; }
                            if ("call".equals(id) || "elitecall".equals(id)) { PriveNativeSiteActions.call(host, profileId, (name == null || name.isEmpty() ? profileId : name), true); return; }
                            open(u, "action " + id);
                        });
                        cell.addView(b, new FrameLayout.LayoutParams(-1, dp(52), Gravity.TOP) {{ topMargin = dp(10); }});
                        String badge = it.optString("badge", "");
                        if (!badge.isEmpty()) {
                            TextView bd = text(c, badge, 9.5f, true, 0xFF1A1307, 0, false);
                            bd.setGravity(Gravity.CENTER);
                            bd.setPadding(dp(6), 0, dp(6), 0);
                            bd.setBackground(rounded(0xFFE6CF9B, dp(7.5f), 0));
                            cell.addView(bd, new FrameLayout.LayoutParams(-2, dp(15), Gravity.TOP | Gravity.END) {{ topMargin = dp(3); rightMargin = -dp(4); }});
                        }
                        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(62), 1f);
                        if (k > 0) cl.leftMargin = dp(5);
                        row.addView(cell, cl);
                    }
                    row.setClipChildren(false);
                    v = row;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(62));
                    lp.leftMargin = side; lp.rightMargin = side;
                    content.addView(row, lp);
                    break;
                }
                case "about": {
                    LinearLayout col = new LinearLayout(c);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setPadding(0, dp(16), 0, 0);
                    col.addView(text(c, s.optString("eyebrow"), 9.5f, false, ACCENT, 1.9f, true));
                    String bio = s.optString("text", "");
                    if (!bio.isEmpty()) {
                        TextView bt = text(c, bio, 13, false, text(dk), 0, false);
                        bt.setLineSpacing(dp(4.8f), 1f);
                        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
                        bl.topMargin = dp(12);
                        col.addView(bt, bl);
                    }
                    JSONArray st = s.optJSONArray("stats");
                    for (int k = 0; st != null && k < st.length(); k++) {
                        JSONObject kv = st.optJSONObject(k);
                        FrameLayout r = new FrameLayout(c);
                        View ln = new View(c);
                        ln.setBackgroundColor(softLine);
                        r.addView(ln, new FrameLayout.LayoutParams(-1, Math.max(1, dp(0.5f)), Gravity.TOP));
                        r.addView(text(c, kv.optString("label"), 12, false, muted(dk), 0, false), new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
                        r.addView(text(c, kv.optString("value"), 12, false, text(dk), 0, false), new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
                        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, dp(34));
                        if (k == 0) rl.topMargin = dp(13);
                        col.addView(r, rl);
                    }
                    v = col;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.leftMargin = side; lp.rightMargin = side;
                    content.addView(col, lp);
                    break;
                }
                case "hot": {
                    LinearLayout b = new LinearLayout(c);
                    b.setGravity(Gravity.CENTER);
                    GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xF7261B0C, 0xF70C0905});
                    g.setCornerRadius(dp(17));
                    g.setStroke(dp(1), 0x59F0C060);
                    b.setBackground(g);
                    b.addView(new Icon(c, s.optString("icon", "flame"), 0xFFF0C060), new LinearLayout.LayoutParams(dp(13), dp(13)));
                    TextView ht = text(c, s.optString("label"), 11.5f, true, 0xFFFFE7A8, 0.6f, false);
                    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
                    hl.leftMargin = dp(6);
                    b.addView(ht, hl);
                    b.setContentDescription(s.optString("label"));
                    final String u = webOf(s);
                    b.setOnClickListener(x -> { if (videosAnchor != null) { PriveDebugLog.log("nativesite: " + logName() + " hot videos -> scroll to Videos"); scrollToAnchor(); } else open(u, "hot videos"); });
                    v = b;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(175), dp(34));
                    lp.leftMargin = side;
                    content.addView(b, lp);
                    break;
                }
                case "album": {
                    FrameLayout f = new FrameLayout(c);
                    clip(f, dp(22));
                    f.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF17120A, 0xFF0F0B06}));
                    String poster = resolve(s.optString("poster", null));
                    int dw = dp(216), dh = dp(251);
                    int dx = (inner - dw) / 2 + dp(31), dy = dp(21);
                    for (int k = 2; k >= 0; k--) {
                        FrameLayout card = new FrameLayout(c);
                        clip(card, dp(18));
                        card.setBackgroundColor(0xFF241B10);
                        ImageView iv = new ImageView(c);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        if (poster != null) loadImage(poster, iv);
                        blur(iv, 18);
                        card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                        View dim = new View(c);
                        dim.setBackgroundColor(k == 0 ? 0x66000000 : 0x8C000000);
                        card.addView(dim, new FrameLayout.LayoutParams(-1, -1));
                        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dw + k * dp(18), dh + k * dp(16));
                        cl.leftMargin = dx - k * dp(40);
                        cl.topMargin = dy - k * dp(3);
                        f.addView(card, cl);
                    }
                    FrameLayout lock = new FrameLayout(c);
                    GradientDrawable lg = new GradientDrawable();
                    lg.setShape(GradientDrawable.OVAL);
                    lg.setColor(0x9E0A0806);
                    lock.setBackground(lg);
                    lock.addView(new Icon(c, "lock", 0xFFF8F0DC), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
                    FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(dp(46), dp(46));
                    ll.leftMargin = dx + (dw - dp(46)) / 2; ll.topMargin = dy + (dh - dp(46)) / 2;
                    f.addView(lock, ll);
                    String cnt = s.optString("count_label", ""), price = s.optString("price_label", "");
                    if (!cnt.isEmpty()) {
                        TextView p = pill(c, cnt, 0xFFF8F0DC, dp(13.5f));
                        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-2, dp(27));
                        pl.leftMargin = dx + dp(10); pl.topMargin = dy + dh - dp(37);
                        f.addView(p, pl);
                    }
                    if (!price.isEmpty()) {
                        TextView p = pill(c, price, 0xFFF8F0DC, dp(13));
                        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-2, dp(26), Gravity.TOP | Gravity.START);
                        p.measure(0, 0);
                        pl.leftMargin = dx + dw - dp(9) - p.getMeasuredWidth(); pl.topMargin = dy + dp(10);
                        f.addView(p, pl);
                    }
                    TextView tt = text(c, s.optString("title"), 14, true, 0xFFF8F0DC, 0, false);
                    FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-1, -2); tl.leftMargin = dp(15); tl.topMargin = dp(297);
                    f.addView(tt, tl);
                    TextView sb = text(c, s.optString("subtitle"), 12, false, 0xB8F8F0DC, 0, false);
                    FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-1, -2); sl.leftMargin = dp(15); sl.topMargin = dp(318);
                    f.addView(sb, sl);
                    TextView btn = text(c, s.optString("button", "Unlock"), 14, true, INK, 0, false);
                    btn.setGravity(Gravity.CENTER);
                    btn.setBackground(goldFill(dp(14)));
                    final String u = webOf(s);
                    btn.setOnClickListener(x -> open(u, "album unlock"));
                    FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-1, dp(41)); bl.leftMargin = dp(15); bl.rightMargin = dp(15); bl.topMargin = dp(346);
                    f.addView(btn, bl);
                    f.setOnClickListener(x -> open(u, "album"));
                    v = f;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(401));
                    lp.leftMargin = side; lp.rightMargin = side;
                    content.addView(f, lp);
                    break;
                }
                case "media": {
                    LinearLayout col = new LinearLayout(c);
                    col.setOrientation(LinearLayout.VERTICAL);
                    String ttl = s.optString("title", "");
                    if (videosAnchor == null && (ttl.toLowerCase().contains("video") || "videos".equals(s.optString("id")))) videosAnchor = col; // t290
                    if (!ttl.isEmpty()) {
                        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, dp(28));
                        TextView tv = text(c, ttl, 15, true, text(dk), 0, false);
                        tv.setPadding(0, dp(4), 0, 0);
                        col.addView(tv, tl);
                    }
                    JSONArray items = s.optJSONArray("items");
                    int tw = (inner - dp(8)) / 2;
                    LinearLayout row = null;
                    for (int k = 0; items != null && k < items.length(); k++) {
                        JSONObject it = items.optJSONObject(k);
                        if (k % 2 == 0) {
                            row = new LinearLayout(c);
                            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                            if (k > 0) rl.topMargin = dp(8);
                            col.addView(row, rl);
                        }
                        float asp = 9f / 16f;
                        try { String[] x = it.optString("aspect", "9:16").split("[:/]"); asp = Float.parseFloat(x[0].trim()) / Float.parseFloat(x[1].trim()); } catch (Exception ignore) {}
                        View tile = tile(c, it, k);
                        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(tw, Math.round(tw / asp));
                        if (k % 2 == 1) tl.leftMargin = dp(8);
                        row.addView(tile, tl);
                    }
                    v = col;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.leftMargin = side; lp.rightMargin = side;
                    content.addView(col, lp);
                    break;
                }
                case "report": {
                    TextView r = text(c, s.optString("label", "Report"), 13, false, muted(dk), 0, false);
                    r.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
                    final String u = webOf(s);
                    r.setOnClickListener(x -> open(u, "report"));
                    v = r;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(28));
                    lp.gravity = Gravity.END;
                    lp.rightMargin = side;
                    content.addView(r, lp);
                    break;
                }
                default:
                    continue; // unknown section types are skipped
            }
            if (v != null && gap > 0 && !"head".equals(t)) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
                lp.topMargin += dp(gap);
                v.setLayoutParams(lp);
            }
            prev = t;
        }
        View end = new View(c);
        content.addView(end, new LinearLayout.LayoutParams(-1, dp(24)));
        title.setText(name);
        content.post(() -> { updateBar(); updateVideos(); });
        if (scrollToVideos && videosAnchor != null) { scrollToVideos = false; PriveDebugLog.log("nativesite: " + logName() + " opened at Videos"); content.postDelayed(this::scrollToAnchor, 150); }
    }

    static void clip(View v, final int r) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View x, Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), r); }
        });
        v.setClipToOutline(true);
    }

    static void blur(View v, float r) {
        if (Build.VERSION.SDK_INT >= 31) v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(r), dp(r), android.graphics.Shader.TileMode.CLAMP));
    }

    static TextView pill(Context c, String s, int color, float radius) {
        TextView p = text(c, s, 12, true, color, 0, false);
        p.setGravity(Gravity.CENTER);
        p.setPadding(dp(11), 0, dp(11), 0);
        p.setBackground(rounded(0xB80A0806, radius, 0));
        return p;
    }

    static String unlockText(JSONObject it) {
        String price = it.optString("lock_label", "").trim();
        return price.matches("(?i).*\\d.*(coin|star|credit).*") ? "Unlock \u00B7 " + price : "Unlock";
    }

    View tile(Context c, JSONObject it, int index) {
        FrameLayout f = new FrameLayout(c);
        clip(f, dp(6));
        f.setBackgroundColor(0xFF14110A);
        boolean locked = it.optBoolean("locked");
        String poster = resolve(it.optString("poster", null));
        String video = !locked && "video".equals(it.optString("kind")) ? resolve(it.optString("video", null)) : null;
        PVid pv = new PVid(c, poster, video);
        if (locked) blur(pv, 14);
        f.addView(pv, new FrameLayout.LayoutParams(-1, -1));
        if (video != null) vids.add(pv);
        if (locked) {
            View dim = new View(c);
            dim.setBackgroundColor(0x6608090E);
            f.addView(dim, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout mid = new LinearLayout(c);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setGravity(Gravity.CENTER_HORIZONTAL);
            // b29 (Mark 12:57, Unlock option C): one gold pill with a coin icon and the full label with the price, sized to its text
            String ul = unlockText(it);
            PriveUnlockPill u = new PriveUnlockPill(c, ul);
            u.setTag("prive-unlock-pill");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            mid.addView(u, lp);
            PriveDebugLog.log("nativesite: " + logName() + " unlock pill '" + ul + "'");
            mid.setPadding(dp(8), 0, dp(8), 0);
            f.addView(mid, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }
        String tag = it.optString("tag", "");
        if (!tag.isEmpty()) {
            TextView p = pill(c, tag, 0xFFF0C060, dp(12));
            p.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
            p.setMinWidth(dp(41));
            f.addView(p, new FrameLayout.LayoutParams(-2, dp(24), Gravity.TOP | Gravity.START) {{ leftMargin = dp(8); topMargin = dp(8); }});
        }
        String dur = it.optString("duration", "");
        if (!dur.isEmpty()) {
            TextView p = pill(c, dur, 0xFFFFFFFF, dp(10.5f));
            p.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
            p.setPadding(dp(7), 0, dp(7), 0);
            f.addView(p, new FrameLayout.LayoutParams(-2, dp(21), Gravity.BOTTOM | Gravity.END) {{ rightMargin = dp(8); bottomMargin = dp(8); }});
        }
        f.setContentDescription(locked ? unlockText(it) : "Media");
        final String u = webOf(it);
        final JSONObject item = it;
        f.setOnClickListener(x -> { if (locked) host.openUnlock(profileId, item, u, logName() + " media unlock"); else open(u, "media"); });
        if (locked) f.setOnTouchListener((v, e) -> { // Unlock C pressed: the pill scales to .96
            View pill = v.findViewWithTag("prive-unlock-pill");
            if (pill != null) { int a = e.getActionMasked(); float k = a == android.view.MotionEvent.ACTION_DOWN ? 0.96f : (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL ? 1f : pill.getScaleX()); pill.setScaleX(k); pill.setScaleY(k); }
            return false;
        });
        return f;
    }

    // ---------------- bar / status bar / video

    void updateBar() {
        if (scroll == null) return;
        int y = scroll.getScrollY();
        float t = hasCover ? Math.max(0f, Math.min(1f, (y - dp(300)) / (float) dp(80))) : 1f;
        int a = Math.round(0xEE * t);
        bar.setBackgroundColor(0); // t290: no title bar; only a page-colour backdrop under the status bar once the cover has scrolled away
        // t3232 (b29): the fade covers the status bar AND the round back button's row, so the back arrow never sits on top of the
        // name / text that scrolls under it (Mark's phone: "back arrow overlapping the name"); see-through over the cover
        if (scrimExtra != dp(64)) { scrimExtra = dp(64); applyInsetsScrimOnly(); }
        setScrim(t);
        title.setAlpha(t);
        title.setTextColor(text(host.dark));
        boolean under = hasCover && t < 0.5f;
        if (under != coverUnderStatus || !statusApplied) { coverUnderStatus = under; applyStatusBar(); }
    }

    boolean statusApplied;

    /** Light status-bar icons over the dark cover; the theme's normal icons otherwise. */
    void applyStatusBar() {
        if (!active || host.getVisibility() != VISIBLE) return;
        try {
            host.setNativeStatus(!host.dark && !coverUnderStatus);
            statusApplied = true;
        } catch (Throwable ignore) {}
    }

    @Override void applyStatus() { statusApplied = false; if (scroll != null) updateBar(); } // own rule: light icons over the cover

    @Override void setActive(boolean on) {
        active = on;
        if (scroll == null) return;
        if (on) { statusApplied = false; updateBar(); }
        else {
            if (host.getVisibility() == VISIBLE) host.setNativeStatus(!host.dark);
        }
        updateVideos();
    }

    @Override void updateVideos() {
        if (scroll == null) return;
        int playing = 0;
        int[] sl = new int[2];
        scroll.getLocationOnScreen(sl);
        int top = sl[1], bottom = sl[1] + scroll.getHeight() - host.bottomInset;
        int[] vl = new int[2];
        for (PVid v : vids) {
            v.getLocationOnScreen(vl);
            int vis = Math.min(vl[1] + v.getHeight(), bottom) - Math.max(vl[1], top);
            if (active && host.getVisibility() == VISIBLE && v.getHeight() > 0 && vis > v.getHeight() * 0.4f && playing < 4) { v.play(); playing++; }
            else v.stop();
        }
    }

    @Override void debugScroll(int y) {
        if (scroll != null) scroll.scrollTo(0, dp(y));
        updateBar();
        updateVideos();
    }

    /** Poster + muted looping video (TextureView, only while on screen). */
    static class PVid extends FrameLayout implements TextureView.SurfaceTextureListener {
        final ImageView poster;
        final String videoUrl;
        TextureView texture;
        MediaPlayer player;
        Surface surface;
        boolean wantPlay;

        PVid(Context c, String posterUrl, String video) {
            super(c);
            videoUrl = video;
            poster = new ImageView(c);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(poster, new LayoutParams(-1, -1));
            if (posterUrl != null) loadImage(posterUrl, poster);
        }

        void play() {
            if (videoUrl == null || wantPlay) return;
            wantPlay = true;
            if (texture == null) {
                texture = new TextureView(getContext());
                texture.setAlpha(0f);
                texture.setSurfaceTextureListener(this);
                addView(texture, new LayoutParams(-1, -1));
            } else if (texture.isAvailable()) startPlayer(texture.getSurfaceTexture());
        }

        void stop() {
            if (!wantPlay && texture == null) return;
            wantPlay = false;
            releasePlayer();
            if (texture != null) { removeView(texture); texture = null; }
        }

        private void startPlayer(SurfaceTexture st) {
            if (!wantPlay || player != null || videoUrl == null) return;
            try {
                surface = new Surface(st);
                final MediaPlayer mp = new MediaPlayer();
                player = mp;
                mp.setSurface(surface);
                mp.setLooping(true);
                mp.setVolume(0f, 0f);
                mp.setDataSource(videoUrl);
                mp.setOnPreparedListener(x -> {
                    if (player != x) return;
                    int vw = x.getVideoWidth(), vh = x.getVideoHeight();
                    if (vw > 0 && vh > 0 && texture != null && texture.getWidth() > 0) {
                        float sx = texture.getWidth() / (float) vw, sy = texture.getHeight() / (float) vh, s = Math.max(sx, sy);
                        android.graphics.Matrix mx = new android.graphics.Matrix();
                        mx.setScale(vw * s / texture.getWidth(), vh * s / texture.getHeight(), texture.getWidth() / 2f, texture.getHeight() / 2f);
                        texture.setTransform(mx);
                    }
                    x.start();
                });
                mp.setOnInfoListener((x, what, extra) -> {
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && texture != null) texture.animate().alpha(1f).setDuration(200).start();
                    return false;
                });
                mp.setOnErrorListener((x, w, e) -> { PriveDebugLog.log("nativesite: video error " + w); releasePlayer(); return true; });
                mp.prepareAsync();
            } catch (Throwable e) {
                releasePlayer();
            }
        }

        private void releasePlayer() {
            if (player != null) { try { player.release(); } catch (Throwable ignore) {} player = null; }
            if (surface != null) { surface.release(); surface = null; }
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { startPlayer(st); }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { releasePlayer(); return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
    }
}
