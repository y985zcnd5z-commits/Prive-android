/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Brand colours shared with Prive+ for iPhone (PriveBrand.swift).
 */
package org.telegram.prive;

import org.telegram.ui.ActionBar.Theme;

public final class PriveBrand {
    private PriveBrand() {}

    /** Creators, advertisers and website team. */
    public static final int PINK = 0xFFFF5CAA;
    /** Fans: dark bubble with gold names. */
    public static final int FAN_DARK = 0xFF110C0D;
    public static final int GOLD_NIGHT = 0xFFFF7A8A;
    public static final int GOLD_DAY = 0xFFC4193A;
    /** Text on gold / pink fills. */
    public static final int GOLD_TEXT = 0xFF110C0D;

    public static boolean isDark() {
        try { return Theme.isCurrentThemeDark(); } catch (Throwable t) { return true; }
    }

    /** Gold for the current theme (day #C4193A, night #FF7A8A). */
    public static int gold() { return isDark() ? GOLD_NIGHT : GOLD_DAY; }

    /** Accent for a website chat: pink when the other side is a creator/advertiser/team, gold when it is a fan. */
    public static int accent(boolean otherSideIsCreatorOrTeam) { return otherSideIsCreatorOrTeam ? PINK : gold(); }
}
