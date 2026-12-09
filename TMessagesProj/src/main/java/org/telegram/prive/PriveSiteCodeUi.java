/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * t3007u: UI of the fan's "website code": keypad, lock / set-code screens, bottom sheets, Face ID / fingerprint helper.
 * Generic: says "this website". All visible text goes through tr() = a string resource when one exists (prive_sitecode_* in
 * values/prive_sitecode_strings.xml) else the English default, so it can be translated by adding values-xx files. Ruby palette.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;

final class PriveSiteCodeUi {
    private PriveSiteCodeUi() {}

    // ---------------------------------------------------------------- strings + colours

    static String tr(Context c, String name, String en) {
        try {
            int id = c.getResources().getIdentifier("prive_sitecode_" + name, "string", c.getPackageName());
            if (id != 0) return c.getString(id);
        } catch (Throwable ignore) {}
        return en;
    }

    static boolean dark() { return Theme.isCurrentThemeDark(); }
    // Ruby: night bg #110C0D surface #1C1416 accent #FF7A8A text #F8F2F3 unselected #B0A0A3; day #F8F4F4 #FFFFFF #C4193A #1C1315 #5D4F52
    static int bg() { return dark() ? 0xFF110C0D : 0xFFF8F4F4; }
    static int surface() { return dark() ? 0xFF1C1416 : 0xFFFFFFFF; }
    static int accent() { return dark() ? 0xFFFF7A8A : 0xFFC4193A; }
    static int text() { return dark() ? 0xFFF8F2F3 : 0xFF1C1315; }
    static int muted() { return dark() ? 0xFFB0A0A3 : 0xFF5D4F52; }
    static int onAccent() { return dark() ? 0xFF110C0D : 0xFFFFFFFF; }
    static int line() { return dark() ? 0x14FFFFFF : 0x14000000; }
    static int error() { return dark() ? 0xFFFF8A8A : 0xFFB3261E; }
    static int scrim() { return dark() ? 0x8C000000 : 0x591C1315; }

    static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    static TextView label(Context c, String text, float sp, int color, boolean bold, int gravity) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, sp);
        t.setTextColor(color);
        t.setGravity(gravity);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView button(Context c, String text, int style /* 0 primary, 1 plain, 2 destructive */, String desc) {
        TextView t = label(c, text, 17, style == 0 ? onAccent() : style == 2 ? (dark() ? 0xFF110C0D : 0xFFFFFFFF) : text(), true, Gravity.CENTER);
        if (style == 0) t.setBackground(round(accent(), 26));
        else if (style == 2) t.setBackground(round(dark() ? 0xFFFF6B7D : 0xFFB3261E, 26));
        t.setContentDescription(desc != null ? desc : text);
        t.setClickable(true);
        return t;
    }

    static View lockBadge(Context c, int sizeDp) {
        final int size = dp(sizeDp);
        FrameLayout f = new FrameLayout(c);
        f.setBackground(round(accent(), sizeDp / 2f));
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(org.telegram.messenger.R.drawable.msg_secret);
        iv.setColorFilter(onAccent());
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        f.addView(iv, new FrameLayout.LayoutParams(size, size));
        f.setLayoutParams(new ViewGroup.LayoutParams(size, size));
        return f;
    }

    // ---------------------------------------------------------------- Face ID / fingerprint

    static boolean biometricAvailable(Context c) {
        if (Build.VERSION.SDK_INT < 29) return false;
        try {
            android.hardware.biometrics.BiometricManager m = c.getSystemService(android.hardware.biometrics.BiometricManager.class);
            return m != null && m.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable t) { return false; }
    }

    static boolean deviceSecure(Context c) {
        try { android.app.KeyguardManager k = (android.app.KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE); return k != null && k.isDeviceSecure(); } catch (Throwable t) { return false; }
    }

    interface Result { void done(boolean ok); }

    /** ownerPasscode: the phone's own screen lock is accepted too ("Forgot code"); a phone without a screen lock passes straight away. */
    @SuppressLint("NewApi")
    static void authenticate(Activity a, String title, boolean ownerPasscode, Result r) {
        if (Build.VERSION.SDK_INT < 28 || (ownerPasscode && !deviceSecure(a)) || (!ownerPasscode && !biometricAvailable(a))) { r.done(ownerPasscode); return; }
        try {
            android.hardware.biometrics.BiometricPrompt.Builder b = new android.hardware.biometrics.BiometricPrompt.Builder(a).setTitle(title);
            final java.util.concurrent.Executor ex = a.getMainExecutor();
            if (ownerPasscode && Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            else if (ownerPasscode && Build.VERSION.SDK_INT == 29) b.setDeviceCredentialAllowed(true);
            else if (ownerPasscode) { r.done(true); return; }
            else b.setNegativeButton(tr(a, "cancel", "Cancel"), ex, (d, w) -> r.done(false));
            final boolean[] finished = {false};
            b.build().authenticate(new android.os.CancellationSignal(), ex, new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult res) { if (!finished[0]) { finished[0] = true; r.done(true); } }
                @Override public void onAuthenticationError(int code, CharSequence msg) { if (!finished[0]) { finished[0] = true; r.done(false); } }
            });
        } catch (Throwable t) {
            r.done(ownerPasscode);
        }
    }

    // ---------------------------------------------------------------- the keypad (one view: dots + 12 keys)

    static final class Pad extends View {
        interface Listener { void onChange(String code); }
        Listener listener;
        Runnable onBiometric;
        int maxLen = PriveSiteCode.MAX;
        boolean inputEnabled = true, showBio;
        private final StringBuilder code = new StringBuilder();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private int pressed = -1;
        private float shakeDx;
        private final android.graphics.drawable.Drawable bioIcon;

        Pad(Context c) {
            super(c);
            bioIcon = c.getResources().getDrawable(org.telegram.messenger.R.drawable.fingerprint).mutate();
            setContentDescription("Keypad");
        }

        String code() { return code.toString(); }
        void reset() { code.setLength(0); invalidate(); }

        void shake() {
            android.animation.ValueAnimator v = android.animation.ValueAnimator.ofFloat(0, 1);
            v.setDuration(380);
            v.addUpdateListener(a -> { float t = (float) a.getAnimatedValue(); shakeDx = (float) (Math.sin(t * Math.PI * 6) * (1 - t) * dp(12)); invalidate(); });
            v.addListener(new android.animation.AnimatorListenerAdapter() { @Override public void onAnimationEnd(android.animation.Animator an) { shakeDx = 0; invalidate(); } });
            v.start();
            performHapticFeedback(android.view.HapticFeedbackConstants.REJECT);
        }

        static float keyD(int h) { return Math.max(dp(46), Math.min(dp(76), (h - dp(46) - 3 * dp(12)) / 4f)); }

        @Override protected void onMeasure(int w, int h) {
            int want = (int) (dp(46) + 4 * dp(76) + 3 * dp(12));
            int hs = MeasureSpec.getSize(h);
            setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? want : Math.min(want, hs));
        }

        private float[] keyCenter(int idx) { // 0..9 digits, 10 = bio (bottom-left), 11 = delete (bottom-right)
            float d = keyD(getHeight()), gx = dp(22), gy = dp(12);
            float gridW = 3 * d + 2 * gx, x0 = (getWidth() - gridW) / 2f, y0 = dp(46);
            int col, row;
            if (idx == 0) { col = 1; row = 3; } else if (idx == 10) { col = 0; row = 3; } else if (idx == 11) { col = 2; row = 3; } else { col = (idx - 1) % 3; row = (idx - 1) / 3; }
            return new float[]{x0 + col * (d + gx) + d / 2f, y0 + row * (d + gy) + d / 2f, d};
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.translate(shakeDx, 0);
            // dots
            float dotR = dp(8), gap = dp(14), rowW = maxLen * 2 * dotR + (maxLen - 1) * gap, x = (getWidth() - rowW) / 2f + dotR, y = dp(16);
            for (int i = 0; i < maxLen; i++) {
                boolean f = i < code.length();
                p.setStyle(f ? Paint.Style.FILL : Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(f ? accent() : muted());
                c.drawCircle(x + i * (2 * dotR + gap), y, f ? dotR : dotR - dp(1), p);
            }
            c.restore();
            for (int i = 0; i < 12; i++) {
                if (i == 10 && !showBio) continue;
                float[] k = keyCenter(i);
                if (i < 10 || i == 11) {
                    if (i < 10) {
                        p.setStyle(Paint.Style.FILL);
                        p.setColor(pressed == i ? (dark() ? 0xFF2A1F22 : 0xFFEADDE0) : surface());
                        c.drawCircle(k[0], k[1], k[2] / 2f, p);
                        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(line());
                        c.drawCircle(k[0], k[1], k[2] / 2f - dp(0.5f), p);
                        p.setStyle(Paint.Style.FILL);
                        p.setColor(text()); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(dp(28));
                        c.drawText(String.valueOf(i), k[0], k[1] + dp(10), p);
                    } else {
                        p.setStyle(Paint.Style.FILL); p.setColor(muted()); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(dp(24));
                        c.drawText("\u232B", k[0], k[1] + dp(8), p);
                    }
                } else {
                    int s = dp(34);
                    bioIcon.setColorFilter(accent(), android.graphics.PorterDuff.Mode.SRC_IN);
                    bioIcon.setBounds((int) k[0] - s / 2, (int) k[1] - s / 2, (int) k[0] + s / 2, (int) k[1] + s / 2);
                    bioIcon.draw(c);
                }
            }
        }

        private int hit(float x, float y) {
            for (int i = 0; i < 12; i++) {
                if (i == 10 && !showBio) continue;
                float[] k = keyCenter(i);
                float dx = x - k[0], dy = y - k[1];
                if (dx * dx + dy * dy <= (k[2] / 2f + dp(6)) * (k[2] / 2f + dp(6))) return i;
            }
            return -1;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: pressed = hit(e.getX(), e.getY()); invalidate(); return true;
                case MotionEvent.ACTION_MOVE: if (pressed >= 0 && hit(e.getX(), e.getY()) != pressed) { pressed = -1; invalidate(); } return true;
                case MotionEvent.ACTION_UP: {
                    int k = pressed; pressed = -1; invalidate();
                    if (k < 0 || hit(e.getX(), e.getY()) != k) return true;
                    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    if (k == 10) { if (onBiometric != null) onBiometric.run(); return true; }
                    if (!inputEnabled) return true;
                    if (k == 11) { if (code.length() > 0) { code.setLength(code.length() - 1); invalidate(); if (listener != null) listener.onChange(code.toString()); } return true; }
                    if (code.length() < maxLen) { code.append(k); invalidate(); if (listener != null) listener.onChange(code.toString()); }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: pressed = -1; invalidate(); return true;
            }
            return true;
        }
    }

    // ---------------------------------------------------------------- one screen (lock, choose, again, verify)

    static final class Screen extends ViewGroup {
        final View[] iconHolder = new View[1];
        final TextView title, subtitle, error, primary, secondary, tertiary;
        final Pad pad;
        View badge;
        int topReserve;

        Screen(Context c) {
            super(c);
            setBackgroundColor(bg());
            setClickable(true); // swallows touches: the page under the lock cannot be tapped
            badge = lockBadge(c, 60);
            addView(badge);
            title = label(c, "", 22, text(), true, Gravity.CENTER);
            title.setContentDescription("prive-code-title");
            subtitle = label(c, "", 15, muted(), false, Gravity.CENTER);
            error = label(c, "", 14, error(), true, Gravity.CENTER);
            addView(title); addView(subtitle); addView(error);
            pad = new Pad(c);
            addView(pad);
            primary = button(c, "", 0, "prive-code-primary");
            secondary = button(c, "", 1, "prive-code-secondary");
            tertiary = button(c, "", 1, "prive-code-tertiary");
            ((TextView) secondary).setTextColor(accent());
            ((TextView) tertiary).setTextColor(accent());
            addView(primary); addView(secondary); addView(tertiary);
            primary.setVisibility(GONE); secondary.setVisibility(GONE); tertiary.setVisibility(GONE);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h)); }

        private void put(View v, int l, int t, int w, int h) {
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            v.layout(l, t, l + w, t + h);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, H = b - t;
            int y = dp(16) + topReserve;
            boolean compact = H < dp(560);
            int icon = dp(compact ? 44 : 60);
            put(badge, (w - icon) / 2, y, icon, icon); y += icon + dp(10);
            put(title, dp(24), y, w - dp(48), dp(30)); y += dp(32);
            put(subtitle, dp(24), y, w - dp(48), dp(22)); y += dp(24);
            put(error, dp(24), y, w - dp(48), dp(22)); y += dp(24);
            int tail = 0;
            if (primary.getVisibility() != GONE) tail += dp(62);
            if (secondary.getVisibility() != GONE) tail += dp(42);
            if (tertiary.getVisibility() != GONE) tail += dp(42);
            int padH = Math.max(dp(200), Math.min(dp(46) + 4 * dp(76) + 3 * dp(12), H - y - tail - dp(8)));
            put(pad, 0, y, w, padH); y += padH + dp(8);
            if (primary.getVisibility() != GONE) { put(primary, dp(40), y, w - dp(80), dp(52)); y += dp(62); }
            if (secondary.getVisibility() != GONE) { put(secondary, dp(40), y, w - dp(80), dp(38)); y += dp(42); }
            if (tertiary.getVisibility() != GONE) put(tertiary, dp(40), y, w - dp(80), dp(38));
        }
    }

    // ---------------------------------------------------------------- bottom sheet

    static final class Sheet extends FrameLayout {
        final LinearLayout box;
        private final View scrim;
        Runnable onDismiss;

        Sheet(Context c, boolean cancellable, String title, String body) {
            super(c);
            setClickable(true);
            scrim = new View(c);
            scrim.setBackgroundColor(scrim());
            addView(scrim, new LayoutParams(-1, -1));
            if (cancellable) scrim.setOnClickListener(v -> dismiss(onDismiss));
            box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            float r = dp(28);
            GradientDrawable g = new GradientDrawable();
            g.setColor(surface());
            g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            box.setBackground(g);
            box.setPadding(dp(22), dp(14), dp(22), dp(20));
            box.setClickable(true);
            addView(box, new LayoutParams(-1, -2, Gravity.BOTTOM));
            View grab = new View(c);
            grab.setBackground(round((muted() & 0x00FFFFFF) | 0x80000000, 3));
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(40), dp(5));
            gp.gravity = Gravity.CENTER_HORIZONTAL; gp.bottomMargin = dp(16);
            box.addView(grab, gp);
            if (title != null) {
                TextView t = label(c, title, 22, text(), true, Gravity.CENTER);
                t.setContentDescription("prive-code-sheet-title");
                box.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
            if (body != null && !body.isEmpty()) {
                TextView b = label(c, body, 15, muted(), false, Gravity.CENTER);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
                bp.topMargin = dp(8);
                box.addView(b, bp);
            }
        }

        void addIcon() {
            View badge = lockBadge(getContext(), 60);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(60), dp(60));
            lp.gravity = Gravity.CENTER_HORIZONTAL; lp.bottomMargin = dp(12);
            box.addView(badge, 1, lp);
        }

        TextView add(String text, int style, String desc, Runnable action) {
            TextView t = button(getContext(), text, style, desc);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(style == 1 ? 46 : 52));
            lp.topMargin = dp(style == 1 ? 4 : 14);
            t.setOnClickListener(v -> dismiss(action));
            box.addView(t, lp);
            return t;
        }

        void addRow(View row) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
            lp.topMargin = dp(8);
            box.addView(row, lp);
        }

        void show(Activity a) {
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null) return;
            content.addView(this, new LayoutParams(-1, -1));
            box.post(() -> {
                box.setTranslationY(box.getHeight());
                scrim.setAlpha(0f);
                box.animate().translationY(0).setDuration(240).start();
                scrim.animate().alpha(1f).setDuration(240).start();
            });
        }

        void dismiss(Runnable after) {
            box.animate().translationY(box.getHeight() + dp(30)).setDuration(180).withEndAction(() -> {
                ViewGroup p = (ViewGroup) getParent();
                if (p != null) p.removeView(this);
                if (after != null) after.run();
            }).start();
            scrim.animate().alpha(0f).setDuration(180).start();
        }
    }

    /** A settings row: title + switch (isOn != null) or title + chevron. */
    static View row(Context c, String title, String desc, Boolean isOn, java.util.function.Consumer<Boolean> action) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), 0, dp(12), 0);
        GradientDrawable g = round(bg(), 14);
        g.setStroke(dp(1), line());
        r.setBackground(g);
        r.setContentDescription(desc);
        TextView t = label(c, title, 17, text(), false, Gravity.CENTER_VERTICAL);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (isOn != null) {
            android.widget.Switch sw = new android.widget.Switch(c);
            sw.setChecked(isOn);
            sw.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
            sw.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accent(), (muted() & 0x00FFFFFF) | 0x66000000}));
            sw.setOnCheckedChangeListener((b, v) -> action.accept(v));
            sw.setContentDescription(desc + " switch");
            r.addView(sw);
        } else {
            r.addView(label(c, "\u203A", 22, muted(), false, Gravity.CENTER), new LinearLayout.LayoutParams(dp(24), -2));
            r.setClickable(true);
            r.setOnClickListener(v -> action.accept(true));
        }
        return r;
    }
}
