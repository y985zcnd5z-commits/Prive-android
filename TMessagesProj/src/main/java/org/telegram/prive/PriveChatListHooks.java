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

    /** Telegram rows are hidden on the main list until Settings > Show Telegram chats is on. */
    public static boolean telegramHidden(int dialogsType, int folderId) {
        return mainList(dialogsType, folderId) && !PriveTelegramVisibility.isShown();
    }

    /** Website chats go into "All" only (not other folders, not the archive), like Prive+ for iPhone. */
    public static boolean mergeWebsiteChats(int dialogsType, int folderId, long communityId, MessagesController.DialogFilter filter) {
        if (communityId != 0 || !mainList(dialogsType, folderId)) return false;
        return filter == null || filter.isDefault();
    }

    public static void openWebsiteChat(Context ctx, PriveWebsiteChats.Chat chat) {
        if (ctx == null || chat == null) return;
        PriveDebugLog.log("open website chat (" + (chat.bridged ? "bridged" : chat.role) + ")");
        PriveWebsiteConnectActivity.openChat(ctx, chat);
    }

    /** Empty state while Telegram chats are hidden and there is no website chat yet. Generic wording. */
    public static View createEmptyView(Context ctx, Object fragment) {
        LinearLayout box = new LinearLayout(ctx);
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
        box.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        TextView sub = new TextView(ctx);
        sub.setText("Add a website to chat with it here. Your Telegram chats are hidden; you can show them in Settings.");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        sub.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        sub.setGravity(Gravity.CENTER);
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
        btn.setBackground(bg);
        btn.setOnClickListener(v -> PriveWebsiteConnectActivity.open(ctx, "websites"));
        box.addView(btn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48, Gravity.CENTER_HORIZONTAL, 0, 22, 0, 0));
        return box;
    }
}
