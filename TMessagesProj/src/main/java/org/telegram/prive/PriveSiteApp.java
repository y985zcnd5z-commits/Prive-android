/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A5/A6/A7; Android port of PriveSiteApp.swift): router for native website screens. A website opts in with
 * /.well-known/prive.json (app_api, screens, routes, auth); every screen keeps a web address, used whenever the native
 * screen can't be shown (no manifest, unknown kind, newer API, not signed in, or the person turned it off).
 * Web fallback (A6, iPhone FIX 3/4): "Open on website" loads in the Website tab only if that same site (host + port) is open
 * there; otherwise an in-app web screen with Close — never the external browser. No manifest -> the screen's page, else the site.
 * Switch (A4): prefs "prive" PriveSiteAppWeb = true opens every website screen on the web, as before.
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.Utilities;

import java.util.HashMap;
import java.util.Map;

public final class PriveSiteApp {
    private PriveSiteApp() {}

    public static boolean webOnly() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).getBoolean("PriveSiteAppWeb", false);
    }

    /** Opens screen `screen` of the website at `site` (any address on it). fallback = web address when it can't be native. */
    public static void open(Context ctx, String screen, Map<String, String> params, String site, String fallback) {
        final Map<String, String> p = params == null ? new HashMap<>() : params;
        Utilities.globalQueue.postRunnable(() -> {
            PriveSiteManifest m = PriveSiteManifest.load(site, false); // also with PriveSiteAppWeb on: it knows the screen's web page
            AndroidUtilities.runOnUIThread(() -> {
                if (webOnly() || m == null || m.nativeScreen(screen) == null) {
                    // no manifest / no such screen: the screen's web page, else the website itself (never nothing)
                    String web = fallback != null ? fallback : (m != null ? m.webUrl(screen, p) : null);
                    if (web == null) web = site;
                    PriveDebugLog.log("siteapp: " + screen + " not native, web " + Uri.parse(web).getHost() + Uri.parse(web).getPath() + (Uri.parse(web).getFragment() != null ? "#" + Uri.parse(web).getFragment() : ""));
                    openWeb(ctx, web);
                    return;
                }
                present(ctx, screen, p, m, true);
            });
        });
    }

    // t289 (LCWT-155): addresses that must open on the web now (a native screen for them just failed to load) and screens whose
    // data the website refused (401 / 403 / 5xx / needsWeb) a moment ago: a failed native screen can never loop or leave a dead tap.
    private static final Map<String, Long> webBypass = new HashMap<>(), screenCooldown = new HashMap<>();

    static void allowWeb(String url) { if (url != null) synchronized (webBypass) { webBypass.put(url, System.currentTimeMillis()); } }

    static void noteNativeFailure(String screen, PriveSiteClient.SiteError e) {
        if (e == null || screen == null) return;
        if (e.needsWeb || e.status == 401 || e.status == 403 || e.status >= 500) synchronized (webBypass) { screenCooldown.put(screen, System.currentTimeMillis()); }
    }

    private static boolean webForced(String url, String screen) {
        long now = System.currentTimeMillis();
        synchronized (webBypass) {
            for (java.util.Iterator<Map.Entry<String, Long>> it = webBypass.entrySet().iterator(); it.hasNext(); ) if (now - it.next().getValue() >= 60_000) it.remove();
            for (java.util.Iterator<Map.Entry<String, Long>> it = screenCooldown.entrySet().iterator(); it.hasNext(); ) if (now - it.next().getValue() >= 120_000) it.remove();
            return webBypass.containsKey(url) || screenCooldown.containsKey(screen);
        }
    }

    /**
     * A tapped address on a website: true ONLY when its (already read) manifest maps it to a native screen this build draws and
     * that screen is being opened now (the caller then cancels the web navigation). false = the link opens on the web as normal.
     * t289: if the native screen's first load then fails (401 / 403 / 404 / 5xx / 25 s / offline) it opens this same address on the web.
     */
    public static boolean openIfNative(Context ctx, String url) {
        if (webOnly() || url == null) return false;
        PriveSiteManifest m = PriveSiteManifest.cached(url);
        if (m == null) { prefetch(url); return false; } // t289: not read yet -> read it now, so the next tap can be native
        Object[] r = m.route(url);
        if (r == null) return false;
        final String screen = (String) r[0];
        if (webForced(url, screen)) { PriveDebugLog.log("siteapp: route -> " + screen + " skipped, web (native failed a moment ago)"); return false; }
        if (m.nativeScreen(screen) == null) return false;
        if (ctx == null || (ctx instanceof Activity && (((Activity) ctx).isFinishing() || ((Activity) ctx).isDestroyed()))) { PriveDebugLog.log("siteapp: route -> " + screen + " could not be presented, web"); return false; }
        PriveDebugLog.log("siteapp: route -> " + screen);
        @SuppressWarnings("unchecked") Map<String, String> params = (Map<String, String>) r[1];
        AndroidUtilities.runOnUIThread(() -> present(ctx, screen, params, m, true, url));
        return true;
    }

    /** Reads the website's manifest in the background (so in-page links can be routed without waiting). */
    public static void prefetch(String site) {
        if (site == null) return;
        if (webOnly()) { PriveDebugLog.log("siteapp: prefetch skipped (PriveSiteAppWeb on)"); return; }
        Utilities.globalQueue.postRunnable(() -> PriveSiteManifest.load(site, false));
    }

    /** t289: what the app's own Account tab opens natively: "#host" = the native Account page (screens.account), else a screen id. */
    public static final String HOST_ACCOUNT = "#host";

    /**
     * t289 (blocking, background thread): the Account tab's native screen for the signed-in person: admin / moderator / editor ->
     * "admin", creator -> "studio", fan (or unknown) -> the native Account page, else "account_more". null = no native screen
     * (the caller keeps the web route). The role comes from the website session (auth.me user.role).
     */
    public static String accountTarget(String site) {
        if (webOnly() || site == null) return null;
        PriveSiteManifest m = PriveSiteManifest.load(site, false);
        if (m == null || !m.isNative()) return null;
        String role = null;
        if (m.auth != null) {
            PriveSiteClient c = PriveSiteClient.client(m);
            try { c.ready(); } catch (PriveSiteClient.SiteError e) { PriveDebugLog.log("siteapp: account tab without session (" + e.text() + ")"); }
            JSONObject me = c.me();
            if (me != null) {
                String r = PriveSiteJson.string(PriveSiteJson.get(me, "user.role"));
                role = r == null ? null : r.toLowerCase(java.util.Locale.ROOT);
                if (role == null && me.optBoolean("fan", false)) role = "fan";
            }
            PriveSiteManifest m2 = PriveSiteManifest.load(site, false); // a sign-in just now may have brought this account's manifest
            if (m2 != null && m2.isNative()) m = m2;
        }
        String wanted = null;
        if ("admin".equals(role) || "moderator".equals(role) || "editor".equals(role)) wanted = "admin";
        else if ("creator".equals(role) || "model".equals(role)) wanted = "studio";
        PriveDebugLog.log("siteapp: account tab role " + (role == null ? "none" : role));
        if (wanted != null && m.nativeScreen(wanted) != null) return wanted;
        JSONObject acc = m.screens.optJSONObject("account");
        if (acc != null && "account".equals(acc.optString("kind")) && m.switchOn("enabled") && m.switchOn("account") && !acc.optBoolean("off", false)) return HOST_ACCOUNT;
        if (m.nativeScreen("account_more") != null) return "account_more";
        return null;
    }

    /**
     * DEBUG builds only: prive://siteapp?site=<address>&screen=<id>&<param>=<value>…[&fresh] opens a native website screen;
     * prive://siteapp?pref=PriveConsentWeb|PriveSiteAppWeb&on=1|0 flips a switch (emulator tests).
     */
    public static boolean openDebugLink(Context ctx, Uri u) {
        if (!BuildConfig.DEBUG || u == null || !"prive".equalsIgnoreCase(u.getScheme()) || !"siteapp".equalsIgnoreCase(u.getHost())) return false;
        if (PriveNativeSite.openDebugLink(ctx, u)) return true; // t2849u DEBUG: native website switch / fixture
        String pref = u.getQueryParameter("pref");
        if ("PriveConsentWeb".equals(pref) || "PriveSiteAppWeb".equals(pref)) {
            boolean on = "1".equals(u.getQueryParameter("on"));
            ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).edit().putBoolean(pref, on).apply();
            PriveDebugLog.log("siteapp: pref " + pref + "=" + on);
            return true;
        }
        if ("consent".equals(u.getQueryParameter("open"))) { // debug: the native consent for a token / the offers
            PriveConsentActivity.open(ctx, u.getQueryParameter("token"));
            return true;
        }
        if ("connect".equals(u.getQueryParameter("open"))) {
            PriveConnectSiteActivity.open(ctx, u.getQueryParameter("key"));
            return true;
        }
        String site = u.getQueryParameter("site"), screen = u.getQueryParameter("screen");
        if (site == null || screen == null) return false;
        Map<String, String> params = new HashMap<>();
        for (String n : u.getQueryParameterNames()) if (!"site".equals(n) && !"screen".equals(n) && !"fresh".equals(n)) params.put(n, u.getQueryParameter(n));
        if (u.getQueryParameter("fresh") != null) PriveSiteManifest.forget(site);
        open(ctx, screen, params, site, null);
        return true;
    }

    /**
     * t289: the main screen's Account item. Admin / moderator / editor -> native admin hub, creator -> native Studio (opened over the
     * main screen); fan -> the Website tab with the native Account page; nothing native or slower than 8 s -> the Website tab's
     * account web route (?prive_open=account) as before.
     */
    public static void accountFromMain(Context ctx, String url, String name, String icon) {
        final String webRoute = url + (url.contains("?") ? "&" : "?") + "prive_open=account";
        if (webOnly()) { PriveSiteBrowserActivity.open(ctx, webRoute, name, icon, PriveDock.ACCOUNT); return; }
        final boolean[] done = new boolean[1];
        final Runnable late = () -> { if (done[0]) return; done[0] = true; PriveDebugLog.log("dock: Account (main) -> too slow, web route"); PriveSiteBrowserActivity.open(ctx, webRoute, name, icon, PriveDock.ACCOUNT); };
        AndroidUtilities.runOnUIThread(late, 8000);
        String fx = PriveNativeSite.fixture();
        final String site = fx != null && !fx.isEmpty() ? fx : url;
        Utilities.globalQueue.postRunnable(() -> {
            final String target = accountTarget(site);
            AndroidUtilities.runOnUIThread(() -> {
                if (done[0]) return;
                done[0] = true;
                AndroidUtilities.cancelRunOnUIThread(late);
                if (HOST_ACCOUNT.equals(target)) {
                    PriveDebugLog.log("dock: Account (main) -> native Account page");
                    PriveSiteBrowserActivity.open(ctx, url, name, icon, PriveDock.ACCOUNT);
                } else if (target != null) {
                    PriveDebugLog.log("dock: Account (main) -> native screen " + target);
                    open(ctx, target, null, site, null);
                } else {
                    PriveDebugLog.log("dock: Account (main) -> no native screen, web route");
                    PriveSiteBrowserActivity.open(ctx, webRoute, name, icon, PriveDock.ACCOUNT);
                }
            });
        });
    }

    static void present(Context ctx, String screen, Map<String, String> params, PriveSiteManifest m, boolean root) { present(ctx, screen, params, m, root, null); }

    /** webLink: the tapped website address; the screen opens it on the web if its first load fails (t289). */
    static void present(Context ctx, String screen, Map<String, String> params, PriveSiteManifest m, boolean root, String webLink) {
        Intent i = new Intent(ctx, PriveSiteScreenActivity.class);
        if (webLink != null) i.putExtra("webLink", webLink);
        i.putExtra("origin", m.origin);
        i.putExtra("screen", screen);
        i.putExtra("params", new JSONObject(params).toString());
        i.putExtra("root", root);
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    /**
     * Web fallback / "Open on website": the native website screens close; the address loads in the Website tab when that
     * tab shows the same site (host + port), else in an in-app web screen with Close. Never the external browser.
     */
    public static void openWeb(Context ctx, String url) {
        PriveDebugLog.log("siteapp: open web " + Uri.parse(url).getPath());
        PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab();
        if (tab != null && tab.showsSite(url)) {
            PriveSiteScreenActivity.finishAll();
            tab.loadFromNative(url);
            return;
        }
        Context c = ctx;
        PriveSiteBrowserActivity.open(c, url, Uri.parse(url).getHost());
        PriveSiteScreenActivity.finishAll();
    }
}
