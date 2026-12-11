/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A5; Android port of PriveSiteClient.swift): signed-in calls to a connected website's own API, as its manifest
 * `auth` block describes. Sign-in: a one-time Sign in with Prive code (issued by the Prive server for this website) is
 * exchanged at the website (auth.exchange); the website answers with its own session token, kept encrypted with an
 * Android Keystore key ("prive.siteapp.session", per host:port). The Prive token is never sent to a website.
 * Every call carries X-Prive-App-API: 1; writes add auth.write_headers; no Origin header; 401 -> sign in once more.
 * Blocking calls: run them off the UI thread.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class PriveSiteClient {

    /** needsWeb: the screen can't be native now (no sign-in) -> open its web page. status 0 = offline. */
    public static final class SiteError extends Exception {
        public final boolean needsWeb;
        public final int status;
        public final String serverMessage;
        public SiteError(boolean needsWeb, int status, String message) { super(message); this.needsWeb = needsWeb; this.status = status; this.serverMessage = message; }
        public String text() {
            if (needsWeb) return serverMessage;
            if (status == 0) return "No connection. Try again.";
            if (serverMessage != null && !serverMessage.isEmpty()) return serverMessage;
            switch (status) {
                case 401: return "Please sign in again.";
                case 403: return "Your account can't open this.";
                case 404: return "Not found.";
                case 409: return "This was changed in the meantime. Pull to refresh.";
                default: return "Something went wrong (" + status + "). Try again.";
            }
        }
    }

    public final PriveSiteManifest manifest;
    private final String account;
    private volatile JSONObject me;
    private final Object signLock = new Object();

    private static final Map<String, PriveSiteClient> clients = new HashMap<>();

    /** One client per website (shares the sign-in between screens). */
    public static PriveSiteClient client(PriveSiteManifest m) {
        synchronized (clients) {
            PriveSiteClient c = clients.get(m.origin);
            if (c != null && c.manifest == m) return c;
            PriveSiteClient n = new PriveSiteClient(m);
            if (c != null) n.me = c.me;
            clients.put(m.origin, n);
            return n;
        }
    }

    private PriveSiteClient(PriveSiteManifest m) {
        this.manifest = m;
        Uri o = Uri.parse(m.origin);
        this.account = o.getHost() + (o.getPort() > 0 ? ":" + o.getPort() : "");
        PriveSiteManifest.rememberAuthHeader(m.auth, m.origin); // t289: the manifest request sends the same header
    }

    // t289 full-native: no sign-in loops. An address that answers 401 although the session is good (it doesn't read the native
    // session yet) is remembered and opens on the web from then on; at most one Sign in with Prive per 60 s per website.
    private static final long SIGN_IN_COOLDOWN = 60_000;
    private static final Map<String, Long> lastSignInAt = new HashMap<>(), lastSignInFailedAt = new HashMap<>();
    private static final java.util.Set<String> rejectedPaths = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    public static final String NOT_IN_APP = "This part of the website opens on the web for now.";

    private boolean signedInRecently() {
        synchronized (lastSignInAt) { Long t = lastSignInAt.get(account); return t != null && System.currentTimeMillis() - t < SIGN_IN_COOLDOWN; }
    }

    /** t289: the stored session still works (auth.me answers 200 with it). */
    private boolean sessionStillValid() {
        String t = token(), mePath = path(auth().opt("me"));
        if (t == null || mePath == null) return false;
        String u = url(mePath);
        if (u == null) return false;
        try {
            Object[] r = raw("GET", u, null, t);
            JSONObject j = (JSONObject) r[1];
            if ((Integer) r[0] == 200 && j.optBoolean("ok", true)) { if (me == null) me = j; return true; }
        } catch (SiteError ignore) {}
        return false;
    }

    /** t289: a 401 on url. true = sign in again once and retry; false = the address doesn't take the native session (-> web). */
    private boolean shouldRetrySignIn(String url) {
        String key = account + Uri.parse(url).getPath();
        if (rejectedPaths.contains(key)) return false;
        boolean good = signedInRecently() || sessionStillValid();
        if (good) { rejectedPaths.add(key); PriveDebugLog.log("siteapp: " + Uri.parse(url).getPath() + " refuses the app session -> web"); return false; }
        return true;
    }

    private void reject(String url) { rejectedPaths.add(account + Uri.parse(url).getPath()); }

    /** t289: the stored website session for host[:port] (used by the manifest request), null when none / expired. */
    static String storedToken(String account) {
        long exp = prefs().getLong("exp." + account, 0);
        if (exp != 0 && exp < System.currentTimeMillis()) return null;
        String s = prefs().getString("tok." + account, null);
        if (s == null) return null;
        try {
            byte[] all = Base64.decode(s, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static void dropStoredToken(String account) {
        prefs().edit().remove("tok." + account).remove("exp." + account).apply();
        synchronized (clients) { for (PriveSiteClient c : clients.values()) if (c.account.equals(account)) c.me = null; }
    }

    public JSONObject me() { return me; }

    private JSONObject auth() { return manifest.auth == null ? new JSONObject() : manifest.auth; }

    // ---- token store (Keystore AES-GCM; ciphertext in private prefs) ----

    private static SharedPreferences prefs() { return ApplicationLoader.applicationContext.getSharedPreferences("prive_siteapp", Context.MODE_PRIVATE); }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias("prive.siteapp.session")) return ((KeyStore.SecretKeyEntry) ks.getEntry("prive.siteapp.session", null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder("prive.siteapp.session", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    private String token() { return storedToken(account); }

    private void storeToken(String t, long expiresAt) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV(), ct = c.doFinal(t.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            prefs().edit().putString("tok." + account, Base64.encodeToString(all, Base64.NO_WRAP)).putLong("exp." + account, expiresAt).apply();
        } catch (Exception e) {
            PriveDebugLog.log("siteapp: token store failed");
        }
    }

    public void signOut() {
        boolean had = prefs().contains("tok." + account);
        me = null;
        prefs().edit().remove("tok." + account).remove("exp." + account).apply();
        if (had) PriveSiteManifest.sessionChanged(manifest.origin); // t289: back to the public manifest
    }

    // ---- sign-in ----

    /** Signs in when needed, then loads auth.me once (roles for visible_if). A stale session signs in again once. */
    public void ready() throws SiteError {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (token() == null) signIn();
            String mePath = path(auth().opt("me"));
            if (me != null || mePath == null) return;
            try {
                me = request("GET", mePath, null, false);
                return;
            } catch (SiteError e) {
                if (e.status == 401 && attempt == 0) { signOut(); continue; }
                if (e.status == 401) throw new SiteError(true, 401, "The website did not accept the app sign-in."); // t289: no further sign-in
                throw e;
            }
        }
    }

    private void signIn() throws SiteError {
        synchronized (signLock) {
            if (token() != null) return;
            // t289: never more than one Sign in with Prive per minute for a website (a refused or repeated sign-in = web page)
            synchronized (lastSignInAt) {
                Long f = lastSignInFailedAt.get(account);
                if (f != null && System.currentTimeMillis() - f < SIGN_IN_COOLDOWN) throw new SiteError(true, 0, "The website did not accept the app sign-in.");
            }
            if (signedInRecently()) { PriveDebugLog.log("siteapp: sign-in again within a minute refused (no loop)"); throw new SiteError(true, 0, "The website did not accept the app sign-in."); }
            try { signInOnce(); } catch (SiteError e) {
                if (e.status != 0 || e.needsWeb) synchronized (lastSignInAt) { lastSignInFailedAt.put(account, System.currentTimeMillis()); }
                throw e;
            }
            synchronized (lastSignInAt) { lastSignInAt.put(account, System.currentTimeMillis()); lastSignInFailedAt.remove(account); }
            PriveSiteManifest.sessionChanged(manifest.origin); // t289: the website may now send this account's manifest
        }
    }

    private void signInOnce() throws SiteError {
        {
            Object exchange = auth().opt("exchange");
            String exchangePath = path(exchange);
            String target = exchangePath == null || exchangePath.isEmpty() ? null : url(exchangePath);
            if (target == null) throw new SiteError(true, 0, "This website has no app sign-in.");
            String code = PriveNativeApi.siteSignInCode(target);
            if (code == null) throw new SiteError(true, 0, "Sign in with Prive+ is off for this website.");
            JSONObject body = new JSONObject();
            try {
                JSONObject b = exchange instanceof JSONObject ? ((JSONObject) exchange).optJSONObject("body") : null;
                body = b != null ? (JSONObject) substitute(b, code) : new JSONObject().put("code", code);
            } catch (Exception ignore) {}
            me = null;
            // t3232 (b29, shared with iOS 291): the live website blocks the exchange with 403 "csrf" unless x-requested-with is its own
            // label ("memberprive"); the manifest's write_headers say "prive-native". exchange.headers win, else the site's host label.
            JSONObject xh = exchange instanceof JSONObject ? ((JSONObject) exchange).optJSONObject("headers") : null;
            if (xh == null) { xh = new JSONObject(); try { xh.put("x-requested-with", siteLabel()); } catch (Exception ignore) {} }
            Object[] r = raw("POST", target, body, null, xh);
            int status = (Integer) r[0];
            JSONObject json = (JSONObject) r[1];
            if (status == 403 && "csrf".equals(json.optString("error"))) {
                PriveDebugLog.log("siteapp: sign-in 403 csrf, once more with the site's label");
                JSONObject h2 = new JSONObject(); try { h2.put("x-requested-with", siteLabel()); } catch (Exception ignore) {}
                r = raw("POST", target, body, null, h2);
                status = (Integer) r[0];
                json = (JSONObject) r[1];
            }
            if (status < 200 || status >= 300 || json.optBoolean("ok", true) == false) {
                PriveDebugLog.log("siteapp: sign-in refused " + status);
                String m = PriveSiteJson.errorText(json);
                throw new SiteError(true, status, m != null ? m : "The website did not accept the sign-in.");
            }
            JSONArray paths = auth().optJSONArray("token_path");
            if (paths == null) { paths = new JSONArray(); String p = auth().optString("token_path", null); if (p != null) paths.put(p); else { paths.put("token"); paths.put("access_token"); } }
            String token = null;
            for (int i = 0; i < paths.length() && token == null; i++) token = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(json, paths.optString(i))));
            if (token == null) throw new SiteError(true, status, "The website did not return an app session.");
            Double ttl = PriveSiteJson.number(PriveSiteJson.get(json, auth().optString("expires_in_path", "expires_in")));
            if (ttl == null) ttl = PriveSiteJson.number(auth().opt("ttl_s"));
            if (ttl == null) ttl = 12 * 3600.0;
            storeToken(token, System.currentTimeMillis() + (long) (Math.max(60, ttl - 30) * 1000));
            String mp = auth().optString("me_path", null);
            if (mp != null && PriveSiteJson.get(json, mp) instanceof JSONObject) me = (JSONObject) PriveSiteJson.get(json, mp);
            PriveDebugLog.log("siteapp: signed in");
        }
    }

    static Object substitute(Object x, String code) throws Exception {
        if (x instanceof String) return "$code".equals(x) ? code : x;
        if (x instanceof JSONObject) {
            JSONObject o = new JSONObject();
            for (Iterator<String> it = ((JSONObject) x).keys(); it.hasNext(); ) { String k = it.next(); o.put(k, substitute(((JSONObject) x).opt(k), code)); }
            return o;
        }
        if (x instanceof JSONArray) {
            JSONArray a = new JSONArray();
            for (int i = 0; i < ((JSONArray) x).length(); i++) a.put(substitute(((JSONArray) x).opt(i), code));
            return a;
        }
        return x;
    }

    /** "…" or {"path": "…"} or {"get": "…"} */
    public static String path(Object spec) {
        if (spec instanceof String) return (String) spec;
        if (spec instanceof JSONObject) { JSONObject d = (JSONObject) spec; String p = d.optString("path", null); return p != null ? p : d.optString("get", null); }
        return null;
    }

    /** Absolute address on this website (api_base), null when it would leave the site. */
    public String url(String path) {
        String u = PriveSiteManifest.resolve(manifest.apiBase, path);
        return u != null && PriveSiteManifest.sameSite(u, manifest.origin) ? u : null;
    }

    // ---- calls ----

    /** Signed-in call; path is already filled. An array answer comes back as {"items": [...]}. 401 -> sign in once more. */
    public JSONObject request(String method, String path, JSONObject body, boolean signInIfNeeded) throws SiteError {
        if (signInIfNeeded) ready();
        String u = url(path);
        if (u == null) throw new SiteError(false, 400, "Address outside this website");
        Object[] r = raw(method, u, body, token());
        if ((Integer) r[0] == 401 && signInIfNeeded) {
            if (!shouldRetrySignIn(u)) throw new SiteError(true, 401, NOT_IN_APP);
            signOut();
            ready();
            r = raw(method, u, body, token());
            if ((Integer) r[0] == 401) { reject(u); throw new SiteError(true, 401, NOT_IN_APP); }
        }
        int status = (Integer) r[0];
        JSONObject json = (JSONObject) r[1];
        if (status < 200 || status >= 300 || json.optBoolean("ok", true) == false) throw new SiteError(false, status == 200 ? 400 : status, PriveSiteJson.errorText(json));
        return json;
    }

    public JSONObject request(String method, String path, JSONObject body) throws SiteError { return request(method, path, body, true); }

    /**
     * t289: GET of a native host page (Home, City, Profile, Chats, Account) by absolute address on this website. Signed in when
     * possible; public pages still load without a website session (the GET goes out unsigned and the website decides).
     * Returns {status, json}; status 0 = offline. Never signs in again from a refused page more than once.
     */
    public Object[] getSigned(String absUrl) {
        if (absUrl == null || !PriveSiteManifest.sameSite(absUrl, manifest.origin)) return new Object[]{400, new JSONObject()};
        boolean canSign = true;
        try { ready(); } catch (SiteError e) {
            if (e.status == 0 && !e.needsWeb) return new Object[]{0, new JSONObject()};
            PriveDebugLog.log("siteapp: signed GET without session");
            canSign = false;
        }
        try {
            Object[] r = raw("GET", absUrl, null, canSign ? token() : null);
            if ((Integer) r[0] == 401 && canSign) {
                if (!shouldRetrySignIn(absUrl)) return r;
                signOut();
                try { ready(); } catch (SiteError e) { return r; }
                r = raw("GET", absUrl, null, token());
                if ((Integer) r[0] == 401) reject(absUrl);
            }
            return r;
        } catch (SiteError e) {
            return new Object[]{0, new JSONObject()};
        }
    }

    /** t289 (M5 form photo): multipart POST of one file (+ extra text fields) to path. 401 -> sign in once more (no loop). */
    public JSONObject upload(String path, String field, byte[] data, String filename, String mime, JSONObject fields) throws SiteError {
        ready();
        String u = url(path);
        if (u == null) throw new SiteError(false, 400, "Address outside this website");
        Object[] r = rawMultipart(u, field, data, filename, mime, fields, token());
        if ((Integer) r[0] == 401) {
            if (!shouldRetrySignIn(u)) throw new SiteError(true, 401, NOT_IN_APP);
            signOut();
            ready();
            r = rawMultipart(u, field, data, filename, mime, fields, token());
            if ((Integer) r[0] == 401) { reject(u); throw new SiteError(true, 401, NOT_IN_APP); }
        }
        int status = (Integer) r[0];
        JSONObject json = (JSONObject) r[1];
        if (status < 200 || status >= 300 || json.optBoolean("ok", true) == false) throw new SiteError(false, status == 200 ? 400 : status, PriveSiteJson.errorText(json));
        return json;
    }

    private Object[] rawMultipart(String url, String field, byte[] data, String filename, String mime, JSONObject fields, String token) throws SiteError {
        HttpURLConnection c = null;
        String boundary = "PriveBoundary" + Long.toHexString(System.nanoTime());
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setUseCaches(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("X-Prive-App-API", String.valueOf(PriveSiteManifest.SUPPORTED_API));
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            JSONObject a = auth();
            if (token != null) {
                String header = a.optString("header", "Authorization");
                String scheme = a.has("scheme") ? a.optString("scheme") : ("authorization".equalsIgnoreCase(header) ? "Bearer " : "");
                c.setRequestProperty(header, scheme + token);
            }
            JSONObject wh = a.optJSONObject("write_headers");
            if (wh != null) for (Iterator<String> it = wh.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, wh.optString(k)); }
            try (OutputStream os = c.getOutputStream()) {
                if (fields != null) for (Iterator<String> it = fields.keys(); it.hasNext(); ) {
                    String k = it.next();
                    os.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + k + "\"\r\n\r\n" + fields.optString(k) + "\r\n").getBytes(StandardCharsets.UTF_8));
                }
                os.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\"" + filename + "\"\r\nContent-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(data);
                os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int status = c.getResponseCode();
            JSONObject json = PriveNativeApi.readJson(status >= 400 ? c.getErrorStream() : c.getInputStream());
            PriveDebugLog.log("siteapp: POST (upload) " + Uri.parse(url).getPath() + " " + status);
            return new Object[]{status, json};
        } catch (Exception e) {
            throw new SiteError(false, 0, null);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** "memberprive" for memberprive.com (the label the website's own pages send in x-requested-with). */
    private String siteLabel() {
        String h = Uri.parse(manifest.origin).getHost();
        if (h == null) return "prive-native";
        h = h.toLowerCase(java.util.Locale.ROOT).replaceFirst("^www\\.", "");
        // emulator / demo hosts (10.0.2.2, localhost): the live-replay fake needs the same label as the live site
        if (h.matches("^(10\\.0\\.2\\.2|localhost|127\\.0\\.0\\.1)$") || h.matches("^\\d+(\\.\\d+){3}$")) return "memberprive";
        String[] p = h.split("\\.");
        return p.length >= 2 ? p[p.length - 2] : h;
    }

    private Object[] raw(String method, String url, JSONObject body, String token) throws SiteError { return raw(method, url, body, token, null); }

    private Object[] raw(String method, String url, JSONObject body, String token, JSONObject extraHeaders) throws SiteError {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setUseCaches(false);
            try { c.setRequestMethod(method); } // Android's HttpURLConnection (OkHttp) accepts PATCH
            catch (java.net.ProtocolException pe) {
                java.lang.reflect.Field f = HttpURLConnection.class.getDeclaredField("method"); f.setAccessible(true); f.set(c, method);
            }
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("X-Prive-App-API", String.valueOf(PriveSiteManifest.SUPPORTED_API));
            JSONObject a = auth();
            if (token != null) {
                String header = a.optString("header", "Authorization");
                String scheme = a.has("scheme") ? a.optString("scheme") : ("authorization".equalsIgnoreCase(header) ? "Bearer " : "");
                c.setRequestProperty(header, scheme + token);
            }
            if (!"GET".equals(method)) {
                JSONObject wh = a.optJSONObject("write_headers");
                if (wh != null) for (Iterator<String> it = wh.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, wh.optString(k)); }
            }
            JSONObject hs = a.optJSONObject("headers");
            if (hs != null) for (Iterator<String> it = hs.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, hs.optString(k)); }
            if (extraHeaders != null) for (Iterator<String> it = extraHeaders.keys(); it.hasNext(); ) { String k = it.next(); c.setRequestProperty(k, extraHeaders.optString(k)); }
            if (body != null && !"GET".equals(method)) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            }
            int status = c.getResponseCode();
            JSONObject json = PriveNativeApi.readJson(status >= 400 ? c.getErrorStream() : c.getInputStream());
            PriveDebugLog.log("siteapp: " + method + " " + Uri.parse(url).getPath() + " " + status);
            return new Object[]{status, json};
        } catch (Exception e) {
            throw new SiteError(false, 0, null);
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
