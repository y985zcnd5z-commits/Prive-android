/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3070: website chats in the user's Telegram folders (like Prive+ for iPhone, PriveTelegramFolderLinks in PriveChatFolders.swift).
 * Telegram folders can't hold website chats on Telegram's side, so the website chats a user adds to a folder are kept here,
 * on this device, per Telegram account ("<account user id>:<folder id>" -> website chat ids). The folder's tab then lists them
 * (DialogsAdapter) and counts their unread in its badge. Never logs chat titles or ids.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public final class PriveFolderLinks {
    private PriveFolderLinks() {}

    private static final String PREFS = "prive_folder_links";
    private static final String KEY = "links.v1";
    private static Map<String, LinkedHashSet<String>> links;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized Map<String, LinkedHashSet<String>> load() {
        if (links != null) return links;
        links = new HashMap<>();
        try {
            String raw = prefs().getString(KEY, null);
            if (raw != null) {
                JSONObject o = new JSONObject(raw);
                for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONArray a = o.optJSONArray(k);
                    LinkedHashSet<String> set = new LinkedHashSet<>();
                    if (a != null) for (int i = 0; i < a.length(); i++) set.add(a.optString(i));
                    if (!set.isEmpty()) links.put(k, set);
                }
            }
        } catch (Throwable ignore) {}
        return links;
    }

    private static synchronized void save() {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, LinkedHashSet<String>> e : load().entrySet()) {
                JSONArray a = new JSONArray();
                for (String id : e.getValue()) a.put(id);
                o.put(e.getKey(), a);
            }
            prefs().edit().putString(KEY, o.toString()).apply();
        } catch (Throwable ignore) {}
    }

    private static String key(int account, int folderId) {
        return UserConfig.getInstance(account).getClientUserId() + ":" + folderId;
    }

    public static synchronized boolean contains(int account, int folderId, String chatId) {
        LinkedHashSet<String> s = load().get(key(account, folderId));
        return s != null && s.contains(chatId);
    }

    public static synchronized void set(int account, int folderId, String chatId, boolean member) {
        String k = key(account, folderId);
        LinkedHashSet<String> s = load().get(k);
        if (member) {
            if (s == null) { s = new LinkedHashSet<>(); load().put(k, s); }
            if (!s.add(chatId)) return;
        } else {
            if (s == null || !s.remove(chatId)) return;
            if (s.isEmpty()) load().remove(k);
        }
        save();
        PriveFolderSync.changed(); // PRIVE t3070c: send to the account's other devices
        PriveDebugLog.log("folder links: " + (member ? "added" : "removed") + " a website chat");
    }

    /** PRIVE t3070c: this account's links as { "<Telegram folder id>": [website chat ids] } (the server shape). */
    public static synchronized Map<String, List<String>> accountView(int account) {
        String prefix = UserConfig.getInstance(account).getClientUserId() + ":";
        Map<String, List<String>> out = new java.util.TreeMap<>();
        for (Map.Entry<String, LinkedHashSet<String>> e : load().entrySet()) {
            if (e.getKey().startsWith(prefix) && !e.getValue().isEmpty()) out.put(e.getKey().substring(prefix.length()), new ArrayList<>(e.getValue()));
        }
        return out;
    }

    /** PRIVE t3070c: the merged copy from PriveFolderSync replaces this account's links (no upload back). */
    public static synchronized void replaceFromSync(int account, Map<String, List<String>> v) {
        String prefix = UserConfig.getInstance(account).getClientUserId() + ":";
        java.util.Iterator<String> it = load().keySet().iterator();
        while (it.hasNext()) if (it.next().startsWith(prefix)) it.remove();
        for (Map.Entry<String, List<String>> e : v.entrySet()) if (!e.getValue().isEmpty()) load().put(prefix + e.getKey(), new LinkedHashSet<>(e.getValue()));
        save();
        org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(org.telegram.messenger.NotificationCenter.dialogsNeedReload));
    }

    /** Website rows a Telegram folder page shows (current chip scope applies), or null = none. */
    public static List<PriveWebsiteChats.Chat> rowsFor(int account, int dialogsType, int folderId, long communityId, MessagesController.DialogFilter filter) {
        if (communityId != 0 || filter == null || filter.isDefault() || !PriveChatListHooks.mainListPublic(dialogsType, folderId)) return null;
        LinkedHashSet<String> ids;
        synchronized (PriveFolderLinks.class) {
            LinkedHashSet<String> s = load().get(key(account, filter.id));
            if (s == null || s.isEmpty()) return null;
            ids = new LinkedHashSet<>(s);
        }
        ArrayList<PriveWebsiteChats.Chat> out = new ArrayList<>();
        for (PriveWebsiteChats.Chat c : PriveChatListHooks.websiteRows()) if (ids.contains(c.id)) out.add(c);
        return out.isEmpty() ? null : out;
    }

    /** Unread website chats in a Telegram folder (added to the folder tab's badge). */
    public static int unreadFor(int account, MessagesController.DialogFilter filter) {
        if (filter == null || filter.isDefault()) return 0;
        LinkedHashSet<String> s;
        synchronized (PriveFolderLinks.class) {
            s = load().get(key(account, filter.id));
            if (s == null || s.isEmpty()) return 0;
            s = new LinkedHashSet<>(s);
        }
        int n = 0;
        for (PriveWebsiteChats.Chat c : PriveWebsiteChats.visible()) if (s.contains(c.id) && c.badgeUnread() > 0) n++;
        return n;
    }

    /** Long-press on a website chat row: "Add to folder" (the user's Telegram folders and the Prive+ folders, ticked when in, plus
     *  "New folder…") and, on a folder page holding the chat, "Remove from folder". PRIVE t3070b: Prive+ folders too (like iPhone). */
    public static void showMenu(BaseFragment fragment, PriveWebsiteChats.Chat chat, MessagesController.DialogFilter current, Runnable changed) {
        if (fragment == null || fragment.getParentActivity() == null || chat == null) return;
        final int account = fragment.getCurrentAccount();
        final ArrayList<MessagesController.DialogFilter> folders = new ArrayList<>();
        if (PriveTelegramVisibility.isShown()) {
            for (MessagesController.DialogFilter f : MessagesController.getInstance(account).getDialogFilters()) if (!f.isDefault()) folders.add(f);
        }
        final PriveChatFolders.Folder local = PriveChatFolders.selectedLocal();
        final boolean inCurrent = current != null && !current.isDefault() && contains(account, current.id, chat.id);
        final boolean inLocal = local != null && local.containsWebsite(chat.id);
        ArrayList<CharSequence> items = new ArrayList<>();
        items.add("Add to folder");
        if (inCurrent || inLocal) items.add("Remove from folder");
        AlertDialog.Builder b = new AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle(chat.displayTitle());
        b.setItems(items.toArray(new CharSequence[0]), (d, which) -> {
            if (which == 1) {
                if (inCurrent) set(account, current.id, chat.id, false);
                else PriveChatFolders.setWebsite(local.id, chat.id, false);
                if (changed != null) changed.run();
                return;
            }
            showFolders(fragment, account, chat, folders, changed);
        });
        fragment.showDialog(b.create());
    }

    private static void showFolders(BaseFragment fragment, int account, PriveWebsiteChats.Chat chat, ArrayList<MessagesController.DialogFilter> folders, Runnable changed) {
        if (fragment.getParentActivity() == null) return;
        final List<PriveChatFolders.Folder> locals = PriveChatFolders.list();
        final int nt = folders.size(), nl = locals.size();
        CharSequence[] names = new CharSequence[nt + nl + 1];
        for (int i = 0; i < nt; i++) {
            MessagesController.DialogFilter f = folders.get(i);
            names[i] = (contains(account, f.id, chat.id) ? "\u2713  " : "     ") + f.name;
        }
        for (int i = 0; i < nl; i++) names[nt + i] = (locals.get(i).containsWebsite(chat.id) ? "\u2713  " : "     ") + locals.get(i).name;
        names[nt + nl] = "     New folder\u2026";
        AlertDialog.Builder b = new AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle("Add to folder");
        b.setItems(names, (d, which) -> {
            if (which < nt) {
                MessagesController.DialogFilter f = folders.get(which);
                set(account, f.id, chat.id, !contains(account, f.id, chat.id));
            } else if (which < nt + nl) {
                PriveChatFolders.Folder f = locals.get(which - nt);
                PriveChatFolders.setWebsite(f.id, chat.id, !f.containsWebsite(chat.id));
            } else {
                PriveChatFolders.namePrompt(fragment, "New folder", null, "Create", n -> {
                    PriveChatFolders.Folder f = PriveChatFolders.create(n);
                    if (f != null) PriveChatFolders.setWebsite(f.id, chat.id, true);
                    if (changed != null) changed.run();
                });
                return;
            }
            if (changed != null) changed.run();
        });
        b.setNegativeButton("Cancel", null);
        fragment.showDialog(b.create());
    }
}
