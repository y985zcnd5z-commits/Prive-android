/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t2883u: wires the first-launch welcome flow (PriveWelcomeFlow) into the app, same as Prive+ for iPhone:
 *  - fresh install: shown once on the intro (start) screen, before Telegram sign-in
 *  - "Add your Telegram chats?" = the existing "Show Telegram chats" setting (hidden by default)
 *  - "Set a password?" = the existing Telegram passcode screen (PasscodeActivity), opened once signed in;
 *    the fingerprint switch sets the existing "Unlock with fingerprint" option (SharedConfig.useFingerprintLock)
 *  - Settings > "Show welcome again" (row 912)
 * Prefs file "prive": welcomeSeen, welcomeAgeConfirmedAt, welcomePasscodeRequest ("fp" | "nofp" while pending).
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.PasscodeActivity;

public final class PriveWelcomeHooks {
    private PriveWelcomeHooks() {}

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE);
    }

    public static boolean seen() { return prefs().getBoolean("welcomeSeen", false); }

    /** Fresh install only: an existing user (terms already accepted) never gets it by surprise after an update. */
    public static boolean shouldShowOnLaunch() { return !seen() && !PriveTermsGate.accepted(); }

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

    /** DialogsActivity.onResume (signed in): opens the password setup chosen in the welcome flow, once. */
    public static void onSignedIn(BaseFragment f) {
        if (f == null || PriveWelcomeFlow.isShowing()) return;
        String req = prefs().getString("welcomePasscodeRequest", null);
        if (req == null) return;
        prefs().edit().remove("welcomePasscodeRequest").apply();
        if (SharedConfig.passcodeHash != null && SharedConfig.passcodeHash.length() > 0) return; // already has a passcode
        SharedConfig.useFingerprintLock = "fp".equals(req);
        SharedConfig.saveConfig();
        AndroidUtilities.runOnUIThread(() -> f.presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE)), 600);
    }

    private static void show(Activity a, BaseFragment from) {
        PriveWelcomeFlow.show(a, PriveBrand.isDark(), new PriveWelcomeFlow.Callbacks() {
            @Override public boolean isSignedIn() { return UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated(); }
            @Override public void setTelegramShown(boolean shown) { PriveTelegramVisibility.setShown(shown); }
            @Override public void passcodeChoice(boolean wants, boolean fingerprint) {
                if (wants) prefs().edit().putString("welcomePasscodeRequest", fingerprint ? "fp" : "nofp").apply();
                else prefs().edit().remove("welcomePasscodeRequest").apply();
            }
            @Override public void ageConfirmed() { prefs().edit().putLong("welcomeAgeConfirmedAt", System.currentTimeMillis()).apply(); }
            @Override public void finished() {
                prefs().edit().putBoolean("welcomeSeen", true).apply();
                if (from != null && isSignedIn()) onSignedIn(from);
            }
        });
    }
}
