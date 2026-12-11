/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t2883u / t3000u / t3004u: wires the 12-step first-launch welcome flow (PriveWelcomeFlow) into the app, same as Prive+ for iPhone.
 * Every choice writes the real setting:
 *  - language        = Telegram's language pack (LocaleController.applyLanguage), the whole app switches at once
 *  - Telegram chats  = the existing "Show Telegram chats" setting
 *  - password        = the existing Telegram passcode screen (PasscodeActivity), opened once signed in; fingerprint switch =
 *                      SharedConfig.useFingerprintLock
 *  - panic triggers  = prefs "prive": panicHeader / panicShake / panicFlip / panicTile (read by the panic feature; Settings row 913)
 *  - discreet        = prefs "prive": discreetNotifications — NotificationsController hides names + text ("New message") (Settings row 914)
 *  - look            = Telegram day / night theme (needSetDayNightTheme, auto-night off) + PriveConfig.theme
 *  - website account = PriveWebsiteConnectActivity "websites" (now if signed in, else right after sign-in)
 *  - permissions     = system prompts for notifications (Android 13+) and contacts
 *  - Settings > "Show welcome again" (row 912)
 */
package org.telegram.prive;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import android.view.ViewGroup;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckBoxCell;
import org.telegram.ui.PasscodeActivity;

public final class PriveWelcomeHooks {
    private PriveWelcomeHooks() {}

    public static final int PERMISSION_REQUEST = 9131;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE);
    }

    public static boolean seen() { return prefs().getBoolean("welcomeSeen", false); }

    /** Fresh install only: an existing user (terms already accepted) never gets it by surprise after an update. */
    public static boolean shouldShowOnLaunch() { return !seen() && (!PriveTermsGate.accepted() || prefs().contains("welcomeAgeConfirmedAt")); } // a flow left half-way shows again

    // ---- settings read by the app
    private static volatile Boolean discreetCache;

    /** Discreet notifications: names and message text hidden in previews ("Prive+ / New message"). */
    public static boolean discreet() {
        Boolean c = discreetCache;
        if (c == null) { c = prefs().getBoolean("discreetNotifications", false); discreetCache = c; }
        return c || PriveHideMode.isHidden(); // PRIVE t3029u: hidden behind the calculator -> "New message" only
    }

    public static void setDiscreet(boolean on) {
        discreetCache = on;
        prefs().edit().putBoolean("discreetNotifications", on).apply();
    }

    public static boolean panicHeader() { return prefs().getBoolean("panicHeader", true); }
    public static boolean panicShake() { return prefs().getBoolean("panicShake", true); }
    public static boolean panicFlip() { return prefs().getBoolean("panicFlip", false); }
    public static boolean panicTile() { return prefs().getBoolean("panicTile", false); }

    public static void setPanicTriggers(boolean header, boolean shake, boolean flip, boolean tile) {
        prefs().edit().putBoolean("panicHeader", header).putBoolean("panicShake", shake).putBoolean("panicFlip", flip).putBoolean("panicTile", tile).apply();
    }

    /** Current app language as an offered welcome-flow code. */
    public static String lang() {
        try {
            LocaleController.LocaleInfo info = LocaleController.getInstance().getCurrentLocaleInfo();
            if (info != null) {
                String n = PriveWelcomeStrings.normalize(info.shortName);
                if (n != null) return n;
            }
        } catch (Throwable ignore) {}
        return "en";
    }

    public static String str(int key) { return PriveWelcomeStrings.get(key, lang()); }

    // ---- entry points

    /** IntroActivity.onResume (signed out). */
    public static void onIntroResume(Activity a) {
        if (a == null || !shouldShowOnLaunch() || PriveWelcomeFlow.isShowing()) return;
        AndroidUtilities.runOnUIThread(() -> show(a, null), 400);
    }

    /** Settings > "Show welcome again". */
    public static void showAgain(BaseFragment f) {
        if (f == null || f.getParentActivity() == null) return;
        prefs().edit().putBoolean("welcomeSeen", false).apply();
        show(f.getParentActivity(), f);
    }

    /** DialogsActivity.onResume (signed in): opens the password setup / website connect chosen in the welcome flow, once. */
    public static void onSignedIn(BaseFragment f) {
        if (f == null || PriveWelcomeFlow.isShowing()) return;
        if (prefs().getBoolean("welcomeConnectRequest", false) && f.getParentActivity() != null) {
            prefs().edit().remove("welcomeConnectRequest").apply();
            Activity act = f.getParentActivity();
            AndroidUtilities.runOnUIThread(() -> PriveWebsiteConnectActivity.open(act, "websites"), 900);
            return; // the passcode (if any) opens on the next resume
        }
        String req = prefs().getString("welcomePasscodeRequest", null);
        if (req == null) return;
        prefs().edit().remove("welcomePasscodeRequest").apply();
        if (SharedConfig.passcodeHash != null && SharedConfig.passcodeHash.length() > 0) return; // already has a passcode
        SharedConfig.useFingerprintLock = "fp".equals(req);
        SharedConfig.saveConfig();
        AndroidUtilities.runOnUIThread(() -> f.presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE)), 600);
    }

    /** Settings row 913: panic triggers (multi-choice). */
    public static void editPanicTriggers(BaseFragment f, Runnable refresh) {
        Activity a = f == null ? null : f.getParentActivity();
        if (a == null) return;
        // triggers286: "Quick Settings tile" removed (Mark CHANGE OF PLAN 08:3x); shake + flip stay
        final String[] items = {str(PriveWelcomeStrings.TR_HEADER), str(PriveWelcomeStrings.TR_SHAKE), str(PriveWelcomeStrings.TR_FLIP)};
        final boolean[] on = {panicHeader(), panicShake(), panicFlip()};
        // triggers286: Telegram's own dialog, so it follows the in-app theme (dark in Night/Ruby, light in Day), not the standard light system dialog
        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setTitle(str(PriveWelcomeStrings.SET_PANIC));
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextCheckBoxCell cell = new TextCheckBoxCell(a, true, false);
            cell.setTextAndCheck(items[i], on[i], false);
            cell.setBackground(Theme.getSelectorDrawable(false));
            cell.setOnClickListener(v -> { on[idx] = !on[idx]; ((TextCheckBoxCell) v).setChecked(on[idx]); });
            list.addView(cell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));
        }
        b.setView(list);
        b.setPositiveButton(LocaleController.getString(org.telegram.messenger.R.string.OK), (d, w) -> {
            setPanicTriggers(on[0], on[1], on[2], false);
            PriveHideMode.refreshEyes(); // PRIVE t3029u: the eye button follows the trigger choice
            if (refresh != null) refresh.run();
        });
        b.setNegativeButton(LocaleController.getString(org.telegram.messenger.R.string.Cancel), null);
        f.showDialog(b.create());
    }

    /** Settings row 914: discreet notifications on / off. */
    public static void toggleDiscreet(Runnable refresh) {
        setDiscreet(!discreet());
        if (refresh != null) refresh.run();
    }

    public static String panicSummary() {
        StringBuilder sb = new StringBuilder();
        if (panicHeader()) sb.append(str(PriveWelcomeStrings.TR_HEADER));
        if (panicShake()) { if (sb.length() > 0) sb.append(" \u00b7 "); sb.append(str(PriveWelcomeStrings.TR_SHAKE)); }
        if (panicFlip()) { if (sb.length() > 0) sb.append(" \u00b7 "); sb.append(str(PriveWelcomeStrings.TR_FLIP)); }
        return sb.length() == 0 ? "\u2014" : sb.toString();
    }

    // ---- language / theme helpers

    private static void applyLanguage(Activity a, String code, Runnable done) {
        int account = UserConfig.selectedAccount;
        LocaleController lc = LocaleController.getInstance();
        LocaleController.LocaleInfo info = lc.getLanguageFromDict(code);
        if (info == null) {
            for (String[] l : PriveWelcomeStrings.LANGUAGES) {
                if (!l[0].equals(code)) continue;
                info = new LocaleController.LocaleInfo();
                info.name = l[1];
                info.nameEnglish = l[2];
                info.shortName = code.replace('-', '_');
                info.pluralLangCode = info.shortName;
                info.baseLangCode = "";
                info.pathToFile = "remote";
                info.isRtl = "1".equals(l[3]);
            }
        }
        LocaleController.LocaleInfo cur = lc.getCurrentLocaleInfo();
        if (info == null || info == cur) { done.run(); return; }
        PriveDebugLog.log("welcome: language " + code);
        final boolean[] fired = {false};
        Runnable once = () -> { if (!fired[0]) { fired[0] = true; done.run(); } };
        try {
            lc.applyLanguage(info, true, false, false, true, account, () -> AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                once.run();
            }));
        } catch (Throwable t) {
            once.run();
        }
        AndroidUtilities.runOnUIThread(once, 6000); // offline: the flow still moves on (in the chosen language)
    }

    /** t290: the native Home header's sun/moon button. */
    public static void setAppTheme(boolean dark) { applyTheme(dark); }

    private static void applyTheme(boolean dark) {
        PriveConfig.setTheme(dark ? "noir" : "light");
        try {
            if (Theme.isCurrentThemeDark() == dark) return;
            SharedPreferences tp = ApplicationLoader.applicationContext.getSharedPreferences("themeconfig", Context.MODE_PRIVATE);
            String day = tp.getString("lastDayTheme", "Blue");
            if (Theme.getTheme(day) == null || Theme.getTheme(day).isDark()) day = "Blue";
            String night = tp.getString("lastDarkTheme", "Dark Blue");
            if (Theme.getTheme(night) == null || !Theme.getTheme(night).isDark()) night = "Dark Blue";
            Theme.ThemeInfo t = Theme.getTheme(dark ? night : day);
            Theme.selectedAutoNightType = Theme.AUTO_NIGHT_TYPE_NONE;
            Theme.saveAutoNightThemeConfig();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.needSetDayNightTheme, t, false, null, -1);
        } catch (Throwable ignore) {}
    }

    private static void requestPermissions(Activity a, Runnable done) {
        java.util.ArrayList<String> want = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            want.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 23 && a.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            want.add(Manifest.permission.READ_CONTACTS);
        }
        if (want.isEmpty() || Build.VERSION.SDK_INT < 23) { if (done != null) done.run(); return; }
        try { a.requestPermissions(want.toArray(new String[0]), PERMISSION_REQUEST); } catch (Exception ignore) {}
        // the flow moves on at once; the system sheet sits on top of it
        if (done != null) AndroidUtilities.runOnUIThread(done, 300);
    }

    private static void show(Activity a, BaseFragment from) {
        PriveWelcomeFlow.show(a, PriveBrand.isDark(), new PriveWelcomeFlow.Callbacks() {
            @Override public boolean isSignedIn() { return UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated(); }
            @Override public String currentLanguage() { return lang(); }
            @Override public void applyLanguage(String code, Runnable done) { PriveWelcomeHooks.applyLanguage(a, code, done); }
            @Override public void ageConfirmed() { // the 18+ step also accepts the Terms, so the old 18+ sheet does not ask again
                prefs().edit().putLong("welcomeAgeConfirmedAt", System.currentTimeMillis()).putString("PriveTermsAcceptedVersion", PriveTermsGate.CURRENT_VERSION).apply();
            }
            @Override public void setTelegramShown(boolean shown) { PriveTelegramVisibility.setShown(shown); }
            @Override public void passcodeChoice(boolean wants, boolean fingerprint) {
                if (wants) prefs().edit().putString("welcomePasscodeRequest", fingerprint ? "fp" : "nofp").apply();
                else prefs().edit().remove("welcomePasscodeRequest").apply();
            }
            @Override public void panicTriggers(boolean header, boolean shake, boolean flip, boolean tile) { setPanicTriggers(header, shake, flip, tile); }
            @Override public void discreetNotifications(boolean on) { setDiscreet(on); }
            @Override public void theme(boolean dark) { applyTheme(dark); }
            @Override public void connectWebsite(boolean wants) {
                if (wants) prefs().edit().putBoolean("welcomeConnectRequest", true).apply();
                else prefs().edit().remove("welcomeConnectRequest").apply();
            }
            @Override public void permissions(boolean ask, Runnable done) {
                if (ask) requestPermissions(a, done);
                else if (done != null) done.run();
            }
            @Override public void finished() {
                prefs().edit().putBoolean("welcomeSeen", true).apply();
                PriveDebugLog.log("welcome: finished");
                if (from != null && isSignedIn()) onSignedIn(from);
            }
        });
    }
}
