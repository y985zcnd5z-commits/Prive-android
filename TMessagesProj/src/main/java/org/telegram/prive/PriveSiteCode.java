/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3007u: the fan's optional "website code" for a connected website (generic: any website, no site name in code).
 * Stored per website host in SharedPreferences "prive_sitecode". The code itself is never stored: a random 16-byte salt and
 * HMAC-SHA256 (a non-exportable Android Keystore key) over PBKDF2-HMAC-SHA256 (20 000 rounds) of the digits. If the Keystore key
 * cannot be created the PBKDF2 hash alone is kept. Failed tries are persisted. Nothing here logs a code, a hash or a salt.
 */
package org.telegram.prive;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import org.telegram.messenger.ApplicationLoader;

import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class PriveSiteCode {
    private PriveSiteCode() {}

    public static final int MIN = 4, MAX = 6, MAX_TRIES = 5;
    /** Lock again after the app was in the background this long (ms). Debug override: setLockAfterMs. */
    public static volatile long lockAfterMs = 60_000L;
    private static final String PREFS = "prive_sitecode";
    private static final String KS_ALIAS = "prive_sitecode_hmac";
    private static final Object LOCK = new Object();

    private static SharedPreferences sp() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** "example.com" style key: lower case host without www.; null when the address has no host. */
    public static String key(String urlOrHost) {
        if (urlOrHost == null || urlOrHost.isEmpty()) return null;
        String h = urlOrHost;
        if (h.contains("/") || h.contains(":")) { try { h = Uri.parse(h).getHost(); } catch (Throwable e) { h = null; } }
        if (h == null || h.isEmpty()) return null;
        h = h.toLowerCase(Locale.ROOT);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    // ---------------------------------------------------------------- state

    /** The fan answered the first-visit question (yes or no). */
    public static boolean isAsked(String k) { return sp().contains(k + ".state"); }
    public static boolean isEnabled(String k) { return "on".equals(sp().getString(k + ".state", "")) && sp().getString(k + ".hash", "").length() > 0; }
    public static int codeLength(String k) { return sp().getInt(k + ".len", MAX); }
    public static boolean biometricOn(String k) { return isEnabled(k) && sp().getBoolean(k + ".bio", false); }
    public static int failedTries(String k) { return sp().getInt(k + ".fails", 0); }

    public static void decline(String k) {
        synchronized (LOCK) { sp().edit().putString(k + ".state", "off").remove(k + ".hash").remove(k + ".salt").remove(k + ".len").putBoolean(k + ".bio", false).putInt(k + ".fails", 0).apply(); }
    }

    /** Turn the lock off (the fan stays "asked"). */
    public static void disable(String k) { decline(k); }

    /** Forgot code: everything about this website's code is removed (the fan is asked again after signing in again). */
    public static void forget(String k) {
        synchronized (LOCK) { sp().edit().remove(k + ".state").remove(k + ".hash").remove(k + ".salt").remove(k + ".len").remove(k + ".bio").remove(k + ".fails").apply(); }
        Throttle.clear(k);
    }

    public static boolean valid(String code) {
        if (code == null || code.length() < MIN || code.length() > MAX) return false;
        for (int i = 0; i < code.length(); i++) { char c = code.charAt(i); if (c < '0' || c > '9') return false; }
        return true;
    }

    public static boolean setCode(String k, String code) {
        if (!valid(code)) return false;
        synchronized (LOCK) {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            String h = derive(code, salt);
            if (h == null) return false;
            boolean keepBio = isEnabled(k) && sp().getBoolean(k + ".bio", false);
            sp().edit().putString(k + ".state", "on").putString(k + ".salt", Base64.encodeToString(salt, Base64.NO_WRAP)).putString(k + ".hash", h)
                    .putInt(k + ".len", code.length()).putBoolean(k + ".bio", keepBio).putInt(k + ".fails", 0).apply();
            return true;
        }
    }

    public static void setBiometric(String k, boolean on) {
        synchronized (LOCK) { if (isEnabled(k)) sp().edit().putBoolean(k + ".bio", on).apply(); }
    }

    public static void noteBiometricSuccess(String k) {
        synchronized (LOCK) { if (failedTries(k) != 0) sp().edit().putInt(k + ".fails", 0).apply(); }
        Throttle.clear(k);
    }

    /** -1 = right code; otherwise the tries left before "Forgot code" is offered (0 = none). */
    public static int verify(String k, String code) {
        synchronized (LOCK) {
            String stored = sp().getString(k + ".hash", "");
            String salt = sp().getString(k + ".salt", "");
            if (stored.isEmpty() || salt.isEmpty() || code == null) return 0;
            String h = derive(code, Base64.decode(salt, Base64.NO_WRAP));
            if (h != null && MessageDigest.isEqual(h.getBytes(), stored.getBytes())) {
                if (failedTries(k) != 0) sp().edit().putInt(k + ".fails", 0).apply();
                return -1;
            }
            int f = failedTries(k) + 1;
            sp().edit().putInt(k + ".fails", f).apply();
            Throttle.noteWrong(k, f);
            return Math.max(0, MAX_TRIES - f);
        }
    }

    // ---------------------------------------------------------------- hashing

    private static String derive(String code, byte[] salt) {
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] pb = f.generateSecret(new PBEKeySpec(code.toCharArray(), salt, 20_000, 256)).getEncoded();
            byte[] out = pb;
            SecretKey ks = keystoreKey();
            if (ks != null) {
                Mac m = Mac.getInstance("HmacSHA256");
                m.init(ks);
                out = m.doFinal(pb);
            }
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        }
    }

    private static SecretKey keystoreKey() {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(KS_ALIAS)) {
                KeyGenerator g = KeyGenerator.getInstance("HmacSHA256", "AndroidKeyStore");
                g.init(new android.security.keystore.KeyGenParameterSpec.Builder(KS_ALIAS, android.security.keystore.KeyProperties.PURPOSE_SIGN).build());
                g.generateKey();
            }
            return (SecretKey) ks.getKey(KS_ALIAS, null);
        } catch (Throwable t) {
            return null; // the PBKDF2 hash alone is still salted and slow
        }
    }

    // ---------------------------------------------------------------- waiting time after wrong tries (memory only)

    public static final class Throttle {
        private static final Map<String, Long> until = new HashMap<>();
        public static synchronized int remaining(String k) {
            Long u = until.get(k);
            if (u == null) return 0;
            return (int) Math.max(0, Math.ceil((u - System.currentTimeMillis()) / 1000.0));
        }
        static synchronized void noteWrong(String k, int fails) {
            if (fails < MAX_TRIES) return;
            int secs = Math.min(300, 30 * (fails - MAX_TRIES + 1));
            until.put(k, System.currentTimeMillis() + secs * 1000L);
        }
        public static synchronized void clear(String k) { until.remove(k); }
    }

    // ---------------------------------------------------------------- role seen on the website, sign-in hold

    public static void setRole(String k, String role) { if (!role.equals(getRole(k))) sp().edit().putString(k + ".role", role).apply(); }
    public static String getRole(String k) { return k == null ? null : sp().getString(k + ".role", null); }

    /** After "Forgot code" the website is signed out and the silent sign-in waits for the fan's tap on the sign-in question. */
    public static void holdSilentSignIn(String k) { sp().edit().putBoolean(k + ".hold", true).apply(); }
    public static boolean isSilentSignInHeld(String k) { return k != null && sp().getBoolean(k + ".hold", false); }
    public static void releaseSilentSignIn(String k) { if (k != null) sp().edit().remove(k + ".hold").apply(); }

    // ---------------------------------------------------------------- unlocked this session (process memory)

    private static final Set<String> unlocked = new HashSet<>();
    private static long backgroundedAt;
    private static final Set<Integer> startedSet = new HashSet<>();
    private static boolean registered;

    /** Call once from any entry point: tracks "app in the background more than a minute" for the whole process. */
    public static synchronized void registerLifecycle(android.app.Application app) {
        if (registered) return;
        registered = true;
        app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(android.app.Activity a) {
                synchronized (PriveSiteCode.class) {
                    boolean wasEmpty = startedSet.isEmpty();
                    startedSet.add(System.identityHashCode(a));
                    if (wasEmpty && backgroundedAt > 0 && System.currentTimeMillis() - backgroundedAt > lockAfterMs) unlocked.clear();
                }
            }
            @Override public void onActivityStopped(android.app.Activity a) {
                synchronized (PriveSiteCode.class) { startedSet.remove(System.identityHashCode(a)); if (startedSet.isEmpty()) backgroundedAt = System.currentTimeMillis(); }
            }
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityResumed(android.app.Activity a) {}
            @Override public void onActivityPaused(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
    }
    // t3029u hide mode: hiding Prive+ behind the calculator locks every website (the calculator PIN never unlocks a website).
    private static final android.os.Handler HIDE_WATCH_HANDLER = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable HIDE_WATCH = new Runnable() {
        @Override public void run() {
            synchronized (PriveSiteCode.class) {
                if (PriveHideMode.isHidden() && !unlocked.isEmpty()) { unlocked.clear(); PriveDebugLog.log("sitecode: Prive+ hidden, websites locked"); }
                if (!unlocked.isEmpty()) HIDE_WATCH_HANDLER.postDelayed(this, 1000); // only while a website is unlocked
            }
        }
    };

    public static synchronized boolean isUnlockedNow(String k) { return unlocked.contains(k); }
    public static synchronized void markUnlocked(String k) {
        boolean was = unlocked.isEmpty();
        unlocked.add(k);
        if (was) { HIDE_WATCH_HANDLER.removeCallbacks(HIDE_WATCH); HIDE_WATCH_HANDLER.postDelayed(HIDE_WATCH, 1000); }
    }
    public static synchronized void markLocked(String k) { unlocked.remove(k); }
}
