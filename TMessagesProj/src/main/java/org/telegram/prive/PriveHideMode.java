/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3029u: "Hide with calculator" (same feature as Prive+ for iPhone, PriveHideMode.swift).
 *  - The eye button on the chats list (and Settings > Hide with calculator > Hide now) hides the app behind a working calculator.
 *  - The PIN (4-6 digits) is chosen the first time; stored as a salted PBKDF2 hash, encrypted with an Android Keystore AES-GCM key
 *    (the PriveSiteClient pattern), in private prefs. Never plain text, never logged.
 *  - Unlock: as soon as the digits typed in a row end with the PIN (no "="; "=" is a normal key).
 *  - Forgot PIN: long-press C -> fingerprint / face unlock when enabled -> unlocked + offer a new PIN. Without biometrics: reinstall.
 *  - While hidden: the cover is on every activity (launch, return from background, recents snapshot), back sends the app to the background,
 *    notifications show "New message" only (PriveWelcomeHooks.discreet()).
 * Generic names only.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.lang.ref.WeakReference;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

public final class PriveHideMode {
    private PriveHideMode() {}

    static final String COVER_TAG = "Prive.Hide.Cover";
    private static final String KEY_ALIAS = "prive.hidemode";
    private static final int ITERATIONS = 20000;
    private static volatile Boolean hiddenCache;
    private static boolean installed;
    private static final ArrayList<WeakReference<View>> eyes = new ArrayList<>();

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive_hide", Context.MODE_PRIVATE);
    }

    static String str(int key) { return PriveHideStrings.get(key, PriveWelcomeHooks.lang()); }

    // ---- state

    /** Settings > Hide with calculator (on by default; the PIN is chosen on first use). */
    public static boolean isEnabled() { return prefs().getBoolean("enabled", true); }

    public static boolean isHidden() {
        Boolean c = hiddenCache;
        if (c == null) { c = prefs().getBoolean("hidden", false); hiddenCache = c; }
        return c;
    }

    private static void setHidden(boolean on) {
        hiddenCache = on;
        prefs().edit().putBoolean("hidden", on).commit();
    }

    public static boolean hasPin() { return prefs().getString("pin", null) != null; }

    public static boolean biometricsEnabled() { return hasPin() && prefs().getBoolean("bio", false); }

    static void setBiometrics(boolean on) { prefs().edit().putBoolean("bio", on).apply(); }

    /** The eye button on the chats list: hiding on + the "eye button" trigger chosen (welcome flow / Settings > Panic triggers). */
    public static boolean showsEyeButton() { return isEnabled() && PriveWelcomeHooks.panicHeader(); }

    // ---- lifecycle

    /** ApplicationLoader.onCreate: the cover goes on every activity while hidden. */
    public static void install(Application app) {
        if (installed || app == null) return;
        installed = true;
        // Android backup can restore these prefs on a new install while the Keystore key is gone:
        // never stay hidden behind a PIN that can no longer be checked (would lock the user out for good).
        if (hasPin() && record() == null) {
            prefs().edit().remove("pin").putBoolean("hidden", false).putBoolean("bio", false).commit();
            hiddenCache = false;
        } else if (isHidden() && !hasPin()) {
            setHidden(false);
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) { if (isHidden()) attachCover(a); }
            @Override public void onActivityResumed(Activity a) { if (isHidden()) attachCover(a); else detachCover(a); PriveHideMotion.resumed(a); } // t3029u shake+flip
            @Override public void onActivityPaused(Activity a) { PriveHideMotion.paused(a); } // t3029u shake+flip
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) { covers.remove(a); }
        });
    }

    private static final java.util.WeakHashMap<Activity, PriveHideCalculator> covers = new java.util.WeakHashMap<>();

    // ---- actions

    /** The eye button / "Hide now": first use asks for a PIN, then hides. */
    public static void hideRequested(Activity a) {
        if (a == null || !isEnabled()) return;
        if (hasPin()) { hide(a); return; }
        PriveHideUi.pinSetup(a, str(PriveHideStrings.CHOOSE), ok -> {
            if (ok) { PriveDebugLog.log("hidemode: pin set"); hide(a); }
        });
    }

    static void hide(Activity a) {
        setHidden(true);
        PriveDebugLog.log("hidemode: hidden");
        try { if (a.getCurrentFocus() != null) AndroidUtilities.hideKeyboard(a.getCurrentFocus()); } catch (Throwable ignore) {}
        attachCover(a);
        refreshEyes();
    }

    static void unlock(Activity a, boolean offerNewPin) {
        setHidden(false);
        PriveDebugLog.log("hidemode: unlocked");
        for (Activity x : new ArrayList<>(covers.keySet())) detachCover(x);
        refreshEyes();
        if (offerNewPin && a != null) AndroidUtilities.runOnUIThread(() -> PriveHideUi.offerNewPin(a), 350);
    }

    // ---- cover

    private static void attachCover(Activity a) {
        if (a == null || a.isFinishing()) return;
        Window w = a.getWindow();
        if (w == null) return;
        ViewGroup decor = (ViewGroup) w.getDecorView();
        PriveHideCalculator existing = covers.get(a);
        if (existing != null && existing.root.getParent() == decor) {
            existing.root.bringToFront();
            existing.root.requestFocus();
            return;
        }
        PriveHideCalculator calc = new PriveHideCalculator(a);
        decor.addView(calc.root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        calc.root.bringToFront();
        calc.root.requestFocus();
        calc.onAttached(w);
        covers.put(a, calc);
        if (Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback cb = () -> a.moveTaskToBack(true);
            calc.backCallback = cb;
            a.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
        }
        calc.root.setOnKeyListener((v, code, ev) -> {
            if (code == KeyEvent.KEYCODE_BACK) { if (ev.getAction() == KeyEvent.ACTION_UP) a.moveTaskToBack(true); return true; }
            return false;
        });
    }

    private static void detachCover(Activity a) {
        PriveHideCalculator calc = covers.remove(a);
        if (calc == null) return;
        if (Build.VERSION.SDK_INT >= 33 && calc.backCallback instanceof android.window.OnBackInvokedCallback) {
            try { a.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) calc.backCallback); } catch (Throwable ignore) {}
        }
        calc.onDetached(a.getWindow());
        if (calc.root.getParent() instanceof ViewGroup) ((ViewGroup) calc.root.getParent()).removeView(calc.root);
    }

    // ---- eye buttons (chats list header)

    static void registerEye(View v) {
        synchronized (eyes) { eyes.add(new WeakReference<>(v)); }
    }

    public static void refreshEyes() {
        PriveHideMotion.refresh(); // t3029u shake+flip: listen only while a trigger can fire
        AndroidUtilities.runOnUIThread(() -> {
            synchronized (eyes) {
                for (int i = eyes.size() - 1; i >= 0; i--) {
                    View v = eyes.get(i).get();
                    if (v == null) { eyes.remove(i); continue; }
                    v.requestLayout();
                    v.invalidate();
                    if (v instanceof PriveHeader.EyePill) ((PriveHeader.EyePill) v).refresh();
                }
            }
        });
    }

    // ---- PIN store

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    private static byte[] derive(String pin, byte[] salt, int iterations, String alg) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, iterations, 256);
        try { return SecretKeyFactory.getInstance(alg).generateSecret(spec).getEncoded(); } finally { spec.clearPassword(); }
    }

    private static String pbkdf2Alg() {
        try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256"); return "PBKDF2WithHmacSHA256"; } catch (Exception e) { return "PBKDF2WithHmacSHA1"; }
    }

    static boolean isValidNewPin(String pin) { return pin != null && pin.matches("[0-9]{4,6}"); }

    /** Record = alg|iterations|length|salt|hash (base64 parts), encrypted with the Keystore key. */
    static boolean setPin(String pin) {
        PriveHideMotion.refresh(); // t3029u shake+flip: a PIN now exists
        if (!isValidNewPin(pin)) return false;
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            String alg = pbkdf2Alg();
            byte[] hash = derive(pin, salt, ITERATIONS, alg);
            String rec = alg + "|" + ITERATIONS + "|" + pin.length() + "|" + Base64.encodeToString(salt, Base64.NO_WRAP) + "|" + Base64.encodeToString(hash, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV(), ct = c.doFinal(rec.getBytes("UTF-8"));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            prefs().edit().putString("pin", Base64.encodeToString(all, Base64.NO_WRAP)).commit();
            recordCache = null;
            return true;
        } catch (Exception e) {
            PriveDebugLog.log("hidemode: pin store failed " + e.getClass().getSimpleName());
            return false;
        }
    }

    private static String[] recordCache;

    private static String[] record() {
        if (recordCache != null) return recordCache;
        String enc = prefs().getString("pin", null);
        if (enc == null) return null;
        try {
            byte[] all = Base64.decode(enc, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            String rec = new String(c.doFinal(all, 12, all.length - 12), "UTF-8");
            String[] p = rec.split("\\|");
            if (p.length != 5) return null;
            recordCache = p;
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    static void clearPin() {
        recordCache = null;
        prefs().edit().remove("pin").putBoolean("bio", false).commit();
    }

    static int pinLength() {
        String[] r = record();
        if (r == null) return 0;
        try { return Integer.parseInt(r[2]); } catch (Exception e) { return 0; }
    }

    static boolean verify(String pin) {
        String[] r = record();
        if (r == null || pin == null) return false;
        try {
            if (pin.length() != Integer.parseInt(r[2])) return false;
            byte[] h = derive(pin, Base64.decode(r[3], Base64.NO_WRAP), Integer.parseInt(r[1]), r[0]);
            return java.security.MessageDigest.isEqual(h, Base64.decode(r[4], Base64.NO_WRAP));
        } catch (Exception e) {
            return false;
        }
    }

    /** The calculator: true when the digits typed in a row end with the PIN. */
    static boolean digitsEndWithPin(String digits) {
        int len = pinLength();
        if (len == 0 || digits.length() < len) return false;
        return verify(digits.substring(digits.length() - len));
    }

    // ---- biometrics (fingerprint or face unlock)

    static boolean biometricsAvailable(Context c) {
        try { return BiometricManager.from(c).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS; } catch (Throwable t) { return false; }
    }

    interface Result { void done(boolean ok); }

    static void authenticate(Activity a, Result r) {
        if (!(a instanceof FragmentActivity) || !biometricsAvailable(a)) { r.done(false); return; }
        try {
            BiometricPrompt p = new BiometricPrompt((FragmentActivity) a, ContextCompat.getMainExecutor(a), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) { r.done(true); }
                @Override public void onAuthenticationError(int code, CharSequence msg) { r.done(false); }
            });
            p.authenticate(new BiometricPrompt.PromptInfo.Builder()
                    .setTitle(str(PriveHideStrings.UNLOCK_REASON))
                    .setNegativeButtonText(str(PriveHideStrings.CANCEL))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    .build());
        } catch (Throwable t) {
            r.done(false);
        }
    }

    // ---- settings actions

    static void setEnabled(Activity a, boolean on, Result r) {
        if (on) { prefs().edit().putBoolean("enabled", true).apply(); refreshEyes(); r.done(true); return; }
        Runnable off = () -> {
            clearPin();
            setHidden(false);
            prefs().edit().putBoolean("enabled", false).apply();
            PriveDebugLog.log("hidemode: turned off");
            refreshEyes();
        };
        if (!hasPin()) { off.run(); r.done(true); return; }
        PriveHideUi.pinVerify(a, ok -> { if (ok) off.run(); r.done(ok); });
    }
}
