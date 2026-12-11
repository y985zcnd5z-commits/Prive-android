/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Small entry points called from the Telegram chat list (DialogsActivity / DialogsAdapter, marked "// PRIVE").
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class PriveChatListHooks {
    private PriveChatListHooks() {}

    /** The main chat list (type 0) or a folder tab page (7/8) of the main screen, top level only. */
    private static boolean mainList(int dialogsType, int folderId) {
        return folderId == 0 && (dialogsType == 0 || dialogsType == 7 || dialogsType == 8);
    }

    // iPhone chip bar / dock scope (PriveFilterBar.swift, PriveDockTabs.swift)
    public static final int SCOPE_ALL = 0, SCOPE_CHANNELS = 1, SCOPE_BOTS = 2, SCOPE_UNREAD = 3, SCOPE_TELEGRAM = 4, SCOPE_WEBSITE = 5;
    private static volatile int scope = SCOPE_ALL;
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> scopeListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    public static int scope() { return scope; }
    public static void setScope(int s) {
        if (s == scope) return;
        scope = s;
        AndroidUtilities.runOnUIThread(() -> { for (Runnable r : scopeListeners) r.run(); });
    }
    public static void addScopeListener(Runnable r) { if (!scopeListeners.contains(r)) scopeListeners.add(r); }
    public static void removeScopeListener(Runnable r) { scopeListeners.remove(r); }

    /** Telegram rows are hidden on the main list until Settings > Show Telegram chats is on (the dock's Channels still lists channels). */
    public static boolean mainListPublic(int dialogsType, int folderId) { return mainList(dialogsType, folderId); }

    public static boolean telegramHidden(int dialogsType, int folderId) {
        if (!mainList(dialogsType, folderId)) return false;
        if (scope == SCOPE_WEBSITE) return true;
        return !PriveTelegramVisibility.isShown() && scope != SCOPE_CHANNELS;
    }

    /** Website rows for the current scope (none for Telegram-only scopes). */
    public static java.util.List<PriveWebsiteChats.Chat> websiteRows() {
        int s = scope;
        if (s == SCOPE_CHANNELS || s == SCOPE_BOTS || s == SCOPE_TELEGRAM) return new java.util.ArrayList<>();
        java.util.List<PriveWebsiteChats.Chat> all = PriveWebsiteChats.visible();
        PriveChatFolders.Folder priveFolder = PriveChatFolders.selectedLocal(); // PRIVE t3070b: a Prive+ folder chip lists only its website chats
        if (priveFolder != null) {
            java.util.ArrayList<PriveWebsiteChats.Chat> in = new java.util.ArrayList<>();
            for (PriveWebsiteChats.Chat c : all) if (priveFolder.containsWebsite(c.id)) in.add(c);
            all = in;
        }
        if (s != SCOPE_UNREAD) return all;
        java.util.ArrayList<PriveWebsiteChats.Chat> out = new java.util.ArrayList<>();
        for (PriveWebsiteChats.Chat c : all) if (c.badgeUnread() > 0) out.add(c);
        return out;
    }

    /** Website chats go into "All" only (not other folders, not the archive), like Prive+ for iPhone. */
    public static boolean mergeWebsiteChats(int dialogsType, int folderId, long communityId, MessagesController.DialogFilter filter) {
        if (communityId != 0 || !mainList(dialogsType, folderId)) return false;
        return filter == null || filter.isDefault();
    }

    public static void openWebsiteChat(Context ctx, PriveWebsiteChats.Chat chat) {
        if (ctx == null || chat == null) return;
        PriveDebugLog.log("open website chat (" + (chat.bridged ? "bridged" : chat.role) + ")");
        PriveWebsiteChats.acknowledgeAI(chat); // t3130: opening the chat clears its "AI replied" chip on this phone
        PriveWebsiteConnectActivity.openChat(ctx, chat);
    }

    /** Empty state while Telegram chats are hidden and there is no website chat yet. Generic wording. */
    public static View createEmptyView(Context ctx, Object fragment) {
        final TextView[] tv = new TextView[2];
        final GradientDrawable[] gd = new GradientDrawable[1];
        LinearLayout box = new LinearLayout(ctx) { // colours follow the theme (day <-> night) every time it is drawn
            @Override protected void dispatchDraw(android.graphics.Canvas c) {
                if (tv[0] != null) tv[0].setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                if (tv[1] != null) tv[1].setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
                if (gd[0] != null) gd[0].setColor(PriveBrand.gold());
                super.dispatchDraw(c);
            }
        };
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(32), dp(56), dp(32), dp(24));
        box.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(ctx);
        title.setText("No website chats yet");
        title.setTypeface(AndroidUtilities.bold());
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setGravity(Gravity.CENTER);
        tv[0] = title;
        box.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        TextView sub = new TextView(ctx);
        sub.setText("Add a website to chat with it here. Your Telegram chats are hidden; you can show them in Settings.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        sub.setGravity(Gravity.CENTER);
        tv[1] = sub;
        box.addView(sub, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 10, 0, 0));

        TextView btn = new TextView(ctx);
        btn.setText("Add website");
        btn.setTypeface(AndroidUtilities.bold());
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        btn.setTextColor(PriveBrand.GOLD_TEXT);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(28), 0, dp(28), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(PriveBrand.gold());
        gd[0] = bg;
        btn.setBackground(bg);
        btn.setOnClickListener(v -> PriveWebsiteConnectActivity.open(ctx, "websites"));
        box.addView(btn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48, Gravity.CENTER_HORIZONTAL, 0, 22, 0, 0));
        // the wording follows the chip / dock scope (Unread, Channels, Websites)
        final Runnable update = () -> {
            int sc = scope;
            if (PriveChatFolders.selected() != null) { // PRIVE t3070b: an empty folder chip page
                title.setText("No chats in this folder");
                sub.setText("Long-press a chat and choose Add to folder.");
                btn.setVisibility(View.GONE);
                return;
            }
            boolean filtered = sc == SCOPE_UNREAD || sc == SCOPE_CHANNELS;
            title.setText(sc == SCOPE_UNREAD ? "No unread chats" : sc == SCOPE_CHANNELS ? "No channels yet" : "No website chats yet");
            sub.setText(sc == SCOPE_UNREAD ? "You're all caught up." : sc == SCOPE_CHANNELS ? "Channels you join show up here."
                    : PriveTelegramVisibility.isShown() ? "Add a website to chat with it here." : "Add a website to chat with it here. Your Telegram chats are hidden; you can show them in Settings.");
            btn.setVisibility(filtered ? View.GONE : View.VISIBLE);
        };
        update.run();
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { update.run(); addScopeListener(update); PriveChatFolders.addListener(update); }
            @Override public void onViewDetachedFromWindow(View v) { removeScopeListener(update); PriveChatFolders.removeListener(update); }
        });
        return box;
    }
}
