/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Basic day/night Prive+ accent (phase 1): Telegram blue accents become Prive gold
 * (day #A87508, night #F0C060) with dark #0A0B12 text on gold fills. Chat bubbles/pink roles: phase 2.
 */
package org.telegram.prive;

import android.util.SparseIntArray;

import org.telegram.ui.ActionBar.Theme;

public final class PriveTheme {
    private PriveTheme() {}

    public static volatile boolean enabled = true;
    private static SparseIntArray day, night;

    private static SparseIntArray build(boolean dark) {
        final int gold = dark ? PriveBrand.GOLD_NIGHT : PriveBrand.GOLD_DAY;
        final int goldPressed = dark ? 0xFFD9A944 : 0xFF8E6205;
        final int onGold = PriveBrand.GOLD_TEXT;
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
        return m;
    }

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
