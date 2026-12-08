/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Website chats for the chat list: GET /api/wc/list on the Prive server (same endpoint as Prive+ for iPhone,
 * PriveWebsiteChats.swift, and the web app's wcChats.ts). Polls every 15 s while a chat list is on screen.
 * Read-only. Never logs tokens or message text.
 */
package org.telegram.prive;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class PriveWebsiteChats {
    private PriveWebsiteChats() {}

    public static final class Chat {
        public String id, title, role, siteId, siteName, siteDomain, siteIcon, avatarUrl, initials, lastText, kind;
        public long lastAtMs;
        public boolean lastMine, unreadMark, muted, archived, bridged;
        public int unread;
        public double pinned;

        /** The other side is a creator / advertiser / website team (pink); otherwise a fan (gold). */
        public boolean otherSideIsCreatorOrTeam() {
            if (bridged || "staff".equals(kind)) return true;
            return role == null || "visitor".equals(role);
        }

        public boolean isPinned() { return pinned > 0; }

        /** Unread this row adds to the Chats badge (muted / archived rows count 0, a manual mark counts 1). */
        public int badgeUnread() {
            if (muted || archived) return 0;
            if (unread > 0) return unread;
            return unreadMark ? 1 : 0;
        }

        public String displayTitle() {
            if (title != null && !title.isEmpty()) return title;
            return siteName != null && !siteName.isEmpty() ? siteName : "Website chat";
        }

        static Chat parse(JSONObject o) {
            String id = o.optString("id", "");
            if (id.isEmpty()) return null;
            Chat c = new Chat();
            c.id = id;
            c.title = o.optString("title", "");
            c.role = o.isNull("role") ? null : o.optString("role", null);
            c.siteId = o.isNull("siteId") ? null : o.optString("siteId", null);
            JSONObject s = o.optJSONObject("site");
            if (s != null) { c.siteName = s.optString("name", null); c.siteDomain = s.optString("domain", null); c.siteIcon = s.isNull("icon") ? null : s.optString("icon", null); }
            c.avatarUrl = o.isNull("avatarUrl") ? null : o.optString("avatarUrl", null);
            c.initials = o.isNull("initials") ? null : o.optString("initials", null);
            c.lastText = o.isNull("lastText") ? null : o.optString("lastText", null);
            c.lastAtMs = (long) o.optDouble("lastAt", 0);
            c.lastMine = o.optBoolean("lastMine", false);
            c.unread = (int) o.optDouble("unread", 0);
            c.unreadMark = o.optBoolean("unreadMark", false);
            Object p = o.opt("pinned");
            c.pinned = p instanceof Boolean ? (((Boolean) p) ? 1 : 0) : o.optDouble("pinned", 0);
            if (Double.isNaN(c.pinned)) c.pinned = 0;
            c.muted = o.optBoolean("muted", false);
            c.archived = o.optBoolean("archived", false);
            c.bridged = o.optBoolean("bridged", false) || id.startsWith("bc_");
            c.kind = o.isNull("kind") ? null : o.optString("kind", null);
            return c;
        }
    }

    private static volatile List<Chat> chats = Collections.emptyList();
    private static volatile boolean loaded;
    private static volatile boolean loading;
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Runnable poll = new Runnable() {
        @Override public void run() {
            refresh();
            if (!listeners.isEmpty()) AndroidUtilities.runOnUIThread(this, 15000);
        }
    };

    /** Rows for the main list: not archived, pinned first (by pin order), then newest first. */
    public static List<Chat> visible() {
        ArrayList<Chat> out = new ArrayList<>();
        for (Chat c : chats) if (!c.archived) out.add(c);
        Collections.sort(out, (a, b) -> {
            if (a.isPinned() != b.isPinned()) return a.isPinned() ? -1 : 1;
            if (a.isPinned()) return Double.compare(b.pinned, a.pinned);
            return Long.compare(b.lastAtMs, a.lastAtMs);
        });
        return out;
    }

    public static boolean isLoaded() { return loaded; }

    public static int unreadTotal() {
        int n = 0;
        for (Chat c : chats) n += c.badgeUnread();
        return n;
    }

    /** Start polling while the listener is registered (chat list on screen). */
    public static void addListener(Runnable r) {
        boolean first = listeners.isEmpty();
        if (!listeners.contains(r)) listeners.add(r);
        if (first) { AndroidUtilities.cancelRunOnUIThread(poll); AndroidUtilities.runOnUIThread(poll); }
    }

    public static void removeListener(Runnable r) {
        listeners.remove(r);
        if (listeners.isEmpty()) AndroidUtilities.cancelRunOnUIThread(poll);
    }

    public static void refresh() {
        if (loading) return;
        if (PriveServer.currentTelegramUser() == null) return;
        loading = true;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                JSONObject r = PriveServer.api("GET", "/api/wc/list", null);
                if (r != null && !r.has("error")) {
                    JSONArray a = r.optJSONArray("chats");
                    ArrayList<Chat> out = new ArrayList<>();
                    if (a != null) for (int i = 0; i < a.length(); i++) {
                        try { JSONObject o = a.optJSONObject(i); Chat c = o == null ? null : Chat.parse(o); if (c != null) out.add(c); } catch (Throwable ignore) {}
                    }
                    chats = out;
                    loaded = true;
                    PriveDebugLog.log("wc list: " + out.size() + " chats");
                } else {
                    PriveDebugLog.log("wc list: failed (" + (r == null ? "network/link" : r.optString("error")) + ")");
                }
            } catch (Throwable e) {
                FileLog.e(e);
            } finally {
                loading = false;
                AndroidUtilities.runOnUIThread(() -> { for (Runnable l : listeners) l.run(); });
            }
        });
    }

    /** Logged out / account switch: forget everything. */
    public static void clear() {
        chats = Collections.emptyList();
        loaded = false;
    }
}
