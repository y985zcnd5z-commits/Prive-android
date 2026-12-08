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
                    if (m == null || m.nativeScreen(screenId) == null) { finish(); if (origin != null) PriveSiteApp.openWeb(this, origin); return; }
                    manifest = m; screen = m.nativeScreen(screenId); accent = PriveNativeUi.accent(screen.optString("audience", null));
                    start();
                });
            });
            return;
        }
        start();
    }

    private void start() {
        client = PriveSiteClient.client(manifest);
        kind = screen.optString("kind");
        filterId = params.get("filter");
        if (filterId == null && screen.has("initial_filter")) filterId = screen.optString("initial_filter");
        applyColors();
        String t = screen.optString("title", "");
        setScreenTitle(t.contains("{") ? "" : t);
        if (webUrl() != null) { rightButton.setVisibility(View.VISIBLE); rightButton.setOnClickListener(v -> openWebPressed()); }
        if ("collection".equals(kind)) buildFixedTop();
        reload();
    }

    @Override protected void onResume() { super.onResume(); resumed = true; if (loaded && "hub".equals(kind)) loadCounts(true); }
    @Override protected void onPause() { super.onPause(); resumed = false; handler.removeCallbacks(hubTick); }
    @Override protected void onDestroy() {
        handler.removeCallbacks(hubTick);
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
                apply(fr);
                loaded = true;
                errorText = null;
                PriveDebugLog.log("siteapp: " + screenId + " shown");
                render();
                if ("hub".equals(kind)) { handler.removeCallbacks(hubTick); handler.postDelayed(hubTick, refreshMs()); }
            });
        });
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
        if ("collection".equals(kind)) {
            JSONObject json = client.request("GET", collectionPath(null), null);
            return json;
        }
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
        } else if ("collection".equals(kind)) {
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
            LinearLayout r = PriveNativeUi.row(this, img, title, sub, PriveNativeUi.tags(tags), badge, open == null ? null : v -> openSpec(open, scopes, item), open != null && badge == null);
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
        if ("hub".equals(kind)) renderHub();
        else if ("collection".equals(kind)) renderCollection();
        else renderDetail();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    @Override
    protected void applyColors() {
        super.applyColors();
        styleFixedTop();
    }
}
