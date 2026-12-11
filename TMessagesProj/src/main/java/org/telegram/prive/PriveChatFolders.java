/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3070b: folder chips of the chat list, like Prive+ for iPhone (PriveChatFolders.swift / PriveChatFolderUI.swift).
 *  - Prive+ folders: our own folders (NOT Telegram folders). Each holds Telegram chats (dialog ids) and website chats
 *    (website chat ids). Kept on this device, per Telegram account. Nothing here touches the user's Telegram folders.
 *  - The selected folder chip: none (the fixed All / Unread / Channels / Telegram / Website chips), a Telegram folder
 *    ("tg:<filter id>", Telegram's own folder page) or a Prive+ folder (its id).
 * PRIVE t3070c: folders follow the Prive account to its other devices (PriveFolderSync). Telegram chats are kept as peer ids in the
 *    iPhone encoding (Postbox PeerId.toInt64, as strings), so the same folder means the same chats on iPhone and Android.
 * Never logs chat titles, folder names or ids.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

public final class PriveChatFolders {
    private PriveChatFolders() {}

    public static final int MAX_FOLDERS = 50, MAX_NAME = 40;

    public static final class Folder {
        public String id, name;
        public final ArrayList<String> tg = new ArrayList<>(); // PRIVE t3070c: peer ids, iPhone encoding (see peerKey)
        public final ArrayList<String> wc = new ArrayList<>();

        public boolean containsTelegram(long dialogId) { String k = peerKey(UserConfig.selectedAccount, dialogId); return k != null && tg.contains(k); }

        /** The Telegram chats as Android dialog ids (secret chats skipped). */
        public ArrayList<Long> dialogIds() {
            ArrayList<Long> out = new ArrayList<>();
            for (String p : tg) { Long d = dialogId(p); if (d != null) out.add(d); }
            return out;
        }
        public boolean containsWebsite(String chatId) { return chatId != null && wc.contains(chatId); }
    }

    private static final String PREFS = "prive_chat_folders";
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static ArrayList<Folder> folders;
    private static String loadedKey;
    private static volatile String selected; // null | "tg:<id>" | Prive+ folder id

    public static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
    public static void removeListener(Runnable r) { listeners.remove(r); }
    private static void changed() { AndroidUtilities.runOnUIThread(() -> { for (Runnable r : listeners) r.run(); }); }

    private static SharedPreferences prefs() { return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private static String accountKey() { return "folders.v1." + UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId(); }

    private static synchronized ArrayList<Folder> load() {
        String key = accountKey();
        if (folders != null && key.equals(loadedKey)) return folders;
        loadedKey = key;
        folders = new ArrayList<>();
        try {
            String raw = prefs().getString(key, null);
            if (raw != null) {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null || o.optString("id", "").isEmpty()) continue;
                    Folder f = new Folder();
                    f.id = o.optString("id");
                    f.name = o.optString("name", "Folder");
                    JSONArray t = o.optJSONArray("tg");
                    if (t != null) for (int j = 0; j < t.length(); j++) { String p = t.optString(j, ""); if (!p.isEmpty() && !f.tg.contains(p)) f.tg.add(p); }
                    JSONArray w = o.optJSONArray("wc");
                    if (w != null) for (int j = 0; j < w.length(); j++) f.wc.add(w.optString(j));
                    folders.add(f);
                }
            }
        } catch (Throwable ignore) {}
        if (selected != null && !selected.startsWith("tg:") && find(selected) == null) selected = null;
        return folders;
    }

    private static synchronized void save() {
        saveLocal();
        PriveFolderSync.changed(); // PRIVE t3070c: send to the account's other devices
    }

    private static synchronized void saveLocal() {
        try {
            prefs().edit().putString(accountKey(), snapshot().toString()).apply();
        } catch (Throwable ignore) {}
        changed();
    }

    /** PRIVE t3070c: this account's folders in the server shape [{id,name,tg,wc}] (same as iPhone). */
    public static synchronized JSONArray snapshot() {
        JSONArray a = new JSONArray();
        try {
            for (Folder f : load()) {
                JSONObject o = new JSONObject();
                o.put("id", f.id);
                o.put("name", f.name);
                o.put("tg", new JSONArray(f.tg));
                o.put("wc", new JSONArray(f.wc));
                a.put(o);
            }
        } catch (Throwable ignore) {}
        return a;
    }

    /** PRIVE t3070c: the merged copy from PriveFolderSync replaces this account's folders (no upload back). */
    public static synchronized void replaceFromSync(JSONArray a) {
        ArrayList<Folder> l = load();
        l.clear();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || o.optString("id", "").isEmpty()) continue;
            Folder f = new Folder();
            f.id = o.optString("id");
            f.name = cleanName(o.optString("name", "Folder"));
            if (f.name.isEmpty()) f.name = "Folder";
            JSONArray t = o.optJSONArray("tg");
            if (t != null) for (int j = 0; j < t.length(); j++) { String p = t.optString(j, ""); if (!p.isEmpty() && !f.tg.contains(p)) f.tg.add(p); }
            JSONArray w = o.optJSONArray("wc");
            if (w != null) for (int j = 0; j < w.length(); j++) { String c = w.optString(j, ""); if (!c.isEmpty() && !f.wc.contains(c)) f.wc.add(c); }
            l.add(f);
        }
        if (selected != null && !selected.startsWith("tg:") && find(selected) == null) selected = null;
        saveLocal();
    }

    // ---- PRIVE t3070c: Telegram peer ids in the iPhone encoding (Postbox PeerId.toInt64) ----
    // bits: id high bits (29) | namespace (3) | id low bits (32); namespaces 0 user, 1 basic group, 2 channel/supergroup, 3 secret chat.

    public static String peerKey(int account, long dialogId) {
        long id; long ns;
        if (org.telegram.messenger.DialogObject.isEncryptedDialog(dialogId)) return null; // secret chats are per device
        if (dialogId > 0) { id = dialogId; ns = 0; }
        else {
            id = -dialogId;
            org.telegram.tgnet.TLRPC.Chat chat = org.telegram.messenger.MessagesController.getInstance(account).getChat(id);
            ns = chat != null && !org.telegram.messenger.ChatObject.isChannel(chat) ? 1 : 2;
        }
        long v = ((id >>> 32) << 35) | (ns << 32) | (id & 0xffffffffL);
        return String.valueOf(v);
    }

    public static Long dialogId(String peer) {
        try {
            long v = Long.parseLong(peer);
            long ns = (v >>> 32) & 7, id = (((v >>> 35) & 0xffffffffL) << 32) | (v & 0xffffffffL);
            if (ns == 0) return id;
            if (ns == 1 || ns == 2) return -id;
            return null;
        } catch (NumberFormatException e) { return null; }
    }

    // ---- reading ----

    public static synchronized List<Folder> list() { return new ArrayList<>(load()); }

    private static synchronized Folder find(String id) {
        if (id == null || folders == null) return null;
        for (Folder f : folders) if (f.id.equals(id)) return f;
        return null;
    }

    public static synchronized Folder folder(String id) { load(); return find(id); }

    /** The selected chip: null = the fixed chips; "tg:<id>" = a Telegram folder; else a Prive+ folder id. */
    public static String selected() { return selected; }

    public static Integer selectedTelegramId() {
        String s = selected;
        if (s == null || !s.startsWith("tg:")) return null;
        try { return Integer.parseInt(s.substring(3)); } catch (NumberFormatException e) { return null; }
    }

    /** The selected Prive+ folder (null while a fixed chip or a Telegram folder is selected). */
    public static Folder selectedLocal() {
        String s = selected;
        if (s == null || s.startsWith("tg:")) return null;
        return folder(s);
    }

    // ---- selecting ----

    public static void select(String id) {
        if (id != null && !id.startsWith("tg:") && folder(id) == null) id = null;
        if (id == null ? selected == null : id.equals(selected)) return;
        selected = id;
        PriveChatListHooks.setScope(PriveChatListHooks.SCOPE_ALL); // a folder chip replaces the fixed chips' filter
        changed();
    }

    public static void clearSelection() { select(null); }

    // ---- changing ----

    public static String cleanName(String name) {
        if (name == null) return "";
        String flat = name.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() > MAX_NAME ? flat.substring(0, MAX_NAME) : flat;
    }

    public static synchronized Folder create(String name) {
        String clean = cleanName(name);
        if (clean.isEmpty() || load().size() >= MAX_FOLDERS) return null;
        Folder f = new Folder();
        f.id = "f" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        f.name = clean;
        load().add(f);
        save();
        PriveDebugLog.log("prive folders: created a folder");
        return f;
    }

    public static synchronized void rename(String id, String name) {
        String clean = cleanName(name);
        Folder f = folder(id);
        if (f == null || clean.isEmpty()) return;
        f.name = clean;
        save();
    }

    public static synchronized void delete(String id) {
        Folder f = folder(id);
        if (f == null) return;
        load().remove(f);
        if (id.equals(selected)) { selected = null; }
        save();
        PriveDebugLog.log("prive folders: deleted a folder");
    }

    public static synchronized void move(String id, int by) {
        ArrayList<Folder> l = load();
        Folder f = find(id);
        if (f == null) return;
        int i = l.indexOf(f), j = i + by;
        if (j < 0 || j >= l.size()) return;
        l.remove(i); l.add(j, f);
        save();
    }

    public static synchronized void setTelegram(String id, long dialogId, boolean member) {
        Folder f = folder(id);
        if (f == null) return;
        String k = peerKey(UserConfig.selectedAccount, dialogId);
        if (k == null || member == f.tg.contains(k)) return;
        if (member) f.tg.add(k); else f.tg.remove(k);
        save();
    }

    public static synchronized void setWebsite(String id, String chatId, boolean member) {
        Folder f = folder(id);
        if (f == null || chatId == null) return;
        if (member == f.wc.contains(chatId)) return;
        if (member) f.wc.add(chatId); else f.wc.remove(chatId);
        save();
    }

    // ---- small UI helpers (dialogs) ----

    public interface NameCallback { void onName(String name); }

    /** "New folder" / "Rename folder" prompt. */
    public static void namePrompt(BaseFragment fragment, String title, String initial, String action, NameCallback done) {
        if (fragment == null || fragment.getParentActivity() == null) return;
        Context ctx = fragment.getParentActivity();
        EditTextBoldCursor field = new EditTextBoldCursor(ctx);
        field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        field.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText));
        field.setHint("Folder name");
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_NAME)});
        field.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        field.setLineColors(Theme.getColor(Theme.key_windowBackgroundWhiteInputField), Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated), Theme.getColor(Theme.key_text_RedRegular));
        field.setContentDescription("Folder name");
        if (initial != null) { field.setText(initial); field.setSelection(field.length()); }
        FrameLayout box = new FrameLayout(ctx);
        box.addView(field, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, 0, 24, 6, 24, 0));
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(title);
        b.setView(box);
        b.setPositiveButton(action, (d, w) -> {
            String n = cleanName(field.getText().toString());
            if (!n.isEmpty() && done != null) done.onName(n);
        });
        b.setNegativeButton("Cancel", null);
        AlertDialog dialog = b.create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> { field.requestFocus(); AndroidUtilities.showKeyboard(field); }, 150));
        fragment.showDialog(dialog);
    }

    /** Long-press on a Prive+ folder chip: Rename / Move left / Move right / Delete folder. */
    public static void showFolderMenu(BaseFragment fragment, String id) {
        Folder f = folder(id);
        if (f == null || fragment == null || fragment.getParentActivity() == null) return;
        List<Folder> all = list();
        int index = -1;
        for (int i = 0; i < all.size(); i++) if (all.get(i).id.equals(id)) index = i;
        final ArrayList<CharSequence> items = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        items.add("Rename"); acts.add(() -> namePrompt(fragment, "Rename folder", f.name, "Save", n -> rename(id, n)));
        if (index > 0) { items.add("Move left"); acts.add(() -> move(id, -1)); }
        if (index >= 0 && index < all.size() - 1) { items.add("Move right"); acts.add(() -> move(id, 1)); }
        items.add("Delete folder"); acts.add(() -> {
            AlertDialog.Builder c = new AlertDialog.Builder(fragment.getParentActivity());
            c.setTitle("Delete folder?");
            c.setMessage("\u201C" + f.name + "\u201D will be deleted. The chats in it stay in your chat list.");
            c.setNegativeButton("Cancel", null);
            c.setPositiveButton("Delete", (d, w) -> delete(id));
            AlertDialog dlg = c.create();
            fragment.showDialog(dlg);
            android.view.View btn = dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            if (btn instanceof android.widget.TextView) ((android.widget.TextView) btn).setTextColor(Theme.getColor(Theme.key_text_RedBold));
        });
        AlertDialog.Builder b = new AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle(f.name);
        b.setItems(items.toArray(new CharSequence[0]), (d, which) -> acts.get(which).run());
        fragment.showDialog(b.create());
    }

    /** Selected Telegram chats (selection mode) -> "Add to Prive+ folder": the Prive+ folders, ticked when all are in, plus "New folder…". */
    public static void showAddTelegramChats(BaseFragment fragment, ArrayList<Long> dialogIds, Runnable done) {
        if (fragment == null || fragment.getParentActivity() == null || dialogIds == null || dialogIds.isEmpty()) return;
        final ArrayList<Long> ids = new ArrayList<>(dialogIds);
        final List<Folder> all = list();
        CharSequence[] names = new CharSequence[all.size() + 1];
        for (int i = 0; i < all.size(); i++) {
            boolean in = true;
            for (Long d : ids) if (!all.get(i).containsTelegram(d)) { in = false; break; }
            names[i] = (in ? "\u2713  " : "     ") + all.get(i).name;
        }
        names[all.size()] = "     New folder\u2026";
        AlertDialog.Builder b = new AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle("Add to Prive+ folder");
        b.setItems(names, (d, which) -> {
            if (which == all.size()) {
                namePrompt(fragment, "New folder", null, "Create", n -> {
                    Folder f = create(n);
                    if (f != null) for (Long id : ids) setTelegram(f.id, id, true);
                    if (done != null) done.run();
                });
                return;
            }
            Folder f = all.get(which);
            boolean in = true;
            for (Long id : ids) if (!f.containsTelegram(id)) { in = false; break; }
            for (Long id : ids) setTelegram(f.id, id, !in);
            if (done != null) done.run();
        });
        b.setNegativeButton("Cancel", null);
        fragment.showDialog(b.create());
    }
}
