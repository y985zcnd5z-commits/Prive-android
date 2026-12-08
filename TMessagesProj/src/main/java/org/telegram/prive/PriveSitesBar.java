/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Top of the chat list (DialogsActivity top panel): the iPhone Prive+ filter chips (PriveFilterBar.swift).
 *   [All] [Unread] ( [plane] [globe] only while Telegram chats are shown )
 * Selected = gold #F0C060 fill with dark #1A140C label. Unselected night = white 14% fill, white 10% border, white label;
 * unselected day = white fill, dark 18% border, dark label. 36dp tall capsules, 8dp apart, no surrounding capsule.
 * No stories row (Telegram stories and website status circles are hidden, like iOS when there is nothing to show).
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveSitesBar extends LinearLayout {

    public interface VisibilityListener { void onVisibilityWanted(boolean visible); }
    public interface FilterListener { void onFilter(int filter); }

    public static final int FILTER_ALL = PriveChatListHooks.SCOPE_ALL;
    static final int GOLD = 0xFFF0C060, DARK = 0xFF1A140C;

    private final HorizontalScrollView scroll;
    private final LinearLayout row;
    private final Chip all, unread, channels, plane, globe;
    private VisibilityListener listener;
    private FilterListener filterListener;
    private final Runnable scopeChanged = this::onScopeChanged;
    private final Runnable visibilityChanged = this::refresh;

    public PriveSitesBar(Context context) {
        super(context);
        setOrientation(VERTICAL);
        scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        row = new LinearLayout(context);
        row.setOrientation(HORIZONTAL);
        row.setPadding(dp(16), dp(6), dp(16), dp(6));
        scroll.addView(row);
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, dp(48)));
        all = add(new Chip(context, "All", 0, PriveChatListHooks.SCOPE_ALL));
        unread = add(new Chip(context, "Unread", 0, PriveChatListHooks.SCOPE_UNREAD));
        channels = add(new Chip(context, "Channels", 0, PriveChatListHooks.SCOPE_CHANNELS));
        plane = add(new Chip(context, null, 1, PriveChatListHooks.SCOPE_TELEGRAM));
        globe = add(new Chip(context, null, 2, PriveChatListHooks.SCOPE_WEBSITE));
        all.setContentDescription("All chats");
        unread.setContentDescription("Unread chats");
        channels.setContentDescription("Channels");
        plane.setContentDescription("Telegram chats");
        globe.setContentDescription("Website chats");
        updateSources();
    }

    private Chip add(Chip c) {
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(36));
        lp.rightMargin = dp(8);
        row.addView(c, lp);
        c.setOnClickListener(v -> PriveChatListHooks.setScope(c.scope));
        return c;
    }

    private void updateSources() {
        boolean shown = PriveTelegramVisibility.isShown();
        plane.setVisibility(shown ? VISIBLE : GONE);
        globe.setVisibility(shown ? VISIBLE : GONE);
        int s = PriveChatListHooks.scope();
        if (!shown && (s == PriveChatListHooks.SCOPE_TELEGRAM || s == PriveChatListHooks.SCOPE_WEBSITE)) PriveChatListHooks.setScope(PriveChatListHooks.SCOPE_ALL);
        for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).invalidate();
    }

    private void onScopeChanged() {
        updateSources();
        if (filterListener != null) filterListener.onFilter(PriveChatListHooks.scope());
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        PriveChatListHooks.addScopeListener(scopeChanged);
        PriveTelegramVisibility.addListener(visibilityChanged);
    }

    @Override protected void onDetachedFromWindow() {
        PriveChatListHooks.removeScopeListener(scopeChanged);
        PriveTelegramVisibility.removeListener(visibilityChanged);
        super.onDetachedFromWindow();
    }

    public void setVisibilityListener(VisibilityListener l) { listener = l; if (l != null) l.onVisibilityWanted(true); }
    public void setFilterListener(FilterListener l) { filterListener = l; }
    public int getFilter() { return PriveChatListHooks.scope(); }
    public boolean wanted() { return true; }

    /** Restyle for the current theme and the Telegram-visibility setting. */
    public void refresh() {
        updateSources();
        if (listener != null) listener.onVisibilityWanted(true);
    }

    /** One capsule; colours are read from the current theme on every draw, so day/night switches need no listener. */
    @SuppressLint("ViewConstructor")
    static final class Chip extends android.view.View {
        final int scope;
        private final String text;
        private final int glyph; // 0 text, 1 plane, 2 globe
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path path = new Path();

        Chip(Context c, String text, int glyph, int scope) {
            super(c);
            this.text = text; this.glyph = glyph; this.scope = scope;
            tp.setTypeface(AndroidUtilities.bold());
            tp.setTextSize(dp(17));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            setClickable(true);
        }

        @Override protected void onMeasure(int w, int h) {
            int width = glyph != 0 ? dp(52) : (int) Math.ceil(tp.measureText(text)) + dp(32);
            setMeasuredDimension(width, MeasureSpec.getSize(h));
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean dark = Theme.isCurrentThemeDark();
            boolean sel = PriveChatListHooks.scope() == scope;
            int fg;
            float h = getHeight(), w = getWidth(), half = dp(0.5f);
            r.set(half, half, w - half, h - half);
            if (sel) {
                fill.setColor(GOLD); fg = DARK;
                canvas.drawRoundRect(r, h / 2, h / 2, fill);
            } else {
                fill.setColor(dark ? 0x24FFFFFF : 0xFFFFFFFF);
                stroke.setColor(dark ? 0x1AFFFFFF : 0x2E1A140C);
                fg = dark ? 0xFFFFFFFF : DARK;
                canvas.drawRoundRect(r, h / 2, h / 2, fill);
                canvas.drawRoundRect(r, h / 2, h / 2, stroke);
            }
            if (glyph == 0) {
                tp.setColor(fg);
                float tw = tp.measureText(text);
                Paint.FontMetrics fm = tp.getFontMetrics();
                canvas.drawText(text, (w - tw) / 2, h / 2 - (fm.ascent + fm.descent) / 2, tp);
                return;
            }
            float size = dp(20), s = size / 24f, ox = (w - size) / 2, oy = (h - size) / 2;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(s, s);
            gp.setColor(fg);
            if (glyph == 1) { // paper plane (the iOS vector)
                gp.setStyle(Paint.Style.FILL);
                path.reset();
                path.moveTo(2.35f, 10.35f); path.lineTo(21.15f, 3.2f); path.lineTo(11.35f, 13.05f); path.close();
                path.moveTo(10.55f, 13.85f); path.lineTo(21.15f, 3.2f); path.lineTo(13.85f, 21.05f); path.lineTo(11.55f, 16.85f); path.close();
                canvas.drawPath(path, gp);
            } else { // globe
                gp.setStyle(Paint.Style.STROKE);
                gp.setStrokeWidth(1.85f);
                gp.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawOval(new RectF(3.85f, 3.85f, 20.15f, 20.15f), gp);
                canvas.drawOval(new RectF(8.65f, 3.85f, 15.35f, 20.15f), gp);
                canvas.drawLine(3.85f, 12f, 20.15f, 12f, gp);
                path.reset();
                path.moveTo(4.85f, 7.55f); path.cubicTo(7.05f, 6.5f, 9.4f, 5.95f, 12f, 5.95f); path.cubicTo(14.6f, 5.95f, 16.95f, 6.5f, 19.15f, 7.55f);
                path.moveTo(4.85f, 16.45f); path.cubicTo(7.05f, 17.5f, 9.4f, 18.05f, 12f, 18.05f); path.cubicTo(14.6f, 18.05f, 16.95f, 17.5f, 19.15f, 16.45f);
                canvas.drawPath(path, gp);
            }
            canvas.restore();
        }
    }
}
