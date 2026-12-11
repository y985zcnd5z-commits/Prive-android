/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A5; Android port of PriveSiteUI / Hub / Collection / Detail controllers): one native website screen drawn
 * from the website's manifest. Kinds: hub (sections of tiles, live badge counters every refresh_s), collection (load,
 * items_path, filter chips with counts, client-side accent-folded search or search.param, rows with image / tags / badge,
 * panels, cursor paging, open), detail (info / fields / list / actions / media sections; each field change saves at once,
 * save.send "all", Reset, call with confirm). Loading / error states with "Try again" and "Open on website"; a refused
 * sign-in opens the screen's web page. Accent: team / creator = pink, fan = gold. All text comes from the manifest.
 */
package org.telegram.prive;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.Switch;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveSiteScreenActivity extends PriveNativeActivity {

    private static final List<WeakReference<PriveSiteScreenActivity>> live = new ArrayList<>();

    /** Closes every native website screen (web fallback goes to the Website tab / an in-app web screen). */
    public static void finishAll() {
        for (WeakReference<PriveSiteScreenActivity> w : new ArrayList<>(live)) { PriveSiteScreenActivity a = w.get(); if (a != null && !a.isFinishing()) { a.finish(); a.overridePendingTransition(0, 0); } }
        live.clear();
    }

    private PriveSiteManifest manifest;
    private PriveSiteClient client;
    private String screenId, kind;
    private JSONObject screen;
    private final Map<String, String> params = new HashMap<>();
    private boolean loaded, loading;
    private String errorText;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean resumed;
    /** t289 (LCWT-155): the tapped website address when opened from a link: a failed first load opens it on the web instead. */
    private String webLink;
    private final Runnable watchdog = () -> { if (!loaded && webLink != null && !isFinishing()) { PriveDebugLog.log("siteapp: " + screenId + " timed out -> web"); linkFailed(null); } };

    // hub
    private final List<Object[]> hubSections = new ArrayList<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private final Runnable hubTick = new Runnable() { @Override public void run() { if (resumed && "hub".equals(kind)) loadCounts(true); } };
    // collection
    private final List<JSONObject> items = new ArrayList<>();
    private JSONObject rootJson = new JSONObject();
    private String nextCursor, filterId, query = "";
    private boolean loadingMore;
    private LinearLayout fixedTop;
    private LinearLayout chipsRow;
    // detail
    private JSONObject data = new JSONObject();
    private final Map<Integer, JSONObject> extra = new HashMap<>();
    private final List<JSONObject> sections = new ArrayList<>();

    @Override protected boolean closeStyle() { return getIntent().getBooleanExtra("root", false); }
    @Override protected boolean pullToRefresh() { return true; }
    @Override protected void onPulled() { reload(); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String origin = getIntent().getStringExtra("origin");
        screenId = getIntent().getStringExtra("screen");
        webLink = getIntent().getStringExtra("webLink");
        try {
            JSONObject p = new JSONObject(getIntent().getStringExtra("params"));
            for (Iterator<String> it = p.keys(); it.hasNext(); ) { String k = it.next(); params.put(k, p.optString(k)); }
        } catch (Exception ignore) {}
        manifest = PriveSiteManifest.cached(origin);
        screen = manifest == null ? null : manifest.nativeScreen(screenId);
        accent = PriveNativeUi.accent(screen == null ? null : screen.optString("audience", null));
        super.onCreate(savedInstanceState);
        live.add(new WeakReference<>(this));
        if (screen == null) { // process restarted / manifest expired: read it again
            body.addView(spinner());
            Utilities.globalQueue.postRunnable(() -> {
                PriveSiteManifest m = PriveSiteManifest.load(origin, false);
                AndroidUtilities.runOnUIThread(() -> {
                    if (m == null || m.nativeScreen(screenId) == null) { finish(); String w = webLink != null ? webLink : origin; if (w != null) { PriveSiteApp.allowWeb(w); PriveSiteApp.openWeb(this, w); } return; }
                    manifest = m; screen = m.nativeScreen(screenId); accent = PriveNativeUi.accent(screen.optString("audience", null));
                    start();
                });
            });
            return;
        }
        start();
    }

    private boolean big290;
    private TextView bigTitle;

    @Override protected void setScreenTitle(String t) {
        super.setScreenTitle(t);
        if (bigTitle != null) { bigTitle.setText(t == null ? "" : t); bigTitle.setVisibility(t == null || t.isEmpty() ? View.GONE : View.VISIBLE); }
    }

    private void start() {
        client = PriveSiteClient.client(manifest);
        kind = screen.optString("kind");
        filterId = params.get("filter");
        if (filterId == null && screen.has("initial_filter")) filterId = screen.optString("initial_filter");
        applyColors();
        big290 = !"thread".equals(kind); // t290: see-through bar without title or globe, big page title in the page (conversations keep the bar title)
        if (big290) {
            titleView.setVisibility(View.INVISIBLE);
            bigTitle = PriveNativeUi.label(this, "", 28, PriveNativeUi.text(), true);
            bigTitle.setPadding(dp(20), dp(2), dp(20), dp(10));
        }
        String t = screen.optString("title", "");
        setScreenTitle(t.contains("{") ? "" : t);
        if (!big290 && webUrl() != null) { rightButton.setVisibility(View.VISIBLE); rightButton.setOnClickListener(v -> openWebPressed()); }
        if (isList()) buildFixedTop();
        if (big290 && isList()) root.addView(bigTitle, 1);
        if ("thread".equals(kind) && screen.optJSONObject("reply") != null) buildComposer();
        if ("thread".equals(kind)) buildThreadBar();
        reload();
    }

    @Override protected void onResume() { super.onResume(); resumed = true; if (loaded && "hub".equals(kind)) loadCounts(true); if ("thread".equals(kind)) schedulePoll(); }
    @Override protected void onPause() { super.onPause(); resumed = false; handler.removeCallbacks(hubTick); handler.removeCallbacks(threadPoll); }
    @Override protected void onDestroy() {
        handler.removeCallbacks(hubTick);
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(threadPoll);
        for (Iterator<WeakReference<PriveSiteScreenActivity>> it = live.iterator(); it.hasNext(); ) { PriveSiteScreenActivity a = it.next().get(); if (a == null || a == this) it.remove(); }
        super.onDestroy();
    }

    private String webUrl() { return manifest == null ? null : manifest.webUrl(screenId, params); }

    private void openWebPressed() { String u = webUrl(); if (u != null) PriveSiteApp.openWeb(this, u); }

    // ---- loading ----

    private void reload() {
        if (loading || client == null) return;
        loading = true;
        if (!loaded) { body.removeAllViews(); body.addView(spinner()); }
        if (webLink != null && !loaded) { handler.removeCallbacks(watchdog); handler.postDelayed(watchdog, 25_000); } // t289: never a screen that just spins
        Utilities.globalQueue.postRunnable(() -> {
            PriveSiteClient.SiteError err = null;
            Object result = null;
            try {
                client.ready();
                if (screen.has("visible_if") && !PriveSiteJson.eval(screen.opt("visible_if"), null, client.me(), params)) throw new PriveSiteClient.SiteError(false, 403, null);
                result = fetch();
            } catch (PriveSiteClient.SiteError e) { err = e; } catch (Exception e) { err = new PriveSiteClient.SiteError(false, 500, "Something went wrong. Try again."); }
            final PriveSiteClient.SiteError fe = err; final Object fr = result;
            AndroidUtilities.runOnUIThread(() -> {
                loading = false;
                if (refresher != null) refresher.setRefreshing(false);
                if (isFinishing()) return;
                if (fe != null) {
                    if (!loaded && webLink != null) { PriveDebugLog.log("siteapp: " + screenId + " load failed (" + fe.status + ") -> web"); linkFailed(fe); return; }
                    if (fe.needsWeb && !loaded && webUrl() != null) {
                        PriveDebugLog.log("siteapp: " + screenId + " -> web (" + fe.text() + ")");
                        String u = webUrl();
                        finish();
                        PriveSiteApp.openWeb(this, u);
                        return;
                    }
                    PriveDebugLog.log("siteapp: " + screenId + " failed");
                    if (loaded) PriveNativeUi.toast(this, fe.text()); else { errorText = fe.text(); renderError(); }
                    return;
                }
                if (webLink != null && fr == null) { linkFailed(null); return; }
                handler.removeCallbacks(watchdog);
                try { apply(fr); } catch (Throwable t) { if (!loaded && webLink != null) { linkFailed(null); return; } throw t; }
                loaded = true;
                errorText = null;
                PriveDebugLog.log("siteapp: " + screenId + " shown");
                render();
                if ("hub".equals(kind)) { handler.removeCallbacks(hubTick); handler.postDelayed(hubTick, refreshMs()); }
            });
        });
    }

    /** t289: the native screen opened from a link could not load: the tapped address opens on the web, once. */
    private void linkFailed(PriveSiteClient.SiteError e) {
        String u = webLink;
        if (u == null) return;
        webLink = null;
        handler.removeCallbacks(watchdog);
        PriveSiteApp.noteNativeFailure(screenId, e);
        PriveSiteApp.allowWeb(u);
        finish();
        overridePendingTransition(0, 0);
        PriveSiteApp.openWeb(this, u);
    }

    private long refreshMs() { Double r = PriveSiteJson.number(screen.opt("refresh_s")); return (long) (Math.max(15, r == null ? 45 : r) * 1000); }

    /** Background thread: returns the data for apply(). */
    private Object fetch() throws PriveSiteClient.SiteError {
        if ("hub".equals(kind)) {
            List<Object[]> out = new ArrayList<>();
            JSONArray secs = screen.optJSONArray("sections");
            for (int i = 0; secs != null && i < secs.length(); i++) {
                JSONObject s = secs.optJSONObject(i);
                if (s == null) continue;
                List<JSONObject> tiles = new ArrayList<>();
                JSONArray ts = s.optJSONArray("tiles");
                for (int k = 0; ts != null && k < ts.length(); k++) { JSONObject t = ts.optJSONObject(k); if (t != null && PriveSiteJson.eval(t.opt("visible_if"), null, client.me(), params)) tiles.add(t); }
                if (!tiles.isEmpty()) out.add(new Object[]{s.optString("title", null), tiles});
            }
            return new Object[]{out, fetchCounts(out)};
        }
        if (isList()) {
            JSONObject json = client.request("GET", collectionPath(null), null);
            return json;
        }
        if ("form".equals(kind)) {
            String lp = PriveSiteClient.path(screen.opt("load"));
            return lp == null ? new JSONObject() : client.request("GET", PriveSiteJson.fill(lp, new Object[]{params}, true), null);
        }
        if ("thread".equals(kind)) return client.request("GET", threadPath(), null);
        // detail
        String path = PriveSiteJson.fill(PriveSiteClient.path(screen.opt("load")), new Object[]{params}, true);
        JSONObject json = client.request("GET", path, null);
        String dp = PriveSiteJson.string(PriveSiteJson.get(screen, "load.data_path"));
        if (dp != null && PriveSiteJson.get(json, dp) instanceof JSONObject) json = (JSONObject) PriveSiteJson.get(json, dp);
        List<JSONObject> secs = new ArrayList<>();
        JSONArray all = screen.optJSONArray("sections");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject s = all.optJSONObject(i);
            if (s == null) continue;
            String type = s.optString("type");
            if (!"info".equals(type) && !"fields".equals(type) && !"list".equals(type) && !"actions".equals(type) && !"media".equals(type)) continue;
            if (PriveSiteJson.eval(s.opt("visible_if"), json, client.me(), params)) secs.add(s);
        }
        Map<Integer, JSONObject> ex = new HashMap<>();
        for (int i = 0; i < secs.size(); i++) {
            String src = PriveSiteClient.path(secs.get(i).opt("source"));
            if (src == null) continue;
            try { ex.put(i, client.request("GET", PriveSiteJson.fill(src, new Object[]{json, params}, true), null)); } catch (Exception ignore) {}
        }
        return new Object[]{json, secs, ex};
    }

    @SuppressWarnings("unchecked")
    private void apply(Object r) {
        if ("hub".equals(kind)) {
            Object[] a = (Object[]) r;
            hubSections.clear(); hubSections.addAll((List<Object[]>) a[0]);
            counts.putAll((Map<String, Integer>) a[1]);
        } else if ("form".equals(kind)) {
            applyForm((JSONObject) r);
        } else if ("thread".equals(kind)) {
            applyThread((JSONObject) r);
        } else if (isList()) {
            rootJson = (JSONObject) r;
            items.clear();
            addItems(rootJson);
        } else {
            Object[] a = (Object[]) r;
            data = (JSONObject) a[0];
            sections.clear(); sections.addAll((List<JSONObject>) a[1]);
            extra.clear(); extra.putAll((Map<Integer, JSONObject>) a[2]);
            if (screen.has("title")) setScreenTitle(PriveSiteJson.fill(screen.optString("title"), data, params));
        }
    }

    // ---- hub ----

    @SuppressWarnings("unchecked")
    private Map<String, Integer> fetchCounts(List<Object[]> secs) {
        Map<String, JSONObject> byPath = new HashMap<>();
        Map<String, Integer> out = new HashMap<>();
        for (Object[] s : secs) for (JSONObject t : (List<JSONObject>) s[1]) {
            JSONObject b = t.optJSONObject("badge");
            String p = b == null ? null : PriveSiteClient.path(b);
            if (p == null) continue;
            String key = PriveSiteJson.fill(p, new Object[]{params}, true);
            if (!byPath.containsKey(key)) { JSONObject j = null; try { j = client.request("GET", key, null); } catch (Exception ignore) {} byPath.put(key, j); }
            JSONObject j = byPath.get(key);
            Double n = j == null ? null : PriveSiteJson.value(b.has("value") ? b.opt("value") : "count", j);
            if (n != null) out.put(t.optString("id"), n.intValue());
        }
        return out;
    }

    private void loadCounts(boolean schedule) {
        handler.removeCallbacks(hubTick);
        final List<Object[]> secs = new ArrayList<>(hubSections);
        Utilities.globalQueue.postRunnable(() -> {
            Map<String, Integer> c = fetchCounts(secs);
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                counts.putAll(c);
                render();
                if (schedule && resumed) handler.postDelayed(hubTick, refreshMs());
            });
        });
    }

    @SuppressWarnings("unchecked")
    private void renderHub() {
        for (Object[] s : hubSections) {
            LinearLayout card = PriveNativeUi.card(this);
            for (JSONObject t : (List<JSONObject>) s[1]) {
                Integer n = counts.get(t.optString("id"));
                TextView badge = PriveNativeUi.badge(this, n == null ? 0 : n, accent);
                ImageView icon = PriveNativeUi.icon(this, t.optString("icon", ""), accent);
                LinearLayout row = PriveNativeUi.row(this, icon, t.optString("title", ""), t.optString("subtitle", null), null, badge, v -> openSpec(t.opt("open"), new Object[]{params}, null), badge == null);
                row.setContentDescription(t.optString("title", "") + (badge != null ? ", " + badge.getText() : ""));
                PriveNativeUi.addRow(card, row);
            }
            addSection((String) s[0], card, null);
        }
    }

    // ---- collection ----

    private JSONObject load() { JSONObject l = screen.optJSONObject("load"); return l == null ? new JSONObject() : l; }
    private JSONObject rowSpec() { JSONObject r = screen.optJSONObject("row"); return r == null ? new JSONObject() : r; }
    private JSONArray filters() { JSONArray f = screen.optJSONArray("filters"); return f == null ? new JSONArray() : f; }
    private JSONObject search() { return screen.optJSONObject("search"); }

    private String collectionPath(String cursor) {
        String p = PriveSiteJson.fill(PriveSiteClient.path(load()), new Object[]{params}, true);
        android.net.Uri.Builder q = new android.net.Uri.Builder();
        boolean any = false;
        JSONObject lq = load().optJSONObject("query");
        if (lq != null) for (Iterator<String> it = lq.keys(); it.hasNext(); ) { String k = it.next(); String v = PriveSiteJson.fill(PriveSiteJson.string(lq.opt(k)), params); if (!v.isEmpty()) { q.appendQueryParameter(k, v); any = true; } }
        if (search() != null && search().has("param") && !query.isEmpty()) { q.appendQueryParameter(search().optString("param"), query); any = true; }
        JSONObject f = filter(filterId);
        if (f != null && f.optJSONObject("query") != null) { JSONObject fq = f.optJSONObject("query"); for (Iterator<String> it = fq.keys(); it.hasNext(); ) { String k = it.next(); q.appendQueryParameter(k, fq.optString(k)); any = true; } }
        String cp = PriveSiteJson.string(PriveSiteJson.get(screen, "paging.param"));
        if (cursor != null && cp != null) { q.appendQueryParameter(cp, cursor); any = true; }
        if (any) p += (p.contains("?") ? "&" : "?") + q.build().getEncodedQuery();
        return p;
    }

    private void addItems(JSONObject json) {
        Object a = PriveSiteJson.get(json, screen.optString("items_path", "items"));
        if (a instanceof JSONArray) for (int i = 0; i < ((JSONArray) a).length(); i++) { JSONObject o = ((JSONArray) a).optJSONObject(i); if (o != null) items.add(o); }
        String np = PriveSiteJson.string(PriveSiteJson.get(screen, "paging.next_path"));
        nextCursor = np == null ? null : PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(json, np)));
    }

    private JSONObject filter(String id) {
        if (id == null) return null;
        for (int i = 0; i < filters().length(); i++) { JSONObject f = filters().optJSONObject(i); if (f != null && id.equals(f.optString("id"))) return f; }
        return null;
    }

    private boolean passesFilter(JSONObject item, String id) {
        JSONObject f = filter(id);
        return f == null || PriveSiteJson.eval(f.opt("when"), item, client.me(), params);
    }

    private boolean passesSearch(JSONObject item) {
        if (query.isEmpty() || search() == null || search().has("param")) return true;
        JSONArray fields = search().optJSONArray("fields");
        if (fields == null) fields = new JSONArray().put("title").put("name");
        String q = PriveSiteJson.fold(query);
        for (int i = 0; i < fields.length(); i++) if (PriveSiteJson.fold(PriveSiteJson.string(PriveSiteJson.get(item, fields.optString(i)))).contains(q)) return true;
        return false;
    }

    private List<JSONObject> shown() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject i : items) if (passesFilter(i, filterId) && passesSearch(i)) out.add(i);
        return out;
    }

    private void buildFixedTop() {
        fixedTop = new LinearLayout(this);
        fixedTop.setOrientation(LinearLayout.VERTICAL);
        if (search() != null) {
            EditText s = new EditText(this);
            s.setHint(search().optString("placeholder", "Search"));
            s.setSingleLine(true);
            s.setTextSize(15);
            s.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            s.setPadding(dp(14), dp(8), dp(14), dp(8));
            s.setContentDescription("Search");
            s.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence a, int b, int c, int d) {}
                public void onTextChanged(CharSequence a, int b, int c, int d) {}
                public void afterTextChanged(Editable e) {
                    String q = e.toString().trim();
                    if (q.equals(query)) return;
                    query = q;
                    if (search().has("param")) { handler.removeCallbacks(searchRun); handler.postDelayed(searchRun, 350); } else render();
                }
            });
            s.setTag("search");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(40));
            lp.leftMargin = lp.rightMargin = dp(16); lp.topMargin = dp(4);
            fixedTop.addView(s, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(this);
        chipsRow.setPadding(dp(16), dp(8), dp(16), dp(8));
        hs.addView(chipsRow);
        fixedTop.addView(hs);
        root.addView(fixedTop, 1);
        styleFixedTop();
    }

    private final Runnable searchRun = this::reload;

    private void styleFixedTop() {
        if (fixedTop == null) return;
        fixedTop.setBackgroundColor(PriveNativeUi.bar());
        View s = fixedTop.findViewWithTag("search");
        if (s instanceof EditText) {
            ((EditText) s).setTextColor(PriveNativeUi.text());
            ((EditText) s).setHintTextColor(PriveNativeUi.secondary());
            s.setBackground(PriveNativeUi.round(PriveNativeUi.pill(), 10));
        }
    }

    private void buildChips() {
        if (chipsRow == null) return;
        chipsRow.removeAllViews();
        for (int i = 0; i < filters().length(); i++) {
            JSONObject f = filters().optJSONObject(i);
            if (f == null || !PriveSiteJson.eval(f.opt("visible_if"), null, client.me(), params)) continue;
            String id = f.optString("id", null);
            boolean all = !f.has("when") && !f.has("query");
            boolean selected = all ? filterId == null || filterId.equals(id) && filter(id) != null && !filter(id).has("when") : id != null && id.equals(filterId);
            String label = f.optString("label", id == null ? "" : id);
            if (f.optBoolean("count", true)) { int n = 0; for (JSONObject it : items) if (passesFilter(it, id)) n++; label += "  " + n; }
            TextView c = PriveNativeUi.chip(this, label, selected, accent, v -> {
                filterId = all ? null : id;
                if (f.has("query")) reload();
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chipsRow.addView(c, lp);
        }
        ((View) chipsRow.getParent()).setVisibility(chipsRow.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void renderCollection() {
        styleFixedTop();
        buildChips();
        JSONArray panels = screen.optJSONArray("panels");
        if (panels != null && panels.length() > 0) {
            LinearLayout pc = PriveNativeUi.card(this);
            for (int i = 0; i < panels.length(); i++) {
                JSONObject p = panels.optJSONObject(i);
                if (p == null || !PriveSiteJson.eval(p.opt("visible_if"), null, client.me(), params)) continue;
                Double n = PriveSiteJson.value(p.opt("count"), rootJson);
                TextView b = PriveNativeUi.badge(this, n == null ? 0 : n.intValue(), accent);
                PriveNativeUi.addRow(pc, PriveNativeUi.row(this, null, PriveSiteJson.fill(p.optString("title"), rootJson, params), p.has("subtitle") ? PriveSiteJson.fill(p.optString("subtitle"), rootJson, params) : null, null, b, v -> openSpec(p.opt("open"), new Object[]{rootJson, params}, null), b == null));
            }
            if (pc.getChildCount() > 0) addSection(null, pc, null);
        }
        List<JSONObject> shown = shown();
        LinearLayout card = PriveNativeUi.card(this);
        JSONObject row = rowSpec();
        if (shown.isEmpty()) {
            TextView t = PriveNativeUi.label(this, screen.optString("empty_text", "Nothing here yet."), 15, PriveNativeUi.secondary(), false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(16), dp(16), dp(16));
            PriveNativeUi.addRow(card, t);
        }
        for (JSONObject item : shown) {
            Object[] scopes = {item, params};
            List<Object[]> tags = new ArrayList<>();
            JSONArray ts = row.optJSONArray("tags");
            for (int k = 0; ts != null && k < ts.length(); k++) {
                JSONObject t = ts.optJSONObject(k);
                if (t != null && PriveSiteJson.eval(t.opt("when"), item, client.me(), params)) tags.add(new Object[]{PriveSiteJson.fill(t.optString("label"), scopes, false), PriveNativeUi.tagColor(t.optString("style", null), accent)});
            }
            String title = PriveSiteJson.fill(row.optString("title", "{title}"), scopes, false);
            String sub = row.has("subtitle") ? PriveSiteJson.fill(row.optString("subtitle"), scopes, false) : null;
            View img = null;
            if (row.has("image")) {
                String u = PriveSiteJson.string(PriveSiteJson.get(item, row.optString("image")));
                if (u != null && !u.startsWith("http")) u = PriveSiteManifest.resolve(manifest.origin, u);
                img = PriveNativeUi.avatar(this, u, title, 30, true, accent);
            }
            Double bn = row.has("badge") ? PriveSiteJson.value(row.opt("badge"), item) : null;
            TextView badge = bn == null ? null : PriveNativeUi.badge(this, bn.intValue(), accent);
            Object open = row.has("open") ? row.opt("open") : screen.opt("open");
            // t289 (M4 queue): row actions = the iPhone's swipe buttons / long-press menu -> trailing "more" button + long press
            final List<JSONObject> acts = rowActions(item);
            View trailing = badge;
            if (!acts.isEmpty()) {
                ImageView more = PriveNativeUi.icon(this, "ellipsis", accent);
                more.setContentDescription("Actions");
                more.setPadding(dp(8), dp(8), dp(8), dp(8));
                more.setOnClickListener(x -> showRowActions(acts, item));
                if (badge != null) { LinearLayout tw = new LinearLayout(this); tw.setGravity(Gravity.CENTER_VERTICAL); tw.addView(badge); tw.addView(more, new LinearLayout.LayoutParams(dp(36), dp(36))); trailing = tw; }
                else trailing = more;
            }
            LinearLayout r = PriveNativeUi.row(this, img, title, sub, PriveNativeUi.tags(tags), trailing, open == null ? null : v -> openSpec(open, scopes, item), open != null && trailing == null);
            if (!acts.isEmpty()) r.setOnLongClickListener(v -> { showRowActions(acts, item); return true; });
            r.setContentDescription(title);
            PriveNativeUi.addRow(card, r);
        }
        if (nextCursor != null && !shown.isEmpty()) {
            PriveNativeUi.addRow(card, PriveNativeUi.row(this, null, "Loading more\u2026", null, null, null, null, false));
            loadMore();
        }
        String footer = !shown.isEmpty() && screen.has("footer") ? PriveSiteJson.fill(screen.optString("footer"), new Object[]{mapOf("count", shown.size()), rootJson, params}, false) : null;
        addSection(null, card, footer);
    }

    // ===================== t289 (M5): kind "form" (iPhone PriveSiteFormController) =====================
    private JSONObject formRoot = new JSONObject();
    private final Map<String, Object> formValues = new HashMap<>();
    private final java.util.Set<String> formDirty = new java.util.HashSet<>();
    private String formUploading, formPickingKey;
    private static final int PICK_PHOTO = 4711;

    private List<Object[]> formSections() {
        List<Object[]> out = new ArrayList<>();
        JSONArray raw = screen.optJSONArray("sections");
        if ((raw == null || raw.length() == 0) && screen.optJSONArray("fields") != null) { raw = new JSONArray(); raw.put(mapOf("fields", screen.optJSONArray("fields"))); }
        Object me = client.me();
        for (int i = 0; raw != null && i < raw.length(); i++) {
            JSONObject sec = raw.optJSONObject(i);
            if (sec == null || !PriveSiteJson.eval(sec.opt("visible_if"), formRoot, me, params)) continue;
            List<JSONObject> fields = new ArrayList<>();
            JSONArray fs = sec.optJSONArray("fields");
            for (int k = 0; fs != null && k < fs.length(); k++) { JSONObject f = fs.optJSONObject(k); if (f != null && PriveSiteJson.eval(f.opt("visible_if"), formRoot, me, params)) fields.add(f); }
            if (fields.isEmpty()) continue;
            out.add(new Object[]{sec.has("title") ? PriveSiteJson.fill(sec.optString("title"), formRoot, params) : null, sec.has("footer") ? PriveSiteJson.fill(sec.optString("footer"), formRoot, params) : null, fields});
        }
        return out;
    }

    private List<JSONObject> formActions() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = screen.optJSONArray("actions");
        for (int i = 0; a != null && i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (x != null && PriveSiteJson.eval(x.opt("when"), formRoot, client.me(), params)) out.add(x); }
        return out;
    }

    @SuppressWarnings("unchecked")
    private void applyForm(JSONObject r) {
        formRoot = r == null ? new JSONObject() : r;
        Map<String, Object> v = new HashMap<>();
        for (Object[] sec : formSections()) for (JSONObject f : (List<JSONObject>) sec[2]) {
            String key = f.optString("key", null);
            if (key == null) continue;
            if (formDirty.contains(key) && formValues.containsKey(key)) { v.put(key, formValues.get(key)); continue; }
            Object val = PriveSiteJson.get(formRoot, f.optString("value_path", key));
            v.put(key, val == null ? JSONObject.NULL : val);
        }
        formValues.clear(); formValues.putAll(v);
        if (screen.has("title")) setScreenTitle(PriveSiteJson.fill(screen.optString("title"), formRoot, params));
        PriveDebugLog.log("siteapp: " + screenId + " form " + v.size() + " fields");
    }

    private void formSet(String key, Object v) { formValues.put(key, v); formDirty.add(key); }

    private JSONObject formValuesJson() {
        JSONObject o = new JSONObject();
        try { for (Map.Entry<String, Object> e : formValues.entrySet()) o.put(e.getKey(), e.getValue()); } catch (Exception ignore) {}
        return o;
    }

    private List<String[]> formOptions(JSONObject f) {
        JSONArray list = f.optJSONArray("options");
        if (f.has("options_path") && PriveSiteJson.get(formRoot, f.optString("options_path")) instanceof JSONArray) list = (JSONArray) PriveSiteJson.get(formRoot, f.optString("options_path"));
        List<String[]> out = new ArrayList<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            String id = PriveSiteJson.string(o.has("id") ? o.opt("id") : o.opt("value"));
            if (id == null) continue;
            String l = PriveSiteJson.string(o.opt("label"));
            out.add(new String[]{id, l == null ? id : l});
        }
        return out;
    }

    private String formDisplay(JSONObject f) {
        Object v = formValues.get(f.optString("key"));
        String type = f.optString("type", "text");
        if ("select".equals(type)) {
            String id = PriveSiteJson.string(v);
            for (String[] o : formOptions(f)) if (o[0].equals(id)) return o[1];
            return id == null || id.isEmpty() ? "Choose" : id;
        }
        if ("info".equals(type)) {
            if (f.has("format")) return PriveSiteJson.format(v, f.optString("format"));
            String t = PriveSiteJson.string(v);
            return t == null ? "\u2014" : t;
        }
        String t = PriveSiteJson.string(v);
        return t == null ? "" : t;
    }

    @SuppressWarnings("unchecked")
    private void renderForm() {
        for (Object[] sec : formSections()) {
            LinearLayout card = PriveNativeUi.card(this);
            for (JSONObject f : (List<JSONObject>) sec[2]) PriveNativeUi.addRow(card, formRow(f));
            addSection((String) sec[0], card, (String) sec[1]);
        }
        List<JSONObject> acts = formActions();
        if (!acts.isEmpty()) {
            LinearLayout card = PriveNativeUi.card(this);
            for (JSONObject a : acts) {
                String t = PriveSiteJson.fill(a.optString("title"), formRoot, params);
                LinearLayout r = PriveNativeUi.row(this, null, t, null, null, null, x -> formAction(a), a.has("open"));
                TextView tv = r.findViewWithTag("title");
                if (tv != null) tv.setTextColor("destructive".equals(a.optString("style")) ? PriveNativeUi.tagColor("red", accent) : accent);
                r.setContentDescription(t);
                PriveNativeUi.addRow(card, r);
            }
            addSection(null, card, null);
        }
        JSONObject sub = screen.optJSONObject("submit");
        if (sub != null) {
            TextView b = PriveNativeUi.primaryButton(this, sub.optString("title", "Save"), accent, v -> formSave());
            b.setContentDescription("Save");
            LinearLayout.LayoutParams lp = PriveNativeUi.cardParams();
            lp.topMargin = dp(14);
            body.addView(b, lp);
        }
    }

    private View formRow(JSONObject f) {
        final String key = f.optString("key");
        String type = f.optString("type", "text");
        String label = f.optString("label", key);
        boolean ro = PriveSiteJson.bool(f.opt("readonly"));
        switch (type) {
            case "text": case "number": case "textarea": {
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(16), dp(10), dp(16), dp(8));
                col.addView(PriveNativeUi.label(this, label, 13, PriveNativeUi.secondary(), false));
                EditText e = new EditText(this);
                e.setBackground(null);
                e.setPadding(0, dp(4), 0, dp(2));
                e.setTextSize(17);
                e.setTextColor(PriveNativeUi.text());
                e.setHintTextColor(PriveNativeUi.secondary());
                e.setHint(f.optString("placeholder", ""));
                e.setText(formDisplay(f));
                e.setEnabled(!ro);
                e.setContentDescription(label);
                if ("number".equals(type)) e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                else if ("textarea".equals(type)) { e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); e.setMinLines(3); e.setMaxLines(6); e.setGravity(Gravity.TOP | Gravity.START); }
                else e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                Double ml = PriveSiteJson.number(f.opt("max_length"));
                if (ml != null) e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(ml.intValue())});
                e.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
                    @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
                    @Override public void afterTextChanged(Editable ed) {
                        String t = ed.toString();
                        if ("number".equals(type)) { try { formSet(key, Double.parseDouble(t)); } catch (Exception x) { formSet(key, t); } }
                        else formSet(key, t);
                    }
                });
                col.addView(e, new LinearLayout.LayoutParams(-1, -2));
                return col;
            }
            case "toggle": {
                Switch sw = new Switch(this);
                sw.setChecked(PriveSiteJson.bool(formValues.get(key)));
                sw.setEnabled(!ro);
                sw.setContentDescription(label);
                tintSwitch(sw);
                sw.setOnCheckedChangeListener((b, on) -> {
                    formSet(key, on);
                    PriveDebugLog.log("siteapp: toggle " + key);
                    JSONObject save = f.optJSONObject("save");
                    if (save != null) performCall(save, new Object[]{mapOf("value", on), formValuesJson(), params}, false);
                });
                return PriveNativeUi.row(this, null, label, f.optString("help", null), null, sw, null, false);
            }
            case "select":
                return PriveNativeUi.row(this, null, label, formDisplay(f), null, null, ro ? null : v -> {
                    List<String[]> opts = formOptions(f);
                    CharSequence[] names = new CharSequence[opts.size()];
                    for (int i = 0; i < opts.size(); i++) names[i] = opts.get(i)[1];
                    new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle(label).setItems(names, (d, w) -> {
                        String id = opts.get(w)[0];
                        formSet(key, id);
                        JSONObject save = f.optJSONObject("save");
                        if (save != null) performCall(save, new Object[]{mapOf("value", id), formValuesJson(), params}, false);
                        render();
                    }).setNegativeButton("Cancel", null).show();
                }, !ro);
            case "photo": {
                boolean busy = key.equals(formUploading);
                String url = PriveSiteJson.string(PriveSiteJson.get(formRoot, f.optString("image_path", key)));
                View img = PriveNativeUi.avatar(this, url, label, 44, false, accent);
                return PriveNativeUi.row(this, img, label, busy ? "Uploading\u2026" : f.optString("help", "Tap to choose a new photo"), null, null, ro ? null : v -> pickFormPhoto(key), !ro);
            }
            default:
                return PriveNativeUi.row(this, null, label, formDisplay(f), null, null, null, false);
        }
    }

    private void tintSwitch(Switch sw) {
        int off = PriveNativeUi.dark() ? 0xFF6B5F62 : 0xFFBDB4B6;
        android.content.res.ColorStateList thumb = new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0xFFFFFFFF, 0xFFFFFFFF});
        android.content.res.ColorStateList track = new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accent, off});
        sw.setThumbTintList(thumb);
        sw.setTrackTintList(track);
    }

    private void formAction(JSONObject a) {
        if (a.has("open")) { openSpec(a.opt("open"), new Object[]{formRoot, params}, formRoot); return; }
        String t = PriveSiteJson.fill(a.optString("title"), formRoot, params);
        Object[] sc = {formValuesJson(), formRoot, params};
        Runnable go = () -> performCallThen(a, sc, () -> { if ("pop".equals(a.optString("after"))) finish(); });
        if (a.has("confirm")) dialog(null, PriveSiteJson.fill(a.optString("confirm"), sc, false), t, go, "Cancel");
        else go.run();
    }

    @SuppressWarnings("unchecked")
    private void formSave() {
        JSONObject sub = screen.optJSONObject("submit");
        if (sub == null) return;
        AndroidUtilities.hideKeyboard(getCurrentFocus());
        try {
            JSONObject s = new JSONObject(sub.toString());
            for (Object[] sec : formSections()) for (JSONObject f : (List<JSONObject>) sec[2]) {
                if (!PriveSiteJson.bool(f.opt("required"))) continue;
                String key = f.optString("key");
                String v = PriveSiteJson.string(formValues.get(key));
                if (v == null || v.trim().isEmpty()) { PriveNativeUi.toast(this, f.optString("label", key) + " is needed"); return; }
            }
            if (!s.has("body")) {
                JSONObject b = new JSONObject();
                for (Object[] sec : formSections()) for (JSONObject f : (List<JSONObject>) sec[2]) {
                    String t = f.optString("type", "text");
                    String key = f.optString("key", null);
                    if (key == null || "info".equals(t) || "photo".equals(t) || PriveSiteJson.bool(f.opt("readonly"))) continue;
                    Object v = formValues.get(key);
                    b.put(key, v == null ? JSONObject.NULL : v);
                }
                s.put("body", b);
            }
            if (!s.has("done_text")) s.put("done_text", "Saved");
            PriveDebugLog.log("siteapp: " + screenId + " save");
            Runnable go = () -> performCallThen(s, new Object[]{formValuesJson(), formRoot, params}, () -> { formDirty.clear(); if ("pop".equals(s.optString("after"))) finish(); });
            if (s.has("confirm")) dialog(null, PriveSiteJson.fill(s.optString("confirm"), new Object[]{formValuesJson(), formRoot, params}, false), s.optString("title", "Save"), go, "Cancel");
            else go.run();
        } catch (Exception ignore) {}
    }

    /** performCall with an on-success callback (iPhone perform(..){ }). Body for a call without "body": the filled body if given, else none. */
    private void performCallThen(JSONObject call, Object[] sc, Runnable ok) {
        String method = call.optString("method", "POST").toUpperCase(java.util.Locale.ROOT);
        JSONObject b = call.optJSONObject("body");
        JSONObject bodyJ = b != null ? fillBody(b, sc) : ("GET".equals(method) || "DELETE".equals(method) ? null : new JSONObject());
        String path = PriveSiteJson.fill(call.optString("path"), sc, true);
        Utilities.globalQueue.postRunnable(() -> {
            String msg; boolean good;
            try { client.request(method, path, bodyJ); msg = call.optString("done_text", "Done"); good = true; }
            catch (PriveSiteClient.SiteError e) { msg = e.text(); good = false; }
            final String fm = msg; final boolean fg = good;
            AndroidUtilities.runOnUIThread(() -> { PriveNativeUi.toast(this, fm); if (fg && ok != null) ok.run(); if (!isFinishing()) reload(); });
        });
    }

    private void pickFormPhoto(String key) {
        formPickingKey = key;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(Intent.createChooser(i, "Choose a photo"), PICK_PHOTO); } catch (Exception e) { PriveNativeUi.toast(this, "No photo picker on this phone"); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_PHOTO || resultCode != RESULT_OK || data == null || data.getData() == null || formPickingKey == null) return;
        Uri uri = data.getData();
        String key = formPickingKey;
        formUploading = key;
        render();
        Utilities.globalQueue.postRunnable(() -> {
            byte[] jpg = jpeg(uri);
            AndroidUtilities.runOnUIThread(() -> {
                if (jpg == null) { formUploading = null; render(); PriveNativeUi.toast(this, "Couldn't read this photo"); return; }
                uploadFormPhoto(key, jpg);
            });
        });
    }

    @SuppressWarnings("unchecked")
    private void uploadFormPhoto(String key, byte[] jpg) {
        JSONObject f = null;
        for (Object[] sec : formSections()) for (JSONObject x : (List<JSONObject>) sec[2]) if (key.equals(x.optString("key"))) f = x;
        JSONObject up = f == null ? null : f.optJSONObject("upload");
        if (up == null) { formUploading = null; render(); return; }
        Object[] sc = {formRoot, params};
        String path = PriveSiteJson.fill(up.optString("path"), sc, true);
        JSONObject extraFields = up.optJSONObject("body") == null ? null : fillBody(up.optJSONObject("body"), sc);
        String field = up.optString("field", "file");
        PriveDebugLog.log("siteapp: upload photo (" + (jpg.length / 1024) + " KB)");
        Utilities.globalQueue.postRunnable(() -> {
            String msg;
            try { client.upload(path, field, jpg, "photo.jpg", "image/jpeg", extraFields); msg = up.optString("done_text", "Photo sent"); }
            catch (PriveSiteClient.SiteError e) { msg = e.text(); }
            final String fm = msg;
            AndroidUtilities.runOnUIThread(() -> { formUploading = null; PriveNativeUi.toast(this, fm); reload(); });
        });
    }

    /** Longest side 2048 px, JPEG 85 (the website makes its own sizes). */
    private byte[] jpeg(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
            int side = Math.max(o.outWidth, o.outHeight), sample = 1;
            while (side / (sample * 2) >= 2048) sample *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = sample;
            Bitmap b;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o); }
            if (b == null) return null;
            int m = Math.max(b.getWidth(), b.getHeight());
            if (m > 2048) { float k = 2048f / m; b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true); }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 85, bo);
            return bo.toByteArray();
        } catch (Throwable t) { return null; }
    }

    // ===================== t289 (M3): kind "thread" (iPhone PriveSiteThreadController) =====================
    private JSONObject threadRoot = new JSONObject();
    private final List<JSONObject> threadMsgs = new ArrayList<>();
    private boolean threadTranslated = true, threadScrollPending;
    private String replyAs;
    private EditText composerInput;
    private TextView composerSend, composerAs;
    private final Runnable threadPoll = new Runnable() {
        @Override public void run() {
            if (!resumed || isFinishing()) return;
            boolean typing = composerInput != null && composerInput.hasFocus() && composerInput.length() > 0;
            if (loaded && !typing) reload();
            schedulePoll();
        }
    };

    private void schedulePoll() {
        handler.removeCallbacks(threadPoll);
        Double s = PriveSiteJson.number(screen == null ? null : screen.opt("poll_s"));
        handler.postDelayed(threadPoll, (long) (Math.max(5, s == null ? 10 : s) * 1000));
    }

    private JSONObject msgSpec() { JSONObject m = screen.optJSONObject("msg"); return m == null ? new JSONObject() : m; }
    private Object mField(JSONObject m, String key, String def) { return PriveSiteJson.get(m, msgSpec().optString(key, def)); }

    private String threadPath() {
        JSONObject load = screen.optJSONObject("load");
        String path = PriveSiteJson.fill(PriveSiteClient.path(load), new Object[]{params}, true);
        JSONObject q = load == null ? null : load.optJSONObject("query");
        if (q != null) {
            StringBuilder sb = new StringBuilder();
            for (Iterator<String> it = q.keys(); it.hasNext(); ) {
                String k = it.next();
                String v = PriveSiteJson.fill(PriveSiteJson.string(q.opt(k)), new Object[]{params}, false);
                if (v == null || v.isEmpty()) continue;
                sb.append(sb.length() == 0 ? "" : "&").append(Uri.encode(k)).append('=').append(Uri.encode(v));
            }
            if (sb.length() > 0) path += (path.contains("?") ? "&" : "?") + sb;
        }
        return path;
    }

    private void applyThread(JSONObject r) {
        int before = threadMsgs.size();
        boolean atBottom = threadAtBottom();
        threadRoot = r == null ? new JSONObject() : r;
        threadMsgs.clear();
        Object l = PriveSiteJson.get(threadRoot, screen.optString("messages_path", "messages"));
        if (l instanceof JSONArray) for (int i = 0; i < ((JSONArray) l).length(); i++) { JSONObject m = ((JSONArray) l).optJSONObject(i); if (m != null) threadMsgs.add(m); }
        String t = PriveSiteJson.string(PriveSiteJson.get(threadRoot, screen.optString("title_path", "title")));
        if (t != null && !t.isEmpty()) setScreenTitle(t);
        JSONObject reply = screen.optJSONObject("reply");
        if (replyAs == null && reply != null) { replyAs = PriveSiteJson.string(reply.opt("as_default")); if (replyAs == null && !asOptions().isEmpty()) replyAs = asOptions().get(0)[0]; }
        updateAsButton();
        PriveDebugLog.log("siteapp: " + screenId + " " + threadMsgs.size() + " messages");
        threadScrollPending = atBottom || before == 0 || threadMsgs.size() > before;
    }

    private boolean threadAtBottom() {
        View c = scroll.getChildAt(0);
        return c == null || scroll.getScrollY() + scroll.getHeight() >= c.getHeight() - dp(40);
    }

    private List<String[]> asOptions() {
        List<String[]> out = new ArrayList<>();
        JSONObject reply = screen.optJSONObject("reply");
        Object l = reply == null || !reply.has("as_path") ? null : PriveSiteJson.get(threadRoot, reply.optString("as_path"));
        if (l instanceof JSONArray) for (int i = 0; i < ((JSONArray) l).length(); i++) {
            JSONObject d = ((JSONArray) l).optJSONObject(i);
            String id = d == null ? null : PriveSiteJson.string(d.opt("id"));
            if (id == null) continue;
            String lb = PriveSiteJson.string(d.opt("label"));
            out.add(new String[]{id, lb == null ? id : lb});
        }
        return out;
    }

    private String msgText(JSONObject m) {
        if (PriveSiteJson.bool(mField(m, "deleted", "deleted"))) return "Message deleted";
        String t = PriveSiteJson.string(mField(m, "text", "text"));
        if (t == null) t = "";
        String tr = PriveSiteJson.string(mField(m, "translated", "translated"));
        if (threadTranslated && tr != null && !tr.isEmpty()) t = tr;
        Object media = mField(m, "media_path", "media");
        if (media instanceof JSONArray && ((JSONArray) media).length() > 0) { int n = ((JSONArray) media).length(); t = (t.isEmpty() ? "" : t + "\n") + (n == 1 ? "1 attachment" : n + " attachments"); }
        return t.isEmpty() ? " " : t;
    }

    private boolean msgMine(JSONObject m) { Object c = msgSpec().opt("mine"); return c != null && PriveSiteJson.eval(c, m, client.me(), params); }

    /** t3130: "AI reply" tag text: the payload's label, "AI reply" as the fallback. */
    static String aiLabel(Object label) { String s = PriveSiteJson.string(label); return s == null || s.trim().isEmpty() ? "AI reply" : s.trim(); }

    private void renderThread() {
        body.setPadding(0, dp(6), 0, dp(10));
        if (threadMsgs.isEmpty()) { showMessage(screen.optString("empty_text", "No messages yet."), null, null); return; }
        for (JSONObject m : threadMsgs) body.addView(bubble(m));
        if (threadScrollPending) { threadScrollPending = false; scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN)); scroll.postDelayed(() -> scroll.fullScroll(View.FOCUS_DOWN), 250); }
    }

    private View bubble(JSONObject m) {
        boolean mine = msgMine(m);
        boolean deleted = PriveSiteJson.bool(mField(m, "deleted", "deleted"));
        boolean ai = PriveSiteJson.bool(mField(m, "ai", "ai"));
        boolean dark = PriveNativeUi.dark();
        int ink = mine ? (dark ? PriveNativeUi.bg() : 0xFFFFFFFF) : (deleted ? PriveNativeUi.secondary() : PriveNativeUi.text());
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(14), dp(8), dp(14), dp(6));
        b.setBackground(PriveNativeUi.round(mine ? accent : PriveNativeUi.card(), 18));
        String name = mine ? null : PriveSiteJson.string(mField(m, "from_name", "fromName"));
        if (name != null) b.addView(PriveNativeUi.label(this, name, 12, accent, true));
        String aiText = null;
        if (ai) {
            aiText = aiLabel(mField(m, "ai_label", "label"));
            TextView at = PriveNativeUi.label(this, "\u2728 " + aiText, 11.5f, mine ? ink : (PriveNativeUi.text() & 0x00FFFFFF) | 0xD9000000, true);
            at.setTag("aiLabel");
            b.addView(at);
        }
        TextView tv = PriveNativeUi.label(this, msgText(m), deleted ? 15 : 16, ink, false);
        if (deleted) tv.setTypeface(Typeface.defaultFromStyle(Typeface.ITALIC));
        tv.setTextIsSelectable(false);
        b.addView(tv);
        Object tm = mField(m, "time", "time");
        String time = tm == null ? "" : PriveSiteJson.format(tm, msgSpec().optString("time_format", "ago"));
        TextView tt = PriveNativeUi.label(this, time, 11, mine ? (ink & 0x00FFFFFF) | 0xB3000000 : PriveNativeUi.secondary(), false);
        tt.setGravity(mine ? Gravity.END : Gravity.START);
        b.addView(tt, new LinearLayout.LayoutParams(-1, -2));
        StringBuilder cd = new StringBuilder(mine ? "You" : (name == null ? "" : name));
        if (aiText != null) cd.append(", ").append(aiText);
        cd.append(", ").append(tv.getText()).append(time.isEmpty() ? "" : ", " + time);
        b.setContentDescription(cd.toString());
        if (!deleted) b.setOnLongClickListener(v -> { msgMenu(m); return true; });
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(mine ? Gravity.END : Gravity.START);
        wrap.setPadding(dp(12), dp(3), dp(12), dp(3));
        int maxW = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.78f), dp(520));
        b.setMinimumWidth(dp(60));
        wrap.addView(b, new LinearLayout.LayoutParams(-2, -2));
        tv.setMaxWidth(maxW - dp(28));
        return wrap;
    }

    private void msgMenu(JSONObject m) {
        JSONObject del = screen.optJSONObject("delete");
        List<CharSequence> names = new ArrayList<>();
        names.add("Copy");
        if (del != null) names.add("Delete message");
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setItems(names.toArray(new CharSequence[0]), (d, w) -> {
            if (w == 0) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("message", msgText(m)));
                PriveNativeUi.toast(this, "Copied");
            } else deleteMessage(m, del);
        }).show();
    }

    private void deleteMessage(JSONObject m, JSONObject spec) {
        EditText e = new EditText(this);
        e.setHint("Reason");
        e.setTextColor(PriveNativeUi.text());
        e.setContentDescription("Reason");
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this)
                .setTitle(PriveSiteJson.fill(spec.optString("confirm", "Delete this message?"), new Object[]{mapOf("msg", m), params}, false))
                .setMessage("The reason is kept in the audit log.").setView(box)
                .setPositiveButton("Delete", (d, w) -> {
                    try { JSONObject s = new JSONObject(spec.toString()); s.remove("confirm"); performCallThen(s, new Object[]{reasonScope(m, e.getText().toString()), threadRoot, params}, null); } catch (Exception ignore) {}
                }).setNegativeButton("Cancel", null).show();
    }

    private JSONObject reasonScope(JSONObject m, String reason) { JSONObject o = mapOf("msg", m); try { o.put("reason", reason); } catch (Exception ignore) {} return o; }

    private void buildThreadBar() {
        boolean label = screen.optJSONObject("label") != null, translate = PriveSiteJson.bool(screen.opt("translate"));
        if (!label && !translate) return;
        // the bar's right slot is the website button; label / translation go into a small row under the bar (Android has no bar items here)
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(12), dp(4));
        if (translate) row.addView(PriveNativeUi.chip(this, "Translation", true, accent, v -> {
            threadTranslated = !threadTranslated;
            PriveNativeUi.toast(this, threadTranslated ? "Showing the translation" : "Showing the original");
            render();
        }));
        if (label) row.addView(PriveNativeUi.chip(this, "Label", false, accent, v -> labelPressed()));
        root.addView(row, 1, new LinearLayout.LayoutParams(-1, -2));
    }

    private void labelPressed() {
        JSONObject spec = screen.optJSONObject("label");
        if (spec == null) return;
        Object l = PriveSiteJson.get(threadRoot, spec.optString("options_path", "labels"));
        List<String[]> opts = new ArrayList<>();
        if (l instanceof JSONArray) for (int i = 0; i < ((JSONArray) l).length(); i++) { JSONObject o = ((JSONArray) l).optJSONObject(i); if (o == null) continue; String id = PriveSiteJson.string(o.opt("id")); if (id == null) id = ""; String lb = PriveSiteJson.string(o.opt("label")); opts.add(new String[]{id, lb == null ? id : lb}); }
        CharSequence[] names = new CharSequence[opts.size()];
        for (int i = 0; i < opts.size(); i++) names[i] = opts.get(i)[1];
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle("Label").setItems(names, (d, w) -> {
            try {
                JSONObject s = new JSONObject(spec.toString());
                if (s.optJSONObject("body") == null) s.put("body", mapOf("label", "{label}"));
                performCallThen(s, new Object[]{mapOf("label", opts.get(w)[0]), threadRoot, params}, null);
            } catch (Exception ignore) {}
        }).setNegativeButton("Cancel", null).show();
    }

    private void buildComposer() {
        JSONObject reply = screen.optJSONObject("reply");
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(PriveNativeUi.card());
        c.setPadding(dp(10), dp(6), dp(10), dp(8));
        composerAs = PriveNativeUi.label(this, "", 13, accent, true);
        composerAs.setPadding(dp(6), 0, 0, dp(4));
        composerAs.setVisibility(View.GONE);
        composerAs.setOnClickListener(v -> {
            List<String[]> opts = asOptions();
            CharSequence[] names = new CharSequence[opts.size()];
            for (int i = 0; i < opts.size(); i++) names[i] = (opts.get(i)[0].equals(replyAs) ? "\u2713 " : "") + opts.get(i)[1];
            new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle("Reply as").setItems(names, (d, w) -> { replyAs = opts.get(w)[0]; updateAsButton(); }).show();
        });
        c.addView(composerAs);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.BOTTOM);
        composerInput = new EditText(this);
        composerInput.setHint(reply.optString("placeholder", "Write a reply"));
        composerInput.setHintTextColor(PriveNativeUi.secondary());
        composerInput.setTextColor(PriveNativeUi.text());
        composerInput.setTextSize(16);
        composerInput.setMaxLines(5);
        composerInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        composerInput.setBackground(PriveNativeUi.round(PriveNativeUi.bg(), 18));
        composerInput.setPadding(dp(14), dp(8), dp(14), dp(8));
        composerInput.setContentDescription("Reply");
        line.addView(composerInput, new LinearLayout.LayoutParams(0, -2, 1f));
        composerSend = PriveNativeUi.label(this, "Send", 16, accent, true);
        composerSend.setPadding(dp(14), dp(10), dp(8), dp(10));
        composerSend.setContentDescription("Send");
        composerSend.setOnClickListener(v -> sendReply());
        line.addView(composerSend);
        c.addView(line);
        root.addView(c, new LinearLayout.LayoutParams(-1, -2));
    }

    private void updateAsButton() {
        if (composerAs == null) return;
        List<String[]> opts = asOptions();
        composerAs.setVisibility(opts.size() < 2 ? View.GONE : View.VISIBLE);
        String cur = opts.isEmpty() ? "" : opts.get(0)[1];
        for (String[] o : opts) if (o[0].equals(replyAs)) cur = o[1];
        composerAs.setText("Reply as: " + cur + " \u25BE");
    }

    private void sendReply() {
        JSONObject spec = screen.optJSONObject("reply");
        if (spec == null || composerInput == null) return;
        String text = composerInput.getText().toString().trim();
        if (text.isEmpty()) return;
        try {
            JSONObject s = new JSONObject(spec.toString());
            for (String k : new String[]{"placeholder", "as_path", "as_default"}) s.remove(k);
            if (!s.has("done_text")) s.put("done_text", "Sent");
            JSONObject b = s.optJSONObject("body");
            if (b != null) s.put("body", new JSONObject(b.toString().replace("\"$text\"", "\"{text}\"").replace("\"$as\"", "\"{as}\"")));
            JSONObject sc = mapOf("text", text);
            sc.put("as", replyAs == null ? "" : replyAs);
            composerSend.setEnabled(false);
            threadScrollPending = true;
            performCallThen(s, new Object[]{sc, threadRoot, params}, () -> composerInput.setText(""));
            handler.postDelayed(() -> { if (composerSend != null) composerSend.setEnabled(true); }, 1000);
        } catch (Exception ignore) {}
    }

    private boolean isList() { return "collection".equals(kind) || "queue".equals(kind); }

    // M4 queues: row "actions" = [{id, title, icon, style:"destructive"|"positive", when, method, path, body, confirm, prompt:{title, placeholder, key, value}, done_text}]
    private List<JSONObject> rowActions(JSONObject item) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = rowSpec().optJSONArray("actions");
        for (int i = 0; a != null && i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (x != null && PriveSiteJson.eval(x.opt("when"), item, client.me(), params)) out.add(x); }
        return out;
    }

    private void showRowActions(List<JSONObject> acts, JSONObject item) {
        CharSequence[] names = new CharSequence[acts.size()];
        for (int i = 0; i < acts.size(); i++) names[i] = PriveSiteJson.fill(acts.get(i).optString("title"), new Object[]{item, params}, false);
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setItems(names, (d, w) -> runRowAction(acts.get(w), item)).setNegativeButton("Cancel", null).show();
    }

    private void runRowAction(JSONObject a, JSONObject item) {
        final String title = PriveSiteJson.fill(a.optString("title"), new Object[]{item, params}, false);
        PriveDebugLog.log("siteapp: row action " + a.optString("id", title));
        JSONObject pr = a.optJSONObject("prompt");
        if (pr != null) {
            EditText e = new EditText(this);
            e.setHint(pr.optString("placeholder", ""));
            String v = pr.has("value") ? PriveSiteJson.fill(pr.optString("value"), new Object[]{item, params}, false) : "";
            e.setText(v);
            e.setContentDescription("Prompt");
            e.setTextColor(PriveNativeUi.text());
            LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(e, new LinearLayout.LayoutParams(-1, -2));
            new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle(PriveSiteJson.fill(pr.optString("title", title), new Object[]{item, params}, false)).setView(box)
                    .setPositiveButton(title, (d, w) -> { Object[] sc = {mapOf(pr.optString("key", "value"), e.getText().toString()), item, params}; performCall(a, sc, false); })
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        Object[] sc = {item, params};
        if (a.has("confirm")) dialog(null, PriveSiteJson.fill(a.optString("confirm"), sc, false), title, () -> performCall(a, sc, false), "Cancel");
        else performCall(a, sc, false);
    }

    /** Runs a manifest call ({method, path, body}) filled from sc; reloads afterwards (iPhone perform()). */
    private void performCall(JSONObject call, Object[] sc, boolean unused) {
        String method = call.optString("method", "POST").toUpperCase(java.util.Locale.ROOT);
        JSONObject b = call.optJSONObject("body");
        JSONObject body = b != null ? fillBody(b, sc) : ("GET".equals(method) || "DELETE".equals(method) ? null : new JSONObject());
        String path = PriveSiteJson.fill(call.optString("path"), sc, true);
        Utilities.globalQueue.postRunnable(() -> {
            String msg;
            try { client.request(method, path, body); msg = call.optString("done_text", "Done"); }
            catch (PriveSiteClient.SiteError e) { msg = e.text(); }
            final String fm = msg;
            AndroidUtilities.runOnUIThread(() -> { PriveNativeUi.toast(this, fm); reload(); });
        });
    }

    private static JSONObject mapOf(String k, Object v) { try { return new JSONObject().put(k, v); } catch (Exception e) { return new JSONObject(); } }

    private void loadMore() {
        if (nextCursor == null || loadingMore) return;
        loadingMore = true;
        final String c = nextCursor;
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject j = null;
            try { j = client.request("GET", collectionPath(c), null); } catch (Exception ignore) {}
            final JSONObject fj = j;
            AndroidUtilities.runOnUIThread(() -> { loadingMore = false; if (fj != null) { addItems(fj); render(); } else nextCursor = null; });
        });
    }

    // ---- detail ----

    private Object[] scopes(Integer s, Object item) {
        List<Object> l = new ArrayList<>();
        if (item != null) l.add(item);
        if (s != null && extra.get(s) != null) l.add(extra.get(s));
        l.add(data);
        l.add(params);
        return l.toArray();
    }

    private Object fieldValue(JSONObject f, int s) {
        JSONObject sec = sections.get(s);
        Object rootObj = extra.get(s) != null ? extra.get(s) : data;
        Object base = PriveSiteJson.get(rootObj, sec.optString("base", null));
        return PriveSiteJson.get(base, f.has("path") ? f.optString("path") : f.optString("key"));
    }

    private String display(JSONObject f, Object v) {
        JSONArray opts = f.optJSONArray("options");
        for (int i = 0; opts != null && i < opts.length(); i++) {
            JSONObject o = opts.optJSONObject(i);
            if (o != null && PriveSiteJson.same(v, o.opt("value"))) return o.has("label") ? o.optString("label") : PriveSiteJson.string(o.opt("value"));
        }
        if (f.has("format")) return PriveSiteJson.format(v, f.optString("format"));
        String s = PriveSiteJson.string(v);
        if (s == null || s.isEmpty()) return f.optString("empty", "\u2014");
        return PriveSiteJson.fill(f.optString("prefix", "")) + s + f.optString("suffix", "");
    }

    private void renderDetail() {
        Object me = client.me();
        for (int s = 0; s < sections.size(); s++) {
            final int si = s;
            JSONObject sec = sections.get(s);
            String type = sec.optString("type");
            String title = sec.has("title") ? PriveSiteJson.fill(sec.optString("title"), scopes(s, null), false) : null;
            String footer = sec.has("footer") ? PriveSiteJson.fill(sec.optString("footer"), scopes(s, null), false) : null;
            if ("media".equals(type)) {
                Object a = PriveSiteJson.get(data, sec.optString("items_path"));
                if (!(a instanceof JSONArray) || ((JSONArray) a).length() == 0) continue;
                HorizontalScrollView hs = new HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                LinearLayout strip = new LinearLayout(this);
                strip.setPadding(dp(16), dp(8), dp(16), dp(4));
                for (int i = 0; i < ((JSONArray) a).length(); i++) {
                    Object it = ((JSONArray) a).opt(i);
                    String u = PriveSiteJson.string(it instanceof JSONObject ? PriveSiteJson.get(it, sec.optString("url", "url")) : it);
                    if (u != null && !u.startsWith("http")) u = PriveSiteManifest.resolve(manifest.origin, u);
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setBackground(PriveNativeUi.round(PriveNativeUi.card(), 10));
                    iv.setClipToOutline(true);
                    PriveNativeUi.load(iv, u);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
                    lp.rightMargin = dp(8);
                    strip.addView(iv, lp);
                }
                hs.addView(strip);
                if (title != null) body.addView(PriveNativeUi.header(this, title));
                body.addView(hs);
                continue;
            }
            LinearLayout card = PriveNativeUi.card(this);
            if ("info".equals(type)) {
                JSONArray rows = sec.optJSONArray("rows");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject r = rows.optJSONObject(i);
                    if (r == null || !PriveSiteJson.eval(r.opt("visible_if"), data, me, params)) continue;
                    String v = PriveSiteJson.fill(r.optString("value"), scopes(s, null), false);
                    if (v.isEmpty()) continue;
                    PriveNativeUi.addRow(card, PriveNativeUi.valueRow(this, r.optString("label"), v, null));
                }
            } else if ("fields".equals(type)) {
                JSONArray fs = sec.optJSONArray("fields");
                for (int i = 0; fs != null && i < fs.length(); i++) {
                    JSONObject f = fs.optJSONObject(i);
                    if (f == null || !PriveSiteJson.eval(f.opt("visible_if"), data, me, params)) continue;
                    Object v = fieldValue(f, s);
                    String ft = f.optString("type", "text");
                    if ("switch".equals(ft)) {
                        android.widget.Switch sw = new android.widget.Switch(this);
                        sw.setChecked(PriveSiteJson.bool(v) != f.optBoolean("invert", false));
                        PriveConnectSiteActivity.tintSwitch(sw, accent);
                        sw.setContentDescription(f.optString("label"));
                        sw.setOnCheckedChangeListener((b, on) -> save(f, on != f.optBoolean("invert", false), si));
                        PriveNativeUi.addRow(card, PriveNativeUi.row(this, null, f.optString("label"), f.optString("hint", null), null, sw, null, false));
                    } else if ("readonly".equals(ft) || !sec.has("save")) {
                        PriveNativeUi.addRow(card, PriveNativeUi.valueRow(this, f.optString("label"), display(f, v), null));
                    } else if ("select".equals(ft)) {
                        PriveNativeUi.addRow(card, PriveNativeUi.valueRow(this, f.optString("label"), display(f, v), x -> pick(f, si)));
                    } else {
                        PriveNativeUi.addRow(card, PriveNativeUi.valueRow(this, f.optString("label"), display(f, v), x -> edit(f, v, si)));
                    }
                }
            } else if ("list".equals(type)) {
                Object a = PriveSiteJson.get(extra.get(s) != null ? extra.get(s) : data, sec.optString("items_path"));
                Double lim = PriveSiteJson.number(sec.opt("limit"));
                int limit = lim == null ? 50 : lim.intValue(), n = 0;
                JSONObject rs = sec.optJSONObject("row");
                if (rs == null) rs = new JSONObject();
                for (int i = 0; a instanceof JSONArray && i < ((JSONArray) a).length() && n < limit; i++) {
                    JSONObject it = ((JSONArray) a).optJSONObject(i);
                    if (it == null || !PriveSiteJson.eval(sec.opt("when"), it, me, params)) continue;
                    n++;
                    Object[] sc = scopes(s, it);
                    List<Object[]> tags = new ArrayList<>();
                    JSONArray ts = rs.optJSONArray("tags");
                    for (int k = 0; ts != null && k < ts.length(); k++) { JSONObject t = ts.optJSONObject(k); if (t != null && PriveSiteJson.eval(t.opt("when"), it, me, params)) tags.add(new Object[]{PriveSiteJson.fill(t.optString("label"), sc, false), PriveNativeUi.tagColor(t.optString("style", null), accent)}); }
                    LinearLayout acts = new LinearLayout(this);
                    JSONArray as = sec.optJSONArray("actions");
                    for (int k = 0; as != null && k < as.length(); k++) {
                        JSONObject ac = as.optJSONObject(k);
                        if (ac == null || !PriveSiteJson.eval(ac.opt("when"), it, me, params)) continue;
                        boolean destr = "destructive".equals(ac.optString("style"));
                        TextView b = PriveNativeUi.label(this, ac.optString("label"), 14, destr ? PriveNativeUi.tagColor("red", accent) : accent, true);
                        b.setPadding(dp(8), dp(8), dp(8), dp(8));
                        b.setOnClickListener(x -> runAction(ac, sc, it));
                        acts.addView(b);
                    }
                    PriveNativeUi.addRow(card, PriveNativeUi.row(this, null, PriveSiteJson.fill(rs.optString("title"), sc, false), rs.has("subtitle") ? PriveSiteJson.fill(rs.optString("subtitle"), sc, false) : null, PriveNativeUi.tags(tags), acts.getChildCount() > 0 ? acts : null, null, false));
                }
                if (n == 0) PriveNativeUi.addRow(card, PriveNativeUi.row(this, null, sec.optString("empty_text", "Nothing here yet."), null, null, null, null, false));
            } else if ("actions".equals(type)) {
                JSONArray as = sec.optJSONArray("actions");
                for (int k = 0; as != null && k < as.length(); k++) {
                    JSONObject ac = as.optJSONObject(k);
                    if (ac == null || !PriveSiteJson.eval(ac.has("when") ? ac.opt("when") : ac.opt("visible_if"), data, me, params)) continue;
                    LinearLayout r = PriveNativeUi.row(this, null, ac.optString("label"), ac.optString("subtitle", null), null, null, x -> runAction(ac, scopes(si, null), null), ac.has("open"));
                    TextView t = r.findViewWithTag("title");
                    if (t != null) t.setTextColor("destructive".equals(ac.optString("style")) ? PriveNativeUi.tagColor("red", accent) : accent);
                    PriveNativeUi.addRow(card, r);
                }
            }
            if (card.getChildCount() > 0) addSection(title, card, footer);
        }
    }

    private void runAction(JSONObject ac, Object[] sc, Object item) {
        if (ac.has("open")) { openSpec(ac.opt("open"), sc, item); return; }
        JSONObject call = ac.optJSONObject("call");
        if (call == null) return;
        Runnable go = () -> {
            JSONObject b = call.optJSONObject("body");
            JSONObject body = b == null ? new JSONObject() : fillBody(b, sc);
            send(call, body, sc);
        };
        if (call.has("confirm")) dialog(null, PriveSiteJson.fill(call.optString("confirm"), sc, false), ac.optString("label", "OK"), go, "Cancel");
        else go.run();
    }

    static JSONObject fillBody(JSONObject b, Object[] sc) {
        try { return (JSONObject) fillAny(b, sc); } catch (Exception e) { return new JSONObject(); }
    }

    private static Object fillAny(Object x, Object[] sc) throws Exception {
        if (x instanceof String) {
            String s = (String) x;
            if (s.startsWith("{") && s.endsWith("}") && s.indexOf('{', 1) < 0 && !s.contains("|")) {
                String p = s.substring(1, s.length() - 1);
                for (Object o : sc) { Object v = PriveSiteJson.get(o, p); if (v != null) return v; }
                return JSONObject.NULL;
            }
            return PriveSiteJson.fill(s, sc, false);
        }
        if (x instanceof JSONObject) { JSONObject o = new JSONObject(); for (Iterator<String> it = ((JSONObject) x).keys(); it.hasNext(); ) { String k = it.next(); o.put(k, fillAny(((JSONObject) x).opt(k), sc)); } return o; }
        if (x instanceof JSONArray) { JSONArray a = new JSONArray(); for (int i = 0; i < ((JSONArray) x).length(); i++) a.put(fillAny(((JSONArray) x).opt(i), sc)); return a; }
        return x;
    }

    private void pick(JSONObject f, int s) {
        JSONArray opts = f.optJSONArray("options");
        if (opts == null) return;
        CharSequence[] names = new CharSequence[opts.length()];
        for (int i = 0; i < opts.length(); i++) { JSONObject o = opts.optJSONObject(i); names[i] = o == null ? "" : (o.has("label") ? o.optString("label") : PriveSiteJson.string(o.opt("value"))); }
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle(f.optString("label")).setItems(names, (d, w) -> save(f, opts.optJSONObject(w).opt("value"), s)).setNegativeButton("Cancel", null).show();
    }

    private void edit(JSONObject f, Object v, int s) {
        String type = f.optString("type", "text");
        EditText e = new EditText(this);
        String cur = PriveSiteJson.string(v);
        e.setText(cur == null ? "" : cur);
        e.setHint(f.optString("placeholder", ""));
        e.setContentDescription("Edit " + f.optString("label"));
        if ("number".equals(type)) e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        else if ("textarea".equals(type)) { e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); e.setMaxLines(6); }
        else { e.setInputType(InputType.TYPE_CLASS_TEXT); e.setSingleLine(true); }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(e, new LinearLayout.LayoutParams(-1, -2));
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(this).setTitle(f.optString("label")).setView(wrap);
        if (f.has("hint")) b.setMessage(f.optString("hint"));
        b.setPositiveButton("Save", (d, w) -> {
            String text = e.getText().toString().trim();
            Runnable ok = d::dismiss; // a wrong value keeps the dialog open
            if ("number".equals(type)) {
                Double n = PriveSiteJson.number(text.replace(',', '.'));
                if (n == null) { if (text.isEmpty()) { ok.run(); save(f, JSONObject.NULL, s); } else PriveNativeUi.toast(this, "Enter a number."); return; }
                Double mn = PriveSiteJson.number(f.opt("min")), mx = PriveSiteJson.number(f.opt("max"));
                if (mn != null && n < mn) { PriveNativeUi.toast(this, "At least " + PriveSiteJson.string(f.opt("min")) + "."); return; }
                if (mx != null && n > mx) { PriveNativeUi.toast(this, "At most " + PriveSiteJson.string(f.opt("max")) + "."); return; }
                ok.run();
                save(f, n == Math.rint(n) ? (Object) n.longValue() : n, s);
            } else { ok.run(); save(f, text.isEmpty() ? JSONObject.NULL : text, s); }
        });
        b.setNegativeButton("Cancel", (d, w) -> d.dismiss());
        if (f.optBoolean("reset", false)) b.setNeutralButton("Reset", (d, w) -> { d.dismiss(); reset(f, s); });
        org.telegram.ui.ActionBar.AlertDialog dlg = b.create();
        dlg.setDismissDialogByButtons(false);
        dlg.show();
        e.requestFocus();
        e.setSelection(e.getText().length());
    }

    private void save(JSONObject f, Object value, int s) {
        JSONObject call = sections.get(s).optJSONObject("save");
        String key = f.optString("key", null);
        if (call == null || key == null) return;
        try {
            JSONObject b = call.optJSONObject("body");
            JSONObject body = b == null ? new JSONObject() : fillBody(b, scopes(s, null));
            if ("all".equals(call.optString("send"))) {
                JSONArray fs = sections.get(s).optJSONArray("fields");
                for (int i = 0; fs != null && i < fs.length(); i++) { JSONObject o = fs.optJSONObject(i); Object v = o == null ? null : fieldValue(o, s); if (o != null && o.has("key") && v != null) body.put(o.optString("key"), v); }
            }
            body.put(key, value);
            send(call, body, scopes(s, null));
        } catch (Exception ignore) {}
    }

    private void reset(JSONObject f, int s) {
        JSONObject call = sections.get(s).optJSONObject("save");
        if (call == null) return;
        try { send(call, new JSONObject().put(call.optString("reset_key", "reset"), new JSONArray().put(f.optString("key"))), scopes(s, null)); } catch (Exception ignore) {}
    }

    private void send(JSONObject call, JSONObject body, Object[] sc) {
        String method = call.optString("method", "PATCH").toUpperCase(java.util.Locale.ROOT);
        String path = PriveSiteJson.fill(call.optString("path"), sc, true);
        Utilities.globalQueue.postRunnable(() -> {
            String msg;
            try { client.request(method, path, body); msg = call.optString("done_text", "Saved"); }
            catch (PriveSiteClient.SiteError e) { msg = e.text(); }
            final String fm = msg;
            AndroidUtilities.runOnUIThread(() -> { PriveNativeUi.toast(this, fm); reload(); });
        });
    }

    // ---- open ----

    /** {screen, params} (params filled from scopes) or {url}; a list = the first entry whose `when` matches the item. */
    private void openSpec(Object spec, Object[] sc, Object item) {
        if (spec instanceof JSONArray) {
            JSONArray l = (JSONArray) spec;
            for (int i = 0; i < l.length(); i++) {
                JSONObject d = l.optJSONObject(i);
                if (d != null && PriveSiteJson.eval(d.opt("when"), item, client.me(), params)) { openSpec(d, sc, item); return; }
            }
            return;
        }
        if (!(spec instanceof JSONObject)) return;
        JSONObject d = (JSONObject) spec;
        if (d.has("screen")) {
            Map<String, String> p = new HashMap<>();
            JSONObject ps = d.optJSONObject("params");
            if (ps != null) for (Iterator<String> it = ps.keys(); it.hasNext(); ) { String k = it.next(); p.put(k, PriveSiteJson.fill(PriveSiteJson.string(ps.opt(k)), sc, false)); }
            String id = d.optString("screen");
            if (manifest.nativeScreen(id) != null) PriveSiteApp.present(this, id, p, manifest, false);
            else { String w = manifest.webUrl(id, p); if (w != null) PriveSiteApp.openWeb(this, w); }
        } else if (d.has("url")) {
            String u = PriveSiteManifest.resolve(manifest.origin, PriveSiteJson.fill(d.optString("url"), sc, false));
            if (u != null) PriveSiteApp.openWeb(this, u);
        }
    }

    // ---- render ----

    private void renderError() {
        body.removeAllViews();
        showMessage(errorText, "Try again", v -> { errorText = null; reload(); });
        if (webUrl() != null) {
            TextView w = PriveNativeUi.secondaryButton(this, "Open on website", v -> openWebPressed());
            LinearLayout.LayoutParams lp = PriveNativeUi.cardParams();
            lp.leftMargin = lp.rightMargin = dp(32); lp.topMargin = dp(10);
            body.addView(w, lp);
        }
    }

    @Override
    protected void render() {
        if (client == null) return;
        if (!loaded) { if (errorText != null) renderError(); return; }
        int y = scroll.getScrollY();
        body.removeAllViews();
        if (big290 && bigTitle != null && !isList()) { if (bigTitle.getParent() != null) ((android.view.ViewGroup) bigTitle.getParent()).removeView(bigTitle); body.addView(bigTitle); }
        if ("hub".equals(kind)) renderHub();
        else if (isList()) renderCollection();
        else if ("form".equals(kind)) renderForm();
        else if ("thread".equals(kind)) { boolean down = threadScrollPending; renderThread(); if (down) return; }
        else renderDetail();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    @Override
    protected void applyColors() {
        super.applyColors();
        styleFixedTop();
        if (big290) {
            ((View) titleView.getParent()).setBackgroundColor(PriveNativeUi.bg());
            if (bigTitle != null) { bigTitle.setTextColor(PriveNativeUi.text()); bigTitle.setBackgroundColor(isList() ? PriveNativeUi.bar() : 0); }
        }
    }
}
