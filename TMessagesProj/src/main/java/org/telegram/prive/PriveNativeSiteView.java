/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u native website, slice 1: the native Home / City screens (overlay of the Website tab), website-measured layout:
 * 2 columns of 30:44 cards (gap 10, rows 40, sides 16, radius 16), muted looping video inside the cover, NEW badge,
 * tier coin, heart, caption overlay, "HOT VIDEOS" pill below the card. Same as the iPhone PriveNativeSiteScreen.swift.
 */
package org.telegram.prive;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.Utilities;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@SuppressLint("ViewConstructor")
public class PriveNativeSiteView extends FrameLayout {
    /** t3191: repaint the dock strip of the Website tab when the native screen shows / hides. */
    @Override protected void onVisibilityChanged(android.view.View changed, int vis) {
        super.onVisibilityChanged(changed, vis);
        if (changed == this && getParent() instanceof android.view.View) {
            android.view.View f = ((android.view.View) getParent()).findViewWithTag("prive_bottom_fill");
            if (f != null) f.invalidate();
        }
        if (changed == this) post(() -> dock("refresh", false)); // b29: native <-> web: the dock follows the reasons of what is showing
    }
    // website palette (SITE-MEASUREMENTS.md); the Prive+ dock keeps its own colours
    static int bg(boolean d) { return d ? 0xFF0C0A06 : 0xFFF7F5F0; }
    static int text(boolean d) { return d ? 0xFFF8F0DC : 0xFF0C0A06; }
    static int muted(boolean d) { return d ? 0xFFA89F90 : 0xFF5B6475; }
    static int field(boolean d) { return d ? 0xFF1A140C : 0xFFFFFFFF; }
    static int goldText(boolean d) { return d ? 0xFFF0C060 : 0xFFA87508; }
    static int line(boolean d) { return d ? 0x47E09A3A : 0x59E09A3A; }
    static final int ACCENT = 0xFFE09A3A, INK = 0xFF1A1206;
    static final int[] GOLD = {0xFFFBE7A0, 0xFFF0C060, 0xFFE09A3A, 0xFFC47A20};
    static final int[][] PAL = {{0xFF6E7FA8, 0xFF3C4A6E}, {0xFF7E9C8C, 0xFF3E5B50}, {0xFFA88A6E, 0xFF6E503C}, {0xFF9C7EA8, 0xFF5C3E6E},
            {0xFF6E9AA8, 0xFF3C5E6E}, {0xFFA87E86, 0xFF6E3E4A}, {0xFF8C9C6E, 0xFF52603E}, {0xFFA8A06E, 0xFF6E643C}};

    static int dp(float v) { return AndroidUtilities.dp(v); }

    final Activity activity;
    PriveSiteManifest manifest;
    final List<Screen> stack = new ArrayList<>();
    boolean dark;
    boolean suspended;
    int groupUnread = -1, groupTries; long groupAskedAt; boolean groupHas;
    JSONObject groupEntry; // b29: the site's Models' group entry (from Home's floating list), reused on city pages
    int topInset, bottomInset;
    private boolean debugDone;

    public PriveNativeSiteView(Activity a) {
        super(a);
        activity = a;
        dark = org.telegram.ui.ActionBar.Theme.isCurrentThemeDark();
        setClickable(true);
    }

    void start(PriveSiteManifest m) {
        manifest = m;
        setVisibility(VISIBLE);
        push(new Screen(this, null), false);
        debugSteps();
    }

    // ---- t289 full-native: the manifest is the switch; it is read again after sign-in / sign-out and once a minute ----
    String site;
    boolean wantAccount;
    private int manifestSig;
    private boolean evaluating;
    private final PriveSiteManifest.ChangeListener manifestListener = o -> {
        if (site == null || !o.equals(PriveSiteManifest.origin(site)) || evaluating) return;
        manifestChanged();
    };
    private final Runnable minuteCheck = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow() || site == null) return;
            final String st = site;
            Utilities.globalQueue.postRunnable(() -> PriveSiteManifest.load(st, false)); // cache-aware: a real read only after 10 min
            postDelayed(this, 60_000);
        }
    };

    /** Reads the manifest (cache-aware unless force) and shows the native Home / Account it declares, else the web page. */
    void evaluate(boolean force) {
        if (site == null) return;
        evaluating = true;
        final String st = site;
        Utilities.globalQueue.postRunnable(() -> {
            final PriveSiteManifest m = PriveSiteManifest.load(st, force);
            AndroidUtilities.runOnUIThread(() -> {
                evaluating = false;
                if (!isAttachedToWindow() && getParent() == null) return;
                apply(m);
            });
        });
    }

    private void clearStack() {
        for (Screen s : stack) { s.setActive(false); removeView(s); }
        stack.clear();
    }

    private void apply(PriveSiteManifest m) {
        manifestSig = m == null ? 0 : m.signature;
        if (m == null || !m.isNative()) {
            boolean down = PriveSiteManifest.isUnreachable(site);
            PriveDebugLog.log("nativesite: no native home in the manifest (" + (m == null ? (down ? "unreachable" : "none") : "web only") + "), web stays");
            manifest = m;
            clearStack();
            leaveAccount();
            setVisibility(GONE);
            restoreWebStatus();
            if (m == null && down) postDelayed(() -> { if (manifest == null) evaluate(false); }, 30_000); // offline / site down: look again in 30 s
            return;
        }
        manifest = m;
        boolean home = PriveNativeSite.homeOn(m);
        if (home && stack.isEmpty()) {
            PriveDebugLog.log("nativesite: manifest ok, home" + (PriveNativeSite.hasScreen(m, "city", "city") ? " + city" : "") + " native");
            push(new Screen(this, null), false);
            debugSteps();
        } else if (!home && !stack.isEmpty()) clearStack();
        if (!home) PriveDebugLog.log("nativesite: no native home in the manifest (" + (PriveNativeSite.hasScreen(m, "home", "home") ? "home refused" : "no home") + "), web stays");
        if (wantAccount) {
            if (!showAccount()) { PriveDebugLog.log("nativesite: Account tab, no native account page"); hideForWeb("account"); }
        } else if (home) {
            if (!suspended) { setVisibility(VISIBLE); stack.get(stack.size() - 1).setVisibility(VISIBLE); stack.get(stack.size() - 1).setActive(true); }
        } else {
            leaveAccount();
            setVisibility(GONE);
            restoreWebStatus();
        }
    }

    /** t289: the website's manifest changed (e.g. this account's manifest after Sign in with Prive): pages the person opened stay
     *  unless the Home itself appears, disappears or is switched. */
    private void manifestChanged() {
        PriveSiteManifest m = PriveSiteManifest.cached(site);
        if (m == null) { if (manifest != null) { PriveDebugLog.log("nativesite: manifest gone, web"); apply(null); } return; }
        if (m.signature == manifestSig) return;
        boolean hadHome = manifest != null && PriveNativeSite.hasScreen(manifest, "home", "home");
        boolean hasHome = PriveNativeSite.hasScreen(m, "home", "home");
        if (hadHome != hasHome || stack.size() <= 1) {
            PriveDebugLog.log("nativesite: manifest changed, rebuild (home " + (hasHome ? "native" : "web") + ")");
            clearStack();
            debugDone = false; // debug steps (city / profile test navigation) run again on the rebuilt stack
            if (account != null) { removeView(account); account = null; }
            boolean wasAccount = onAccount;
            onAccount = false;
            if (wasAccount) wantAccount = true;
            apply(m);
        } else {
            PriveDebugLog.log("nativesite: manifest changed, kept open pages");
            manifest = m;
            manifestSig = m.signature;
        }
    }

    /** t289: a page could not load. The root Home refused by the website (401/403/404/410) goes back to the web page under it,
     *  without signing in again (until the manifest changes); offline keeps the page's Try again. */
    void pageFailed(Screen page, JSONObject r) {
        if (!PriveNativeSite.refusedStatus(r) || stack.isEmpty() || page != stack.get(0)) return;
        PriveDebugLog.log("nativesite: home refused (http " + r.optInt("_status") + "), web stays");
        PriveNativeSite.markRefused(manifest);
        clearStack();
        if (!onAccount) { setVisibility(GONE); restoreWebStatus(); }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestApplyInsets();
        PriveSiteManifest.addListener(manifestListener);
        removeCallbacks(minuteCheck);
        postDelayed(minuteCheck, 60_000);
    }

    @Override protected void onDetachedFromWindow() {
        PriveSiteManifest.removeListener(manifestListener);
        removeCallbacks(minuteCheck);
        super.onDetachedFromWindow();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        WindowInsetsCompat wi = ViewCompat.getRootWindowInsets(this);
        int top = AndroidUtilities.statusBarHeight, nav = 0;
        if (wi != null) {
            Insets s = wi.getInsets(WindowInsetsCompat.Type.systemBars());
            top = Math.max(s.top, 0);
            nav = s.bottom;
        }
        // the dock (72 high) must not cover the last captions / pills: bottom inset = dock + system bar + margin
        int bottom = dp(72) + nav + dp(20);
        if (top != topInset || bottom != bottomInset) {
            topInset = top;
            bottomInset = bottom;
            for (Screen s : stack) s.applyInsets();
            if (account != null) account.applyInsets();
        }
        super.onLayout(changed, l, t, r, b);
        boolean d = org.telegram.ui.ActionBar.Theme.isCurrentThemeDark();
        if (d != dark) {
            dark = d;
            for (Screen s : stack) s.applyTheme();
            if (account != null) account.applyTheme();
            PriveDebugLog.log("nativesite: theme " + (d ? "night" : "day"));
            try { PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab(); if (tab != null) tab.syncWebTheme(d, "native"); } catch (Throwable ignore) {}
        }
    }

    // ---- b29 (Mark 12:58): the dock hides where it would cover content: scroll down = hide, scroll up = show, hidden while a sheet is open ----
    private int dockAcc; private boolean dockHid;
    static void dock(String k, boolean hidden) {
        try { PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab(); if (tab != null) tab.nativeDock(k, hidden); } catch (Throwable ignore) {}
    }
    /** dy = this scroll step, y = offset now, max = largest offset (same thresholds as the page script prive_dockhide.js). */
    void dockScroll(int dy, int y, int max) {
        groupFloatUpdate("scroll");
        if (y <= dp(2) || y >= max - dp(4)) { dockAcc = 0; setDockHid(false); return; }
        if (dy == 0) return;
        if (dy > 0) dockAcc = dockAcc > 0 ? dockAcc + dy : dy; else dockAcc = dockAcc < 0 ? dockAcc + dy : dy;
        if (dockAcc >= dp(22) && y > dp(60) && y < max - dp(40)) setDockHid(true);
        else if (dockAcc <= -dp(10)) setDockHid(false);
    }
    void setDockHid(boolean h) { if (h == dockHid) return; dockHid = h; dock("scroll", h); groupFloatUpdate("scroll"); }
    void dockReset() { dockAcc = 0; dockHid = false; dock("scroll", false); groupFloatUpdate("page"); }

    // ---- b29 (LCWT-165, /workspace/b291/models-group-float-spec.md, same as iPhone): floating Models' group chip ----
    // Staff + models only (GET /api/me/model-group/status says has), bottom-left above the dock, on Home / city / profile (the Gallery
    // tab's native pages). Hidden on web pages, the Account page, while a sheet or the keyboard is open, and while the inline chip (Home
    // row / city header) is in view: never two in view. Scroll down = avatars + count only; scroll up / near the top = full chip.
    // Follows the dock: when the dock hides it drops to the dock's place. Behind a flag, OFF by default.
    static final String[] FLOAT_SKIP = {"kitty", "stefa-rojas", "vitoria-ts-3"};
    /** Flag: prefs "prive" PriveGroupFloat (true / false) if set; else off, except the debug preview / test mode (PriveDemo). */
    static boolean groupFloatOn() {
        android.content.SharedPreferences p = org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE);
        if (p.contains("PriveGroupFloat")) return p.getBoolean("PriveGroupFloat", false);
        return PriveDemo.enabled();
    }
    PriveGroupChip floatChip;
    private String floatKey = "", floatState = "";
    private boolean floatPosted, floatUp;
    void groupFloatUpdate(String why) {
        if (floatPosted) return;
        floatPosted = true;
        post(() -> { floatPosted = false; try { groupFloatNow(why); } catch (Throwable t) { PriveDebugLog.log("nativesite: group float error " + t.getClass().getSimpleName()); } });
    }
    private static boolean skipFloat(JSONObject p) {
        String[] ks = {p.optString("id"), p.optString("slug"), p.optString("name")};
        for (String k : ks) { String v = k == null ? "" : k.trim().toLowerCase(); for (String x : FLOAT_SKIP) if (v.equals(x)) return true; }
        return false;
    }
    /** the current city's models, else the page below (city / Home list); online first, at most 3, never the skip list. */
    private java.util.List<String> floatAvatars() {
        for (int i = stack.size() - 1; i >= 0; i--) {
            Screen sc = stack.get(i);
            if (sc.cardRows.isEmpty()) continue;
            java.util.List<String> on = new ArrayList<>(), off = new ArrayList<>();
            for (Object[] r : sc.cardRows) {
                JSONObject p = (JSONObject) r[1];
                if (p == null || skipFloat(p)) continue;
                JSONObject m = p.optJSONObject("media");
                String u = m != null ? sc.resolve(m.optString("poster", null)) : null;
                if (u != null) (p.optBoolean("online") ? on : off).add(u);
            }
            on.addAll(off);
            return on.size() > 3 ? new ArrayList<>(on.subList(0, 3)) : on;
        }
        return new ArrayList<>();
    }
    private static boolean inlineGroupVisible(View top) {
        View v = top.findViewWithTag("prive-group-inline");
        if (v == null || !v.isShown()) return false;
        android.graphics.Rect r = new android.graphics.Rect();
        return v.getGlobalVisibleRect(r) && r.height() > v.getHeight() / 3;
    }
    private void groupFloatNow(String why) {
        Screen top = stack.isEmpty() ? null : stack.get(stack.size() - 1);
        PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab();
        JSONObject entry = groupEntry != null ? groupEntry : (top != null ? top.groupEntry() : null);
        String hide = null;
        if (!groupFloatOn()) hide = "flag off";
        else if (!groupHas) hide = "not staff or model";
        else if (getVisibility() != VISIBLE || suspended) hide = "web page";
        else if (onAccount) hide = "account page";
        else if (top == null || top.getVisibility() != VISIBLE) hide = "no native page";
        else if (PriveNativeSiteActions.openSheets > 0) hide = "sheet open";
        else if (tab != null && tab.keyboardUp()) hide = "keyboard open";
        else if (entry == null) hide = "no group entry";
        else if (inlineGroupVisible(top)) hide = "inline chip in view";
        if (hide != null) {
            if (floatChip != null && floatChip.getVisibility() == VISIBLE) {
                final PriveGroupChip fc = floatChip;
                fc.animate().alpha(0f).setDuration(150).withEndAction(() -> { if (!floatUp) fc.setVisibility(GONE); }).start();
            }
            floatUp = false;
            String st = "hidden (" + hide + ")";
            if (!st.equals(floatState) && groupFloatOn()) PriveDebugLog.log("nativesite: group float " + st);
            floatState = st;
            return;
        }
        java.util.List<String> av = floatAvatars();
        int unread = groupUnread >= 0 ? groupUnread : entry.optInt("unread", entry.optInt("badge", 0));
        String label = entry.optString("label", "Models' group");
        String key = label + "|" + unread + "|" + TextUtils.join(",", av);
        if (floatChip == null || !key.equals(floatKey)) {
            if (floatChip != null) removeView(floatChip);
            floatChip = new PriveGroupChip(getContext(), label, av, unread);
            floatChip.setTag("prive-group-float");
            final PriveGroupChip fc = floatChip;
            fc.setOnClickListener(v -> {
                Screen t = stack.isEmpty() ? null : stack.get(stack.size() - 1);
                JSONObject e = groupEntry != null ? groupEntry : (t != null ? t.groupEntry() : null);
                PriveDebugLog.log("nativesite: floating " + label + " -> native chat (float, " + fc.avatarsShown() + " avatars" + (fc.isCollapsed() ? ", collapsed" : "") + ")");
                if (t != null && e != null) t.openFloating(e);
            });
            addView(fc, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
            fc.setVisibility(GONE);
            floatKey = key;
        }
        // position: 12 from the left (+ safe area), right above the dock (+ safe area); the dock hidden -> the dock's place
        WindowInsetsCompat wi = ViewCompat.getRootWindowInsets(this);
        int left = 0, nav = 0;
        if (wi != null) { Insets si = wi.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()); left = si.left; nav = si.bottom; }
        LayoutParams lp = (LayoutParams) floatChip.getLayoutParams();
        if (lp.leftMargin != dp(12) + left || lp.bottomMargin != nav + dp(10)) { lp.leftMargin = dp(12) + left; lp.bottomMargin = nav + dp(10); floatChip.setLayoutParams(lp); }
        boolean dockUp = tab == null || tab.dockShownNow();
        float ty = dockUp ? -dp(72) : 0;
        boolean coll = dockHid;
        floatChip.setCollapsed(coll);
        if (!floatUp) {
            floatChip.setTranslationY(ty);
            floatChip.setAlpha(0f);
            floatChip.setVisibility(VISIBLE);
            floatChip.bringToFront();
            floatChip.animate().alpha(1f).setDuration(180).start();
        } else if (floatChip.getTranslationY() != ty) {
            floatChip.animate().translationY(ty).setDuration(220).setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT).start();
        }
        floatUp = true;
        String st = "shown (" + top.logName() + ", " + floatChip.avatarsShown() + " avatars" + (floatChip.hasGroupIcon() ? ", group icon" : "") + ", unread " + unread + (coll ? ", collapsed" : "") + (dockUp ? "" : ", dock hidden") + ")";
        if (!st.equals(floatState)) PriveDebugLog.log("nativesite: group float " + st + " [" + why + "]");
        floatState = st;
    }

    void push(Screen s, boolean animated) {
        dockReset();
        final Screen prev = stack.isEmpty() ? null : stack.get(stack.size() - 1);
        stack.add(s);
        addView(s, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (floatChip != null) floatChip.bringToFront();
        s.load();
        if (prev != null) {
            prev.setActive(false);
            if (animated) {
                s.setTranslationX(getWidth());
                s.animate().translationX(0).setDuration(260).start();
                prev.animate().translationX(-getWidth() * 0.3f).setDuration(260).withEndAction(() -> { prev.setVisibility(GONE); prev.setTranslationX(0); }).start();
            } else prev.setVisibility(GONE);
        }
    }

    boolean pop() {
        if (stack.size() < 2) return false;
        dockReset();
        final Screen top = stack.remove(stack.size() - 1);
        Screen prev = stack.get(stack.size() - 1);
        top.setActive(false);
        prev.setVisibility(VISIBLE);
        prev.setTranslationX(-getWidth() * 0.3f);
        prev.animate().translationX(0).setDuration(240).start();
        top.animate().translationX(getWidth()).setDuration(240).withEndAction(() -> removeView(top)).start();
        prev.setActive(true);
        PriveDebugLog.log("nativesite: back to " + prev.logName());
        return true;
    }

    /** Back from a web page a native screen opened ("Chat", "Open on website", search...): show that native screen again. */
    boolean resumeFromWeb() {
        if (stack.isEmpty() || !suspended) return false;
        suspended = false;
        setVisibility(VISIBLE);
        Screen top = stack.get(stack.size() - 1);
        top.setVisibility(VISIBLE); top.setActive(true);
        PriveDebugLog.log("nativesite: back from web -> " + top.logName());
        groupFloatUpdate("back from web");
        if (unlockTrip) { unlockTrip = false; top.load(); } // t3232: an item bought on the website shows as unlocked
        return true;
    }

    void backToHome() {
        dockReset();
        leaveAccount();
        wantAccount = false;
        while (stack.size() > 1) { Screen s = stack.remove(stack.size() - 1); s.setActive(false); removeView(s); }
        if (stack.isEmpty()) return;
        stack.get(0).setVisibility(VISIBLE);
        if (suspended) { suspended = false; PriveDebugLog.log("nativesite: Website tab, native home again"); }
        setVisibility(VISIBLE);
        stack.get(0).setActive(true);
    }

    /** Status-bar icons: the native pages set their own; when the web page comes back it gets the icons the website tab last chose
     *  (the tab only re-applies them when the page colour changes, so a dark page after a light native page kept dark icons). */
    Boolean webLight, nativeLight;

    void setNativeStatus(boolean light) {
        try {
            androidx.core.view.WindowInsetsControllerCompat wc = new androidx.core.view.WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView());
            boolean cur = wc.isAppearanceLightStatusBars();
            if (nativeLight == null || cur != nativeLight) webLight = cur; // changed by the website tab since our last call
            wc.setAppearanceLightStatusBars(light);
            nativeLight = light;
        } catch (Throwable ignore) {}
    }

    void restoreWebStatus() {
        try {
            if (webLight != null) new androidx.core.view.WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView()).setAppearanceLightStatusBars(webLight);
        } catch (Throwable ignore) {}
        nativeLight = null;
    }

    void hideForWeb(String reason) {
        suspended = true;
        for (Screen s : stack) s.setActive(false);
        setVisibility(GONE);
        restoreWebStatus();
        PriveDebugLog.log("nativesite: hidden for " + reason);
    }

    void openCity(String slug) {
        if (!PriveNativeSite.hasScreen(manifest, "city", "city")) { openWeb(PriveNativeSite.webUrl(manifest, "city", slug), "city not native"); return; }
        PriveDebugLog.log("nativesite: open city " + slug);
        push(new Screen(this, slug), true);
    }

    /** t290: a website chat by id (open.chat) as the app's own chat screen, pushed over the Website tab (Back returns here).
     *  false = the app's chat list doesn't have it (caller falls back to the web page). */
    /** b29 spec 4.4: the app's Models' group chat for this website (kind "group" or title "Models' group"), opened natively. */
    boolean openGroupChat(String why) {
        try {
            String h = manifest == null ? "" : String.valueOf(Uri.parse(manifest.origin).getHost()).toLowerCase().replaceFirst("^www\\.", "");
            PriveWebsiteChats.Chat any = null, same = null;
            for (PriveWebsiteChats.Chat ch : PriveWebsiteChats.visible()) {
                boolean g = "group".equalsIgnoreCase(ch.kind) || (ch.title != null && ch.title.trim().equalsIgnoreCase("Models' group"));
                if (!g) continue;
                if (any == null) any = ch;
                if (ch.siteDomain != null && h.equals(ch.siteDomain.toLowerCase().replaceFirst("^www\\.", ""))) { same = ch; break; }
            }
            PriveWebsiteChats.Chat ch = same != null ? same : any; // this website's group first, else the only group in the list
            if (ch != null) {
                PriveDebugLog.log("nativesite: " + why + " -> native chat (Models' group from the chat list)");
                PriveChatListHooks.openWebsiteChat(getContext(), ch);
                return true;
            }
        } catch (Throwable ignore) { }
        return false;
    }

    boolean openNativeChat(String chatId, String why) {
        if (chatId == null || chatId.isEmpty()) return false;
        try {
            for (PriveWebsiteChats.Chat ch : PriveWebsiteChats.visible()) if (chatId.equals(ch.id)) {
                PriveDebugLog.log("nativesite: " + why + " -> native chat");
                PriveChatListHooks.openWebsiteChat(getContext(), ch);
                return true;
            }
        } catch (Throwable ignore) { }
        PriveDebugLog.log("nativesite: " + why + " chat " + chatId.length() + " chars not in the app's list -> web");
        return false;
    }

    /** t3232 (b29): the website's chat route for a creator ("/#/chat/<slug>", "?creator=<slug>", or the profile's own id) -> slug. */
    static String chatSlug(String href, String fallback) {
        String slug = null;
        try {
            if (href != null) {
                Uri u = Uri.parse(href);
                String f = u.getFragment();
                if (f != null) { java.util.regex.Matcher mm = java.util.regex.Pattern.compile("^/chat/([^/?#]+)").matcher(f); if (mm.find()) slug = Uri.decode(mm.group(1)); }
                if (slug == null && u.isHierarchical()) { String c = u.getQueryParameter("creator"); if (c == null) c = u.getQueryParameter("c"); if (c != null) slug = c; }
            }
        } catch (Throwable ignore) { }
        if (slug == null) slug = fallback;
        if (slug == null) return null;
        slug = slug.toLowerCase(java.util.Locale.ROOT);
        return slug.matches("^[a-z0-9][a-z0-9_-]{0,62}$") ? slug : null;
    }

    /** t3232 (b29, Mark's phone: profile Chat opened the website): a model chat from a native page (profile Chat) opens the app's
     *  native website chat like the website dock's chat button (iPhone 290 openModelChat): a chat id -> that chat; else the creator's
     *  slug through the page's chat hook (the site's own rules: fan thread / admin Support thread / sign-in / membership). */
    boolean openModelChat(String chatId, String href, String fallbackSlug, String why) {
        if (chatId != null && !chatId.isEmpty() && openNativeChat(chatId, why)) return true;
        String slug = chatSlug(href, fallbackSlug);
        PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab();
        if (slug == null || tab == null || tab != activity) { PriveDebugLog.log("nativesite: " + why + " no creator / no web view -> web"); return false; }
        PriveDebugLog.log("nativesite: " + why + " -> native chat route (creator)");
        tab.openCreatorChatFromNative(slug, manifest.origin, why);
        return true;
    }

    /** t3232 (b29, Mark's phone: unlock jumped to Chats): a locked video / photo on a native profile -> the website's own unlock flow for
     *  that item (its price / coins / Stars confirm pop-up) on the creator's page. The id is the site's paid item id (item id, else the
     *  id in the poster address). Without an id: the creator's page. Nothing is paid by the app. */
    static String paidId(JSONObject it) {
        if (it == null) return null;
        String id = it.optString("id", "");
        if (id.matches("^p[a-z][0-9a-z]{4,40}$")) return id;
        JSONObject op = it.optJSONObject("open");
        String u = op != null ? op.optString("unlock", "") : "";
        if (u.matches("^p[a-z][0-9a-z]{4,40}$")) return u;
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("/(p[vp][0-9a-z]{6,40})/").matcher(it.optString("poster", ""));
        return mm.find() ? mm.group(1) : null;
    }

    void openUnlock(String creator, JSONObject it, String fallbackWeb, String why) {
        String id = paidId(it);
        String slug = creator != null && creator.matches("^[a-z0-9][a-z0-9_-]{0,62}$") ? creator : null;
        if (id == null || slug == null) { PriveDebugLog.log("nativesite: " + why + " no paid id -> creator page"); openWeb(fallbackWeb, why); return; }
        String u = manifest.origin + "/?prive_unlock=" + Uri.encode(id) + "#/creator/" + Uri.encode(slug);
        PriveDebugLog.log("nativesite: " + why + " -> website unlock flow (" + id.substring(0, 2) + ")");
        unlockTrip = true;
        openWeb(u, why);
    }
    boolean unlockTrip;

    /** t290: card HOT VIDEOS pill -> the native profile opened at its Videos. */
    void openProfileVideos(String id, String web) {
        if (!PriveNativeSite.hasScreen(manifest, "profile", "profile")) { openWeb(web, "profile videos"); return; }
        PriveDebugLog.log("nativesite: open profile " + id + " at videos");
        PriveNativeSiteProfile pr = new PriveNativeSiteProfile(this, id);
        pr.scrollToVideos = true;
        push(pr, true);
    }

    /** A profile card: the native profile page when the manifest has screens.profile, else its web page. */
    void openProfile(String id, String web) {
        if (!PriveNativeSite.hasScreen(manifest, "profile", "profile")) { openWeb(web, "profile"); return; }
        PriveDebugLog.log("nativesite: open profile " + id);
        push(new PriveNativeSiteProfile(this, id), true);
    }

    /** slice 3: the home's Messages button: the native list when the manifest has screens.chats, else its web page. */
    void openChats() {
        if (!PriveNativeSite.hasScreen(manifest, "chats", "chats")) { openWeb(PriveNativeSite.webUrl(manifest, "chats", null), "chats not native"); return; }
        PriveDebugLog.log("nativesite: open chats");
        push(new PriveNativeSitePanel(this, false), true);
    }

    /** slice 3: the native Account page (dock Account), kept apart from the Website stack. */
    PriveNativeSitePanel account;
    boolean onAccount;

    boolean showAccount() {
        dockReset();
        if (manifest == null || !PriveNativeSite.hasScreen(manifest, "account", "account")) return false;
        PriveDebugLog.log("nativesite: Account tab, native account");
        for (Screen s : stack) s.setActive(false);
        if (!stack.isEmpty()) stack.get(stack.size() - 1).setVisibility(GONE);
        if (account == null) {
            account = new PriveNativeSitePanel(this, true);
            addView(account, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            account.load();
        } else { account.load(); account.debugScroll(0); }
        account.setVisibility(VISIBLE);
        account.bringToFront();
        onAccount = true;
        suspended = false;
        setVisibility(VISIBLE);
        account.setActive(true);
        groupFloatUpdate("account");
        return true;
    }

    void leaveAccount() {
        dockReset();
        if (account == null) { onAccount = false; return; }
        account.setActive(false);
        account.setVisibility(GONE);
        onAccount = false;
        groupFloatUpdate("account closed");
    }

    /** No native screen yet (search, CTA, "Open on website"): the page loads in the Website tab's web view. */
    void openWeb(String url, String reason) {
        if (url == null) url = manifest.origin + "/";
        PriveDebugLog.log("nativesite: " + reason + " -> web " + Uri.parse(url).getPath());
        PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab();
        if (tab != null && tab == activity) {
            suspended = true;
            for (Screen s : stack) s.setActive(false);
            if (account != null) account.setActive(false);
            setVisibility(GONE);
            groupFloatUpdate("web");
            restoreWebStatus();
            tab.loadFromNative(url);
        } else {
            PriveDebugLog.log("nativesite: no web view to open " + reason + " in");
        }
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (getVisibility() == VISIBLE && !onAccount && e.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK && e.getAction() == android.view.KeyEvent.ACTION_UP && pop()) return true;
        return super.dispatchKeyEvent(e);
    }

    private void debugSteps() {
        if (!BuildConfig.DEBUG || debugDone) return;
        debugDone = true;
        String st = activity.getSharedPreferences("prive", Context.MODE_PRIVATE).getString("PriveNativeSiteDebugSteps", "");
        if (st == null || st.isEmpty() || st.replace("|", "").trim().isEmpty()) return;
        final String[] p = (st + "| | | | | | ").split("\\|", -1);
        AndroidUtilities.runOnUIThread(() -> {
            try { if (!p[0].trim().isEmpty() && !stack.isEmpty()) stack.get(0).debugScroll(Integer.parseInt(p[0].trim())); } catch (Exception ignore) {}
            if (!p[1].trim().isEmpty()) {
                openCity(p[1].trim());
                AndroidUtilities.runOnUIThread(() -> {
                    try { if (!p[2].trim().isEmpty()) stack.get(stack.size() - 1).debugScroll(Integer.parseInt(p[2].trim())); } catch (Exception ignore) {}
                }, 2000);
            }
            if (!p[3].trim().isEmpty()) {
                openProfile(p[3].trim(), null);
                AndroidUtilities.runOnUIThread(() -> {
                    try { if (!p[4].trim().isEmpty()) stack.get(stack.size() - 1).debugScroll(Integer.parseInt(p[4].trim())); } catch (Exception ignore) {}
                }, 2500);
            }
            if (!p[5].trim().isEmpty()) {
                openChats();
                AndroidUtilities.runOnUIThread(() -> {
                    Screen top = stack.get(stack.size() - 1);
                    if (top instanceof PriveNativeSitePanel) {
                        if (!p[6].trim().isEmpty() && !"1".equals(p[6].trim())) ((PriveNativeSitePanel) top).debugSearch(p[6].trim());
                    }
                }, 2500);
            }
            PriveDebugLog.log("nativesite: debug steps done (" + st + ")");
        }, 2500);
    }

    // ---------------------------------------------------------------- images

    static final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    static final Map<String, List<ImageView>> waiting = new HashMap<>();

    static void loadImage(String url, ImageView into) {
        into.setTag(url);
        Bitmap b = images.get(url);
        if (b != null) { into.setImageBitmap(b); return; }
        List<ImageView> w = waiting.get(url);
        if (w != null) { w.add(into); return; }
        w = new ArrayList<>();
        w.add(into);
        waiting.put(url, w);
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap bm = null;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                InputStream is = c.getInputStream();
                bm = BitmapFactory.decodeStream(is);
                is.close();
            } catch (Throwable ignore) {
            } finally { if (c != null) c.disconnect(); }
            final Bitmap fb = bm;
            AndroidUtilities.runOnUIThread(() -> {
                if (fb != null) images.put(url, fb);
                List<ImageView> l = waiting.remove(url);
                if (l != null && fb != null) for (ImageView iv : l) if (url.equals(iv.getTag())) iv.setImageBitmap(fb);
            });
        });
    }

    // ---------------------------------------------------------------- icons (drawn, no site assets)

    static class Icon extends View {
        final String kind;
        int color;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        Icon(Context c, String kind, int color) { super(c); this.kind = kind; this.color = color; }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth() - getPaddingLeft() - getPaddingRight(), h = getHeight() - getPaddingTop() - getPaddingBottom(), s = Math.min(w, h);
            float cx = getPaddingLeft() + w / 2f, cy = getPaddingTop() + h / 2f;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.1f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            path.reset();
            switch (kind) {
                case "back": path.moveTo(cx + s * 0.15f, cy - s * 0.3f); path.lineTo(cx - s * 0.17f, cy); path.lineTo(cx + s * 0.15f, cy + s * 0.3f); c.drawPath(path, p); break;
                case "globe": {
                    float r = s * 0.4f;
                    c.drawCircle(cx, cy, r, p);
                    c.drawLine(cx - r, cy, cx + r, cy, p);
                    c.drawOval(new RectF(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r), p);
                    break;
                }
                case "sun": { // t3232: the website's theme switch icons (24-unit SVG, stroke 1.8)
                    float u = s / 24f; p.setStrokeWidth(1.8f * u);
                    c.drawCircle(cx, cy, 4 * u, p);
                    float[][] L = {{0,-9,0,-6.8f},{0,6.8f,0,9},{-7.1f,-7.1f,-5.5f,-5.5f},{5.5f,5.5f,7.1f,7.1f},{-9,0,-6.8f,0},{6.8f,0,9,0},{-7.1f,7.1f,-5.5f,5.5f},{5.5f,-5.5f,7.1f,-7.1f}};
                    for (float[] l : L) c.drawLine(cx + l[0] * u, cy + l[1] * u, cx + l[2] * u, cy + l[3] * u, p);
                    break;
                }
                case "moon": { // M19 13.5A7.5 7.5 0 1 1 10.5 5 6 6 0 0 0 19 13.5z
                    float u = s / 24f, ox = cx - 12 * u, oy = cy - 12 * u; p.setStrokeWidth(1.8f * u);
                    android.graphics.Path a = new android.graphics.Path();
                    a.addCircle(ox + 11.5f * u, oy + 12.5f * u, 7.5f * u, Path.Direction.CW);
                    android.graphics.Path b = new android.graphics.Path();
                    b.addCircle(ox + 16.2f * u, oy + 8.2f * u, 6f * u, Path.Direction.CW);
                    a.op(b, Path.Op.DIFFERENCE);
                    c.drawPath(a, p);
                    break;
                }
                case "search": c.drawCircle(cx - s * 0.06f, cy - s * 0.06f, s * 0.28f, p); c.drawLine(cx + s * 0.16f, cy + s * 0.16f, cx + s * 0.36f, cy + s * 0.36f, p); break;
                case "up": path.moveTo(cx - s * 0.28f, cy + s * 0.12f); path.lineTo(cx, cy - s * 0.16f); path.lineTo(cx + s * 0.28f, cy + s * 0.12f); c.drawPath(path, p); break;
                case "down": path.moveTo(cx - s * 0.28f, cy - s * 0.12f); path.lineTo(cx, cy + s * 0.16f); path.lineTo(cx + s * 0.28f, cy - s * 0.12f); c.drawPath(path, p); break;
                case "calendar": {
                    p.setStrokeWidth(s * 0.085f);
                    RectF r = new RectF(cx - s * 0.36f, cy - s * 0.28f, cx + s * 0.36f, cy + s * 0.36f);
                    c.drawRoundRect(r, s * 0.1f, s * 0.1f, p);
                    c.drawLine(r.left, cy - s * 0.06f, r.right, cy - s * 0.06f, p);
                    c.drawLine(cx - s * 0.18f, cy - s * 0.42f, cx - s * 0.18f, cy - s * 0.2f, p);
                    c.drawLine(cx + s * 0.18f, cy - s * 0.42f, cx + s * 0.18f, cy - s * 0.2f, p);
                    break;
                }
                case "heart": case "heartfill": {
                    path.moveTo(cx, cy + s * 0.32f);
                    path.cubicTo(cx - s * 0.55f, cy - s * 0.02f, cx - s * 0.3f, cy - s * 0.48f, cx, cy - s * 0.16f);
                    path.cubicTo(cx + s * 0.3f, cy - s * 0.48f, cx + s * 0.55f, cy - s * 0.02f, cx, cy + s * 0.32f);
                    path.close();
                    if (kind.equals("heartfill")) p.setStyle(Paint.Style.FILL);
                    c.drawPath(path, p);
                    break;
                }
                case "video": {
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(0, h * 0.15f, w * 0.64f, h * 0.85f), s * 0.12f, s * 0.12f, p);
                    path.moveTo(w * 0.7f, h * 0.42f); path.lineTo(w, h * 0.2f); path.lineTo(w, h * 0.8f); path.lineTo(w * 0.7f, h * 0.58f); path.close();
                    c.drawPath(path, p);
                    break;
                }
                case "group": { // b29: two people (Models' group), filled
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx - s * 0.17f, cy - s * 0.16f, s * 0.17f, p);
                    c.drawCircle(cx + s * 0.24f, cy - s * 0.12f, s * 0.13f, p);
                    c.drawRoundRect(new RectF(cx - s * 0.47f, cy + s * 0.08f, cx + s * 0.13f, cy + s * 0.46f), s * 0.18f, s * 0.18f, p);
                    c.drawRoundRect(new RectF(cx + s * 0.06f, cy + s * 0.12f, cx + s * 0.5f, cy + s * 0.42f), s * 0.15f, s * 0.15f, p);
                    break;
                }
                case "clap": { // b29 HOT VIDEOS A: clapperboard outline, stroke 1.8 in a 24 box (= iPhone 291 spec)
                    c.save();
                    c.translate(cx - s / 2f, cy - s / 2f);
                    c.scale(s / 24f, s / 24f);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.8f);
                    p.setStrokeJoin(Paint.Join.ROUND);
                    path.reset();
                    path.moveTo(3.5f, 9.2f); path.lineTo(20.5f, 6.4f); path.rLineTo(-0.7f, -3.2f); path.lineTo(2.8f, 6f); path.close();
                    path.moveTo(7f, 8.6f); path.lineTo(8.6f, 4.3f); path.moveTo(11.5f, 7.9f); path.lineTo(13f, 3.6f); path.moveTo(16f, 7.1f); path.lineTo(17.4f, 2.9f);
                    path.addRoundRect(new RectF(3.5f, 9.2f, 20.5f, 20.8f), 1.4f, 1.4f, Path.Direction.CW);
                    c.drawPath(path, p);
                    c.restore();
                    break;
                }
                case "verified": {
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx, cy, s * 0.46f, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(INK);
                    p.setStrokeWidth(s * 0.13f);
                    path.moveTo(cx - s * 0.22f, cy); path.lineTo(cx - s * 0.05f, cy + s * 0.17f); path.lineTo(cx + s * 0.24f, cy - s * 0.15f);
                    c.drawPath(path, p);
                    break;
                }
                case "plus": case "follow": c.drawLine(cx - s * 0.3f, cy, cx + s * 0.3f, cy, p); c.drawLine(cx, cy - s * 0.3f, cx, cy + s * 0.3f, p); break;
                case "lock": {
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx - s * 0.32f, cy - s * 0.06f, cx + s * 0.32f, cy + s * 0.4f), s * 0.08f, s * 0.08f, p);
                    p.setStyle(Paint.Style.STROKE);
                    c.drawArc(new RectF(cx - s * 0.2f, cy - s * 0.4f, cx + s * 0.2f, cy + s * 0.04f), 180, 180, false, p);
                    c.drawLine(cx - s * 0.2f, cy - s * 0.18f, cx - s * 0.2f, cy - s * 0.06f, p);
                    c.drawLine(cx + s * 0.2f, cy - s * 0.18f, cx + s * 0.2f, cy - s * 0.06f, p);
                    break;
                }
                case "next": path.moveTo(cx - s * 0.12f, cy - s * 0.28f); path.lineTo(cx + s * 0.16f, cy); path.lineTo(cx - s * 0.12f, cy + s * 0.28f); c.drawPath(path, p); break;
                case "bell": {
                    path.moveTo(cx - s * 0.3f, cy + s * 0.18f); path.lineTo(cx - s * 0.24f, cy - s * 0.06f);
                    path.cubicTo(cx - s * 0.22f, cy - s * 0.36f, cx + s * 0.22f, cy - s * 0.36f, cx + s * 0.24f, cy - s * 0.06f);
                    path.lineTo(cx + s * 0.3f, cy + s * 0.18f); path.close(); c.drawPath(path, p);
                    c.drawLine(cx - s * 0.08f, cy + s * 0.32f, cx + s * 0.08f, cy + s * 0.32f, p);
                    break;
                }
                case "bag": {
                    c.drawRoundRect(new RectF(cx - s * 0.3f, cy - s * 0.12f, cx + s * 0.3f, cy + s * 0.34f), s * 0.06f, s * 0.06f, p);
                    c.drawArc(new RectF(cx - s * 0.15f, cy - s * 0.36f, cx + s * 0.15f, cy - s * 0.0f), 180, 180, false, p);
                    break;
                }
                case "help": {
                    c.drawCircle(cx, cy, s * 0.36f, p);
                    c.drawArc(new RectF(cx - s * 0.12f, cy - s * 0.22f, cx + s * 0.12f, cy + s * 0.02f), 180, 270, false, p);
                    c.drawPoint(cx, cy + s * 0.18f, p);
                    break;
                }
                case "doc": {
                    c.drawRoundRect(new RectF(cx - s * 0.24f, cy - s * 0.34f, cx + s * 0.24f, cy + s * 0.34f), s * 0.06f, s * 0.06f, p);
                    c.drawLine(cx - s * 0.12f, cy - s * 0.1f, cx + s * 0.12f, cy - s * 0.1f, p);
                    c.drawLine(cx - s * 0.12f, cy + s * 0.08f, cx + s * 0.12f, cy + s * 0.08f, p);
                    break;
                }
                case "signout": {
                    path.moveTo(cx + s * 0.02f, cy - s * 0.32f); path.lineTo(cx - s * 0.3f, cy - s * 0.32f); path.lineTo(cx - s * 0.3f, cy + s * 0.32f); path.lineTo(cx + s * 0.02f, cy + s * 0.32f);
                    c.drawPath(path, p);
                    c.drawLine(cx - s * 0.08f, cy, cx + s * 0.34f, cy, p);
                    c.drawLine(cx + s * 0.2f, cy - s * 0.14f, cx + s * 0.34f, cy, p);
                    c.drawLine(cx + s * 0.2f, cy + s * 0.14f, cx + s * 0.34f, cy, p);
                    break;
                }
                case "pin": {
                    c.drawCircle(cx, cy - s * 0.12f, s * 0.16f, p);
                    c.drawLine(cx, cy + s * 0.04f, cx, cy + s * 0.36f, p);
                    break;
                }
                case "messages": {
                    c.drawRoundRect(new RectF(cx - s * 0.38f, cy - s * 0.32f, cx + s * 0.38f, cy + s * 0.2f), s * 0.16f, s * 0.16f, p);
                    path.moveTo(cx - s * 0.2f, cy + s * 0.2f); path.lineTo(cx - s * 0.26f, cy + s * 0.38f); path.lineTo(cx + s * 0.02f, cy + s * 0.2f);
                    c.drawPath(path, p);
                    break;
                }
                case "chat": {
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx - s * 0.42f, cy - s * 0.34f, cx + s * 0.42f, cy + s * 0.22f), s * 0.18f, s * 0.18f, p);
                    path.moveTo(cx - s * 0.22f, cy + s * 0.15f); path.lineTo(cx - s * 0.3f, cy + s * 0.42f); path.lineTo(cx + s * 0.02f, cy + s * 0.18f); path.close();
                    c.drawPath(path, p);
                    break;
                }
                case "call": {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - s * 0.36f, cy - s * 0.38f); path.lineTo(cx - s * 0.12f, cy - s * 0.4f); path.lineTo(cx - s * 0.04f, cy - s * 0.16f);
                    path.lineTo(cx - s * 0.16f, cy - s * 0.04f); path.quadTo(cx - s * 0.02f, cy + s * 0.12f, cx + s * 0.16f, cy + s * 0.18f);
                    path.lineTo(cx + s * 0.28f, cy + s * 0.06f); path.lineTo(cx + s * 0.42f, cy + s * 0.2f); path.lineTo(cx + s * 0.38f, cy + s * 0.4f);
                    path.quadTo(cx - s * 0.36f, cy + s * 0.3f, cx - s * 0.36f, cy - s * 0.38f); path.close();
                    c.drawPath(path, p);
                    break;
                }
                case "tip": {
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx - s * 0.36f, cy - s * 0.12f, cx + s * 0.36f, cy + s * 0.4f), s * 0.06f, s * 0.06f, p);
                    c.drawRoundRect(new RectF(cx - s * 0.42f, cy - s * 0.26f, cx + s * 0.42f, cy - s * 0.06f), s * 0.05f, s * 0.05f, p);
                    p.setStyle(Paint.Style.STROKE);
                    c.drawCircle(cx - s * 0.12f, cy - s * 0.34f, s * 0.1f, p);
                    c.drawCircle(cx + s * 0.12f, cy - s * 0.34f, s * 0.1f, p);
                    break;
                }
                case "flame": {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx, cy - s * 0.46f);
                    path.cubicTo(cx + s * 0.1f, cy - s * 0.2f, cx + s * 0.4f, cy - s * 0.06f, cx + s * 0.3f, cy + s * 0.22f);
                    path.cubicTo(cx + s * 0.22f, cy + s * 0.46f, cx - s * 0.22f, cy + s * 0.46f, cx - s * 0.3f, cy + s * 0.22f);
                    path.cubicTo(cx - s * 0.36f, cy, cx - s * 0.14f, cy - s * 0.1f, cx, cy - s * 0.46f);
                    path.close();
                    c.drawPath(path, p);
                    break;
                }
                case "crown": {
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - s * 0.36f, cy + s * 0.24f); path.lineTo(cx - s * 0.4f, cy - s * 0.22f); path.lineTo(cx - s * 0.15f, cy - s * 0.02f);
                    path.lineTo(cx, cy - s * 0.32f); path.lineTo(cx + s * 0.15f, cy - s * 0.02f); path.lineTo(cx + s * 0.4f, cy - s * 0.22f); path.lineTo(cx + s * 0.36f, cy + s * 0.24f); path.close();
                    c.drawPath(path, p);
                    break;
                }
            }
        }
    }

    static GradientDrawable rounded(int fill, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    static GradientDrawable goldOval() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFFBE7A0, 0xFFF0C060, 0xFFC47A20});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(dp(1), 0x8CFFFFFF);
        return g;
    }

    static GradientDrawable goldFill(float radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, GOLD);
        g.setCornerRadius(radius);
        return g;
    }

    static TextView text(Context c, CharSequence s, float size, boolean bold, int color, float letter, boolean upper) {
        TextView t = new TextView(c);
        t.setText(upper && s != null ? s.toString().toUpperCase() : s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        t.setTextColor(color);
        if (bold) t.setTypeface(AndroidUtilities.bold());
        if (letter != 0) t.setLetterSpacing(letter / size);
        t.setIncludeFontPadding(false);
        return t;
    }

    static String flag(String code) {
        if (code == null || code.length() != 2) return "";
        String u = code.toUpperCase();
        return new String(Character.toChars(127397 + u.charAt(0))) + new String(Character.toChars(127397 + u.charAt(1)));
    }

    // ---------------------------------------------------------------- one screen (home or city)

    static class Screen extends FrameLayout {
        final PriveNativeSiteView host;
        final String slug; // null = home
        final RecyclerView list;
        final GridLayoutManager glm;
        final Adapter adapter = new Adapter();
        final FrameLayout bar;
        final TextView title;
        final Icon back, globe, msg; // msg: slice 3 Messages (home only, manifest screens.chats)
        final TextView error;
        final View spinner;
        String webUrl;
        String screenTitle = "Website";
        JSONObject hints = new JSONObject();
        final List<Object[]> rows = new ArrayList<>(); // {type, JSONObject}
        int columns = 2;
        boolean active = true;
        final List<Card> attached = new ArrayList<>();
        // t290 (iPhone 290 port): website look, full screen. No app title bar / globe / Messages button; content under the status bar
        // with a page-colour backdrop under the clock; the site's own header (data.header), filters that re-read the page (?param=value),
        // a real search field, floating buttons (data.floating) and scroll-to-top (data.scroll_top).
        final View statusBg;
        final LinearLayout floatBox;
        final Icon topBtn;
        final java.util.LinkedHashMap<String, String> query = new java.util.LinkedHashMap<>();
        String searchQ = "";
        final List<Object[]> cardRows = new ArrayList<>();
        int headerRows;
        boolean scrollTopOn, roundBack;
        JSONArray floating;
        boolean isHome() { return slug == null; }
        boolean isCity() { return slug != null && !slug.startsWith("profile:") && !"account".equals(slug) && !"chats".equals(slug); }

        Screen(PriveNativeSiteView host, String slug) {
            super(host.getContext());
            this.host = host;
            this.slug = slug;
            Context c = getContext();
            list = new RecyclerView(c);
            glm = new GridLayoutManager(c, 2);
            glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override public int getSpanSize(int pos) { return "card".equals(rows.get(pos)[0]) ? 1 : glm.getSpanCount(); }
            });
            list.setLayoutManager(glm);
            list.setAdapter(adapter);
            list.setClipToPadding(false);
            list.setItemAnimator(null);
            list.addItemDecoration(new RecyclerView.ItemDecoration() {
                @Override public void getItemOffsets(android.graphics.Rect out, View v, RecyclerView parent, RecyclerView.State st) {
                    int pos = parent.getChildAdapterPosition(v);
                    if (pos < 0 || pos >= rows.size()) return;
                    int side = dp((float) hints.optDouble("side_padding", 16));
                    if (!"card".equals(rows.get(pos)[0])) { out.set(side, 0, side, 0); return; }
                    int idx = ((Integer) rows.get(pos)[2]);
                    int col = idx % columns;
                    float gap = dp((float) hints.optDouble("column_gap", 10));
                    int width = parent.getWidth();
                    float cw = (width - side * 2 - gap * (columns - 1)) / (float) columns;
                    float cellW = width / (float) columns;
                    int left = Math.round(side + col * (cw + gap) - col * cellW);
                    int right = Math.round(cellW - cw - left);
                    out.set(left, 0, right, 0);
                }
            });
            list.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
                @Override public void onChildViewAttachedToWindow(View v) { if (v instanceof Card) { attached.add((Card) v); updateVideos(); } }
                @Override public void onChildViewDetachedFromWindow(View v) { if (v instanceof Card) { attached.remove(v); ((Card) v).stopVideo(); } }
            });
            list.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override public void onScrolled(RecyclerView rv, int dx, int dy) { updateVideos(); }
            });
            addView(list, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            bar = new FrameLayout(c);
            back = new Icon(c, "back", 0);
            globe = new Icon(c, "globe", 0);
            msg = new Icon(c, "messages", 0);
            title = text(c, "Website", 19, true, 0, 0, false);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(back, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL));
            bar.addView(title, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.START | Gravity.CENTER_VERTICAL));
            bar.addView(globe, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END | Gravity.CENTER_VERTICAL));
            FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END | Gravity.CENTER_VERTICAL);
            ml.rightMargin = dp(52);
            bar.addView(msg, ml);
            msg.setVisibility(slug == null && host.manifest != null && PriveNativeSite.hasScreen(host.manifest, "chats", "chats") ? VISIBLE : GONE);
            msg.setContentDescription("Messages");
            msg.setOnClickListener(v -> host.openChats());
            back.setVisibility(slug == null ? GONE : VISIBLE);
            back.setContentDescription("Back");
            globe.setContentDescription("Open on website");
            back.setOnClickListener(v -> host.pop());
            globe.setOnClickListener(v -> host.openWeb(webUrl, "globe"));
            statusBg = new View(c);
            addView(statusBg, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            addView(bar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
            title.setVisibility(GONE); globe.setVisibility(GONE); msg.setVisibility(GONE); // t290: no title bar, no globe, no Messages button
            roundBack = slug != null;
            floatBox = new LinearLayout(c);
            floatBox.setOrientation(LinearLayout.VERTICAL);
            floatBox.setGravity(Gravity.END);
            topBtn = new Icon(c, "up", 0);
            topBtn.setContentDescription("Back to top");
            topBtn.setVisibility(GONE);
            topBtn.setOnClickListener(v -> { list.stopScroll(); glm.scrollToPositionWithOffset(0, 0); topBtn.setVisibility(GONE); PriveDebugLog.log("nativesite: back to top"); });
            addView(floatBox, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.BOTTOM));
            list.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                    updateScrimFromList();
                    if (active) host.dockScroll(dy, rv.computeVerticalScrollOffset(), rv.computeVerticalScrollRange() - rv.computeVerticalScrollExtent());
                    if (!scrollTopOn) return;
                    boolean show = rv.computeVerticalScrollOffset() > dp(600);
                    if (show != (topBtn.getVisibility() == VISIBLE)) topBtn.setVisibility(show ? VISIBLE : GONE);
                }
            });
            error = text(c, "", 15, false, 0, 0, false);
            error.setGravity(Gravity.CENTER);
            error.setVisibility(GONE);
            error.setOnClickListener(v -> load());
            addView(error, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            spinner = new android.widget.ProgressBar(c);
            addView(spinner, new LayoutParams(dp(36), dp(36), Gravity.CENTER));
            applyInsets();
            applyTheme();
        }

        String logName() { return slug == null ? "home" : "city " + slug; }

        void applyInsets() {
            int barH = dp(56);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
            lp.height = host.topInset + barH;
            bar.setLayoutParams(lp);
            bar.setPadding(0, host.topInset, 0, 0);
            FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) title.getLayoutParams();
            tl.leftMargin = slug == null ? dp(16) : dp(56);
            tl.rightMargin = msg != null && msg.getVisibility() == VISIBLE ? dp(108) : dp(56);
            title.setLayoutParams(tl);
            back.setVisibility(roundBack ? VISIBLE : GONE);
            FrameLayout.LayoutParams sl = (FrameLayout.LayoutParams) statusBg.getLayoutParams();
            sl.height = host.topInset + scrimExtra;
            statusBg.setLayoutParams(sl);
            list.setPadding(0, host.topInset + (roundBack ? dp(52) : dp(4)), 0, host.bottomInset); // t3232: bottomInset already has the dock; the extra 72 left a cream band under it
            FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) floatBox.getLayoutParams();
            fl.bottomMargin = host.bottomInset + dp(14); // dock already in bottomInset
            fl.rightMargin = dp(16);
            floatBox.setLayoutParams(fl);
        }

        // t3232 (b29, Mark's phone: "doesn't go full screen under the clock"): b28i kept a 93% page-colour band under the status
        // bar at all times, so the page looked framed. Now the page runs under the clock; a soft fade (page colour -> clear) shows
        // only once content scrolls under it, so the clock stays readable (iPhone 290: backdrop appears on scroll).
        int scrimExtra = dp(12);
        float scrimAlpha = -1f;
        void applyScrim() {
            int b = bg(host.dark) & 0x00FFFFFF;
            statusBg.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{b | 0xE6000000, b | 0xB3000000, b}));
            setScrim(scrimAlpha < 0 ? 0f : scrimAlpha);
        }
        void setScrim(float a) {
            a = Math.max(0f, Math.min(1f, a));
            scrimAlpha = a;
            statusBg.setAlpha(a);
        }
        void updateScrimFromList() {
            int off = list.computeVerticalScrollOffset();
            setScrim(off / (float) dp(24));
        }

        void applyTheme() {
            boolean d = host.dark;
            setBackgroundColor(bg(d));
            bar.setBackgroundColor(0);
            applyScrim(); // t3232: soft page-colour fade under the clock, only once content scrolls under it
            topBtn.color = text(d); topBtn.invalidate();
            android.graphics.drawable.GradientDrawable tb = new android.graphics.drawable.GradientDrawable();
            tb.setShape(android.graphics.drawable.GradientDrawable.OVAL); tb.setColor(field(d)); tb.setStroke(dp(1), line(d));
            topBtn.setBackground(tb); topBtn.setPadding(dp(13), dp(13), dp(13), dp(13));
            buildFloating();
            title.setTextColor(text(d));
            back.color = text(d); back.invalidate();
            globe.color = text(d); globe.invalidate();
            msg.color = text(d); msg.invalidate();
            for (Icon ic : new Icon[]{back, globe, msg}) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                g.setColor((text(d) & 0x00FFFFFF) | (d ? 0x2E000000 : 0x1A000000)); // night: 18% (was 10%, too faint)
                ic.setBackground(new android.graphics.drawable.InsetDrawable(g, dp(6)));
                ic.setPadding(dp(14), dp(14), dp(14), dp(14)); // after setBackground (it resets padding to the inset)
            }
            error.setTextColor(muted(d));
            adapter.notifyDataSetChanged();
            if (active) applyStatus();
        }

        void load() {
            String ep0 = PriveNativeSite.endpoint(host.manifest, slug == null ? "home" : "city", slug);
            if (ep0 != null && !query.isEmpty()) {
                StringBuilder qs = new StringBuilder();
                for (java.util.Map.Entry<String, String> e : query.entrySet()) qs.append(qs.length() == 0 ? (ep0.contains("?") ? "&" : "?") : "&").append(Uri.encode(e.getKey())).append('=').append(Uri.encode(e.getValue()));
                ep0 = ep0 + qs;
            }
            final String ep = ep0;
            webUrl = PriveNativeSite.webUrl(host.manifest, slug == null ? "home" : "city", slug);
            if (webUrl == null && slug == null) webUrl = host.manifest.origin + "/";
            error.setVisibility(GONE);
            spinner.setVisibility(VISIBLE);
            if (ep == null) { showError("This page is not available in the app."); return; }
            Utilities.globalQueue.postRunnable(() -> {
                final JSONObject r = PriveNativeSite.fetch(host.manifest, ep);
                PriveNativeSite.loadPortraits(host.manifest); // t3232: every card plays its clip like the website
                AndroidUtilities.runOnUIThread(() -> {
                    spinner.setVisibility(GONE);
                    JSONObject data = r != null && r.optBoolean("ok") ? r.optJSONObject("data") : null;
                    if (data == null) {
                        PriveDebugLog.log("nativesite: " + logName() + " load failed (http " + (r == null ? 0 : r.optInt("_status")) + ")");
                        showError("Couldn't load this page.\nTap to retry.");
                        if (slug == null) host.pageFailed(Screen.this, r); // t289: a refused Home hands back to the web page
                        return;
                    }
                    // t3232 (b29): an old-layout Home from the live site -> the website's layout on the phone (filters run here)
                    if (slug == null && PriveNativeSiteLegacy.isLegacy(data)) { legacyRaw = data; loadLegacyExtra(); data = legacyData(); }
                    else legacyRaw = null;
                    build(data);
                    applyStatus();
                    postDelayed(Screen.this::applyStatus, 800); // the web page underneath may set its own icons right after load
                });
            });
        }

        void showError(String s) { spinner.setVisibility(GONE); error.setText(s); error.setVisibility(VISIBLE); }

        void build(JSONObject data) {
            rows.clear();
            int n = 0, v = 0;
            JSONObject header = data.optJSONObject("header");
            floating = data.optJSONArray("floating");
            scrollTopOn = data.optBoolean("scroll_top", false);
            hasHeader = header != null;
            if (header != null) rows.add(new Object[]{"siteHeader", header, 0});
            if (header != null && floating != null) { boolean g = false; for (int i = 0; i < floating.length(); i++) { JSONObject f = floating.optJSONObject(i); if (f != null && isGroup(f)) g = true; } if (g) rows.add(new Object[]{"groupChip", new JSONObject(), 0}); }
            if (slug == null) {
                screenTitle = data.optString("title", "Website");
                JSONArray secs = data.optJSONArray("sections");
                for (int i = 0; secs != null && i < secs.length(); i++) {
                    JSONObject s = secs.optJSONObject(i);
                    if (s == null) continue;
                    String t = s.optString("type");
                    if ("profiles".equals(t)) {
                        JSONObject h = s.optJSONObject("layout_hints");
                        if (h != null) hints = h;
                        JSONArray items = s.optJSONArray("items");
                        for (int k = 0; items != null && k < items.length(); k++) { JSONObject p = items.optJSONObject(k); if (p == null) continue; rows.add(new Object[]{"card", p, k}); n++; if (isVideo(p)) v++; }
                    } else if ("hero".equals(t) || "head".equals(t) || "search".equals(t) || "select".equals(t) || "chips".equals(t) || "pills".equals(t) || "cities".equals(t) || "cta".equals(t)) {
                        rows.add(new Object[]{t, s, 0});
                    }
                }
            } else {
                JSONObject city = data.optJSONObject("city");
                screenTitle = city != null ? city.optString("name", "Website") : "Website";
                JSONObject back = city != null ? city.optJSONObject("back") : null;
                if (back != null) rows.add(new Object[]{"back", back, 0});
                if (city != null) rows.add(new Object[]{"cityTitle", city, 0});
                JSONObject a = data.optJSONObject("action");
                if (a != null) rows.add(new Object[]{"cta", a, 0});
                JSONObject h = data.optJSONObject("layout_hints");
                if (h != null) hints = h;
                JSONArray items = data.optJSONArray("profiles");
                for (int k = 0; items != null && k < items.length(); k++) { JSONObject p = items.optJSONObject(k); if (p == null) continue; rows.add(new Object[]{"card", p, k}); n++; if (isVideo(p)) v++; }
            }
            cardRows.clear();
            headerRows = 0;
            for (Object[] r : rows) if ("card".equals(r[0])) cardRows.add(r); else headerRows++;
            boolean hasBackRow = false;
            for (Object[] r : rows) if ("back".equals(r[0])) hasBackRow = true;
            roundBack = slug != null && !hasBackRow; // the site's own back link replaces the round button
            applyInsets();
            buildFloating();
            if (!searchQ.isEmpty()) { rows.subList(headerRows, rows.size()).clear(); rows.addAll(filtered()); }
            columns = Math.max(1, Math.min(4, hints.optInt("columns", 2)));
            glm.setSpanCount(columns);
            title.setText(screenTitle);
            PriveDebugLog.log("nativesite: " + logName() + " loaded, " + rows.size() + " rows, " + n + " profiles (" + v + " video)");
            adapter.notifyDataSetChanged();
            askGroupStatus();
            // t3232: the video cards start once laid out (the attach-time check ran before the cards had their place)
            list.post(this::updateVideos);
            list.postDelayed(this::updateVideos, 600);
            list.postDelayed(this::updateVideos, 1800); // after portraits.js fills missing clips
        }

        List<Object[]> filtered() {
            List<Object[]> out = new ArrayList<>();
            String q = searchQ.trim().toLowerCase(java.util.Locale.ROOT);
            int k = 0;
            for (Object[] r : cardRows) {
                JSONObject p = (JSONObject) r[1];
                String hay = (p.optString("name") + " " + p.optString("country") + " " + p.optString("subtitle") + " " + p.optString("meta") + " " + p.optString("city")).toLowerCase(java.util.Locale.ROOT);
                if (q.isEmpty() || hay.contains(q)) out.add(new Object[]{"card", p, k++});
            }
            return out;
        }

        void applySearch(String q) {
            searchQ = q == null ? "" : q;
            int old = rows.size() - headerRows;
            rows.subList(headerRows, rows.size()).clear();
            List<Object[]> f = filtered();
            rows.addAll(f);
            adapter.notifyItemRangeRemoved(headerRows, old);
            adapter.notifyItemRangeInserted(headerRows, f.size());
        }

        // t3232 (b29): old-layout Home (live site without the website layout): cards of the Home + every city page, filtered here
        JSONObject legacyRaw;
        final List<JSONObject> legacyExtra = new ArrayList<>();
        final Map<String, List<String>> legacyCities = new HashMap<>();
        boolean legacyExtraAsked;

        JSONObject legacyData() {
            String title = null;
            try { PriveSiteBrowserActivity tab = PriveSiteBrowserActivity.websiteTab(); if (tab != null) title = tab.pageTitle(); } catch (Throwable ignore) {}
            return PriveNativeSiteLegacy.adapt(legacyRaw, legacyExtra, legacyCities, query, PriveNativeSiteLegacy.brand(title, host.manifest.origin));
        }

        void loadLegacyExtra() {
            if (legacyExtraAsked || legacyRaw == null) return;
            legacyExtraAsked = true;
            final List<JSONObject> cs = PriveNativeSiteLegacy.cities(legacyRaw);
            if (cs.isEmpty()) return;
            Utilities.globalQueue.postRunnable(() -> {
                final List<JSONObject> more = new ArrayList<>();
                final Map<String, List<String>> by = new HashMap<>();
                for (JSONObject c : cs) {
                    String sl = c.optString("slug");
                    String ep = PriveNativeSite.endpoint(host.manifest, "city", sl);
                    if (ep == null) continue;
                    JSONObject r = PriveNativeSite.fetch(host.manifest, ep);
                    JSONObject d = r != null && r.optBoolean("ok") ? r.optJSONObject("data") : null;
                    JSONArray ps = d != null ? d.optJSONArray("profiles") : null;
                    List<String> ids = new ArrayList<>();
                    for (int k = 0; ps != null && k < ps.length(); k++) { JSONObject p = ps.optJSONObject(k); if (p == null) continue; ids.add(p.optString("id")); more.add(p); }
                    by.put(sl, ids);
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (legacyRaw == null) return;
                    legacyExtra.clear(); legacyExtra.addAll(more);
                    legacyCities.clear(); legacyCities.putAll(by);
                    PriveDebugLog.log("nativesite: home (site layout on the phone) + " + more.size() + " city cards");
                    rebuildKeepScroll();
                });
            });
        }

        void rebuildKeepScroll() {
            android.os.Parcelable st = glm.onSaveInstanceState();
            build(legacyData());
            if (st != null) glm.onRestoreInstanceState(st);
        }

        void setQuery(String param, String value, String why) {
            if (param == null || param.isEmpty()) return;
            if (value == null || value.isEmpty()) query.remove(param); else query.put(param, value);
            if (legacyRaw != null && !"lang".equals(param)) { PriveDebugLog.log("nativesite: " + why + " " + param + "=" + (value == null ? "" : value) + " -> filtered here"); rebuildKeepScroll(); return; }
            PriveDebugLog.log("nativesite: " + why + " " + param + "=" + (value == null ? "" : value) + " -> re-read");
            load();
        }

        void buildFloating() {
            if (floatBox == null) return;
            floatBox.removeAllViews();
            boolean d = host.dark;
            for (int i = 0; floating != null && i < floating.length(); i++) {
                final JSONObject f = floating.optJSONObject(i);
                if (f == null) continue;
                if ((hasHeader || slug != null) && isGroup(f)) continue; // b29 (Mark 13:29): shown as the gold chip (city header row / under the Home header)
                LinearLayout b = new LinearLayout(getContext());
                b.setGravity(Gravity.CENTER_VERTICAL);
                b.setPadding(dp(14), 0, dp(16), 0);
                b.setBackground(goldFill(dp(22)));
                b.setElevation(dp(4));
                b.addView(new Icon(getContext(), "chat", INK), new LinearLayout.LayoutParams(dp(18), dp(18)));
                TextView t = text(getContext(), f.optString("label"), 13, true, INK, 0, false);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2); tl.leftMargin = dp(8);
                b.addView(t, tl);
                b.setContentDescription(f.optString("label"));
                b.setOnClickListener(v -> openFloating(f));
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, dp(44)); bl.topMargin = dp(10);
                floatBox.addView(b, bl);
            }
            if (topBtn.getParent() != null) ((ViewGroup) topBtn.getParent()).removeView(topBtn);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(44), dp(44)); tl.topMargin = dp(10);
            floatBox.addView(topBtn, 0, tl);
            if (!scrollTopOn) topBtn.setVisibility(GONE);
        }

        boolean hasHeader;

        /** b29 (Mark 13:29): the Models' group entry of this site (this page's floating list, else the one Home had). */
        JSONObject groupEntry() {
            for (int i = 0; floating != null && i < floating.length(); i++) {
                JSONObject f = floating.optJSONObject(i);
                if (f != null && isGroup(f)) { host.groupEntry = f; return f; }
            }
            return host.groupEntry;
        }
        boolean isGroup(JSONObject f) {
            String ic = f.optString("icon", ""), lb = f.optString("label", "").toLowerCase();
            return "group".equals(ic) || "users".equals(ic) || lb.contains("group");
        }
        View groupChip(Context c, java.util.List<String> avatars) {
            final JSONObject f = groupEntry();
            if (f == null) return null;
            int unread = host.groupUnread >= 0 ? host.groupUnread : f.optInt("unread", f.optInt("badge", 0));
            PriveGroupChip chip = new PriveGroupChip(c, f.optString("label", "Models' group"), avatars, unread);
            chip.setTag("prive-group-inline");
            chip.setOnClickListener(v -> { PriveDebugLog.log("nativesite: header " + f.optString("label") + " -> native chat (chip, " + chip.avatarsShown() + " avatars)"); openFloating(f); });
            return chip;
        }
        java.util.List<String> cityAvatars() {
            java.util.List<String> out = new java.util.ArrayList<>(), off = new java.util.ArrayList<>();
            for (Object[] r : cardRows) {
                JSONObject p = (JSONObject) r[1];
                JSONObject m = p.optJSONObject("media");
                String u = m != null ? resolve(m.optString("poster", null)) : null;
                if (u == null) continue;
                (p.optBoolean("online") ? out : off).add(u);
            }
            out.addAll(off);
            return out.size() > 3 ? out.subList(0, 3) : out;
        }
        java.util.List<String> homeAvatars() { return cityAvatars(); }

        /** spec 4.4: GET /api/me/model-group/status on the page's session, at most once a minute: chip for models/team + unread badge. */
        void askGroupStatus() {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - host.groupAskedAt < 60000 && host.groupAskedAt != 0) { applyGroupStatus(); return; }
            host.groupAskedAt = now;
            // slug "me": the page bridge only takes a slug-shaped id (an empty one was refused, so the status was never asked)
            PriveNativeSiteActions.act("mgstatus", "me", new JSONObject(), (ok, data, err, st) -> {
                if (!ok || data == null) { PriveDebugLog.log("nativesite: model-group status not read (" + err + ")"); host.groupAskedAt = 0; if (++host.groupTries <= 3) host.postDelayed(this::askGroupStatus, 6000); return; }
                host.groupTries = 0;
                host.groupHas = data.optBoolean("has");
                host.groupUnread = host.groupHas ? data.optInt("unread", 0) : -1;
                PriveDebugLog.log("nativesite: model-group status " + (host.groupHas ? "yes, unread " + host.groupUnread : "no (" + data.optInt("status") + ")"));
                applyGroupStatus();
                host.groupFloatUpdate("status");
            });
        }
        void applyGroupStatus() {
            if (host.groupHas && groupEntry() == null) {
                try { host.groupEntry = new JSONObject().put("label", "Models' group").put("icon", "group").put("open", new JSONObject().put("web", "/?mpmg=group")); } catch (Exception ignore) {}
            }
            if (groupEntry() == null) return;
            if (slug == null) {
                boolean has = false; int hi = -1;
                for (int i = 0; i < rows.size(); i++) { if ("groupChip".equals(rows.get(i)[0])) has = true; if ("siteHeader".equals(rows.get(i)[0])) hi = i; }
                if (!has && hi >= 0) { rows.add(hi + 1, new Object[]{"groupChip", new JSONObject(), 0}); headerRows++; adapter.notifyItemInserted(hi + 1); return; }
            }
            adapter.notifyItemRangeChanged(0, Math.max(1, headerRows));
        }

        /** b29 (Mark 12:58): a floating button (e.g. Models' group) as a round header button, the same style as the theme switch. */
        View headerFloat(Context c, final JSONObject f) {
            String ic = f.optString("icon", "group");
            Icon g = new Icon(c, "group".equals(ic) || ic.isEmpty() ? "group" : ic, 0xFF0C0A06);
            g.setPadding(dp(5), dp(5), dp(5), dp(5));
            GradientDrawable tb = new GradientDrawable(); tb.setShape(GradientDrawable.OVAL); tb.setColor(0xFFE8B04A); tb.setStroke(Math.max(1, dp(1)), 0xFFC47A20);
            g.setBackground(tb);
            g.setContentDescription(f.optString("label", "Group"));
            g.setOnClickListener(v -> { PriveDebugLog.log("nativesite: header " + f.optString("label") + " -> native chat"); openFloating(f); });
            return g;
        }

        void openFloating(JSONObject f) {
            JSONObject o = f.optJSONObject("open");
            if (o == null) return;
            String chat = o.optString("chat", "");
            if (host.openNativeChat(chat, "floating " + f.optString("label"))) return;
            // b29 spec 4.4 (same as iPhone): Models' group without a chat id -> the app's chat list entry for this website with
            // kind "group" / title "Models' group" opens natively; none -> refresh the list once (2 s), then the website's group screen
            if (isGroup(f) && host.openGroupChat("floating " + f.optString("label"))) return;
            if (isGroup(f) && chat.isEmpty()) {
                try { PriveWebsiteChats.refresh(); } catch (Throwable ignore) {}
                final String web = resolve(o.optString("web", null));
                host.postDelayed(() -> { if (!host.openGroupChat("floating " + f.optString("label") + " (after refresh)")) host.openWeb(web, "floating " + f.optString("label")); }, 2000);
                return;
            }
            host.openWeb(resolve(o.optString("web", null)), "floating " + f.optString("label"));
        }

        void pickFrom(View anchor, JSONArray opts, java.util.function.Consumer<JSONObject> done) {
            if (opts == null || opts.length() == 0) return;
            android.widget.PopupMenu pm = new android.widget.PopupMenu(getContext(), anchor);
            for (int i = 0; i < opts.length(); i++) { JSONObject o = opts.optJSONObject(i); if (o != null) pm.getMenu().add(0, i, i, (o.optBoolean("selected") ? "✓ " : "") + o.optString("label")); }
            pm.setOnMenuItemClickListener(mi -> { done.accept(opts.optJSONObject(mi.getItemId())); return true; });
            pm.show();
        }

        static String selectedLabel(JSONArray opts, String dflt) {
            for (int i = 0; opts != null && i < opts.length(); i++) { JSONObject o = opts.optJSONObject(i); if (o != null && o.optBoolean("selected")) return o.optString("label", dflt); }
            return dflt;
        }

        static boolean isVideo(JSONObject p) { JSONObject m = p.optJSONObject("media"); return m != null && "video".equals(m.optString("kind")) && m.optString("video", "").length() > 0; }

        void setActive(boolean on) { active = on; updateVideos(); if (on) applyStatus(); }

        /** slice 3 fix: dark status-bar icons on the light (day) native pages, light ones at night (the website tab sets light icons for its dark page). */
        void applyStatus() {
            if (!active || host.getVisibility() != VISIBLE) return;
            host.setNativeStatus(!host.dark);
        }

        void updateVideos() {
            int playing = 0;
            int top = host.topInset, bottom = getHeight() - host.bottomInset;
            for (Card c : attached) {
                if (!c.hasVideo()) continue;
                int t = c.getTop() + c.cardTop(), b = t + c.cardHeight();
                int vis = Math.min(b, bottom) - Math.max(t, top);
                if (active && host.getVisibility() == VISIBLE && vis > c.cardHeight() / 2 && playing < 4) { c.playVideo(); playing++; }
                else c.stopVideo();
            }
        }

        void debugScroll(int y) { list.scrollBy(0, dp(y)); }

        String resolve(String s) { return s == null || s.isEmpty() ? null : PriveSiteManifest.resolve(host.manifest.origin, s); }

        // ---------------- rows

        class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
            final List<String> types = new ArrayList<>();
            @Override public int getItemCount() { return rows.size(); }
            @Override public int getItemViewType(int pos) {
                String t = (String) rows.get(pos)[0];
                int i = types.indexOf(t);
                if (i < 0) { types.add(t); i = types.size() - 1; }
                return "card".equals(t) ? 1000 : i;
            }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                View v = type == 1000 ? new Card(parent.getContext(), Screen.this) : new FrameLayout(parent.getContext());
                v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerView.ViewHolder(v) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int pos) {
                Object[] r = rows.get(pos);
                if (h.itemView instanceof Card) { ((Card) h.itemView).bind((JSONObject) r[1]); return; }
                FrameLayout f = (FrameLayout) h.itemView;
                f.removeAllViews();
                String prev = pos > 0 ? (String) rows.get(pos - 1)[0] : null;
                f.addView(section((String) r[0], (JSONObject) r[1], prev));
            }
        }

        /** Gap above a block (website spacing, SITE-MEASUREMENTS.md section 3). */
        static int gapBefore(String prev, String t) {
            if (prev == null) return "back".equals(t) ? 15 : 0;
            switch (prev + ">" + t) {
                case "hero>head": return 31;
                case "head>search": return 18;
                case "search>select": return 10;
                case "select>chips": return 22;
                case "chips>pills": return 27;
                case "back>cityTitle": return 16;
                case "cityTitle>cta": return 14;
                default: return 24;
            }
        }

        View section(String t, JSONObject s, String prev) {
            final Context c = getContext();
            final boolean d = host.dark;
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(0, dp(gapBefore(prev, t)), 0, "cards".equals(t) ? 0 : 0);
            switch (t) {
                case "hero": {
                    col.setPadding(0, dp(24), 0, dp(24));
                    col.addView(text(c, s.optString("eyebrow"), 9.5f, false, goldText(d), 1.9f, true));
                    SpannableStringBuilder sb = new SpannableStringBuilder(s.optString("title"));
                    String acc = s.optString("title_accent", "");
                    if (!acc.isEmpty()) { int st = sb.length() + 1; sb.append("\n").append(acc); sb.setSpan(new ForegroundColorSpan(goldText(d)), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                    TextView h1 = text(c, sb, 24, true, text(d), 0, false);
                    h1.setLineSpacing(dp(2), 1f);
                    col.addView(h1, lp(-1, -2, 12));
                    if (s.optString("subtitle").length() > 0) col.addView(text(c, s.optString("subtitle"), 13, false, muted(d), 0, false), lp(-1, -2, 12));
                    JSONObject a = s.optJSONObject("action");
                    if (a != null) {
                        TextView b = text(c, a.optString("label"), 14, true, INK, 0, false);
                        b.setGravity(Gravity.CENTER);
                        b.setPadding(dp(28), 0, dp(28), 0);
                        b.setMinWidth(dp(181));
                        b.setBackground(goldFill(dp(22)));
                        final String u = resolve(a.optJSONObject("open") != null ? a.optJSONObject("open").optString("web", null) : null);
                        b.setOnClickListener(v -> host.openWeb(u, "hero action"));
                        col.addView(b, lp(-2, 44, 18));
                    }
                    break;
                }
                case "head":
                    col.addView(text(c, s.optString("eyebrow"), 9.5f, false, goldText(d), 1.9f, true));
                    col.addView(text(c, s.optString("title"), 19.5f, true, text(d), 0, false), lp(-1, -2, 6));
                    break;
                case "siteHeader": {
                    col.setPadding(0, dp(8), 0, 0);
                    LinearLayout row = new LinearLayout(c);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    JSONObject logo = s.optJSONObject("logo");
                    TextView lg = text(c, logo != null ? logo.optString("text", "") : "", 18, true, goldText(d), 0, false);
                    row.addView(lg, new LinearLayout.LayoutParams(0, -2, 1f));
                    if (s.optBoolean("theme")) {
                        // t3232 (Mark 10:53): the website's switch: 28 px gold circle, gold-brown ring, dark sun (night) / moon (day) icon
                        Icon th = new Icon(c, d ? "sun" : "moon", 0xFF0C0A06);
                        th.setPadding(dp(6), dp(6), dp(6), dp(6));
                        GradientDrawable tb = new GradientDrawable(); tb.setShape(GradientDrawable.OVAL); tb.setColor(0xFFE8B04A); tb.setStroke(Math.max(1, dp(1)), 0xFFC47A20);
                        th.setBackground(tb);
                        th.setContentDescription(d ? "Switch to light theme" : "Switch to dark theme");
                        th.setOnClickListener(v -> { PriveDebugLog.log("nativesite: header theme -> " + (d ? "day" : "night")); PriveWelcomeHooks.setAppTheme(!d); for (int k = 1; k <= 4; k++) host.postDelayed(host::requestLayout, 250L * k); }); // the native pages re-check the theme on layout
                        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(28), dp(28)); l.leftMargin = dp(8); l.rightMargin = dp(0);
                        row.addView(th, l);
                    }
                    JSONObject coins = s.optJSONObject("coins");
                    if (coins != null) {
                        TextView cp = text(c, coins.optString("label") + "  +", 13, true, INK, 0, false);
                        cp.setGravity(Gravity.CENTER);
                        cp.setPadding(dp(12), 0, dp(12), 0);
                        cp.setBackground(goldFill(dp(18)));
                        final JSONObject co = coins.optJSONObject("open");
                        cp.setOnClickListener(v -> host.openWeb(resolve(co != null ? co.optString("web", null) : null), "header coins"));
                        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, dp(36)); l.leftMargin = dp(8);
                        row.addView(cp, l);
                    }
                    final JSONObject lang = s.optJSONObject("language");
                    if (lang != null) {
                        TextView lp2 = text(c, lang.optString("label", "EN"), 12, true, text(d), 0, false);
                        lp2.setGravity(Gravity.CENTER);
                        lp2.setPadding(dp(10), 0, dp(10), 0);
                        lp2.setBackground(rounded(field(d), dp(18), line(d)));
                        lp2.setContentDescription("Language");
                        lp2.setOnClickListener(v -> pickFrom(v, lang.optJSONArray("options"), o -> setQuery(lang.optString("param", "lang"), o.optString("value"), "language")));
                        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, dp(36)); l.leftMargin = dp(8);
                        row.addView(lp2, l);
                    }
                    col.addView(row, lp(-1, 40, 0));
                    break;
                }
                case "search": {
                    LinearLayout row = new LinearLayout(c);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), 0, dp(14), 0);
                    row.setBackground(rounded(field(d), dp(12), line(d)));
                    row.addView(new Icon(c, "search", muted(d)), new LinearLayout.LayoutParams(dp(16), dp(16)));
                    android.widget.EditText ph = new android.widget.EditText(c);
                    ph.setHint(s.optString("placeholder"));
                    ph.setHintTextColor(muted(d));
                    ph.setTextColor(text(d));
                    ph.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                    ph.setBackground(null);
                    ph.setSingleLine(true);
                    ph.setPadding(0, 0, 0, 0);
                    ph.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
                    ph.setText(searchQ);
                    ph.setContentDescription("Search");
                    ph.addTextChangedListener(new android.text.TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence a, int b, int cc, int e) { }
                        @Override public void onTextChanged(CharSequence a, int b, int cc, int e) { }
                        @Override public void afterTextChanged(android.text.Editable e) { String q = e.toString(); if (!q.equals(searchQ)) { applySearch(q); PriveDebugLog.log("nativesite: search '" + q.length() + " chars' -> " + (rows.size() - headerRows) + " cards"); } }
                    });
                    ph.setOnEditorActionListener((v, a, e) -> { AndroidUtilities.hideKeyboard(v); return true; });
                    LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, -1);
                    pl.leftMargin = dp(8);
                    row.addView(ph, pl);
                    col.addView(row, lp(-1, 46, 0));
                    break;
                }
                case "select": {
                    if (s.optString("eyebrow").length() > 0) col.addView(text(c, s.optString("eyebrow"), 9.5f, false, goldText(d), 1.9f, true), lp(-1, -2, 0));
                    LinearLayout line2 = new LinearLayout(c);
                    line2.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout row = new LinearLayout(c);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), 0, dp(14), 0);
                    row.setBackground(rounded(field(d), dp(10), line(d)));
                    final JSONArray opts = s.optJSONArray("options");
                    String sel = s.optString("label");
                    for (int i = 0; opts != null && i < opts.length(); i++) { JSONObject o = opts.optJSONObject(i); if (o != null && o.optBoolean("selected") && o.optString("value").length() > 0) sel = o.optString("label", sel); }
                    row.addView(text(c, sel, 13, true, text(d), 0, false), new LinearLayout.LayoutParams(0, -2, 1f));
                    row.addView(new Icon(c, "down", goldText(d)), new LinearLayout.LayoutParams(dp(12), dp(12)));
                    row.setContentDescription(sel);
                    final String param = s.optString("param");
                    if (opts != null && !param.isEmpty()) row.setOnClickListener(v -> pickFrom(v, opts, o -> setQuery(param, o.optString("value"), "select")));
                    line2.addView(row, new LinearLayout.LayoutParams(dp(191), dp(40)));
                    final JSONObject act = s.optJSONObject("action");
                    if (act != null) {
                        FrameLayout ab = new FrameLayout(c);
                        ab.setBackground(goldFill(dp(10)));
                        ab.addView(new Icon(c, "calendar", INK), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
                        ab.setContentDescription(act.optString("label", "More"));
                        final JSONArray ao = act.optJSONArray("options");
                        ab.setOnClickListener(v -> pickFrom(v, ao, o -> setQuery(act.optString("param"), o.optString("value"), "select action")));
                        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(40), dp(40)); al.leftMargin = dp(8);
                        line2.addView(ab, al);
                    }
                    col.addView(line2, lp(-1, 40, s.optString("eyebrow").length() > 0 ? 6 : 0));
                    break;
                }
                case "chips": {
                    LinearLayout row = new LinearLayout(c);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    if (s.optString("label").length() > 0) {
                        TextView l = text(c, s.optString("label"), 9.5f, false, muted(d), 1.9f, true);
                        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
                        ll.rightMargin = dp(10);
                        row.addView(l, ll);
                    }
                    JSONArray items = s.optJSONArray("items");
                    final List<TextView> chips = new ArrayList<>();
                    for (int i = 0; items != null && i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) continue;
                        final TextView ch = text(c, ("heart".equals(it.optString("icon")) ? "♡ " : "") + it.optString("label"), 12, true, 0, 0, false);
                        ch.setGravity(Gravity.CENTER);
                        ch.setPadding(dp(12), 0, dp(12), 0);
                        chips.add(ch);
                        styleChip(ch, it.optBoolean("selected"), d);
                        final String cparam = s.optString("param"), cval = it.optString("value");
                        ch.setContentDescription(it.optString("label"));
                        ch.setOnClickListener(v -> { for (TextView o : chips) styleChip(o, o == ch, d); if (!cparam.isEmpty()) setQuery(cparam, cval, "chip"); });
                        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(31));
                        cl.rightMargin = dp(6);
                        row.addView(ch, cl);
                    }
                    col.addView(row, lp(-1, 31, 0));
                    break;
                }
                case "pills": {
                    LinearLayout row = new LinearLayout(c);
                    final String pparam = s.optString("param");
                    JSONArray items = s.optJSONArray("items");
                    for (int i = 0; items != null && i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) continue;
                        LinearLayout.LayoutParams pl;
                        View v;
                        if (it.optString("label").isEmpty()) {
                            FrameLayout f = new FrameLayout(c);
                            f.setBackground(rounded(field(d), dp(14), line(d)));
                            f.addView(new Icon(c, "calendar", goldText(d)), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
                            v = f;
                            pl = new LinearLayout.LayoutParams(dp(40), dp(40));
                        } else {
                            String dot = it.optString("dot", "");
                            SpannableStringBuilder sb = new SpannableStringBuilder();
                            if (!dot.isEmpty()) { sb.append("● "); sb.setSpan(new ForegroundColorSpan("red".equals(dot) ? 0xFFE5484D : 0xFF2FBF71), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                            sb.append(it.optString("label"));
                            String cnt = it.optString("count", "");
                            if (!cnt.isEmpty()) { int st = sb.length() + 2; sb.append("  ").append(cnt); sb.setSpan(new ForegroundColorSpan(goldText(d)), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                            TextView tv = text(c, sb, 13, true, text(d), 0, false);
                            tv.setGravity(Gravity.CENTER);
                            tv.setPadding(dp(16), 0, dp(16), 0);
                            tv.setMinWidth(dp(87));
                            final boolean on = it.optBoolean("selected");
                            tv.setBackground(on ? goldFill(dp(20)) : rounded(field(d), dp(20), line(d)));
                            if (on) tv.setTextColor(INK);
                            tv.setContentDescription(it.optString("label"));
                            final String pval = it.optString("value");
                            if (!pparam.isEmpty() && !pval.isEmpty()) tv.setOnClickListener(x -> setQuery(pparam, on ? "" : pval, "filter"));
                            v = tv;
                            pl = new LinearLayout.LayoutParams(-2, dp(40));
                        }
                        pl.rightMargin = dp(8);
                        row.addView(v, pl);
                    }
                    Flow fw = new Flow(c, dp(8), dp(8)); // t290: rows wrap, no sideways scroll
                    while (row.getChildCount() > 0) { View ch = row.getChildAt(0); ViewGroup.LayoutParams l0 = ch.getLayoutParams(); row.removeViewAt(0); fw.addView(ch, new ViewGroup.MarginLayoutParams(l0.width, l0.height)); }
                    col.addView(fw, new LinearLayout.LayoutParams(-1, -2));
                    break;
                }
                case "cities": {
                    if (s.optString("title").length() > 0) col.addView(text(c, s.optString("title"), 19.5f, true, text(d), 0, false));
                    JSONArray items = s.optJSONArray("items");
                    LinearLayout row = null;
                    for (int i = 0; items != null && i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) continue;
                        if (row == null || row.getChildCount() == 3) { row = new LinearLayout(c); col.addView(row, lp(-1, 36, row == null && col.getChildCount() == 0 ? 0 : 10)); }
                        SpannableStringBuilder sb = new SpannableStringBuilder(it.optString("name"));
                        if (it.has("count")) { int st = sb.length() + 2; sb.append("  ").append(String.valueOf(it.optInt("count"))); sb.setSpan(new ForegroundColorSpan(muted(d)), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                        TextView tv = text(c, sb, 13, true, text(d), 0, false);
                        tv.setGravity(Gravity.CENTER);
                        tv.setPadding(dp(14), 0, dp(14), 0);
                        tv.setBackground(rounded(field(d), dp(18), line(d)));
                        final String sl = it.optString("slug");
                        tv.setOnClickListener(v -> host.openCity(sl));
                        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, dp(36));
                        pl.rightMargin = dp(8);
                        row.addView(tv, pl);
                    }
                    break;
                }
                case "back": {
                    TextView b = text(c, "← " + s.optString("label"), 13, true, goldText(d), 0, false);
                    b.setOnClickListener(v -> host.pop());
                    col.addView(b, lp(-2, 20, 0));
                    break;
                }
                case "cityTitle": {
                    final LinearLayout left = new LinearLayout(c);
                    left.setOrientation(LinearLayout.VERTICAL);
                    left.addView(text(c, s.optString("eyebrow"), 9.5f, false, goldText(d), 1.9f, true));
                    final TextView nm = text(c, s.optString("name"), 24, true, text(d), 0, false);
                    nm.setSingleLine(true);
                    left.addView(nm, lp(-2, -2, 6));
                    if (s.optString("count_label").length() > 0) left.addView(text(c, s.optString("count_label"), 12, false, muted(d), 0, false), lp(-2, -2, 8));
                    final View chip = groupChip(c, cityAvatars());
                    if (chip == null) { col.addView(left, new LinearLayout.LayoutParams(-1, -2)); break; }
                    // b29 (Mark 13:29): Models' group chip on the right of the city header row; the title keeps one line (the chip gives way)
                    FrameLayout row = new FrameLayout(c) {
                        @Override protected void onMeasure(int wms, int hms) {
                            int w = MeasureSpec.getSize(wms);
                            left.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                            int room = Math.max(0, w - left.getMeasuredWidth() - dp(12));
                            chip.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(40), MeasureSpec.EXACTLY));
                            boolean fits = chip.getMeasuredWidth() <= room && room >= dp(96);
                            chip.setVisibility(fits ? VISIBLE : GONE);
                            if (!fits) PriveDebugLog.log("nativesite: group chip hidden (no room next to the city title)");
                            setMeasuredDimension(w, Math.max(left.getMeasuredHeight(), dp(40)));
                        }
                        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
                            left.layout(0, 0, left.getMeasuredWidth(), left.getMeasuredHeight());
                            if (chip.getVisibility() == VISIBLE) {
                                // centred on the name + count block, like the website
                                int cy = nm.getTop() + (left.getMeasuredHeight() - nm.getTop()) / 2;
                                int top = Math.max(0, cy - chip.getMeasuredHeight() / 2);
                                chip.layout(r - l - chip.getMeasuredWidth(), top, r - l, top + chip.getMeasuredHeight());
                            }
                        }
                    };
                    row.addView(left);
                    row.addView(chip);
                    col.addView(row, new LinearLayout.LayoutParams(-1, -2));
                    break;
                }
                case "groupChip": { // Home: the chip right-aligned under the site header (the floating pill is gone)
                    View chip = groupChip(c, homeAvatars());
                    if (chip == null) break;
                    LinearLayout r = new LinearLayout(c);
                    r.setGravity(Gravity.END);
                    r.addView(chip, new LinearLayout.LayoutParams(-2, dp(40)));
                    col.addView(r, new LinearLayout.LayoutParams(-1, -2));
                    break;
                }
                case "cta": {
                    TextView b = text(c, s.optString("label"), 14, true, INK, 0, false);
                    b.setGravity(Gravity.CENTER);
                    b.setBackground(goldFill(dp(10)));
                    final String u = resolve(s.optJSONObject("open") != null ? s.optJSONObject("open").optString("web", null) : null);
                    b.setOnClickListener(v -> host.openWeb(u, "cta"));
                    col.addView(b, lp(220, 40, 0));
                    if ("cityTitle".equals(prev)) col.setPadding(0, dp(14), 0, dp(18));
                    break;
                }
            }
            if (!"hero".equals(t) && !"cta".equals(t)) {
                // last header row before the grid: the grid starts 24 (home) / 18 (city) lower
                int pos = -1;
                for (int i = 0; i < rows.size(); i++) if (rows.get(i)[1] == s) pos = i;
                if (pos >= 0 && pos + 1 < rows.size() && "card".equals(rows.get(pos + 1)[0])) col.setPadding(0, col.getPaddingTop(), 0, dp(slug == null ? 24 : 18));
            } else if ("cta".equals(t) && slug != null) {
                col.setPadding(0, col.getPaddingTop(), 0, dp(18));
            }
            return col;
        }

        static LinearLayout.LayoutParams lp(int w, int h, int top) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w > 0 ? dp(w) : w, h > 0 ? dp(h) : h);
            l.topMargin = dp(top);
            return l;
        }

        static void styleChip(TextView ch, boolean on, boolean d) {
            ch.setBackground(on ? rounded(ACCENT, dp(15.5f), 0) : rounded(0, dp(15.5f), line(d)));
            ch.setTextColor(on ? INK : text(d));
        }
    }

    /** t290: a simple wrapping row (filter pills). */
    static class Flow extends ViewGroup {
        final int hGap, vGap;
        Flow(Context c, int hGap, int vGap) { super(c); this.hGap = hGap; this.vGap = vGap; }
        @Override protected void onMeasure(int wms, int hms) {
            int max = MeasureSpec.getSize(wms), x = 0, y = 0, lineH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                LayoutParams l = v.getLayoutParams();
                v.measure(l.width > 0 ? MeasureSpec.makeMeasureSpec(l.width, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST),
                        l.height > 0 ? MeasureSpec.makeMeasureSpec(l.height, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += lineH + vGap; lineH = 0; }
                x += v.getMeasuredWidth() + hGap; lineH = Math.max(lineH, v.getMeasuredHeight());
            }
            setMeasuredDimension(max, y + lineH);
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int max = r - l, x = 0, y = 0, lineH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += lineH + vGap; lineH = 0; }
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
                x += v.getMeasuredWidth() + hGap; lineH = Math.max(lineH, v.getMeasuredHeight());
            }
        }
    }

    // ---------------------------------------------------------------- profile card

    static class Card extends FrameLayout implements TextureView.SurfaceTextureListener {
        final Screen screen;
        final FrameLayout card;
        final View placeholder;
        final TextView initials;
        final ImageView poster;
        TextureView texture;
        MediaPlayer player;
        Surface surface;
        final View shade;
        final TextView name, meta;
        final LinearLayout nameRow;
        final Icon verified;
        final TextView badge;
        TextView roundBadge, onlinePill;
        final FrameLayout tier;
        final FrameLayout heart;
        final Icon heartIcon;
        final LinearLayout pill;
        final TextView pillText;
        String videoUrl;
        boolean wantPlay;
        float aspect = 30f / 44f;
        int radius = dp(16);
        JSONObject bound;

        Card(Context c, Screen s) {
            super(c);
            screen = s;
            card = new FrameLayout(c);
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
            });
            card.setClipToOutline(true);
            addView(card);
            placeholder = new View(c);
            card.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
            initials = text(c, "", 34, true, 0xD9FFFFFF, 0, false);
            initials.setGravity(Gravity.CENTER);
            card.addView(initials, new FrameLayout.LayoutParams(-1, -1));
            poster = new ImageView(c);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(poster, new FrameLayout.LayoutParams(-1, -1));
            shade = new View(c);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0x9E000000}));
            card.addView(shade, new FrameLayout.LayoutParams(-1, -1, Gravity.BOTTOM));
            LinearLayout cap = new LinearLayout(c);
            cap.setOrientation(LinearLayout.VERTICAL);
            nameRow = new LinearLayout(c);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            name = text(c, "", 13, true, 0xFFF8F0DC, 0, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            nameRow.addView(name, new LinearLayout.LayoutParams(-2, -2));
            verified = new Icon(c, "verified", 0xFFF0C060);
            LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(dp(13), dp(13));
            vl.leftMargin = dp(4);
            nameRow.addView(verified, vl);
            cap.addView(nameRow);
            meta = text(c, "", 10, false, 0xD1FFFFFF, 0, false);
            meta.setSingleLine(true);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
            ml.topMargin = dp(3);
            cap.addView(meta, ml);
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.START);
            cl.leftMargin = dp(10); cl.bottomMargin = dp(10); cl.rightMargin = dp(44);
            card.addView(cap, cl);
            badge = text(c, "", 11, true, INK, 0, false);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(dp(49));
            badge.setPadding(dp(9), 0, dp(9), 0);
            badge.setBackground(goldFill(dp(7)));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, dp(22), Gravity.TOP | Gravity.START);
            bl.leftMargin = dp(7); bl.topMargin = dp(7);
            card.addView(badge, bl);
            tier = new FrameLayout(c);
            tier.addView(new Icon(c, "crown", 0x8C000000), new FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER));
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(dp(35), dp(35), Gravity.TOP | Gravity.END);
            tl.rightMargin = dp(8); tl.topMargin = dp(7);
            card.addView(tier, tl);
            roundBadge = text(c, "", 8.5f, true, INK, 0.3f, false); // t290: TRANS round medallion top-right
            roundBadge.setGravity(Gravity.CENTER);
            roundBadge.setBackground(goldOval());
            FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.TOP | Gravity.END);
            rl.rightMargin = dp(8); rl.topMargin = dp(7);
            card.addView(roundBadge, rl);
            onlinePill = text(c, "● ONLINE", 9.5f, true, 0xFFFFFFFF, 0.6f, false); // t290: green ONLINE pill over the image
            onlinePill.setPadding(dp(7), dp(2), dp(7), dp(2));
            onlinePill.setBackground(rounded(0xCC0C0905, dp(9), 0));
            FrameLayout.LayoutParams ol = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            ol.leftMargin = dp(10); ol.bottomMargin = dp(52);
            card.addView(onlinePill, ol);
            heart = new FrameLayout(c);
            heart.setBackground(rounded(0x940C0905, dp(14.5f), 0));
            heartIcon = new Icon(c, "heart", 0xEBFFFFFF);
            heart.addView(heartIcon, new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
            FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(29), dp(29), Gravity.BOTTOM | Gravity.END);
            hl.rightMargin = dp(8); hl.bottomMargin = dp(8);
            card.addView(heart, hl);
            pill = new LinearLayout(c);
            pill.setGravity(Gravity.CENTER);
            // b29 (Mark 12:55, HOT VIDEOS option A): a 40dp gold-gradient button as wide as the card, dark text, film icon, chevron
            pill.addView(new Icon(c, "clap", HV_INK), new LinearLayout.LayoutParams(dp(17), dp(17)));
            pillText = text(c, "", 12f, true, HV_INK, 0.96f, false); // .08em at 12
            pillText.setSingleLine(true);
            LinearLayout.LayoutParams pt = new LinearLayout.LayoutParams(-2, -2);
            pt.leftMargin = dp(7);
            pill.addView(pillText, pt);
            TextView chev = text(c, "\u203A", 16f, true, HV_INK, 0f, false);
            LinearLayout.LayoutParams ct = new LinearLayout.LayoutParams(-2, -2);
            ct.leftMargin = dp(7);
            pill.addView(chev, ct);
            pill.setContentDescription("HOT VIDEOS");
            pill.setOnTouchListener((v, e) -> { // pressed: scale .97, brightness 1.06
                int a = e.getActionMasked();
                if (a == android.view.MotionEvent.ACTION_DOWN) { v.setScaleX(0.97f); v.setScaleY(0.97f); v.setAlpha(0.94f); }
                else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) { v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f); }
                return false;
            });
            addView(pill);
            pill.setOnClickListener(v -> { // t290: HOT VIDEOS pill -> native profile at its Videos
                if (bound == null) return;
                PriveDebugLog.log("nativesite: hot videos pill (" + bound.optString("id") + ")");
                screen.host.openProfileVideos(bound.optString("id"), screen.resolve(bound.optString("web_url", null)));
            });
            setOnClickListener(v -> {
                if (bound == null) return;
                PriveDebugLog.log("nativesite: profile tapped (" + bound.optString("id") + ")");
                screen.host.openProfile(bound.optString("id"), screen.resolve(bound.optString("web_url", null)));
            });
        }

        static final int HV_INK = 0xFF1B1300, HV_H = 40;

        void bind(JSONObject p) {
            stopVideo();
            bound = p;
            boolean d = screen.host.dark;
            String a = screen.hints.optString("card_aspect", "30:44");
            try { String[] x = a.split("[:/]"); aspect = Float.parseFloat(x[0].trim()) / Float.parseFloat(x[1].trim()); } catch (Exception e) { aspect = 30f / 44f; }
            radius = dp((float) screen.hints.optDouble("corner_radius", 16));
            JSONObject av = p.optJSONObject("avatar");
            int pi = Math.abs(av != null ? av.optInt("palette") : 0) % PAL.length;
            placeholder.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, PAL[pi]));
            initials.setText(av != null ? av.optString("initials") : "");
            JSONObject m = p.optJSONObject("media");
            String ps = m != null ? m.optString("poster", null) : null;
            if (ps == null && av != null && "url".equals(av.optString("kind"))) ps = av.optString("url", null);
            String purl = screen.resolve(ps);
            poster.setImageDrawable(null);
            if (purl != null) loadImage(purl, poster); else poster.setTag(null);
            videoUrl = Screen.isVideo(p) ? screen.resolve(m.optString("video")) : null;
            String avc = PriveNativeSite.avatarClip(p.optString("id", null)); // t3232: the website's order: her avatar clip, else her living-portrait face clip
            if (avc != null) videoUrl = screen.resolve(avc);
            if (videoUrl == null) videoUrl = screen.resolve(PriveNativeSite.lpFace(p.optString("id", null)));
            name.setText(p.optString("name"));
            verified.setVisibility(p.optBoolean("verified") ? VISIBLE : GONE);
            String fl = flag(p.optString("flag", null));
            String mt = p.optString("meta", p.optString("subtitle", ""));
            meta.setText(fl.isEmpty() ? mt : fl + " " + mt);
            JSONArray bs = p.optJSONArray("badges");
            JSONObject b0 = null, bRound = null;
            for (int i = 0; bs != null && i < bs.length(); i++) {
                JSONObject b = bs.optJSONObject(i);
                if (b == null) continue;
                if ("round".equals(b.optString("style")) || "top-right".equals(b.optString("position"))) { if (bRound == null) bRound = b; }
                else if (b0 == null) b0 = b;
            }
            badge.setVisibility(b0 != null ? VISIBLE : GONE);
            if (b0 != null) badge.setText(b0.optString("text"));
            roundBadge.setVisibility(bRound != null ? VISIBLE : GONE);
            if (bRound != null) roundBadge.setText(bRound.optString("text"));
            onlinePill.setVisibility(p.optBoolean("online") ? VISIBLE : GONE);
            if (p.optBoolean("online")) { SpannableStringBuilder ob = new SpannableStringBuilder("● ONLINE"); ob.setSpan(new ForegroundColorSpan(0xFF2FBF71), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); onlinePill.setText(ob); }
            String t = p.optString("tier", "");
            if (t.isEmpty() || bRound != null) tier.setVisibility(GONE);
            else {
                int[] cols = "silver".equals(t) ? new int[]{0xFFF2F2F2, 0xFFB9BEC6, 0xFF7D838C} : "diamond".equals(t) ? new int[]{0xFFE6F4FF, 0xFF9AD0FF, 0xFF5B8FD8} : new int[]{0xFFFBE7A0, 0xFFF0C060, 0xFFC47A20};
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, cols);
                g.setShape(GradientDrawable.OVAL);
                g.setStroke(dp(1), 0x8CFFFFFF);
                tier.setBackground(g);
                tier.setVisibility(VISIBLE);
            }
            boolean fav = p.optBoolean("favorite");
            boolean outline = "outline".equals(p.optString("heart_style"));
            heartIcon.color = fav ? (outline ? 0xFFE5484D : 0xFFF0C060) : (outline ? 0xFFE5484D : 0xEBFFFFFF);
            heart.setBackground(outline ? rounded(0x940C0905, dp(14.5f), 0xFFE5484D) : rounded(0x940C0905, dp(14.5f), 0));
            heart.removeView(heartIcon);
            Icon hi = new Icon(getContext(), fav ? "heartfill" : "heart", heartIcon.color);
            heart.removeAllViews();
            heart.addView(hi, new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
            JSONObject fp = p.optJSONObject("footer_pill");
            pill.setVisibility(fp != null ? VISIBLE : GONE);
            if (fp != null) {
                pillText.setText(fp.optString("text"));
                pill.setContentDescription(fp.optString("text"));
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFF7CF73, 0xFFE09A3A, 0xFFC47A20});
                g.setCornerRadius(dp(12));
                g.setStroke(Math.max(1, dp(0.5f)), 0x73FFE2A0); // inset 1px rgba(255,226,160,.45)
                pill.setBackground(g);
                if (android.os.Build.VERSION.SDK_INT >= 28) { pill.setOutlineSpotShadowColor(0xFFC47A20); pill.setOutlineAmbientShadowColor(0xFFC47A20); }
                pill.setElevation(dp(d ? 3.5f : 3f));
            }
            requestLayout();
        }

        int cardTop() { return 0; }
        int cardHeight() { return card.getHeight(); }
        boolean hasVideo() { return videoUrl != null; }

        @Override protected void onMeasure(int wms, int hms) {
            int w = MeasureSpec.getSize(wms) - getPaddingLeft() - getPaddingRight();
            int h = Math.round(w / aspect);
            shade.getLayoutParams().height = (int) (h * 0.45f);
            card.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            pillText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
            pillText.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
            if (pillText.getMeasuredWidth() + dp(17 + 7 + 7 + 12 + 16) > w) pillText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9f); // too long: 75%
            pill.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(HV_H), MeasureSpec.EXACTLY));
            // option A: rows 40 -> 64 (button 10 + 40 below the card, 14 clear before the next card)
            int rowGap = dp(Math.max(64f, (float) screen.hints.optDouble("row_gap", 40) + 24f));
            setMeasuredDimension(MeasureSpec.getSize(wms), h + rowGap);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = card.getMeasuredWidth(), h = card.getMeasuredHeight();
            card.layout(getPaddingLeft(), 0, getPaddingLeft() + w, h);
            int py = h + dp(10);
            pill.layout(getPaddingLeft(), py, getPaddingLeft() + pill.getMeasuredWidth(), py + dp(HV_H));
        }

        // muted looping preview inside the cover, only while on screen
        void playVideo() {
            if (videoUrl == null || wantPlay) return;
            wantPlay = true;
            if (texture == null) {
                texture = new TextureView(getContext());
                texture.setAlpha(0f);
                texture.setSurfaceTextureListener(this);
                card.addView(texture, 3, new FrameLayout.LayoutParams(-1, -1)); // above the poster, below the shade
            } else if (texture.isAvailable()) startPlayer(texture.getSurfaceTexture());
        }

        void stopVideo() {
            wantPlay = false;
            releasePlayer();
            if (texture != null) { card.removeView(texture); texture = null; }
        }

        private void startPlayer(SurfaceTexture st) {
            if (!wantPlay || player != null || videoUrl == null) return;
            try {
                surface = new Surface(st);
                final MediaPlayer mp = new MediaPlayer();
                player = mp;
                mp.setSurface(surface);
                mp.setLooping(true);
                mp.setVolume(0f, 0f);
                mp.setDataSource(videoUrl);
                mp.setOnPreparedListener(x -> {
                    if (player != x) return;
                    int vw = x.getVideoWidth(), vh = x.getVideoHeight();
                    if (vw > 0 && vh > 0 && texture != null) {
                        // center-crop into the 30:44 cover
                        float sx = texture.getWidth() / (float) vw, sy = texture.getHeight() / (float) vh, s = Math.max(sx, sy);
                        android.graphics.Matrix mx = new android.graphics.Matrix();
                        mx.setScale(vw * s / texture.getWidth(), vh * s / texture.getHeight(), texture.getWidth() / 2f, texture.getHeight() / 2f);
                        texture.setTransform(mx);
                    }
                    x.start();
                });
                mp.setOnInfoListener((x, what, extra) -> {
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && texture != null) texture.animate().alpha(1f).setDuration(200).start();
                    return false;
                });
                mp.setOnErrorListener((x, w, e) -> { PriveDebugLog.log("nativesite: video error " + w); releasePlayer(); return true; });
                mp.prepareAsync();
            } catch (Throwable e) {
                releasePlayer();
            }
        }

        private void releasePlayer() {
            if (player != null) { try { player.release(); } catch (Throwable ignore) {} player = null; }
            if (surface != null) { surface.release(); surface = null; }
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { startPlayer(st); }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { releasePlayer(); return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
    }
}
