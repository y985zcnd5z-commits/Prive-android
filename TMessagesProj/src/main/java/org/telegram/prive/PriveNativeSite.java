/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u native website, slice 1: Home and City screens from the generic Website App API v1 (manifest screens of kind
 * "home" / "city", see API.md), drawn natively on top of the Website tab's web view. Same layout as the iPhone
 * (PriveNativeSiteHost.swift). t289 full-native: the website's manifest is the switch (screens.home etc., `native` on/off block);
 * prefs "prive" PriveNativeSite = false is only a support switch that forces the web.
 * No manifest / no native home / a refused Home / switch off: nothing is shown and the web view works as before.
 * All texts and images come from the connected website; the only app-owned label is "Website".
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.Utilities;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

public final class PriveNativeSite {
    private PriveNativeSite() {}

    static final String TAG = "prive-native-site";

    /** t289: on unless the support switch prefs "prive" PriveNativeSite is set to false (the manifest decides what is native). */
    public static boolean enabled() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).getBoolean("PriveNativeSite", true) && !PriveSiteApp.webOnly();
    }

    /** t289: the native Home of a site was refused (401/403/404/410): web until the manifest changes (origin -> manifest signature). */
    static final java.util.Map<String, Integer> refused = new java.util.HashMap<>();

    /** DEBUG builds: a local fixture website used instead of the connected one (emulator tests). */
    static String fixture() {
        if (!BuildConfig.DEBUG) return null;
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).getString("PriveNativeSiteFixture", null);
    }

    /**
     * Hook (Website tab created): attaches the native screens over the web view when the website declares a native home.
     * Must be called before the dock is added so the dock stays on top.
     */
    public static void attach(Activity a, FrameLayout root, String siteUrl, int dockTab) {
        if (!enabled() || (dockTab != PriveDock.WEBSITE && dockTab != PriveDock.ACCOUNT)) return;
        String f = fixture();
        final String site = f != null && !f.isEmpty() ? f : siteUrl;
        if (site == null || PriveSiteManifest.origin(site) == null) return;
        final PriveNativeSiteView v = new PriveNativeSiteView(a);
        v.setTag(TAG);
        v.site = site;
        v.setVisibility(android.view.View.GONE);
        root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        v.wantAccount = dockTab == PriveDock.ACCOUNT;
        v.evaluate(false);
    }

    /** t289: the manifest says what is native: home kind "home" with an endpoint, the section not switched off. */
    static boolean homeOn(PriveSiteManifest m) {
        if (m == null || !hasScreen(m, "home", "home")) return false;
        Integer r;
        synchronized (refused) { r = refused.get(m.origin); }
        return r == null || r != m.signature;
    }

    static void markRefused(PriveSiteManifest m) { if (m != null) synchronized (refused) { refused.put(m.origin, m.signature); } }

    /** Hook (a dock item tapped on the Website tab): Website = back to the native home; Account / Live = their web page. */
    public static void dockTab(Activity a, int item) {
        PriveNativeSiteView v = find(a);
        if (v == null || v.manifest == null) return;
        if (item == PriveDock.WEBSITE) { v.wantAccount = false; v.leaveAccount(); if (homeOn(v.manifest)) v.backToHome(); else v.hideForWeb("website"); }
        else if (item == PriveDock.ACCOUNT) { if (!v.showAccount()) v.hideForWeb("account"); } // slice 3: native account when the manifest has it
        else if (item == PriveDock.LIVE) { v.leaveAccount(); v.hideForWeb("live"); }
    }

    static PriveNativeSiteView find(Activity a) {
        if (a == null) return null;
        android.view.View v = a.getWindow().getDecorView().findViewWithTag(TAG);
        return v instanceof PriveNativeSiteView ? (PriveNativeSiteView) v : null;
    }

    /**
     * DEBUG builds only: prive://siteapp?nativesite=1|0[&fixture=<http://10.0.2.2:port/>][&open=1][&scroll=<y>][&city=<slug>]
     * flips the switch, sets the fixture, and opens the Website tab on that site (emulator tests).
     */
    public static boolean openDebugLink(Context ctx, Uri u) {
        if (!BuildConfig.DEBUG || u == null || u.getQueryParameter("nativesite") == null) return false;
        android.content.SharedPreferences.Editor e = ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).edit();
        boolean on = "1".equals(u.getQueryParameter("nativesite"));
        e.putBoolean("PriveNativeSite", on);
        String fx = u.getQueryParameter("fixture");
        if (fx != null) { if (fx.isEmpty()) e.remove("PriveNativeSiteFixture"); else e.putString("PriveNativeSiteFixture", fx); }
        String sc = u.getQueryParameter("scroll"), city = u.getQueryParameter("city"), cs = u.getQueryParameter("cityscroll");
        String pr = u.getQueryParameter("profile"), ps = u.getQueryParameter("profscroll");
        String ch = u.getQueryParameter("chats"), cq = u.getQueryParameter("chatsearch");
        e.putString("PriveNativeSiteDebugSteps", (sc == null ? "" : sc) + "|" + (city == null ? "" : city) + "|" + (cs == null ? "" : cs) + "|" + (pr == null ? "" : pr) + "|" + (ps == null ? "" : ps)
                + "|" + (ch == null ? "" : ch) + "|" + (cq == null ? "" : cq));
        e.apply();
        PriveDebugLog.log("nativesite: switch " + on + (fx != null ? ", fixture set" : ""));
        if ("1".equals(u.getQueryParameter("open"))) {
            String site = fx != null && !fx.isEmpty() ? fx : fixture();
            if (site != null) PriveSiteBrowserActivity.open(ctx, site, "Website", null, PriveDock.WEBSITE);
        }
        return true;
    }

    static boolean hasScreen(PriveSiteManifest m, String id, String kind) {
        if (m == null) return false;
        JSONObject s = m.screens.optJSONObject(id);
        // t289: the screen's presence turns it on; the website can switch a section (or everything) back to the web
        if (!m.switchOn("enabled") || !m.switchOn(id) || (s != null && s.optBoolean("off", false))) return false;
        return m.appApi >= 1 && s != null && kind.equals(s.optString("kind")) && s.optString("endpoint", "").length() > 0;
    }

    static String fill(String t, String slug) {
        if (t == null) return null;
        return slug == null ? t : t.replace("{slug}", Uri.encode(slug)).replace("{id}", Uri.encode(slug));
    }

    static String endpoint(PriveSiteManifest m, String id, String slug) {
        JSONObject s = m.screens.optJSONObject(id);
        return s == null ? null : PriveSiteManifest.resolve(m.origin, fill(s.optString("endpoint", null), slug));
    }

    static String webUrl(PriveSiteManifest m, String id, String slug) {
        JSONObject s = m.screens.optJSONObject(id);
        if (s == null) return null;
        String w = s.optString("web_url", s.optString("web", null));
        return w == null ? null : PriveSiteManifest.resolve(m.origin, fill(w, slug));
    }

    /**
     * t289: blocking GET of a native host page. Read signed in when the manifest has an `auth` block (public pages still load
     * unsigned); the HTTP status is in "_status" (0 = offline). Never null.
     */
    static JSONObject fetch(PriveSiteManifest m, String url) {
        JSONObject out;
        int status;
        if (m != null && m.auth != null) {
            Object[] r = PriveSiteClient.client(m).getSigned(url);
            status = (Integer) r[0];
            out = r[1] instanceof JSONObject ? (JSONObject) r[1] : new JSONObject();
        } else {
            int[] st = new int[1];
            out = fetchPlain(url, st);
            status = st[0];
            if (out == null) out = new JSONObject();
        }
        try { out.put("_status", status); } catch (Exception ignore) {}
        return out;
    }

    static boolean refusedStatus(JSONObject r) {
        int st = r == null ? 0 : r.optInt("_status", 0);
        return st == 401 || st == 403 || st == 404 || st == 410;
    }

    /** Blocking unsigned GET of a website API endpoint: the parsed body, or null. */
    static JSONObject fetchPlain(String url, int[] statusOut) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setUseCaches(false);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("X-Prive-App-API", "1");
            c.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag());
            int code = c.getResponseCode();
            if (statusOut != null) statusOut[0] = code;
            InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (is == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 2 * 1024 * 1024) break; }
            is.close();
            return new JSONObject(bos.toString("UTF-8"));
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // t3232 (b29): website "video cards". The site plays every card's clip: her uploaded avatar video (API media.video) or else her
    // living-portrait face clip from GET /api/creators/portraits.js (window.MP_AUTO_LP {slug:{v,base}} -> base + "face.mp4").
    static final java.util.Map<String, String> lpBase = new java.util.HashMap<>();
    static final java.util.Map<String, String> avatarClip = new java.util.HashMap<>();
    static String avatarClip(String slug) { synchronized (lpBase) { return slug == null ? null : avatarClip.get(slug); } }
    static String lpOrigin;
    static long lpAt;

    /** Blocking, cached 10 min: slug -> living-portrait folder (website path). */
    static void loadPortraits(PriveSiteManifest m) {
        if (m == null || m.origin == null) return;
        synchronized (lpBase) { if (m.origin.equals(lpOrigin) && System.currentTimeMillis() - lpAt < 600000L) return; }
        java.util.Map<String, String> out = new java.util.HashMap<>();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(m.origin + "/api/creators/portraits.js").openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return;
            InputStream is = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 1024 * 1024) break; }
            is.close();
            String t = bos.toString("UTF-8");
            int i = t.indexOf("MP_AUTO_LP=");
            if (i < 0) return;
            Object v = new org.json.JSONTokener(t.substring(i + 11)).nextValue();
            if (!(v instanceof JSONObject)) return;
            JSONObject o = (JSONObject) v;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String sl = it.next();
                JSONObject a = o.optJSONObject(sl);
                String b = a != null ? a.optString("base", "") : "";
                if (sl.matches("^[a-z0-9][a-z0-9_-]{0,62}$") && b.matches("^/media/pub/[a-z0-9][a-z0-9_-]{0,62}/img/lp/[A-Za-z0-9_-]{1,40}/$")) out.put(sl, b);
            }
            // the website's card avatar clips (GET /api/creators/media creators.<slug>.video_url, 480-720 px: lighter than media.video)
            java.util.Map<String, String> av = new java.util.HashMap<>();
            try {
                JSONObject cm = fetchPlain(m.origin + "/api/creators/media", null);
                JSONObject cr = cm != null ? cm.optJSONObject("creators") : null;
                if (cr != null) for (java.util.Iterator<String> it2 = cr.keys(); it2.hasNext(); ) {
                    String sl = it2.next(); JSONObject a = cr.optJSONObject(sl);
                    String vu = a != null ? a.optString("video_url", "") : "";
                    if (sl.matches("^[a-z0-9][a-z0-9_-]{0,62}$") && vu.startsWith("/media/") && vu.endsWith(".mp4")) av.put(sl, vu);
                }
            } catch (Throwable ignore) {}
            synchronized (lpBase) { lpBase.clear(); lpBase.putAll(out); avatarClip.clear(); avatarClip.putAll(av); lpOrigin = m.origin; lpAt = System.currentTimeMillis(); }
            PriveDebugLog.log("nativesite: creators/media " + av.size() + " avatar clips");
            PriveDebugLog.log("nativesite: portraits " + out.size() + " card clips");
        } catch (Throwable e) {
            PriveDebugLog.log("nativesite: portraits failed " + e.getClass().getSimpleName());
        } finally { if (c != null) c.disconnect(); }
    }

    /** The website card clip for a creator without an uploaded avatar video, or null. */
    static String lpFace(String slug) { synchronized (lpBase) { String b = slug == null ? null : lpBase.get(slug); return b == null ? null : b + "face.mp4"; } }
}
