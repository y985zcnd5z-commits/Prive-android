/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * One website chat as a row of the Telegram chat list (port of PriveWebsiteChatItem.swift):
 * avatar (website picture, initials fallback), site dot, name, last message ("You: " / "Moderating · "), time, unread badge.
 * Pink #FF5CAA when the other side is a creator / advertiser / website team, gold when it is a fan.
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveWebsiteChatCell extends View {

    private final ImageReceiver avatar = new ImageReceiver(this);
    private final AvatarDrawable avatarDrawable = new AvatarDrawable();
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint datePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint initialsPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint divider = new Paint();
    private final RectF rect = new RectF();

    private PriveWebsiteChats.Chat chat;
    public boolean useSeparator = true;

    public PriveWebsiteChatCell(Context context) {
        super(context);
        avatar.setRoundRadius(dp(28));
        namePaint.setTypeface(AndroidUtilities.bold());
        namePaint.setTextSize(dp(16));
        textPaint.setTextSize(dp(15));
        datePaint.setTextSize(dp(13));
        badgeTextPaint.setTextSize(dp(13));
        badgeTextPaint.setTypeface(AndroidUtilities.bold());
        initialsPaint.setTextSize(dp(20));
        initialsPaint.setTypeface(AndroidUtilities.bold());
        initialsPaint.setTextAlign(Paint.Align.CENTER);
        setBackground(Theme.getSelectorDrawable(false));
    }

    public PriveWebsiteChats.Chat getChat() { return chat; }

    public void setChat(PriveWebsiteChats.Chat c) {
        chat = c;
        String url = PriveServerMedia.url(c == null ? null : c.avatarUrl);
        if (url != null) avatar.setImage(url, "56_56", null, null, 0); else avatar.setImageBitmap((android.graphics.Bitmap) null);
        if (c != null) setContentDescription(c.displayTitle() + (c.showsAIReplied() ? ", AI replied" : "") + (c.unread > 0 ? ", " + c.unread + " unread" : "") + (c.isPinned() ? ", pinned" : "")); // t3130
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(72) + (useSeparator ? 1 : 0));
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); avatar.onAttachedToWindow(); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); avatar.onDetachedFromWindow(); }

    @Override
    protected void onDraw(Canvas canvas) {
        if (chat == null) return;
        final boolean rtl = LocaleController.isRTL;
        final int w = getMeasuredWidth();
        final int accent = chat.otherSideIsCreatorOrTeam() ? PriveBrand.PINK : PriveBrand.GOLD_NIGHT; // iPhone rows: #FF7A8A in day and night (PriveWebsiteChatItem.swift)
        final float cy = dp(36);
        final float ax = rtl ? w - dp(10) - dp(56) : dp(10);

        // avatar: accent circle + initials, website picture on top when it loads
        fill.setColor(accent);
        fill.setAlpha(217);
        canvas.drawCircle(ax + dp(28), cy, dp(28), fill);
        String ini = !TextUtils.isEmpty(chat.initials) ? chat.initials : chat.displayTitle().substring(0, 1);
        initialsPaint.setColor(PriveBrand.GOLD_TEXT);
        canvas.drawText(ini.toUpperCase(), ax + dp(28), cy - (initialsPaint.descent() + initialsPaint.ascent()) / 2f, initialsPaint);
        avatar.setImageCoords(ax, cy - dp(28), dp(56), dp(56));
        if (avatar.hasImageSet()) avatar.draw(canvas);
        // website dot (bottom-right of the avatar)
        fill.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        float dx = rtl ? ax + dp(7) : ax + dp(49);
        canvas.drawCircle(dx, cy + dp(21), dp(8), fill);
        fill.setColor(accent);
        canvas.drawCircle(dx, cy + dp(21), dp(6), fill);

        final int textLeft = rtl ? dp(16) : (int) (ax + dp(56) + dp(12));
        final int textRight = rtl ? (int) (ax - dp(12)) : w - dp(16);

        // time
        datePaint.setColor(Theme.getColor(Theme.key_chats_date));
        String date = chat.lastAtMs > 0 ? LocaleController.stringForMessageListDate(chat.lastAtMs / 1000) : "";
        float dateW = datePaint.measureText(date);
        float dateX = rtl ? textLeft : textRight - dateW;
        canvas.drawText(date, dateX, dp(28), datePaint);

        // name (accent colour, like iPhone)
        namePaint.setColor(accent);
        int nameAvail = (int) (textRight - textLeft - dateW - dp(8));
        CharSequence name = TextUtils.ellipsize(chat.displayTitle(), namePaint, Math.max(dp(10), nameAvail), TextUtils.TruncateAt.END);
        float nameX = rtl ? textRight - namePaint.measureText(name.toString()) : textLeft;
        canvas.drawText(name.toString(), nameX, dp(30), namePaint);

        // unread badge
        int badgeW = 0;
        boolean showBadge = chat.unread > 0 || chat.unreadMark;
        if (showBadge) {
            String b = chat.unread > 0 ? (chat.unread > 999 ? "999+" : String.valueOf(chat.unread)) : "";
            badgeW = (int) Math.max(dp(22), badgeTextPaint.measureText(b) + dp(12));
            float bx = rtl ? textLeft : textRight - badgeW;
            rect.set(bx, dp(42), bx + badgeW, dp(64));
            fill.setColor(chat.muted ? Theme.getColor(Theme.key_chats_unreadCounterMuted) : accent);
            canvas.drawRoundRect(rect, dp(11), dp(11), fill);
            badgeTextPaint.setColor(chat.muted ? 0xFFFFFFFF : PriveBrand.GOLD_TEXT);
            canvas.drawText(b, rect.centerX() - badgeTextPaint.measureText(b) / 2f, rect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f, badgeTextPaint);
        }

        // preview
        String preview = chat.lastText == null ? "" : chat.lastText.replace('\n', ' ');
        if ("moderating".equals(chat.role)) preview = "Moderating \u00b7 " + preview;
        else if (chat.lastMine) preview = "You: " + preview;
        textPaint.setColor(Theme.getColor(Theme.key_chats_message));
        int textAvail = textRight - textLeft - (showBadge ? badgeW + dp(8) : 0);
        if (chat.showsAIReplied()) {
            // t3130: "🤖 AI replied · " chip in front of the preview (accent, semibold), like iPhone
            String chipText = "\uD83E\uDD16 AI replied";
            String dot = " \u00b7 ";
            android.graphics.Typeface old = textPaint.getTypeface();
            textPaint.setTypeface(AndroidUtilities.bold());
            float chipW = textPaint.measureText(chipText);
            textPaint.setTypeface(old);
            float dotW = textPaint.measureText(dot);
            float restW = Math.max(dp(10), textAvail - chipW - dotW);
            CharSequence pv = TextUtils.ellipsize(preview, textPaint, restW, TextUtils.TruncateAt.END);
            float total = chipW + dotW + textPaint.measureText(pv.toString());
            float x = rtl ? textRight - total : textLeft;
            textPaint.setTypeface(AndroidUtilities.bold());
            textPaint.setColor(accent);
            canvas.drawText(chipText, x, dp(58), textPaint);
            textPaint.setTypeface(old);
            textPaint.setColor(Theme.getColor(Theme.key_chats_date));
            canvas.drawText(dot, x + chipW, dp(58), textPaint);
            textPaint.setColor(Theme.getColor(Theme.key_chats_message));
            canvas.drawText(pv.toString(), x + chipW + dotW, dp(58), textPaint);
        } else {
            CharSequence pv = TextUtils.ellipsize(preview, textPaint, Math.max(dp(10), textAvail), TextUtils.TruncateAt.END);
            float pvX = rtl ? textRight - textPaint.measureText(pv.toString()) : textLeft;
            canvas.drawText(pv.toString(), pvX, dp(58), textPaint);
        }

        if (useSeparator) {
            divider.setColor(Theme.getColor(Theme.key_divider));
            canvas.drawRect(rtl ? 0 : textLeft, getMeasuredHeight() - 1, rtl ? textRight : w, getMeasuredHeight(), divider);
        }
    }
}
