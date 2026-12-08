/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A1; Android port of PriveCoreAPI+Native.swift): Prive server calls for the native screens that replace the
 * server's /app pages (invite / connect consent, Connect your website) and the Sign in with Prive code for a website's own
 * API (native website screens). Same paths, JSON keys and error texts as the iPhone app. Generic: nothing names a website.
 * Blocking calls: run them off the UI thread.
 */
package org.telegram.prive;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class PriveNativeApi {
    private PriveNativeApi() {}

    /** A failed call: status 0 = offline, -1 = not linked. message = the server's text when it gave one. */
    public static final class ApiException extends Exception {
        public final int status;
        public final String serverMessage;
        public ApiException(int status, String message) { super(message); this.status = status; this.serverMessage = message; }
        /** Same texts as the iPhone PriveConsentUI.errorText. */
        public String text() {
            if (status == 0) return "No connection. Try again.";
            if (status == -1) return "Link your Prive+ account first.";
            if (serverMessage != null && !serverMessage.isEmpty()) return serverMessage;
            if (status == 404) return "This link is not valid any more.";
            if (status == 410) return "This link was already used by another account.";
            return "Something went wrong. Try again.";
        }
    }

    public static final class Res {
        public int status;
        public JSONObject json;
    }

    public static boolean isLinked() { return PriveServer.currentTelegramUser() != null; }

    /** One Prive server JSON call (GET without body, POST with body). Relinks once on 401. */
    public static Res call(String path, JSONObject body, boolean auth) throws ApiException {
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = auth ? PriveServer.ensureToken() : null;
            if (auth && token == null) throw new ApiException(-1, null);
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(PriveServer.baseUrl() + path).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                c.setRequestMethod(body == null ? "GET" : "POST");
                c.setRequestProperty("Accept", "application/json");
                if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
                if (body != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
                }
                int code = c.getResponseCode();
                if (code == 401 && auth && attempt == 0) { PriveServer.dropToken(); continue; }
                Res r = new Res();
                r.status = code;
                r.json = readJson(code >= 400 ? c.getErrorStream() : c.getInputStream());
                return r;
            } catch (Exception e) {
                throw new ApiException(0, null);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new ApiException(401, null);
    }

    static JSONObject readJson(InputStream is) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (is != null && (n = is.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 4 * 1024 * 1024) break; }
            String s = bos.toString("UTF-8").trim();
            if (s.startsWith("[")) return new JSONObject().put("items", new JSONArray(s));
            return s.isEmpty() ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        } finally {
            try { if (is != null) is.close(); } catch (Exception ignore) {}
        }
    }

    private static JSONObject ok(Res r) throws ApiException {
        if (r.status != 200 || r.json.optBoolean("ok", true) == false) throw new ApiException(r.status == 200 ? 400 : r.status, PriveSiteJson.errorText(r.json));
        return r.json;
    }

    // ---- invite / connect consent (GET/POST /api/claim/:token, GET /api/identity/offers) ----

    public static boolean validToken(String t) { return t != null && t.matches("^[A-Za-z0-9_-]{6,80}$"); }

    /** Invite / connect token from a Prive link (claim=, prive_claim=, or connect=pcl_...), null when the link has none. */
    public static String claimToken(Uri u) {
        if (u == null || !u.isHierarchical()) return null;
        for (String name : new String[]{"claim", "prive_claim", "connect"}) {
            String v = u.getQueryParameter(name);
            if (validToken(v)) {
                if ("connect".equals(name) && !v.startsWith("pcl_")) continue; // connect= is also a site key (old add-site links)
                return v;
            }
        }
        return null;
    }

    /** {site{name,domain}, label, claimed, connect, consentText, listings[{id,title,url,image}], count}. */
    public static JSONObject claimDetails(String token) throws ApiException {
        if (!validToken(token)) throw new ApiException(404, "This invite link is not valid any more");
        Res r = call("/api/claim/" + token, null, isLinked());
        if (r.status != 200) throw new ApiException(r.status, PriveSiteJson.errorText(r.json));
        return r.json;
    }

    /** Accepts an invite / connect token for this account ({consent:true}). Returns {ok, site, listings}. */
    public static JSONObject acceptClaim(String token) throws ApiException {
        if (!isLinked()) throw new ApiException(-1, null);
        try { return ok(call("/api/claim/" + token, new JSONObject().put("consent", true), true)); }
        catch (org.json.JSONException e) { throw new ApiException(400, null); }
    }

    /** Pending website offers for this account: [{token, site, listings:[title]}]. Empty when not linked / offline. */
    public static JSONArray identityOffers() {
        if (!isLinked()) return new JSONArray();
        try { Res r = call("/api/identity/offers", null, true); if (r.status == 200 && r.json.optJSONArray("offers") != null) return r.json.optJSONArray("offers"); }
        catch (Exception ignore) {}
        return new JSONArray();
    }

    public static void dismissOffer(String token) {
        try { call("/api/identity/offers/" + Uri.encode(token) + "/dismiss", new JSONObject(), true); } catch (Exception ignore) {}
    }

    // ---- Connect your website (automatic setup) ----

    /** POST /api/sites/auto {url}: creates (or finds) the website for this account. Returns {site{id,key,name}, setup}. */
    public static JSONObject connectWebsite(String url) throws ApiException {
        if (!isLinked()) throw new ApiException(-1, null);
        try {
            Res r = call("/api/sites/auto", new JSONObject().put("url", url), true);
            if (r.status != 200) throw new ApiException(r.status, PriveSiteJson.errorText(r.json));
            return r.json;
        } catch (org.json.JSONException e) { throw new ApiException(400, null); }
    }

    /** GET (action null) or POST /api/sites/:key/<action>: the setup view of one website. */
    public static JSONObject websiteSetup(String key, String action, JSONObject body) throws ApiException {
        if (!isLinked()) throw new ApiException(-1, null);
        String base = "/api/sites/" + Uri.encode(key);
        Res r = call(action == null ? base + "/setup" : base + "/" + action, action == null ? null : (body == null ? new JSONObject() : body), true);
        if (r.status != 200) throw new ApiException(r.status, PriveSiteJson.errorText(r.json));
        return r.json;
    }

    /** GET /api/websites: {limit, count, followed[], owned[]}. */
    public static JSONObject websites() throws ApiException {
        Res r = call("/api/websites", null, true);
        if (r.status != 200) throw new ApiException(r.status, PriveSiteJson.errorText(r.json));
        return r.json;
    }

    public static JSONObject addWebsite(String url) throws ApiException {
        try {
            Res r = call("/api/websites/add", new JSONObject().put("url", url), true);
            if (r.status != 200) throw new ApiException(r.status, PriveSiteJson.errorText(r.json));
            return r.json;
        } catch (org.json.JSONException e) { throw new ApiException(400, null); }
    }

    /** This account's Prive username (GET /api/me), null when unknown. */
    public static String myUsername() {
        if (!isLinked()) return null;
        try { Res r = call("/api/me", null, true); if (r.status == 200) return PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(r.json, "user.username"))); }
        catch (Exception ignore) {}
        return null;
    }

    // ---- Sign in with Prive code for a website's own API (native website screens) ----

    /** A single-use Sign in with Prive code for url's website (POST /api/connect/sso/issue). null when not possible. */
    public static String siteSignInCode(String url) {
        if (!isLinked()) return null;
        String target = url;
        // DEBUG emulators talk to a local made-up website over http; the Prive server only signs https addresses.
        if (BuildConfig.DEBUG && target.startsWith("http://")) target = "https://" + target.substring(7);
        try {
            Res r = call("/api/connect/sso/issue", new JSONObject().put("url", target).put("interactive", true), true);
            if (r.status == 200 && r.json.optBoolean("ok", false)) return PriveSiteJson.nonEmpty(r.json.optString("code", null));
        } catch (Exception ignore) {}
        return null;
    }

    /** After an accepted invite: follow the invite's website (if not followed / owned yet). Blocking. true = changed. */
    public static boolean followClaimedWebsite(String token) {
        try {
            JSONObject info = claimDetails(token);
            if (!info.optBoolean("claimed", false)) { PriveDebugLog.log("consent: invite not used (no follow)"); return false; }
            String domain = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(info, "site.domain")));
            if (domain == null) return false;
            String host = normHost(domain.contains("://") ? Uri.parse(domain).getHost() : domain);
            JSONObject st = websites();
            JSONArray f = st.optJSONArray("followed"), o = st.optJSONArray("owned");
            for (int i = 0; f != null && i < f.length(); i++) if (host.equals(normHost(f.optJSONObject(i).optString("host")))) { PriveDebugLog.log("consent: website already listed"); return false; }
            for (int i = 0; o != null && i < o.length(); i++) if (host.equals(normHost(o.optJSONObject(i).optString("domain")))) { PriveDebugLog.log("consent: website already listed"); return false; }
            addWebsite(domain);
            PriveDebugLog.log("consent: claimed website followed");
            return true;
        } catch (ApiException e) {
            PriveDebugLog.log("consent: follow failed " + e.status);
            return false;
        }
    }

    static String normHost(String h) {
        if (h == null) return "";
        h = h.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        return h;
    }
}
