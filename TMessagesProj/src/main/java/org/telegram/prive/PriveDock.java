/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * The iPhone Prive+ dock (PriveDockTabs.swift): one floating rounded bar, four items left to right, evenly spaced
 *   Chats · Website · Account · Settings (Channels is a chip in the chat list's top filter bar)
 * Selected item = gold (day #A87508, night #F0C060); unselected bright white on the night bar, dark on the light day bar; red unread badge; no capsule.
 * Icons are vector paths shaped like the iOS SF symbols (bubble.left.and.bubble.right.fill, globe,
 * person.crop.circle, gearshape). Account shows the user's round avatar when there is one (website account avatar, else the
 * Telegram profile photo, else the person icon): thin gold ring when selected.. Colours are read from the current theme on every draw.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;

@SuppressLint("ViewConstructor")
public class PriveDock extends View {
    public static final int CHATS = 0, WEBSITE = 1, ACCOUNT = 2, SETTINGS = 3;
    private static final int N = 4;
    private static final String[] LABELS = {"Chats", "Website", "Account", "Settings"};

    public interface Callback { void onTab(int item); }

    private final Callback callback;
    private int selected = CHATS;
    private final String[] badges = new String[N];
    private int pressed = -1;
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), border = new Paint(Paint.ANTI_ALIAS_FLAG), ip = new Paint(Paint.ANTI_ALIAS_FLAG), bp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG), btp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();

    public PriveDock(Context c, Callback cb) {
        super(c);
        callback = cb;
        tp.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        tp.setTextSize(dp(10.5f));
        btp.setTypeface(AndroidUtilities.bold());
        btp.setTextSize(dp(11));
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(dp(1));
        setLayerType(LAYER_TYPE_SOFTWARE, null); // shadow layer (until the glass background is set)
        setContentDescription("Chats, Website, Account, Settings");
    }

    public int getSelected() { return selected; }
    public void setSelected(int item) { if (selected != item) { selected = item; invalidate(); } }
    public void setBadge(int item, String text) { badges[item] = text; invalidate(); }

    private static int gold(boolean dark) { return dark ? 0xFFF0C060 : 0xFFA87508; }

    // Mark 12-08: transparent frosted glass like the iPhone. Android 12+: Telegram's blur3 glass of the page under the dock
    // (set by MainTabsActivity), tinted fan night #1A140C / day cream ~40% with a ~15% hairline on top. Older Android: a
    // translucent tint only. The list scrolls under it.
    private boolean glass;
    public static final int TINT_NIGHT = 0x661A140C, TINT_DAY = 0x6BF7F5F0;
    public static final int HAIRLINE_NIGHT = 0x26FFFFFF, HAIRLINE_DAY = 0x26000000;

    public static org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProvider glassProvider(Theme.ResourcesProvider rp) {
        return new org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProviderBuilder(rp)
                .setBackgroundColor((r, isDark) -> Theme.isCurrentThemeDark() ? TINT_NIGHT : TINT_DAY)
                .setStrokeColorTop((r, isDark) -> Theme.isCurrentThemeDark() ? HAIRLINE_NIGHT : HAIRLINE_DAY)
                .setStrokeColorBottom((r, isDark) -> Theme.isCurrentThemeDark() ? 0x0DFFFFFF : 0x0D000000)
                .setShadowColor(0x1F000000, 0x40000000)
                .setShadowLayer(dp(6), 0, dp(1.5f))
                .setStrokeWidth(Math.max(1, dp(0.66f)), Math.max(1, dp(0.33f)))
                .build();
    }

    /** The blurred page behind the dock (Android 12+). */
    public void setGlass(android.graphics.drawable.Drawable d) {
        glassDrawable = d;
        applyGlass();
    }

    private android.graphics.drawable.Drawable glassDrawable;

    /** Blur is off in Telegram's power saving / on low-end phones: then the glass would be the plain page colour, so use the tint. */
    private void applyGlass() {
        boolean want = glassDrawable != null && org.telegram.messenger.SharedConfig.chatBlurEnabled();
        if (want == glass && getBackground() == (want ? glassDrawable : null)) return;
        glass = want;
        PriveDebugLog.log("dock: glass " + (want ? "blur" : "tint"));
        setLayerType(glass ? LAYER_TYPE_NONE : LAYER_TYPE_SOFTWARE, null);
        setBackground(glass ? glassDrawable : null);
    }

    @Override public void draw(Canvas canvas) {
        applyGlass();
        super.draw(canvas);
    }

    // same place as Telegram's tab bar (MAIN_TABS_MARGIN), so the glass capture of the page lines up
    private float pad() { return dp(8); }

    private int itemAt(float x) {
        float p = pad(), w = (getWidth() - 2 * p) / (float) N;
        int i = (int) ((x - p) / w);
        return i < 0 || i >= N ? -1 : i;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: pressed = itemAt(e.getX()); invalidate(); return true;
            case MotionEvent.ACTION_UP:
                int i = itemAt(e.getX());
                if (i >= 0 && i == pressed && callback != null) { playSoundEffect(android.view.SoundEffectConstants.CLICK); callback.onTab(i); }
                pressed = -1; invalidate(); return true;
            case MotionEvent.ACTION_CANCEL: pressed = -1; invalidate(); return true;
        }
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        boolean dark = Theme.isCurrentThemeDark();
        float p = pad(), w = getWidth(), h = getHeight();
        r.set(p, p, w - p, h - p);
        float rad = (h - 2 * p) / 2f;
        if (!glass) {
            // no blur (Android 11 and older): a translucent fan tint, a hairline on top
            bg.setColor(dark ? 0xD91A140C : 0xD9F7F5F0);
            bg.setShadowLayer(dp(8), 0, dp(2), dark ? 0x66000000 : 0x26000000);
            canvas.drawRoundRect(r, rad, rad, bg);
            border.setColor(dark ? HAIRLINE_NIGHT : HAIRLINE_DAY);
            canvas.drawRoundRect(r, rad, rad, border);
        }
        float iw = (w - 2 * p) / (float) N;
        int normal = dark ? 0xFFFFFFFF : 0xFF1C1D22; // Mark 12:31: unselected bright white on the dark bar
        for (int i = 0; i < N; i++) {
            int color = i == selected ? gold(dark) : normal;
            float cx = p + iw * i + iw / 2f;
            float iconCy = p + (h - 2 * p) * 0.40f;
            float alpha = i == pressed ? 0.55f : 1f;
            ip.setColor(color);
            ip.setAlpha((int) (255 * alpha));
            drawIcon(canvas, i, cx, iconCy, i == selected);
            tp.setColor(color);
            tp.setAlpha((int) (255 * alpha));
            float tw = tp.measureText(LABELS[i]);
            canvas.drawText(LABELS[i], cx - tw / 2f, p + (h - 2 * p) * 0.84f, tp);
            if (badges[i] != null) {
                String b = badges[i];
                float bw = Math.max(dp(18), btp.measureText(b) + dp(10));
                float bx = cx + dp(9), by = iconCy - dp(14);
                r.set(bx, by, bx + bw, by + dp(18));
                bp.setColor(0xFFFF3B30); // red unread badge, like the iPhone
                canvas.drawRoundRect(r, dp(9), dp(9), bp);
                btp.setColor(0xFFFFFFFF);
                Paint.FontMetrics fm = btp.getFontMetrics();
                canvas.drawText(b, bx + (bw - btp.measureText(b)) / 2f, by + dp(9) - (fm.ascent + fm.descent) / 2f, btp);
            }
        }
    }

    // ---- Account avatar (Mark 12-08): website account avatar first (GET /api/me user.avatar), then the Telegram profile photo,
    // then the person icon. Refreshes on attach / resume, when the Telegram photo or account changes, and when the website
    // account's avatar url changes.
    private volatile Bitmap siteAvatar, tgAvatar;
    private volatile String siteAvatarUrl;
    private long lastSiteFetch;
    private long lastUserId = Long.MIN_VALUE;
    private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix avatarMatrix = new android.graphics.Matrix();
    private org.telegram.messenger.ImageReceiver tgReceiver;
    private final org.telegram.messenger.NotificationCenter.NotificationCenterDelegate observer = (id, account, args) -> {
        if (id == org.telegram.messenger.NotificationCenter.updateInterfaces) {
            if (args.length > 0 && args[0] instanceof Integer && ((Integer) args[0] & org.telegram.messenger.MessagesController.UPDATE_MASK_AVATAR) == 0) return;
        }
        refreshAvatar(false);
    };

    /** true when the avatar was drawn. */
    private boolean drawAvatar(Canvas c, boolean sel) {
        Bitmap b = siteAvatar != null ? siteAvatar : tgAvatar;
        if (b == null || b.isRecycled()) return false;
        boolean dark = Theme.isCurrentThemeDark();
        float pr = 9.6f;
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        avatarMatrix.reset();
        float sc = 2 * pr / b.getWidth();
        avatarMatrix.postScale(sc, sc);
        avatarMatrix.postTranslate(12f - pr, 12f - pr);
        sh.setLocalMatrix(avatarMatrix);
        avatarPaint.setShader(sh);
        avatarPaint.setAlpha(ip.getAlpha());
        c.drawCircle(12f, 12f, pr, avatarPaint);
        avatarPaint.setShader(null);
        ring.setStyle(Paint.Style.STROKE);
        if (sel) { ring.setColor(gold(dark)); ring.setStrokeWidth(1.5f); }
        else { ring.setColor(dark ? 0x59FFFFFF : 0x40000000); ring.setStrokeWidth(0.9f); }
        ring.setAlpha((int) (ring.getAlpha() * ip.getAlpha() / 255f));
        c.drawCircle(12f, 12f, 11.4f, ring);
        return true;
    }

    private static Bitmap square(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight(), m = Math.min(w, h);
        Bitmap sq = Bitmap.createBitmap(src, (w - m) / 2, (h - m) / 2, m, m);
        return Bitmap.createScaledBitmap(sq, 128, 128, true);
    }

    /** Re-reads the Telegram photo now and the website account avatar (at most once a minute unless force). */
    public void refreshAvatar(boolean force) {
        org.telegram.tgnet.TLRPC.User u = org.telegram.messenger.UserConfig.getInstance(org.telegram.messenger.UserConfig.selectedAccount).getCurrentUser();
        long uid = u == null ? 0 : u.id;
        if (uid != lastUserId) { lastUserId = uid; force = true; siteAvatar = null; siteAvatarUrl = null; tgAvatar = null; invalidate(); }
        // Telegram photo
        if (tgReceiver != null && u != null && u.photo != null && !(u.photo instanceof org.telegram.tgnet.TLRPC.TL_userProfilePhotoEmpty)) {
            org.telegram.ui.Components.AvatarDrawable ad = new org.telegram.ui.Components.AvatarDrawable();
            ad.setInfo(u);
            tgReceiver.setForUserOrChat(u, ad);
            PriveDebugLog.log("dock: telegram photo requested");
        } else if (tgAvatar != null) { tgAvatar = null; invalidate(); }
        // website account avatar
        long now = android.os.SystemClock.elapsedRealtime();
        if (!force && now - lastSiteFetch < 60000) return;
        lastSiteFetch = now;
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            try {
                PriveNativeApi.Res r = PriveNativeApi.call("/api/me", null, true);
                String url = null;
                if (r.status == 200 && r.json != null) {
                    org.json.JSONObject user = r.json.optJSONObject("user");
                    if (user != null) for (String k : new String[]{"avatar", "avatarUrl", "photo", "picture"}) {
                        String v = user.optString(k, "");
                        if (v.length() > 0 && !"null".equals(v)) { url = v; break; }
                    }
                }
                if (url == null) { if (siteAvatar != null) { siteAvatar = null; siteAvatarUrl = null; post(this::invalidate); } return; }
                if (url.startsWith("/")) url = PriveServer.baseUrl() + url;
                if (!(url.startsWith("https://") || (org.telegram.messenger.BuildConfig.DEBUG && url.startsWith("http://")))) return;
                if (url.equals(siteAvatarUrl) && siteAvatar != null) return;
                java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                hc.setConnectTimeout(8000); hc.setReadTimeout(10000);
                try (java.io.InputStream in = hc.getInputStream()) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int n, total = 0;
                    while ((n = in.read(buf)) > 0 && total < 3_000_000) { bo.write(buf, 0, n); total += n; }
                    Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(bo.toByteArray(), 0, bo.size());
                    if (bm != null) { siteAvatar = square(bm); siteAvatarUrl = url; PriveDebugLog.log("dock: account avatar from website"); post(this::invalidate); }
                } finally { hc.disconnect(); }
            } catch (Throwable t) { PriveDebugLog.log("dock: account avatar fetch failed"); lastSiteFetch = android.os.SystemClock.elapsedRealtime() - 52000; /* retry in ~8 s */ }
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (tgReceiver == null) {
            tgReceiver = new org.telegram.messenger.ImageReceiver(this);
            tgReceiver.setRoundRadius(dp(30));
            tgReceiver.setDelegate((rec, set, thumb, mem) -> {
                PriveDebugLog.log("dock: telegram photo image set=" + set + " thumb=" + thumb);
                if (!set || thumb) return;
                android.graphics.Bitmap b = rec.getBitmap();
                if (b != null && !b.isRecycled()) { try { tgAvatar = square(b.copy(Bitmap.Config.ARGB_8888, false)); } catch (Throwable ignore) {} invalidate(); }
            });
        }
        tgReceiver.onAttachedToWindow();
        int acc = org.telegram.messenger.UserConfig.selectedAccount;
        org.telegram.messenger.NotificationCenter.getInstance(acc).addObserver(observer, org.telegram.messenger.NotificationCenter.mainUserInfoChanged);
        org.telegram.messenger.NotificationCenter.getInstance(acc).addObserver(observer, org.telegram.messenger.NotificationCenter.updateInterfaces);
        refreshAvatar(true);
    }

    @Override protected void onDetachedFromWindow() {
        int acc = org.telegram.messenger.UserConfig.selectedAccount;
        org.telegram.messenger.NotificationCenter.getInstance(acc).removeObserver(observer, org.telegram.messenger.NotificationCenter.mainUserInfoChanged);
        org.telegram.messenger.NotificationCenter.getInstance(acc).removeObserver(observer, org.telegram.messenger.NotificationCenter.updateInterfaces);
        if (tgReceiver != null) tgReceiver.onDetachedFromWindow();
        super.onDetachedFromWindow();
    }

    private void drawIcon(Canvas c, int i, float cx, float cy, boolean sel) {
        float size = dp(26), s = size / 24f;
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(s, s);
        ip.setStrokeCap(Paint.Cap.ROUND);
        ip.setStrokeJoin(Paint.Join.ROUND);
        ip.setStrokeWidth(1.7f);
        path.reset();
        switch (i) {
            case CHATS: {
                // bubble.left.and.bubble.right(.fill): back bubble right, front bubble left with a tail
                ip.setStyle(sel ? Paint.Style.FILL : Paint.Style.STROKE);
                path.addRoundRect(new RectF(9.2f, 6.2f, 22.6f, 16.2f), 5f, 5f, Path.Direction.CW);
                path.moveTo(19.6f, 15.6f); path.lineTo(22.4f, 19.2f); path.lineTo(17.2f, 16.2f);
                c.drawPath(path, ip);
                path.reset();
                path.addRoundRect(new RectF(1.4f, 3.2f, 16.4f, 14.4f), 5.4f, 5.4f, Path.Direction.CW);
                path.moveTo(4.2f, 13.8f); path.lineTo(1.8f, 17.6f); path.lineTo(7.4f, 14.4f);
                if (sel) {
                    // a thin gap between the two bubbles, like the SF symbol
                    Paint gap = new Paint(Paint.ANTI_ALIAS_FLAG);
                    gap.setStyle(Paint.Style.STROKE);
                    gap.setStrokeWidth(2.2f);
                    gap.setColor(Theme.isCurrentThemeDark() ? 0xFF2A2217 : 0xFFF7F5F0);
                    c.drawRoundRect(new RectF(1.4f, 3.2f, 16.4f, 14.4f), 5.4f, 5.4f, gap);
                }
                c.drawPath(path, ip);
                break;
            }
            case WEBSITE: {
                ip.setStyle(Paint.Style.STROKE);
                c.drawOval(new RectF(2.5f, 2.5f, 21.5f, 21.5f), ip);
                c.drawOval(new RectF(8.2f, 2.5f, 15.8f, 21.5f), ip);
                c.drawLine(2.5f, 12f, 21.5f, 12f, ip);
                path.moveTo(4.2f, 7.2f); path.cubicTo(6.8f, 6f, 9.3f, 5.5f, 12f, 5.5f); path.cubicTo(14.7f, 5.5f, 17.2f, 6f, 19.8f, 7.2f);
                path.moveTo(4.2f, 16.8f); path.cubicTo(6.8f, 18f, 9.3f, 18.5f, 12f, 18.5f); path.cubicTo(14.7f, 18.5f, 17.2f, 18f, 19.8f, 16.8f);
                c.drawPath(path, ip);
                break;
            }
            case ACCOUNT: {
                if (drawAvatar(c, sel)) break;
                ip.setStyle(Paint.Style.STROKE);
                c.drawOval(new RectF(2.5f, 2.5f, 21.5f, 21.5f), ip);
                ip.setStyle(sel ? Paint.Style.FILL : Paint.Style.STROKE);
                c.drawOval(new RectF(8.6f, 6.2f, 15.4f, 13f), ip);
                path.moveTo(5.6f, 18.9f); path.cubicTo(7f, 16.3f, 9.3f, 15f, 12f, 15f); path.cubicTo(14.7f, 15f, 17f, 16.3f, 18.4f, 18.9f);
                ip.setStyle(Paint.Style.STROKE);
                c.drawPath(path, ip);
                break;
            }
            default: { // gearshape
                ip.setStyle(Paint.Style.STROKE);
                int teeth = 8;
                float ro = 10.2f, ri = 7.9f;
                for (int k = 0; k < teeth * 2; k++) {
                    double a0 = Math.PI * 2 * k / (teeth * 2) - Math.PI / (teeth * 2) * 0.55;
                    double a1 = Math.PI * 2 * k / (teeth * 2) + Math.PI / (teeth * 2) * 0.55;
                    float rr = k % 2 == 0 ? ro : ri;
                    float x0 = 12f + (float) Math.cos(a0) * rr, y0 = 12f + (float) Math.sin(a0) * rr;
                    float x1 = 12f + (float) Math.cos(a1) * rr, y1 = 12f + (float) Math.sin(a1) * rr;
                    if (k == 0) path.moveTo(x0, y0); else path.lineTo(x0, y0);
                    path.lineTo(x1, y1);
                }
                path.close();
                c.drawPath(path, ip);
                c.drawOval(new RectF(8.6f, 8.6f, 15.4f, 15.4f), ip);
                break;
            }
        }
        c.restore();
    }
}
