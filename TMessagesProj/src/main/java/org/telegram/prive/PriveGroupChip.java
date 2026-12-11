/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * b29 (Mark 13:29, Models' group web option C, /workspace/models-group-btn/options.py "C"): a solid gold gradient chip with up to 3 overlapping
 * round avatars of models of that page (city), dark "Models' group" text and a dark unread count. Sits on the right of the city header row
 * (where the website's #mpCsGroup sits). Never pushes the city title onto two lines: on narrow widths the avatars shrink, then drop
 * (3 -> 2 -> 1 -> 0), then the text gets smaller. Same chip in day and night. Tap = the caller's action (native Models' group chat).
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;

import java.util.ArrayList;
import java.util.List;

public class PriveGroupChip extends LinearLayout {
    static final int INK = 0xFF1C1305;
    private final List<ImageView> avs = new ArrayList<>();
    private final LinearLayout stack;
    private final TextView label, count;
    private View groupIcon;
    private boolean collapsed;
    private final String text;
    private int unread;

    private static int dp(float v) { return AndroidUtilities.dp(v); }

    public PriveGroupChip(Context c, String text, List<String> avatarUrls, int unread) {
        super(c);
        this.text = text; this.unread = unread;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(6), 0, dp(11), 0);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF8DC8E, 0xFFE2B454, 0xFFB8862F});
        g.setCornerRadius(dp(14));
        g.setStroke(Math.max(1, dp(0.6f)), 0x73FFFFFF); // inset 0 1px 0 rgba(255,255,255,.45) (top highlight) as a light hairline
        setBackground(g);
        setElevation(dp(4));
        if (android.os.Build.VERSION.SDK_INT >= 28) { setOutlineSpotShadowColor(0xFFC89632); setOutlineAmbientShadowColor(0xFFC89632); }
        stack = new LinearLayout(c);
        stack.setOrientation(HORIZONTAL);
        stack.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; avatarUrls != null && i < avatarUrls.size() && i < 3; i++) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable ring = new GradientDrawable(); ring.setShape(GradientDrawable.OVAL); ring.setColor(0xFF222222); ring.setStroke(dp(2), 0xFFE9C169);
            iv.setBackground(ring);
            iv.setPadding(dp(2), dp(2), dp(2), dp(2));
            iv.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); } });
            iv.setClipToOutline(true);
            PriveNativeSiteView.loadImage(avatarUrls.get(i), iv);
            LayoutParams l = new LayoutParams(dp(26), dp(26));
            if (i > 0) l.leftMargin = -dp(9);
            stack.addView(iv, l);
            avs.add(iv);
        }
        if (avs.isEmpty()) { // b29 float spec: no models -> a group icon
            PriveNativeSiteView.Icon gi = new PriveNativeSiteView.Icon(c, "group", INK);
            gi.setPadding(dp(3), dp(3), dp(3), dp(3));
            stack.addView(gi, new LayoutParams(dp(26), dp(26)));
            groupIcon = gi;
        }
        addView(stack, new LayoutParams(-2, -2));
        label = new TextView(c);
        label.setText(text);
        label.setTextColor(INK);
        label.setTypeface(AndroidUtilities.bold());
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        label.setSingleLine(true);
        label.setIncludeFontPadding(false);
        LayoutParams ll = new LayoutParams(-2, -2); ll.leftMargin = avs.isEmpty() ? dp(5) : dp(8);
        addView(label, ll);
        count = new TextView(c);
        count.setText(unread > 99 ? "99+" : String.valueOf(unread));
        count.setTextColor(0xFFF6D98A);
        count.setTypeface(AndroidUtilities.bold());
        count.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        count.setGravity(Gravity.CENTER);
        count.setMinWidth(dp(18));
        count.setPadding(dp(5), 0, dp(5), 0);
        GradientDrawable cb = new GradientDrawable(); cb.setColor(INK); cb.setCornerRadius(dp(9));
        count.setBackground(cb);
        count.setVisibility(unread > 0 ? VISIBLE : GONE);
        LayoutParams cl = new LayoutParams(-2, dp(18)); cl.leftMargin = dp(8);
        addView(count, cl);
        setContentDescription(text + (unread > 0 ? ", " + unread + " unread" : ""));
        setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) { setScaleX(0.97f); setScaleY(0.97f); }
            else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) { setScaleX(1f); setScaleY(1f); }
            return false;
        });
    }

    /** b29 floating chip (LCWT-165): scrolled down = avatars + count only; up / near the top = full chip. */
    public void setCollapsed(boolean c) {
        if (c == collapsed) return;
        collapsed = c;
        label.setVisibility(c ? GONE : VISIBLE);
        setPadding(dp(6), 0, c ? (unread > 0 ? dp(7) : dp(6)) : dp(11), 0);
        ((LayoutParams) count.getLayoutParams()).leftMargin = c ? dp(5) : dp(8);
        setContentDescription(text + (unread > 0 ? ", " + unread + " unread" : "") + (c ? ", collapsed" : ""));
        requestLayout();
    }
    public boolean isCollapsed() { return collapsed; }
    public boolean hasGroupIcon() { return groupIcon != null; }

    /** How many avatars are showing (for tests / logs). */
    public int avatarsShown() { int n = 0; for (ImageView iv : avs) if (iv.getVisibility() == VISIBLE) n++; return n; }

    @Override protected void onMeasure(int wms, int hms) {
        int max = MeasureSpec.getMode(wms) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(wms);
        // full size first; then smaller avatars (22), then fewer avatars, then smaller text
        int[] sizes = {26, 22};
        for (ImageView iv : avs) iv.setVisibility(VISIBLE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        int hm = MeasureSpec.makeMeasureSpec(dp(40), MeasureSpec.EXACTLY);
        for (int s : sizes) {
            sizeAvatars(s);
            super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), hm);
            if (getMeasuredWidth() <= max) { setMeasuredDimension(getMeasuredWidth(), dp(40)); return; }
        }
        for (int keep = avs.size() - 1; keep >= 0 && !collapsed; keep--) { // collapsed: never drop the avatars (they are all that shows)
            for (int i = 0; i < avs.size(); i++) avs.get(i).setVisibility(i < keep ? VISIBLE : GONE);
            ((LayoutParams) label.getLayoutParams()).leftMargin = keep == 0 ? dp(5) : dp(8);
            super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), hm);
            if (getMeasuredWidth() <= max) { setMeasuredDimension(getMeasuredWidth(), dp(40)); return; }
        }
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        super.onMeasure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), hm);
        setMeasuredDimension(Math.min(getMeasuredWidth(), max), dp(40));
    }

    private void sizeAvatars(int s) {
        for (int i = 0; i < avs.size(); i++) {
            LayoutParams l = (LayoutParams) avs.get(i).getLayoutParams();
            l.width = l.height = dp(s);
            l.leftMargin = i > 0 ? -dp(s == 26 ? 9 : 8) : 0;
        }
    }
}
