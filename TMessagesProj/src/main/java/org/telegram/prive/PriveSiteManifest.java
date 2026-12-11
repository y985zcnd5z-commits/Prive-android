/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A5; Android port of PriveSiteManifest.swift): a connected website's capability manifest, read from
 * https://<site>/.well-known/prive.json (Website App API v1). A site without the file, with no app_api, or with a newer major
 * version keeps its web pages: every native screen falls back to its web address. Nothing here knows any website.
 */
package org.telegram.prive;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

public final class PriveSiteManifest {
    public static final int SUPPORTED_API = 1;

    public final String origin;      // scheme://host[:port]
    public final JSONObject raw;
    public final int appApi;
    public final String apiBase;
    public final String siteName;
    public final JSONObject screens;
    public final JSONArray routes;
    public final String entry;
    public final JSONObject auth;
    /** t289 full-native: the website's on/off switches ("native": {"enabled", "home", "site_screens", "<screen id>": false}); missing = on. */
    public final JSONObject nativeSwitches;
    /** t289: fingerprint of the manifest bytes (0 = unknown), used to notice a changed (per-account) manifest. */
    public int signature;

    /** t289: kinds this build draws natively (sent as X-Prive-Native-Kinds, so the website offers only those). */
    public static final String[] SUPPORTED_KINDS = {"collection", "detail", "form", "hub", "queue", "thread"};
    static final String[] HOST_KINDS = {"account", "chats", "city", "home", "profile"};

    static boolean supportsKind(String k) { for (String x : SUPPORTED_KINDS) if (x.equals(k)) return true; return false; }

    public static String nativeKindsHeader() {
        java.util.TreeSet<String> t = new java.util.TreeSet<>();
        for (String x : SUPPORTED_KINDS) t.add(x);
        for (String x : HOST_KINDS) t.add(x);
        return android.text.TextUtils.join(",", t);
    }

    /** t289: false only when the manifest's `native` block turns `name` off (false / 0 / "off" / "false" / "web"). */
    public boolean switchOn(String name) {
        if (nativeSwitches == null || !nativeSwitches.has(name)) return true;
        Object v = nativeSwitches.opt(name);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        if (v instanceof String) { String t = ((String) v).toLowerCase(java.util.Locale.ROOT); return !(t.equals("off") || t.equals("false") || t.equals("0") || t.equals("web")); }
        return true;
    }

    PriveSiteManifest(String origin, JSONObject json) {
        this.origin = origin;
        this.raw = json;
        Double a = PriveSiteJson.number(json.opt("app_api"));
        this.appApi = a == null ? 0 : a.intValue();
        String b = json.optString("api_base", null);
        String base = origin;
        if (b != null) { String u = resolve(origin, b); if (u != null && sameSite(u, origin)) base = u; }
        this.apiBase = base;
        this.siteName = PriveSiteJson.string(PriveSiteJson.get(json, "site.name"));
        JSONObject sc = json.optJSONObject("screens");
        this.screens = sc == null ? new JSONObject() : sc;
        JSONArray r = json.optJSONArray("routes");
        this.routes = r == null ? new JSONArray() : r;
        this.entry = json.optString("entry", null);
        this.auth = json.optJSONObject("auth");
        this.nativeSwitches = json.optJSONObject("native");
    }

    public boolean isNative() { return appApi >= 1 && appApi <= SUPPORTED_API && screens.length() > 0 && switchOn("enabled"); }

    /** Screen id, or null when missing, of a kind this app can't draw, or needing a newer app. */
    public JSONObject nativeScreen(String id) {
        if (!isNative() || id == null) return null;
        JSONObject s = screens.optJSONObject(id);
        if (s == null) return null;
        String kind = s.optString("kind");
        if (!supportsKind(kind)) return null;
        // t289: per-section switches from the website: "site_screens": false = every one of these screens on the web;
        // "<id>": false or the screen's own "off": true = that screen on the web
        if (!switchOn("site_screens") || !switchOn(id) || s.optBoolean("off", false)) return null;
        Double since = PriveSiteJson.number(s.opt("since_app_api"));
        if (since != null && since.intValue() > SUPPORTED_API) return null;
        return s;
    }

    /** The screen's web address (relative to the site), filled with the parameters. */
    public String webUrl(String id, Map<String, String> params) {
        JSONObject s = screens.optJSONObject(id);
        if (s == null || !(s.opt("web") instanceof String)) return null;
        return resolve(origin, PriveSiteJson.fill(s.optString("web"), new Object[]{params}, false));
    }

    /** A page address of this site that a manifest route maps to a native screen: {screen, params}, else null. */
    public Object[] route(String url) {
        if (!isNative() || url == null || !sameSite(url, origin)) return null;
        Uri u = Uri.parse(url);
        String target = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
        String frag = u.getFragment();
        String fragQuery = null;
        if (frag != null && !frag.isEmpty()) {
            int q = frag.indexOf('?');
            target += "#" + (q >= 0 ? frag.substring(0, q) : frag);
            if (q >= 0) fragQuery = frag.substring(q + 1);
        }
        for (int i = 0; i < routes.length(); i++) {
            JSONObject r = routes.optJSONObject(i);
            if (r == null) continue;
            String m = r.optString("match", null), screen = r.optString("screen", null);
            if (m == null || screen == null || nativeScreen(screen) == null) continue;
            Map<String, String> params = match(m, target);
            if (params == null) continue;
            try { for (String n : u.getQueryParameterNames()) if (!params.containsKey(n)) params.put(n, u.getQueryParameter(n)); } catch (Exception ignore) {}
            if (fragQuery != null) {
                Uri fq = Uri.parse("x://y/?" + fragQuery);
                for (String n : fq.getQueryParameterNames()) if (!params.containsKey(n)) params.put(n, fq.getQueryParameter(n));
            }
            JSONObject rp = r.optJSONObject("params");
            if (rp != null) for (Iterator<String> it = rp.keys(); it.hasNext(); ) { String k = it.next(); params.put(k, PriveSiteJson.fill(rp.optString(k), new Object[]{params}, false)); }
            JSONObject need = r.optJSONObject("query");
            boolean ok = true;
            if (need != null) for (Iterator<String> it = need.keys(); it.hasNext(); ) { String k = it.next(); if (!need.optString(k).equals(params.get(k))) ok = false; }
            if (!ok) continue;
            return new Object[]{screen, params};
        }
        return null;
    }

    static Map<String, String> match(String pattern, String path) {
        String[] p = norm(pattern), t = norm(path);
        if (p.length != t.length) return null;
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < p.length; i++) {
            String a = p[i], b = t[i];
            if (a.startsWith("{") && a.endsWith("}")) {
                if (b.isEmpty()) return null;
                out.put(a.substring(1, a.length() - 1), Uri.decode(b));
            } else if (!a.equals(b)) return null;
        }
        return out;
    }

    private static String[] norm(String s) {
        if (s.startsWith("/#")) s = s.substring(1);
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (String x : s.split("/")) if (!x.isEmpty()) out.add(x);
        return out.toArray(new String[0]);
    }

    // ---- helpers ----

    /** The API base must stay on the website's own host (or a subdomain): a manifest can't send the session elsewhere. */
    public static boolean sameSite(String url, String origin) {
        Uri u = Uri.parse(url), o = Uri.parse(origin);
        String h = u.getHost(), oh = o.getHost();
        if (h == null || oh == null) return false;
        h = h.toLowerCase(java.util.Locale.ROOT); oh = oh.toLowerCase(java.util.Locale.ROOT);
        boolean ok = h.equals(oh) || h.endsWith("." + oh) || oh.endsWith("." + h);
        return ok && String.valueOf(u.getScheme()).equalsIgnoreCase(String.valueOf(o.getScheme()));
    }

    public static String resolve(String base, String rel) {
        try { return new URL(new URL(base.endsWith("/") ? base : base + "/"), rel).toString(); } catch (Exception e) { return null; }
    }

    /** scheme://host[:port] of an address, null when not https (DEBUG: local http too). */
    public static String origin(String url) {
        if (url == null) return null;
        Uri u = Uri.parse(url);
        String sc = u.getScheme() == null ? null : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        String h = u.getHost() == null ? null : u.getHost().toLowerCase(java.util.Locale.ROOT);
        if (sc == null || h == null) return null;
        if (!"https".equals(sc) && !allowsLocalHttp(sc, h)) return null;
        return sc + "://" + h + (u.getPort() > 0 ? ":" + u.getPort() : "");
    }

    static boolean allowsLocalHttp(String scheme, String host) {
        return BuildConfig.DEBUG && "http".equals(scheme) && ("127.0.0.1".equals(host) || "localhost".equals(host) || "10.0.2.2".equals(host));
    }

    // ---- cache (memory: 10 minutes; a missing file 2 minutes) ----
    // t289: the request carries the person's website session (X-Native-Session) so the website can answer with that account's
    // manifest; it is read again after sign-in / sign-out / a 401, on foreground, and once a minute while the Website tab shows
    // the site (cache-aware). Only the newest read may fill the cache. Listeners hear about a changed manifest (main thread).

    private static final Map<String, Object[]> cache = new HashMap<>(); // origin -> {Long at, PriveSiteManifest or null}
    private static final Map<String, Integer> generation = new HashMap<>();
    private static final Map<String, Integer> signatures = new HashMap<>();
    private static final java.util.Set<String> unreachable = new java.util.HashSet<>();
    public interface ChangeListener { void manifestChanged(String origin); }
    private static final java.util.List<ChangeListener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addListener(ChangeListener l) { if (l != null && !listeners.contains(l)) listeners.add(l); }
    public static void removeListener(ChangeListener l) { listeners.remove(l); }

    public static PriveSiteManifest cached(String url) {
        String o = origin(url);
        if (o == null) return null;
        synchronized (cache) { Object[] c = cache.get(o); return c == null ? null : (PriveSiteManifest) c[1]; }
    }

    /** true when the last read failed on the network (site down / offline): not cached, so Try again works. */
    public static boolean isUnreachable(String url) {
        String o = origin(url);
        synchronized (cache) { return o != null && unreachable.contains(o); }
    }

    public static void forget(String url) {
        String o = origin(url);
        if (o != null) synchronized (cache) { cache.remove(o); generation.put(o, gen(o) + 1); }
    }

    private static int gen(String o) { Integer g = generation.get(o); return g == null ? 0 : g; }

    /** t289: the website session was created, replaced or dropped: read the manifest again (with / without the session). */
    public static void sessionChanged(String url) {
        final String o = origin(url);
        if (o == null) return;
        forget(o);
        PriveDebugLog.log("siteapp: session changed, manifest read again");
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> load(o, true));
    }

    static String sessionAccount(String origin) {
        Uri u = Uri.parse(origin);
        return u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
    }

    /** t289: the header name / scheme the website's auth block asked for (the manifest request sends the same). */
    static void rememberAuthHeader(JSONObject auth, String origin) {
        if (auth == null || origin == null) return;
        String header = auth.optString("header", "Authorization");
        String scheme = auth.has("scheme") ? auth.optString("scheme") : ("authorization".equalsIgnoreCase(header) ? "Bearer " : "");
        android.content.SharedPreferences p = org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("prive_siteapp", android.content.Context.MODE_PRIVATE);
        String k = "hdr." + sessionAccount(origin), v = header + "\n" + scheme;
        if (!v.equals(p.getString(k, null))) p.edit().putString(k, v).apply();
    }

    /** {header, value} of a stored, unexpired website session for this origin, else null (never logged). */
    static String[] sessionHeader(String origin) {
        String account = sessionAccount(origin);
        String token = PriveSiteClient.storedToken(account);
        if (token == null || token.isEmpty() || token.length() > 4096) return null;
        android.content.SharedPreferences p = org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("prive_siteapp", android.content.Context.MODE_PRIVATE);
        String saved = p.getString("hdr." + account, null);
        String header = "X-Native-Session", scheme = "";
        if (saved != null) { int i = saved.indexOf('\n'); if (i > 0) { header = saved.substring(0, i); scheme = saved.substring(i + 1); } }
        return new String[]{header, scheme + token};
    }

    private static Object[] fetch(String o, boolean signed) throws java.io.IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(o + "/.well-known/prive.json").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Prive-App-API", String.valueOf(SUPPORTED_API));
            conn.setRequestProperty("X-Prive-Native-Kinds", nativeKindsHeader());
            if (signed) { String[] h = sessionHeader(o); if (h != null) conn.setRequestProperty(h[0], h[1]); }
            int code = conn.getResponseCode();
            byte[] body = null;
            if (code == 200) {
                InputStream is = conn.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                boolean big = false;
                while ((n = is.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 512 * 1024) { big = true; break; } }
                is.close();
                if (!big) body = bos.toByteArray();
            }
            return new Object[]{code, body};
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Blocking: the manifest of url's website, null when it has none. */
    public static PriveSiteManifest load(String url, boolean force) {
        String o = origin(url);
        if (o == null) return null;
        int myGen;
        synchronized (cache) {
            Object[] c = cache.get(o);
            if (!force && c != null && System.currentTimeMillis() - (Long) c[0] < (c[1] == null ? 120_000 : 600_000)) return (PriveSiteManifest) c[1];
            myGen = gen(o) + 1;
            generation.put(o, myGen);
        }
        PriveSiteManifest m = null;
        boolean net = true;
        try {
            boolean signed = sessionHeader(o) != null;
            Object[] r = fetch(o, signed);
            int status = (Integer) r[0];
            if (signed && (status == 401 || status == 403)) {
                // t289: the website refused the stored session for the manifest: read the public one (no sign-in from here = no loop);
                // the session is dropped, the next native screen signs in once
                PriveDebugLog.log("siteapp: manifest with session " + status + ", public manifest instead");
                PriveSiteClient.dropStoredToken(sessionAccount(o));
                r = fetch(o, false);
                status = (Integer) r[0];
            } else if (signed) PriveDebugLog.log("siteapp: manifest read with session " + status);
            byte[] body = (byte[]) r[1];
            if (status == 200 && body != null) {
                m = new PriveSiteManifest(o, new JSONObject(new String(body, "UTF-8")));
                m.signature = java.util.Arrays.hashCode(body) | 1;
            }
        } catch (java.io.IOException e) {
            net = false;
        } catch (Exception ignore) {
        }
        boolean changed = false;
        synchronized (cache) {
            if (gen(o) != myGen) { PriveDebugLog.log("siteapp: manifest read superseded"); Object[] c = cache.get(o); return c == null ? m : (PriveSiteManifest) c[1]; }
            if (!net) { unreachable.add(o); cache.remove(o); }
            else {
                unreachable.remove(o);
                cache.put(o, new Object[]{System.currentTimeMillis(), m});
                int sig = m == null ? 0 : m.signature;
                Integer old = signatures.get(o);
                if (old == null || old != sig) { signatures.put(o, sig); changed = old != null || m != null; }
            }
        }
        PriveDebugLog.log("siteapp: manifest " + (m == null ? (net ? "none" : "unreachable") : (m.isNative() ? "native v" + m.appApi + ", " + m.screens.length() + " screens" : "web only")));
        if (changed) {
            final String fo = o;
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> { for (ChangeListener l : listeners) { try { l.manifestChanged(fo); } catch (Throwable ignore) {} } });
        }
        return m;
    }
}
