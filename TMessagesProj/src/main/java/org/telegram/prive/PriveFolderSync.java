/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3070c: folders follow the Prive account across its devices (same as Prive+ for iPhone, PriveChatFolders.swift t3070c).
 *  - Prive+ folders: GET/POST /api/folders  ({synced, at, folders:[{id,name,tg,wc}]}; tg = Telegram peer ids in the iPhone encoding).
 *  - Website chats in Telegram folders: GET/POST /api/sync/settings, key "tgFolderLinks" = { "<Telegram folder id>": [website chat ids] }.
 * Both are merged 3-way against the last copy this device and the server agreed on ("base"), so an add or a removal made on either
 * device survives; with no base yet (first sync on this device) the merge is a union, which uploads the links already on this phone.
 * Runs on launch / resume, after a local change (debounced) and every 30 s while the chat list is open. Never logs names or ids.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

public final class PriveFolderSync {
    private PriveFolderSync() {}

    private static final String PREFS = "prive_folder_sync";
    private static final long PERIOD_MS = 30000, DEBOUNCE_MS = 800;
    private static volatile boolean running, again, active;
    private static final Runnable tick = () -> { sync(); scheduleTick(); };
    private static final Runnable debounced = PriveFolderSync::sync;

    private static SharedPreferences prefs() { return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static String device() {
        String d = prefs().getString("device", null);
        if (d == null) { d = "android-" + UUID.randomUUID().toString().substring(0, 18); prefs().edit().putString("device", d).apply(); }
        return d;
    }

    /** Chat list visible: sync now and every 30 s. */
    public static void resume() {
        active = true;
        AndroidUtilities.cancelRunOnUIThread(tick);
        sync();
        scheduleTick();
    }

    public static void pause() {
        active = false;
        AndroidUtilities.cancelRunOnUIThread(tick);
    }

    private static void scheduleTick() {
        AndroidUtilities.cancelRunOnUIThread(tick);
        if (active) AndroidUtilities.runOnUIThread(tick, PERIOD_MS);
    }

    /** A folder or link changed on this device. */
    public static void changed() {
        AndroidUtilities.cancelRunOnUIThread(debounced);
        AndroidUtilities.runOnUIThread(debounced, DEBOUNCE_MS);
    }

    public static void sync() {
        synchronized (PriveFolderSync.class) {
            if (running) { again = true; return; }
            running = true;
        }
        final int account = UserConfig.selectedAccount;
        final long uid = UserConfig.getInstance(account).getClientUserId();
        if (uid == 0) { done(); return; }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                syncFolders(account, uid);
                syncLinks(account, uid);
            } catch (Throwable t) {
                PriveDebugLog.log("folder sync: failed " + t.getClass().getSimpleName());
            }
            done();
        });
    }

    private static void done() {
        boolean more;
        synchronized (PriveFolderSync.class) { running = false; more = again; again = false; }
        if (more) changed();
    }

    // ---- 3-way merge (same rule as iPhone) ----

    static List<String> mergeIds(List<String> base, List<String> local, List<String> remote) {
        Set<String> b = new HashSet<>(base), l = new HashSet<>(local), r = new HashSet<>(remote);
        LinkedHashSet<String> all = new LinkedHashSet<>(remote);
        all.addAll(local);
        ArrayList<String> out = new ArrayList<>();
        for (String x : all) {
            boolean inL = l.contains(x), inR = r.contains(x), inB = b.contains(x);
            if ((inL && inR) || (inL && !inB) || (inR && !inB)) out.add(x);
        }
        return out;
    }

    private static List<String> strings(JSONArray a) {
        ArrayList<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) { String s = a.optString(i, null); if (s != null && !s.isEmpty()) out.add(s); }
        return out;
    }

    private static Map<String, JSONObject> byId(JSONArray a) {
        Map<String, JSONObject> m = new HashMap<>();
        if (a != null) for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && !o.optString("id").isEmpty()) m.put(o.optString("id"), o); }
        return m;
    }

    private static List<String> order(JSONArray a, Set<String> keep) {
        ArrayList<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && keep.contains(o.optString("id"))) out.add(o.optString("id")); }
        return out;
    }

    static JSONArray mergeFolders(JSONArray base, JSONArray local, JSONArray remote) throws Exception {
        List<String> ids = mergeIds(order(base, all(base)), order(local, all(local)), order(remote, all(remote)));
        Set<String> keep = new HashSet<>(ids);
        Map<String, JSONObject> b = byId(base), l = byId(local), r = byId(remote);
        List<String> bO = order(base, keep), lO = order(local, keep), rO = order(remote, keep);
        Set<String> common = new HashSet<>(bO); common.retainAll(lO); common.retainAll(rO);
        List<String> bRel = filter(bO, common), lRel = filter(lO, common), rRel = filter(rO, common);
        List<String> ord = new ArrayList<>((!lRel.equals(bRel) && rRel.equals(bRel)) ? lO : rO); // a reorder on this device wins over an unchanged server order
        for (String id : ids) if (!ord.contains(id)) ord.add(id);
        JSONArray out = new JSONArray();
        for (String id : ord) {
            JSONObject bf = b.get(id), lf = l.get(id), rf = r.get(id);
            String name = rf != null ? rf.optString("name") : lf != null ? lf.optString("name") : "Folder";
            if (lf != null && bf != null && !lf.optString("name").equals(bf.optString("name"))) name = lf.optString("name");
            else if (rf == null && lf != null) name = lf.optString("name");
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("tg", new JSONArray(mergeIds(strings(bf == null ? null : bf.optJSONArray("tg")), strings(lf == null ? null : lf.optJSONArray("tg")), strings(rf == null ? null : rf.optJSONArray("tg")))));
            o.put("wc", new JSONArray(mergeIds(strings(bf == null ? null : bf.optJSONArray("wc")), strings(lf == null ? null : lf.optJSONArray("wc")), strings(rf == null ? null : rf.optJSONArray("wc")))));
            out.put(o);
        }
        return out;
    }

    private static Set<String> all(JSONArray a) { return byId(a).keySet(); }

    private static List<String> filter(List<String> l, Set<String> keep) {
        ArrayList<String> out = new ArrayList<>();
        for (String s : l) if (keep.contains(s)) out.add(s);
        return out;
    }

    /** Same folders (ids, order, names, and members as sets). */
    static boolean sameFolders(JSONArray a, JSONArray b) {
        if (a.length() != b.length()) return false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i), y = b.optJSONObject(i);
            if (x == null || y == null || !x.optString("id").equals(y.optString("id")) || !x.optString("name").equals(y.optString("name"))) return false;
            if (!new HashSet<>(strings(x.optJSONArray("tg"))).equals(new HashSet<>(strings(y.optJSONArray("tg"))))) return false;
            if (!new HashSet<>(strings(x.optJSONArray("wc"))).equals(new HashSet<>(strings(y.optJSONArray("wc"))))) return false;
        }
        return true;
    }

    private static boolean ok(JSONObject r) { return r != null && !r.has("error") && r.optBoolean("synced", false); }

    // ---- Prive+ folders ----

    private static void syncFolders(int account, long uid) throws Exception {
        JSONObject r = PriveServer.api("GET", "/api/folders", null);
        if (!ok(r) || UserConfig.selectedAccount != account) return; // no folder store on this server: folders stay on this device
        JSONArray remote = r.optJSONArray("folders");
        if (remote == null) remote = new JSONArray();
        String baseKey = "folders.base." + uid;
        String rawBase = prefs().getString(baseKey, null);
        JSONArray base = rawBase == null ? new JSONArray() : new JSONArray(rawBase);
        JSONArray local = PriveChatFolders.snapshot();
        JSONArray merged = mergeFolders(base, local, remote);
        if (!sameFolders(merged, local)) PriveChatFolders.replaceFromSync(merged);
        if (!sameFolders(merged, remote)) {
            JSONObject body = new JSONObject();
            body.put("folders", merged);
            body.put("device", device());
            JSONObject p = PriveServer.api("POST", "/api/folders", body);
            if (!ok(p)) return; // next sync tries again (base unchanged)
            PriveDebugLog.log("folder sync: sent Prive+ folders");
        }
        prefs().edit().putString(baseKey, merged.toString()).apply();
    }

    // ---- website chats in Telegram folders ----

    private static Map<String, List<String>> linksOf(JSONObject o) {
        Map<String, List<String>> m = new TreeMap<>();
        if (o != null) for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            List<String> ids = strings(o.optJSONArray(k));
            if (!ids.isEmpty()) m.put(k, ids);
        }
        return m;
    }

    private static boolean sameLinks(Map<String, List<String>> a, Map<String, List<String>> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (Map.Entry<String, List<String>> e : a.entrySet()) if (!new HashSet<>(e.getValue()).equals(new HashSet<>(b.get(e.getKey())))) return false;
        return true;
    }

    private static JSONObject json(Map<String, List<String>> m) throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, List<String>> e : m.entrySet()) o.put(e.getKey(), new JSONArray(e.getValue()));
        return o;
    }

    private static void syncLinks(int account, long uid) throws Exception {
        JSONObject r = PriveServer.api("GET", "/api/sync/settings", null);
        if (!ok(r) || UserConfig.selectedAccount != account) return;
        JSONObject s = r.optJSONObject("settings");
        JSONObject e = s == null ? null : s.optJSONObject("tgFolderLinks");
        Map<String, List<String>> remote = linksOf(e == null ? null : e.optJSONObject("v"));
        long remoteAt = e == null ? 0 : e.optLong("at", 0);
        String baseKey = "links.base." + uid;
        String rawBase = prefs().getString(baseKey, null);
        Map<String, List<String>> base = rawBase == null ? new TreeMap<>() : linksOf(new JSONObject(rawBase));
        Map<String, List<String>> local = PriveFolderLinks.accountView(account);
        Set<String> keys = new HashSet<>(base.keySet()); keys.addAll(local.keySet()); keys.addAll(remote.keySet());
        Map<String, List<String>> merged = new TreeMap<>();
        for (String k : keys) {
            List<String> ids = mergeIds(orEmpty(base.get(k)), orEmpty(local.get(k)), orEmpty(remote.get(k)));
            if (!ids.isEmpty()) merged.put(k, ids);
        }
        if (!sameLinks(merged, local)) PriveFolderLinks.replaceFromSync(account, merged);
        if (!sameLinks(merged, remote)) {
            JSONObject c = new JSONObject();
            c.put("v", json(merged));
            c.put("at", Math.max(System.currentTimeMillis(), remoteAt + 1));
            JSONObject changes = new JSONObject();
            changes.put("tgFolderLinks", c);
            JSONObject body = new JSONObject();
            body.put("device", device());
            body.put("changes", changes);
            JSONObject p = PriveServer.api("POST", "/api/sync/settings", body);
            JSONArray applied = p == null ? null : p.optJSONArray("applied");
            boolean took = false;
            if (applied != null) for (int i = 0; i < applied.length(); i++) if ("tgFolderLinks".equals(applied.optString(i))) took = true;
            if (!ok(p)) return; // offline / refused: the next sync tries again
            if (!took) { synchronized (PriveFolderSync.class) { again = true; } return; } // the server kept a newer copy: merge again
            PriveDebugLog.log("folder sync: sent folder links");
        }
        prefs().edit().putString(baseKey, json(merged).toString()).apply();
    }

    private static List<String> orEmpty(List<String> l) { return l == null ? new ArrayList<>() : l; }
}
