/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * PRIVE t3029u shake+flip: the "Shake the phone" and "Flip face-down" panic triggers hide Prive+ behind the calculator
 * (same code path as the eye button: PriveHideMode.hideRequested). Same rules and numbers as PriveHideMotion.swift (iOS).
 *  - Only when: hiding is on, a PIN is already set (no PIN = the gesture does nothing; the eye / Hide now ask for the PIN first),
 *    the trigger is chosen in Panic triggers, Prive+ is in the foreground with focus (no dialog / PIN screen / welcome flow on top),
 *    not already hidden, no call (Telegram call or the phone in call mode).
 *  - Shake: >= 4 peaks above 2.7 g within 1.2 s, alternating direction on the strongest axis (walking / running / a pocket do not).
 *  - Flip: screen facing down (z <= -8 m/s^2, |x|,|y| <= 3 m/s^2) held for 1 s.
 *  - 2.5 s quiet time after the app comes to the front / after unlocking / after a trigger.
 *  - Accelerometer only (no permission). Listening only while the conditions above can be met.
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.lang.ref.WeakReference;

final class PriveHideMotion implements SensorEventListener {
    static final float G = 9.81f;
    static final float SHAKE_G = 2.7f;          // peak strength (g)
    static final int SHAKE_PEAKS = 4;           // peaks needed ...
    static final long SHAKE_WINDOW_MS = 1200;   // ... within this time
    static final long PEAK_GAP_MS = 90;         // one peak per swing
    static final float FLIP_Z = -8.0f;          // m/s^2, screen facing down
    static final float FLIP_XY = 3.0f;
    static final long FLIP_HOLD_MS = 1000;
    static final long QUIET_MS = 2500;

    private static final PriveHideMotion I = new PriveHideMotion();
    private WeakReference<Activity> activity;
    private boolean registered;
    private final long[] peakT = new long[8];
    private final int[] peakSign = new int[8];
    private int peaks;
    private long flipSince = -1, quietUntil;

    // ---- wiring (PriveHideMode lifecycle callbacks)

    static void resumed(Activity a) { I.activity = new WeakReference<>(a); I.quietUntil = SystemClock.uptimeMillis() + QUIET_MS; refresh(); }

    static void paused(Activity a) { Activity cur = I.activity == null ? null : I.activity.get(); if (cur == a) I.activity = null; refresh(); }

    /** After hide / unlock / settings or trigger changes. */
    static void refresh() { AndroidUtilities.runOnUIThread(I::update); }

    private static SharedPreferences triggerPrefs() { return ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE); }
    static boolean shakeChosen() { return triggerPrefs().getBoolean("panicShake", true); } // same key + default as PriveWelcomeHooks.panicShake()
    static boolean flipChosen() { return triggerPrefs().getBoolean("panicFlip", false); }   // same key + default as PriveWelcomeHooks.panicFlip()

    private void update() {
        Activity a = activity == null ? null : activity.get();
        boolean want = a != null && PriveHideMode.isEnabled() && PriveHideMode.hasPin() && !PriveHideMode.isHidden() && (shakeChosen() || flipChosen());
        SensorManager sm = (SensorManager) ApplicationLoader.applicationContext.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        if (want && !registered) {
            Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (acc == null) return;
            registered = sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
            reset();
            quietUntil = Math.max(quietUntil, SystemClock.uptimeMillis() + 600);
            PriveDebugLog.log("hidemode: motion listening shake=" + shakeChosen() + " flip=" + flipChosen());
        } else if (!want && registered) {
            sm.unregisterListener(this);
            registered = false;
            reset();
            PriveDebugLog.log("hidemode: motion stopped");
        }
    }

    private void reset() { peaks = 0; flipSince = -1; }

    @Override public void onAccuracyChanged(Sensor s, int a) {}

    @Override public void onSensorChanged(SensorEvent e) {
        process(e.values[0], e.values[1], e.values[2], SystemClock.uptimeMillis());
    }

    void process(float x, float y, float z, long now) {
        if (now < quietUntil) { reset(); return; }
        // flip: screen down, held
        if (flipChosen() && z <= FLIP_Z && Math.abs(x) <= FLIP_XY && Math.abs(y) <= FLIP_XY) {
            if (flipSince < 0) flipSince = now;
            else if (now - flipSince >= FLIP_HOLD_MS) { fire("flip"); return; }
        } else {
            flipSince = -1;
        }
        // shake: strong peaks, alternating direction on the strongest axis
        if (!shakeChosen()) return;
        float mag = (float) Math.sqrt(x * x + y * y + z * z) / G;
        if (mag < SHAKE_G) return;
        float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        float dom = ax >= ay && ax >= az ? x : (ay >= az ? y : z);
        int sign = dom >= 0 ? 1 : -1;
        while (peaks > 0 && now - peakT[0] > SHAKE_WINDOW_MS) { System.arraycopy(peakT, 1, peakT, 0, peaks - 1); System.arraycopy(peakSign, 1, peakSign, 0, peaks - 1); peaks--; }
        if (peaks > 0) {
            if (now - peakT[peaks - 1] < PEAK_GAP_MS) return;       // same swing
            if (peakSign[peaks - 1] == sign) { peakT[peaks - 1] = now; return; } // same direction: not a back-and-forth
        }
        if (peaks == peakT.length) { System.arraycopy(peakT, 1, peakT, 0, peaks - 1); System.arraycopy(peakSign, 1, peakSign, 0, peaks - 1); peaks--; }
        peakT[peaks] = now; peakSign[peaks] = sign; peaks++;
        if (peaks >= SHAKE_PEAKS) fire("shake");
    }

    private void fire(String what) {
        reset();
        quietUntil = SystemClock.uptimeMillis() + QUIET_MS;
        Activity a = activity == null ? null : activity.get();
        String why = blocked(a);
        if (why != null) { PriveDebugLog.log("hidemode: trigger " + what + " ignored (" + why + ")"); return; }
        PriveDebugLog.log("hidemode: trigger " + what);
        PriveHideMode.hideRequested(a); // same path as the eye button (a PIN exists here, so it hides at once)
    }

    private static String blocked(Activity a) {
        if (a == null || a.isFinishing()) return "no activity";
        if (!PriveHideMode.isEnabled() || !PriveHideMode.hasPin()) return "off/no pin";
        if (PriveHideMode.isHidden()) return "already hidden";
        if (PriveWelcomeFlow.isShowing() || !PriveWelcomeHooks.seen()) return "welcome";
        if (!a.hasWindowFocus()) return "dialog on top";
        try { if (org.telegram.messenger.voip.VoIPService.getSharedInstance() != null) return "call"; } catch (Throwable ignore) {}
        try {
            AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && (am.getMode() == AudioManager.MODE_IN_CALL || am.getMode() == AudioManager.MODE_IN_COMMUNICATION || am.getMode() == AudioManager.MODE_RINGTONE)) return "call";
        } catch (Throwable ignore) {}
        return null;
    }
}
