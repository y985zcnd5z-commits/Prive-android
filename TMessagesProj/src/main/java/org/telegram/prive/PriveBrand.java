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
    public static final int FAN_DARK = 0xFF1A140C;
    public static final int GOLD_NIGHT = 0xFFF0C060;
    public static final int GOLD_DAY = 0xFFA87508;
    /** Text on gold / pink fills. */
    public static final int GOLD_TEXT = 0xFF0A0B12;

    public static boolean isDark() {
        try { return Theme.isCurrentThemeDark(); } catch (Throwable t) { return true; }
    }

    /** Gold for the current theme (day #A87508, night #F0C060). */
    public static int gold() { return isDark() ? GOLD_NIGHT : GOLD_DAY; }

    /** Accent for a website chat: pink when the other side is a creator/advertiser/team, gold when it is a fan. */
    public static int accent(boolean otherSideIsCreatorOrTeam) { return otherSideIsCreatorOrTeam ? PINK : gold(); }
}
