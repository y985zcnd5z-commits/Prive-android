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

    /** A tapped address on a website: true when its (already read) manifest maps it to a native screen, which then opens. */
    public static boolean openIfNative(Context ctx, String url) {
        if (webOnly()) return false;
        PriveSiteManifest m = PriveSiteManifest.cached(url);
        if (m == null) return false;
        Object[] r = m.route(url);
        if (r == null) return false;
        PriveDebugLog.log("siteapp: route -> " + r[0]);
        @SuppressWarnings("unchecked") Map<String, String> params = (Map<String, String>) r[1];
        AndroidUtilities.runOnUIThread(() -> present(ctx, (String) r[0], params, m, true));
        return true;
    }

    /** Reads the website's manifest in the background (so in-page links can be routed without waiting). */
    public static void prefetch(String site) {
        if (webOnly() || site == null) return;
        Utilities.globalQueue.postRunnable(() -> PriveSiteManifest.load(site, false));
    }

    /**
     * DEBUG builds only: prive://siteapp?site=<address>&screen=<id>&<param>=<value>…[&fresh] opens a native website screen;
     * prive://siteapp?pref=PriveConsentWeb|PriveSiteAppWeb&on=1|0 flips a switch (emulator tests).
     */
    public static boolean openDebugLink(Context ctx, Uri u) {
        if (!BuildConfig.DEBUG || u == null || !"prive".equalsIgnoreCase(u.getScheme()) || !"siteapp".equalsIgnoreCase(u.getHost())) return false;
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

    static void present(Context ctx, String screen, Map<String, String> params, PriveSiteManifest m, boolean root) {
        Intent i = new Intent(ctx, PriveSiteScreenActivity.class);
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
