/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * Top of the chat list (DialogsActivity top panel): the iPhone Prive+ filter chips (PriveFilterBar.swift).
 *   [All] [Unread] ( [plane] [globe] only while Telegram chats are shown )
 * PRIVE t3070b: then the folder chips, like iPhone: the user's Telegram folders (while Telegram chats are shown), the Prive+ folders
 * (PriveChatFolders) and a round "+" (Telegram's New Folder screen; a Prive+ folder while Telegram chats are hidden). Each shows its
 * unread badge (website chats in the folder included). A folder chip replaces the fixed chips' selection; a fixed chip clears it.
 * Selected = gold #FF7A8A fill with dark #110C0D label. Unselected night = white 14% fill, white 10% border, white label;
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
    /** PRIVE t3070b: what the folder chips need from the chat list screen. */
    public interface FolderHost {
        java.util.List<org.telegram.messenger.MessagesController.DialogFilter> telegramFolders();
        int telegramBadge(org.telegram.messenger.MessagesController.DialogFilter f);
        int localBadge(PriveChatFolders.Folder f);
        void folderMenu(String chipId);
        void addFolder();
    }

    public static final int FILTER_ALL = PriveChatListHooks.SCOPE_ALL;
    static final int GOLD = 0xFFFF7A8A, DARK = 0xFF110C0D;

    private final HorizontalScrollView scroll;
    private final LinearLayout row;
    private final Chip all, unread, channels, plane, globe;
    private VisibilityListener listener;
    private FilterListener filterListener;
    private final Runnable scopeChanged = this::onScopeChanged;
    private final Runnable visibilityChanged = this::refresh;
    private FolderHost folderHost; // PRIVE t3070b
    private final java.util.ArrayList<FolderChip> folderChips = new java.util.ArrayList<>();
    private FolderChip plusChip;
    private String folderSignature = "";
    private final Runnable foldersChanged = this::onFoldersChanged;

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
        channels = add(new Chip(context, null, 3, PriveChatListHooks.SCOPE_CHANNELS)); // chip-icons-t3002u: round megaphone circle, like the plane / globe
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
        c.setOnClickListener(v -> { PriveChatFolders.clearSelection(); PriveChatListHooks.setScope(c.scope); }); // PRIVE t3070b: a fixed chip clears the folder chip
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
        PriveChatFolders.addListener(foldersChanged); // PRIVE t3070b
    }

    @Override protected void onDetachedFromWindow() {
        PriveChatListHooks.removeScopeListener(scopeChanged);
        PriveTelegramVisibility.removeListener(visibilityChanged);
        PriveChatFolders.removeListener(foldersChanged); // PRIVE t3070b
        super.onDetachedFromWindow();
    }

    public void setVisibilityListener(VisibilityListener l) { listener = l; if (l != null) l.onVisibilityWanted(true); }
    public void setFilterListener(FilterListener l) { filterListener = l; }
    public int getFilter() { return PriveChatListHooks.scope(); }
    public boolean wanted() { return true; }

    /** Restyle for the current theme and the Telegram-visibility setting. */
    public void refresh() {
        updateSources();
        refreshFolders(); // PRIVE t3070b
        if (listener != null) listener.onVisibilityWanted(true);
    }

    // ---- PRIVE t3070b: folder chips ----

    private void onFoldersChanged() { refreshFolders(); for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).invalidate(); }

    public void setFolderHost(FolderHost host) { folderHost = host; refreshFolders(); }

    /** Rebuilds the folder chips when the folders change and updates their badges (cheap when nothing changed). */
    public void refreshFolders() {
        if (folderHost == null) return;
        boolean shown = PriveTelegramVisibility.isShown();
        java.util.ArrayList<String> ids = new java.util.ArrayList<>(), names = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> badges = new java.util.ArrayList<>();
        if (shown) {
            for (org.telegram.messenger.MessagesController.DialogFilter f : folderHost.telegramFolders()) {
                ids.add("tg:" + f.id); names.add(f.name == null ? "" : f.name); badges.add(folderHost.telegramBadge(f));
            }
        }
        for (PriveChatFolders.Folder f : PriveChatFolders.list()) { ids.add(f.id); names.add(f.name); badges.add(folderHost.localBadge(f)); }
        String sel = PriveChatFolders.selected();
        if (sel != null && !ids.contains(sel)) { PriveChatFolders.clearSelection(); }
        String sig = ids + "|" + names;
        if (!sig.equals(folderSignature)) {
            folderSignature = sig;
            for (FolderChip c : folderChips) row.removeView(c);
            if (plusChip != null) row.removeView(plusChip);
            folderChips.clear();
            for (int i = 0; i < ids.size(); i++) {
                FolderChip c = new FolderChip(getContext(), ids.get(i), names.get(i));
                c.setContentDescription("Folder " + names.get(i));
                c.setOnClickListener(v -> PriveChatFolders.select(c.id));
                c.setOnLongClickListener(v -> { if (folderHost != null) folderHost.folderMenu(c.id); return true; });
                LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(36));
                lp.rightMargin = dp(8);
                row.addView(c, lp);
                folderChips.add(c);
            }
            plusChip = new FolderChip(getContext(), null, null);
            plusChip.setContentDescription("New folder");
            plusChip.setOnClickListener(v -> { if (folderHost != null) folderHost.addFolder(); });
            row.addView(plusChip, new LayoutParams(dp(36), dp(36)));
        }
        for (int i = 0; i < folderChips.size() && i < badges.size(); i++) folderChips.get(i).setBadge(badges.get(i));
    }

    /** A folder chip (name + unread badge) or the round "+" (id null). */
    @SuppressLint("ViewConstructor")
    static final class FolderChip extends android.view.View {
        final String id;
        private final String text;
        private int badge;
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG), bp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        FolderChip(Context c, String id, String text) {
            super(c);
            this.id = id; this.text = text;
            tp.setTypeface(AndroidUtilities.bold());
            tp.setTextSize(dp(17));
            bp.setTypeface(AndroidUtilities.bold());
            bp.setTextSize(dp(12));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            gp.setStyle(Paint.Style.STROKE);
            gp.setStrokeWidth(dp(2));
            gp.setStrokeCap(Paint.Cap.ROUND);
            setClickable(true);
        }

        void setBadge(int b) { if (b != badge) { badge = b; requestLayout(); invalidate(); } }

        private String badgeText() { return badge > 99 ? "99+" : String.valueOf(badge); }
        private float badgeWidth() { return badge <= 0 ? 0 : Math.max(dp(20), bp.measureText(badgeText()) + dp(12)); }

        @Override protected void onMeasure(int w, int h) {
            if (id == null) { setMeasuredDimension(dp(36), MeasureSpec.getSize(h)); return; }
            float bw = badgeWidth();
            int width = (int) Math.ceil(tp.measureText(text)) + dp(32) + (bw > 0 ? (int) Math.ceil(bw) + dp(6) : 0);
            setMeasuredDimension(width, MeasureSpec.getSize(h));
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean dark = Theme.isCurrentThemeDark();
            boolean sel = id != null && id.equals(PriveChatFolders.selected());
            float h = getHeight(), w = getWidth(), half = dp(0.5f);
            r.set(half, half, w - half, h - half);
            int fg;
            if (sel) {
                fill.setColor(GOLD); fg = DARK;
                canvas.drawRoundRect(r, h / 2, h / 2, fill);
            } else {
                fill.setColor(dark ? 0x24FFFFFF : 0xFFFFFFFF);
                stroke.setColor(dark ? 0x1AFFFFFF : 0x2E110C0D);
                fg = dark ? 0xFFFFFFFF : DARK;
                canvas.drawRoundRect(r, h / 2, h / 2, fill);
                canvas.drawRoundRect(r, h / 2, h / 2, stroke);
            }
            if (id == null) { // "+"
                gp.setColor(fg);
                float cx = w / 2, cy = h / 2, a = dp(7);
                canvas.drawLine(cx - a, cy, cx + a, cy, gp);
                canvas.drawLine(cx, cy - a, cx, cy + a, gp);
                return;
            }
            tp.setColor(fg);
            float bw = badgeWidth();
            float tw = tp.measureText(text);
            float x = dp(16);
            Paint.FontMetrics fm = tp.getFontMetrics();
            canvas.drawText(text, x, h / 2 - (fm.ascent + fm.descent) / 2, tp);
            if (bw > 0) {
                float bx = x + tw + dp(6), bh = dp(20);
                RectF br = new RectF(bx, (h - bh) / 2, bx + bw, (h + bh) / 2);
                Paint bf = new Paint(Paint.ANTI_ALIAS_FLAG);
                bf.setColor(sel ? DARK : GOLD);
                canvas.drawRoundRect(br, bh / 2, bh / 2, bf);
                bp.setColor(sel ? 0xFFFFFFFF : DARK);
                String bt = badgeText();
                Paint.FontMetrics bfm = bp.getFontMetrics();
                canvas.drawText(bt, br.centerX() - bp.measureText(bt) / 2, br.centerY() - (bfm.ascent + bfm.descent) / 2, bp);
            }
        }
    }

    /** One capsule; colours are read from the current theme on every draw, so day/night switches need no listener. */
    @SuppressLint("ViewConstructor")
    static final class Chip extends android.view.View {
        final int scope;
        private final String text;
        private final int glyph; // 0 text, 1 plane, 2 globe, 3 megaphone (Channels), 4 robot head (Bots)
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
            boolean sel = PriveChatListHooks.scope() == scope && PriveChatFolders.selected() == null; // PRIVE t3070b: not while a folder chip is selected
            int fg;
            float h = getHeight(), w = getWidth(), half = dp(0.5f);
            r.set(half, half, w - half, h - half);
            if (sel) {
                fill.setColor(GOLD); fg = DARK;
                canvas.drawRoundRect(r, h / 2, h / 2, fill);
            } else {
                fill.setColor(dark ? 0x24FFFFFF : 0xFFFFFFFF);
                stroke.setColor(dark ? 0x1AFFFFFF : 0x2E110C0D);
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
            if (glyph == 3 || glyph == 4) { // chip-icons-t3002u: option A, filled shapes drawn on a 100 x 100 grid
                canvas.restore();
                canvas.save();
                float s100 = size / 100f;
                canvas.translate(ox, oy);
                canvas.scale(s100, s100);
                gp.setStyle(Paint.Style.FILL);
                path.reset();
                if (glyph == 3) { // megaphone: body + handle + one sound arc
                    path.moveTo(22, 40); path.lineTo(36, 40); path.lineTo(72, 20); path.lineTo(72, 80); path.lineTo(36, 60); path.lineTo(22, 60);
                    path.arcTo(new RectF(16, 48, 28, 60), 90, 90); path.lineTo(16, 46); path.arcTo(new RectF(16, 40, 28, 52), 180, 90); path.close();
                    path.moveTo(30, 60); path.lineTo(42, 60); path.lineTo(47, 84); path.arcTo(new RectF(37, 79, 47, 89), 0, 90); path.lineTo(38, 89);
                    path.quadTo(33, 89, 33, 85); path.close();
                    canvas.drawPath(path, gp);
                    gp.setStyle(Paint.Style.STROKE); gp.setStrokeWidth(6f); gp.setStrokeCap(Paint.Cap.ROUND);
                    path.reset(); path.arcTo(new RectF(42.9f, 28f, 86.9f, 72f), -43f, 86f, true);
                    canvas.drawPath(path, gp);
                } else { // robot head: antenna, head, ears; eyes and mouth are real holes (reversed sub-paths, non-zero fill)
                    path.addRoundRect(new RectF(46, 8, 54, 22), 4, 4, Path.Direction.CW);
                    path.addCircle(50, 9, 6.5f, Path.Direction.CW);
                    path.addRoundRect(new RectF(14, 22, 86, 84), 18, 18, Path.Direction.CW);
                    path.addRoundRect(new RectF(4, 42, 13, 64), 4.5f, 4.5f, Path.Direction.CW);
                    path.addRoundRect(new RectF(87, 42, 96, 64), 4.5f, 4.5f, Path.Direction.CW);
                    path.addCircle(36, 50, 8, Path.Direction.CCW);
                    path.addCircle(64, 50, 8, Path.Direction.CCW);
                    path.addRoundRect(new RectF(36, 66, 64, 72), 3, 3, Path.Direction.CCW);
                    canvas.drawPath(path, gp);
                }
                canvas.restore();
                return;
            }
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
