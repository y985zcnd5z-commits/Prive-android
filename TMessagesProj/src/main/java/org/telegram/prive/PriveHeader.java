/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * The iPhone Prive+ chat list header: round "Edit" pill on the left, centred title, round compose pill on the right.
 * Colours follow the current theme on every draw (night: dark glass, day: white with a light border).
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class PriveHeader {
    private PriveHeader() {}

    public static View install(ActionBar actionBar, Runnable onEdit, Runnable onCompose) {
        Context c = actionBar.getContext();
        actionBar.setCenterTitleAndGlass(true);
        actionBar.setTitleRightMargin(dp(8));
        Pill edit = new Pill(c, "Edit");
        edit.setContentDescription("Edit");
        edit.setOnClickListener(v -> { if (onEdit != null) onEdit.run(); });
        actionBar.addView(edit, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 44, Gravity.BOTTOM | Gravity.LEFT, 16, 0, 0, 6));
        Pill compose = new Pill(c, null);
        compose.setContentDescription("New message");
        compose.setOnClickListener(v -> { if (onCompose != null) onCompose.run(); });
        actionBar.addView(compose, LayoutHelper.createFrame(44, 44, Gravity.BOTTOM | Gravity.RIGHT, 0, 0, 16, 6));
        // PRIVE t3029u: eye button -> Prive+ hides behind a working calculator (the PIN is chosen on first use)
        EyePill eye = new EyePill(c);
        eye.setContentDescription(PriveHideMode.str(PriveHideStrings.EYE));
        eye.setTag("Prive.Hide.Eye");
        eye.setOnClickListener(v -> PriveHideMode.hideRequested(AndroidUtilities.findActivity(v.getContext())));
        actionBar.addView(eye, LayoutHelper.createFrame(44, 44, Gravity.BOTTOM | Gravity.RIGHT, 0, 0, 16 + 44 + 8, 6));
        PriveHideMode.registerEye(eye);
        eye.refresh();
        return edit;
    }

    public static void setPillsAlpha(ActionBar actionBar, float alpha) {
        if (actionBar == null) return;
        for (int i = 0; i < actionBar.getChildCount(); i++) {
            View v = actionBar.getChildAt(i);
            if (v instanceof Pill) {
                v.setAlpha(Math.max(0f, Math.min(1f, alpha)));
                v.setVisibility(alpha <= 0.01f ? View.INVISIBLE : View.VISIBLE);
                if (v instanceof EyePill && !PriveHideMode.showsEyeButton()) v.setVisibility(View.GONE); // PRIVE t3029u
            }
        }
    }

    /** "Chats" on the main list; the Channels / Unread chips filter it without changing the title. */
    public static void updateTitle(ActionBar actionBar, int scope) {
        if (actionBar == null) return;
        actionBar.setTitle("Chats");
    }

    static int text(boolean dark) { return dark ? 0xFFF8F2F3 : 0xFF110C0D; }

    @SuppressLint("ViewConstructor")
    static class Pill extends View { // PRIVE t3029u: not final (EyePill)
        private final String label;
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), ip = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path path = new Path();

        Pill(Context c, String label) {
            super(c);
            this.label = label;
            tp.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
            tp.setTextSize(dp(17));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            ip.setStyle(Paint.Style.STROKE);
            ip.setStrokeCap(Paint.Cap.ROUND);
            ip.setStrokeJoin(Paint.Join.ROUND);
            setClickable(true);
        }

        @Override public void setPressed(boolean p) { super.setPressed(p); setAlpha(p ? 0.6f : 1f); }

        /** PRIVE t3029u: subclasses draw their own icon (true = drawn). */
        boolean drawIcon(Canvas canvas, float w, float h, int fg) { return false; }

        @Override protected void onMeasure(int w, int h) {
            int width = label == null ? dp(44) : Math.max(dp(44), (int) Math.ceil(tp.measureText(label)) + dp(30));
            setMeasuredDimension(width, dp(44));
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean dark = Theme.isCurrentThemeDark();
            float w = getWidth(), h = getHeight(), half = dp(0.5f);
            r.set(half, half, w - half, h - half);
            fill.setColor(dark ? 0xFF2A1F22 : 0xFFFFFFFF);
            stroke.setColor(dark ? 0x1FFFFFFF : 0x1F110C0D);
            canvas.drawRoundRect(r, h / 2, h / 2, fill);
            canvas.drawRoundRect(r, h / 2, h / 2, stroke);
            int fg = text(dark);
            if (label != null) {
                tp.setColor(fg);
                Paint.FontMetrics fm = tp.getFontMetrics();
                canvas.drawText(label, (w - tp.measureText(label)) / 2, h / 2 - (fm.ascent + fm.descent) / 2, tp);
                return;
            }
            if (drawIcon(canvas, w, h, fg)) return; // PRIVE t3029u: other icons (eye)
            // square.and.pencil
            float s = dp(22) / 24f;
            canvas.save();
            canvas.translate((w - dp(22)) / 2, (h - dp(22)) / 2);
            canvas.scale(s, s);
            ip.setColor(fg);
            ip.setStrokeWidth(1.9f);
            path.reset();
            path.moveTo(11f, 4f); path.lineTo(6.5f, 4f);
            path.quadTo(4f, 4f, 4f, 6.5f); path.lineTo(4f, 17.5f);
            path.quadTo(4f, 20f, 6.5f, 20f); path.lineTo(17.5f, 20f);
            path.quadTo(20f, 20f, 20f, 17.5f); path.lineTo(20f, 13f);
            canvas.drawPath(path, ip);
            path.reset();
            path.moveTo(19.2f, 2.8f); path.lineTo(21.2f, 4.8f); path.lineTo(12.2f, 13.8f); path.lineTo(9.4f, 14.6f); path.lineTo(10.2f, 11.8f); path.close();
            canvas.drawPath(path, ip);
            canvas.restore();
        }
    }

    /** PRIVE t3029u: the eye pill (hide with calculator); gone when hiding is off or the eye trigger is not chosen. */
    @SuppressLint("ViewConstructor")
    static final class EyePill extends Pill {
        EyePill(Context c) { super(c, null); }

        void refresh() { setVisibility(PriveHideMode.showsEyeButton() ? (getAlpha() <= 0.01f ? View.INVISIBLE : View.VISIBLE) : View.GONE); }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE) refresh();
        }

        @Override boolean drawIcon(Canvas canvas, float w, float h, int fg) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(fg);
            float s = dp(22) / 24f;
            canvas.save();
            canvas.translate((w - dp(22)) / 2, (h - dp(22)) / 2);
            canvas.scale(s, s);
            p.setStrokeWidth(1.9f);
            Path e = new Path();
            e.moveTo(2f, 12f);
            e.quadTo(12f, 2.5f, 22f, 12f);
            e.quadTo(12f, 21.5f, 2f, 12f);
            e.close();
            canvas.drawPath(e, p);
            canvas.drawCircle(12f, 12f, 3.4f, p);
            canvas.restore();
            return true;
        }
    }
}
