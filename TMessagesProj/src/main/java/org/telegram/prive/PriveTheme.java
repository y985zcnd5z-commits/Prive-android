/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Basic day/night Prive+ accent (phase 1): Telegram blue accents become Prive gold
 * (day #C4193A, night #FF7A8A) with dark #110C0D text on gold fills. Chat bubbles/pink roles: phase 2.
 */
package org.telegram.prive;

import android.util.SparseIntArray;

import org.telegram.ui.ActionBar.Theme;

public final class PriveTheme {
    private PriveTheme() {}

    public static volatile boolean enabled = true;
    private static SparseIntArray day, night;

    /** Ruby tokens (single source). t2953u: the dock (chats + website-page bar) reads these, no hex of its own. */
    public static final int MUTED_NIGHT = 0xFFB0A0A3, MUTED_DAY = 0xFF5D4F52;
    public static int gold(boolean dark) { return dark ? PriveBrand.GOLD_NIGHT : PriveBrand.GOLD_DAY; }
    public static int onGold(boolean dark) { return dark ? PriveBrand.GOLD_TEXT : android.graphics.Color.WHITE; }
    public static int cMuted(boolean dark) { return dark ? MUTED_NIGHT : MUTED_DAY; }

    private static SparseIntArray build(boolean dark) {
        final int gold = gold(dark);
        final int goldPressed = dark ? 0xFFE8606F : 0xFFA3122F;
        final int onGold = dark ? PriveBrand.GOLD_TEXT : 0xFFFFFFFF; // t2990u-ruby: white on the day ruby #C4193A
        SparseIntArray m = new SparseIntArray();
        int[] fills = {Theme.key_featuredStickers_addButton, Theme.key_featuredStickers_addButton2, Theme.key_chats_actionBackground,
                Theme.key_switchTrackChecked, Theme.key_checkbox, Theme.key_radioBackgroundChecked, Theme.key_dialogTopBackground,
                Theme.key_chats_unreadCounter, Theme.key_dialogFloatingButton, Theme.key_dialogRoundCheckBox,
                Theme.key_chats_tabUnreadActiveBackground, Theme.key_dialogCheckboxSquareBackground, Theme.key_checkboxSquareBackground,
                Theme.key_progressCircle, Theme.key_actionBarTabLine, Theme.key_windowBackgroundWhiteInputFieldActivated,
                Theme.key_dialogInputFieldActivated};
        for (int k : fills) m.put(k, gold);
        int[] texts = {Theme.key_windowBackgroundWhiteBlueText, Theme.key_windowBackgroundWhiteBlueText2, Theme.key_windowBackgroundWhiteBlueText3,
                Theme.key_windowBackgroundWhiteBlueText4, Theme.key_windowBackgroundWhiteBlueText5, Theme.key_windowBackgroundWhiteBlueText6,
                Theme.key_windowBackgroundWhiteBlueText7, Theme.key_windowBackgroundWhiteBlueHeader, Theme.key_windowBackgroundWhiteLinkText,
                Theme.key_windowBackgroundWhiteValueText, Theme.key_dialogTextBlue, Theme.key_dialogTextBlue2, Theme.key_dialogButton,
                Theme.key_actionBarTabActiveText, Theme.key_windowBackgroundWhiteBlueButton, Theme.key_windowBackgroundWhiteBlueIcon,
                Theme.key_chats_menuItemCheck};
        for (int k : texts) m.put(k, gold);
        m.put(Theme.key_featuredStickers_addButtonPressed, goldPressed);
        m.put(Theme.key_chats_actionPressedBackground, goldPressed);
        m.put(Theme.key_dialogFloatingButtonPressed, goldPressed);
        m.put(Theme.key_dialogLinkSelection, (gold & 0x00FFFFFF) | 0x33000000);
        int[] onGoldKeys = {Theme.key_featuredStickers_buttonText, Theme.key_chats_actionIcon, Theme.key_checkboxCheck,
                Theme.key_dialogRoundCheckBoxCheck, Theme.key_chats_unreadCounterText};
        for (int k : onGoldKeys) m.put(k, onGold);
        // iPhone Prive+ palette (PrivePalette.swift): noir night / warm day backgrounds, text, secondary text, borders
        final int bg = dark ? 0xFF110C0D : 0xFFF8F4F4;
        final int bg2 = dark ? 0xFF1C1416 : 0xFFFFFFFF;
        final int section = dark ? 0xFF0B0708 : 0xFFEFE8E9;
        final int text = dark ? 0xFFF8F2F3 : 0xFF110C0D;
        final int secondary = dark ? 0x8CF8F2F3 : 0x8C110C0D;
        final int border = dark ? 0x38FF7A8A : 0xFFEBDFE1;
        int[] bgs = {Theme.key_windowBackgroundWhite, Theme.key_actionBarDefault, Theme.key_chats_pinnedOverlay};
        for (int k : bgs) m.put(k, bg);
        m.put(Theme.key_windowBackgroundGray, section);
        int[] cards = {Theme.key_dialogBackground, Theme.key_actionBarDefaultSubmenuBackground};
        for (int k : cards) m.put(k, bg2);
        int[] textKeys = {Theme.key_windowBackgroundWhiteBlackText, Theme.key_chats_name, Theme.key_actionBarDefaultTitle, Theme.key_actionBarDefaultIcon, Theme.key_telegram_color_dialogsLogo};
        for (int k : textKeys) m.put(k, text);
        int[] secKeys = {Theme.key_windowBackgroundWhiteGrayText, Theme.key_windowBackgroundWhiteGrayText2, Theme.key_chats_message, Theme.key_chats_date,
                Theme.key_chats_message_threeLines};
        for (int k : secKeys) m.put(k, secondary);
        m.put(Theme.key_divider, border);
        // Chat screen: MemberPrive Android 3.0.1 "gold chat" style (ANDROID-GOLD-CHAT-STYLE.md, Theme.kt/Screens.kt 9f7bb6a)
        final int cSurface = dark ? 0xFF1C1416 : 0xFFFFFFFF;
        final int cSurface2 = dark ? 0xFF2A1F22 : 0xFFF1E6E8;
        final int cText = dark ? 0xFFF8F2F3 : 0xFF1C1315;
        final int cMuted = cMuted(dark);
        final int cGold = dark ? 0xFFF06C7E : 0xFFC4193A;
        final int cOnGold = dark ? 0xFF1C0A0E : 0xFFFFFFFF;
        final int mine = dark ? 0xFFF06C7E : 0xFFF6CDD5;
        final int onMine = 0xFF1C0A0E;
        final int theirs = dark ? 0xFF2A1F22 : 0xFFFFFFFF;
        final int cDivider = dark ? 0x1FFF7A8A : 0x1F1C1315;
        m.put(Theme.key_chat_wallpaper, dark ? 0xFF0D090A : 0xFFF8F4F4);
        m.put(Theme.key_chat_outBubble, mine);
        m.put(Theme.key_chat_outBubbleGradient1, 0); // solid gold, no accent gradient
        m.put(Theme.key_chat_outBubbleGradient2, 0);
        m.put(Theme.key_chat_outBubbleGradient3, 0);
        m.put(Theme.key_chat_outBubbleSelected, dark ? 0xFFD85A6C : 0xFFEDB6C1);
        m.put(Theme.key_chat_inBubble, theirs);
        m.put(Theme.key_chat_inBubbleSelected, dark ? 0xFF352629 : 0xFFF4ECEE);
        m.put(Theme.key_chat_outBubbleShadow, dark ? 0x00000000 : cDivider);
        m.put(Theme.key_chat_inBubbleShadow, dark ? 0x00000000 : cDivider);
        m.put(Theme.key_chat_messageTextOut, onMine);
        m.put(Theme.key_chat_messageTextIn, cText);
        m.put(Theme.key_chat_outTimeText, (onMine & 0x00FFFFFF) | 0x99000000);
        m.put(Theme.key_chat_outTimeSelectedText, (onMine & 0x00FFFFFF) | 0x99000000);
        m.put(Theme.key_chat_inTimeText, (cText & 0x00FFFFFF) | 0x99000000);
        m.put(Theme.key_chat_inTimeSelectedText, (cText & 0x00FFFFFF) | 0x99000000);
        m.put(Theme.key_chat_outSentCheck, (onMine & 0x00FFFFFF) | 0x99000000);
        m.put(Theme.key_chat_outSentCheckRead, onMine);
        m.put(Theme.key_chat_messageLinkOut, onMine);
        m.put(Theme.key_chat_outReplyLine, onMine);
        m.put(Theme.key_chat_outReplyNameText, onMine);
        m.put(Theme.key_chat_outReplyMessageText, onMine);
        m.put(Theme.key_chat_inReplyLine, cGold);
        m.put(Theme.key_chat_messagePanelBackground, cSurface);
        m.put(Theme.key_chat_messagePanelText, cText);
        m.put(Theme.key_chat_messagePanelHint, cMuted);
        m.put(Theme.key_chat_messagePanelIcons, cGold);
        m.put(Theme.key_chat_messagePanelSend, cGold);
        m.put(Theme.key_chat_messagePanelCursor, cGold);
        m.put(Theme.key_chat_messagePanelVoiceBackground, cGold);
        m.put(Theme.key_chat_recordedVoiceBackground, cGold);
        m.put(Theme.key_chat_serviceBackground, cSurface2);
        m.put(Theme.key_chat_serviceText, cMuted);
        m.put(Theme.key_chat_emojiPanelBackground, cSurface);
        return m;
    }

    private static android.graphics.drawable.ColorDrawable wallDay, wallNight;

    /** Plain gold-chat background (#0D090A night / #F8F4F4 day) for every chat, or null when the Prive theme is off. */
    public static android.graphics.drawable.Drawable chatWallpaper(boolean dark) {
        if (!enabled) return null;
        if (dark) { if (wallNight == null) wallNight = new android.graphics.drawable.ColorDrawable(0xFF0D090A); return wallNight; }
        if (wallDay == null) wallDay = new android.graphics.drawable.ColorDrawable(0xFFF8F4F4);
        return wallDay;
    }

    /** PRIVE t3021u: Ruby chat-preview colours for the Day / Night theme tiles (same values as the chat palette above). */
    public static int previewChatBackground(boolean dark) { return dark ? 0xFF0D090A : 0xFFF8F4F4; }
    public static int previewIncomingBubble(boolean dark) { return dark ? 0xFF2A1F22 : 0xFFFFFFFF; }
    public static int previewOutgoingBubble(boolean dark) { return dark ? 0xFFF06C7E : 0xFFF6CDD5; }

    /** The Prive colour for {@code key} (as an unsigned 32-bit value), or -1 when not overridden. Thread-safe. */
    public static long override(int key, boolean dark) {
        if (!enabled) return -1;
        SparseIntArray m = dark ? night : day;
        if (m == null) {
            m = build(dark);
            if (dark) night = m; else day = m;
        }
        int i = m.indexOfKey(key);
        if (i < 0) return -1;
        return m.valueAt(i) & 0xFFFFFFFFL;
    }
}
