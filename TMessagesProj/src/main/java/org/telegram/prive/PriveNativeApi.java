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

    /**
     * Invite / connect token from a Prive link (claim=, prive_claim=, or connect=pcl_...), null when the link has none.
     * t2914: also read from the fragment (#claim=.., #/?connect=pcl_..), from Telegram deep links that carry one
     * (t.me/&lt;bot&gt;?startapp=pcl_.., t.me/&lt;bot&gt;/&lt;app&gt;?startapp=claim_.., tg://resolve?..&startapp=..) and from a nested Prive link,
     * e.g. what the Prive server's /get page hands to the app: priveplus://open?url=&lt;encoded https://priveconnect.com/app/?connect=pcl_..&gt;
     * (url / u / link / target / redirect / next, also encoded twice; at most 3 levels; the inner link must itself be a Prive link).
     */
    public static String claimToken(Uri u) { return claimToken(u, 0); }

    public static String claimToken(String url) {
        if (url == null || url.length() > 4000) return null;
        try { return claimToken(Uri.parse(url), 0); } catch (Exception e) { return null; }
    }

    private static String claimToken(Uri u, int depth) {
        if (u == null || !u.isHierarchical() || depth > 3) return null;
        java.util.List<String[]> items = queryItems(u.getEncodedQuery());
        String frag = u.getEncodedFragment();
        if (frag != null && !frag.isEmpty()) {
            int q = frag.indexOf('?');
            items.addAll(queryItems(q >= 0 ? frag.substring(q + 1) : frag));
        }
        for (String name : new String[]{"claim", "prive_claim", "connect"}) {
            for (String[] it : items) {
                if (!name.equals(it[0]) || !validToken(it[1])) continue;
                if ("connect".equals(name) && !it[1].startsWith("pcl_")) continue; // connect= is also a site key (old add-site links)
                return it[1];
            }
        }
        for (String name : new String[]{"startapp", "start", "startattach", "tgWebAppStartParam"}) {
            for (String[] it : items) {
                if (!name.equals(it[0]) || it[1] == null) continue;
                String v = it[1];
                if (v.startsWith("pcl_") && validToken(v)) return v;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(claim|invite)[_-]([A-Za-z0-9_-]{6,80})$").matcher(v);
                if (m.matches()) return m.group(2);
            }
        }
        for (String name : new String[]{"url", "u", "link", "target", "redirect", "next"}) {
            for (String[] it : items) {
                if (!name.equals(it[0]) || it[1] == null || it[1].isEmpty() || it[1].length() >= 2000) continue;
                String raw = it[1];
                if (!raw.contains("://")) { try { String once = Uri.decode(raw); if (once.contains("://")) raw = once; } catch (Exception ignore) {} } // encoded twice
                Uri inner;
                try { inner = Uri.parse(raw); } catch (Exception e) { continue; }
                if (!isNestedPriveLink(inner)) continue;
                String t = claimToken(inner, depth + 1);
                if (t != null) return t;
            }
        }
        return null;
    }

    private static java.util.List<String[]> queryItems(String encodedQuery) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (encodedQuery == null || encodedQuery.isEmpty()) return out;
        for (String part : encodedQuery.split("&")) {
            if (part.isEmpty()) continue;
            int e = part.indexOf('=');
            String k = e < 0 ? part : part.substring(0, e), v = e < 0 ? "" : part.substring(e + 1);
            try { out.add(new String[]{Uri.decode(k), Uri.decode(v.replace('+', ' '))}); } catch (Exception ignore) {}
        }
        return out;
    }

    /** A link a Prive link may be wrapped in: the app's own schemes or the Prive server (the real address, or the one this build talks to). */
    private static boolean isNestedPriveLink(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (scheme.equals("prive") || scheme.equals("priveplus")) return true;
        return isPriveServerUri(u);
    }

    private static boolean isPriveServerUri(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) return false;
        String h = normHost(u.getHost());
        if (h.isEmpty()) return false;
        if (h.equals("priveconnect.com")) return true;
        try { return h.equals(normHost(Uri.parse(PriveServer.baseUrl()).getHost())); } catch (Exception e) { return false; }
    }

    /**
     * t2914: true for a link Prive+ itself must handle as an invite / connect link: the app's schemes, the Prive server (/app, /get, /web...) and
     * Telegram deep links (t.me/..., tg://) that carry a Connect token in startapp. Ordinary links (also t.me ones without a token) are false.
     */
    public static boolean isInviteLink(Uri u) {
        if (u == null || !u.isHierarchical() || u.toString().length() > 4000) return false;
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        boolean ours = scheme.equals("prive") || scheme.equals("priveplus") || isPriveServerUri(u);
        boolean tg = scheme.equals("tg") || ((scheme.equals("https") || scheme.equals("http")) && ("t.me".equals(normHost(u.getHost())) || "telegram.me".equals(normHost(u.getHost()))));
        if (!ours && !tg) return false;
        return claimToken(u, 0) != null;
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

    /** t2911u: result of a Sign in with Prive request for a website that was opened from the dock. */
    public static final class SignIn {
        /** Signed address to open; null = open the plain address. */
        public String url;
        /** The server refused the silent code with 403 not_previously_signed_in: the person has to agree once. */
        public boolean firstSignInNeeded;
    }

    /** t2911u: Sign in with Prive for a website opened in the Website / Account tab. interactive=false is the silent code (the server
     *  refuses it with 403 not_previously_signed_in for a first-time visitor, which sets firstSignInNeeded); interactive=true is the
     *  one-time code after the person agreed. Blocking; never throws. */
    public static SignIn siteSignIn(String url, boolean interactive) {
        SignIn out = new SignIn();
        if (!isLinked() || url == null || !url.startsWith("https://")) { PriveDebugLog.log("site: sign-in skipped linked=" + isLinked()); return out; }
        try {
            JSONObject b = new JSONObject().put("url", url);
            if (interactive) b.put("interactive", true);
            Res r = call("/api/connect/sso/issue", b, true);
            PriveDebugLog.log("site: sign-in status " + r.status);
            if (r.status == 200 && r.json.optBoolean("ok", false)) {
                String u = PriveSiteJson.nonEmpty(r.json.optString("url", null));
                if (u != null && u.startsWith("https://")) out.url = u;
            } else if (r.status == 403 && "not_previously_signed_in".equals(r.json.optString("error", ""))) {
                out.firstSignInNeeded = true;
            }
        } catch (Exception e) { PriveDebugLog.log("site: sign-in call failed " + e.getClass().getSimpleName()); }
        return out;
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

    /**
     * t2914: after an accepted invite: the invite's website address, with a single-use Sign in with Prive code (?prive_sso=pso_..) when the Prive
     * server issues one (accepting the invite counts as the consent for the first sign-in). Blocking. null = no website known.
     */
    public static String claimedSiteSignInUrl(String token) {
        try {
            JSONObject info = claimDetails(token);
            if (!info.optBoolean("claimed", false)) return null;
            String domain = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(info, "site.domain")));
            if (domain == null) return null;
            String base = domain.contains("://") ? domain : "https://" + normHost(domain) + "/";
            String code = siteSignInCode(base);
            if (code == null) { PriveDebugLog.log("consent: no sign-in code for the claimed website"); return base; }
            PriveDebugLog.log("consent: sign-in code issued for the claimed website");
            return base + (base.contains("?") ? "&" : "?") + "prive_sso=" + Uri.encode(code);
        } catch (ApiException e) {
            return null;
        }
    }

    static String normHost(String h) {
        if (h == null) return "";
        h = h.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        return h;
    }
}
