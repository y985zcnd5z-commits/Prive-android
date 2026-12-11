/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * b29 (Mark 12:57, Unlock option C, /workspace/hotvideos-button-options/unlock/OPTIONS.md): gold pill on locked video tiles with a coin icon
 * and the full label with the price ("Unlock · 25 coins"), sized to its text (never cut: the text shrinks to fit the tile instead),
 * a slow white shine sweep every 3.2 s and a soft gold pulse every 2.4 s. No motion when the phone turns animations off.
 * Same look in day and night (it sits on a dimmed, blurred tile).
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;

public class PriveUnlockPill extends View {
    private static final float H = 38f, PAD_L = 11f, PAD_R = 15f, GAP = 7f, COIN = 16f, TEXT = 12.5f, GLOW = 6f;
    private static final long SHINE_MS = 3200, PULSE_MS = 2400;
    private final String label;
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint cp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), coin = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
            shine = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG), shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final boolean motion;
    private float textSize;
    private int lastW = -1;
    private final long t0 = SystemClock.uptimeMillis();

    public PriveUnlockPill(Context c, String label) {
        super(c);
        this.label = label;
        tp.setColor(0xFF1B1300);
        tp.setTypeface(AndroidUtilities.bold());
        tp.setFakeBoldText(true); // 800 weight
        cp.setColor(0xFF3A2606);
        cp.setTypeface(AndroidUtilities.bold());
        cp.setTextSize(AndroidUtilities.dp(10));
        cp.setTextAlign(Paint.Align.CENTER);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1, AndroidUtilities.dp(1)));
        ring.setColor(0x73784610); // inset 1px rgba(120,70,10,.45)
        shadow.setColor(0x59000000);
        glow.setStyle(Paint.Style.STROKE);
        float as = 1f;
        try { as = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); } catch (Throwable ignore) {}
        motion = as > 0f;
        setContentDescription(label);
        setClickable(false); // the tile handles the tap (same unlock route as before)
        setLayerType(LAYER_TYPE_SOFTWARE, null); // blur mask for the glow / shadow
    }

    public String label() { return label; }

    private static int dp(float v) { return AndroidUtilities.dp(v); }

    private float contentW(float ts) { tp.setTextSize(ts); return dp(PAD_L) + dp(COIN) + dp(GAP) + tp.measureText(label) + dp(PAD_R); }

    @Override protected void onMeasure(int wms, int hms) {
        int max = MeasureSpec.getMode(wms) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(wms);
        int g = dp(GLOW) * 2;
        float ts = dp(TEXT);
        float w = contentW(ts);
        if (w + g > max) { // never cut: shrink the text until it fits (down to 70%)
            float avail = max - g - (dp(PAD_L) + dp(COIN) + dp(GAP) + dp(PAD_R));
            tp.setTextSize(ts);
            float tw = tp.measureText(label);
            ts = Math.max(ts * 0.7f, ts * Math.max(0.1f, avail / Math.max(1f, tw)));
            w = Math.min(contentW(ts), max - g);
        }
        textSize = ts;
        setMeasuredDimension((int) Math.ceil(w) + g, dp(H) + g);
    }

    @Override protected void onDraw(Canvas c) {
        int g = dp(GLOW);
        float w = getWidth() - 2f * g, h = getHeight() - 2f * g;
        r.set(g, g, g + w, g + h);
        float rad = h / 2f;
        long t = SystemClock.uptimeMillis() - t0;
        // shadow 0 3px 10px rgba(0,0,0,.35)
        shadow.setMaskFilter(new android.graphics.BlurMaskFilter(dp(4), android.graphics.BlurMaskFilter.Blur.NORMAL));
        c.save(); c.translate(0, dp(2)); c.drawRoundRect(r, rad, rad, shadow); c.restore();
        // pulse: 0 0 0 5px rgba(240,192,96,.28) + 0 0 18px 3px rgba(240,192,96,.35) at mid-cycle
        if (motion) {
            float p = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * (t % PULSE_MS) / PULSE_MS));
            if (p > 0.02f) {
                glow.setStrokeWidth(dp(5) * p * 2);
                glow.setColor(Math.round(0x47 * p) << 24 | 0xF0C060);
                glow.setMaskFilter(new android.graphics.BlurMaskFilter(Math.max(1, dp(3) * p), android.graphics.BlurMaskFilter.Blur.NORMAL));
                c.drawRoundRect(r, rad, rad, glow);
            }
        }
        if (lastW != getWidth()) {
            lastW = getWidth();
            bg.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom, new int[]{0xFFF7CF73, 0xFFE09A3A, 0xFFC47A20}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            clip.reset(); clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        }
        c.drawRoundRect(r, rad, rad, bg);
        // coin: 16dp, radial #fff1c4 -> #e09a3a 60% -> #a8661a at 35%/30%, "¢"
        float cx = r.left + dp(PAD_L) + dp(COIN) / 2f, cy = r.centerY(), cr = dp(COIN) / 2f;
        coin.setShader(new RadialGradient(cx - cr + 0.35f * 2 * cr, cy - cr + 0.30f * 2 * cr, cr * 1.3f, new int[]{0xFFFFF1C4, 0xFFE09A3A, 0xFFA8661A}, new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, cr, coin);
        c.drawCircle(cx, cy, cr - ring.getStrokeWidth() / 2f, ring);
        Paint.FontMetrics cf = cp.getFontMetrics();
        c.drawText("\u00A2", cx, cy - (cf.ascent + cf.descent) / 2f, cp);
        tp.setTextSize(textSize);
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(label, cx + cr + dp(GAP), cy - (fm.ascent + fm.descent) / 2f, tp);
        // shine: 40% wide white band, skewX(-20deg), left -60% -> 125% during the first 40% of 3.2 s
        if (motion) {
            float ph = (t % SHINE_MS) / (float) SHINE_MS;
            if (ph < 0.4f) {
                float e = ph / 0.4f; e = e < 0.5f ? 2 * e * e : 1 - (float) Math.pow(-2 * e + 2, 2) / 2; // ease-in-out
                float left = r.left + w * (-0.6f + 1.85f * e), bw = w * 0.4f;
                shine.setShader(new LinearGradient(left, 0, left + bw, 0, new int[]{0x00FFFFFF, 0xA6FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                c.save();
                c.clipPath(clip);
                c.skew(-0.364f, 0); // tan(20deg)
                c.translate(r.centerY() * 0.364f, 0);
                c.drawRect(left, r.top - h * 0.3f, left + bw, r.bottom + h * 0.3f, shine);
                c.restore();
            }
        }
        if (motion && isShown()) postInvalidateOnAnimation();
    }
}
