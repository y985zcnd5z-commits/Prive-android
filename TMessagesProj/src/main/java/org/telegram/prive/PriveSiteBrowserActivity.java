/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * Website shortcuts open like a Telegram Mini App: a full-screen sheet that slides up over the current screen,
 * with a mini-app top bar (close ✕, favicon + site title, ⋮ menu: Reload / Open in browser / Copy link), no
 * address bar, swipe the bar down to close. Native top-level WebView, so sites that block <iframe> framing
 * (CSP frame-ancestors / X-Frame-Options) still open inside Prive.
 */
package org.telegram.prive;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.CubicBezierInterpolator;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveSiteBrowserActivity extends Activity {

    public static void open(Context ctx, String url, String name) { open(ctx, url, name, null); }

    public static void open(Context ctx, String url, String name, String icon) { open(ctx, url, name, icon, -1); }

    /** dockTab = PriveDock.WEBSITE / ACCOUNT / LIVE when opened from the dock: the page shows the dock (with auto-hide), like the iPhone tabs. */
    public static void open(Context ctx, String url, String name, String icon, int dockTab) {
        if (TextUtils.isEmpty(url)) return;
        Intent i = new Intent(ctx, PriveSiteBrowserActivity.class);
        if (dockTab >= 0) i.putExtra("dock", dockTab);
        i.putExtra("url", url);
        i.putExtra("name", name);
        if (!TextUtils.isEmpty(icon) && !"null".equals(icon)) i.putExtra("icon", icon);
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        if (ctx instanceof Activity) ((Activity) ctx).overridePendingTransition(0, 0);
    }

    private WebView webView;
    private TextView titleView;
    private ImageView favView;
    private ProgressBar progress;
    private FrameLayout root;
    private LinearLayout sheet;
    private boolean closing, haveFavicon;
    private boolean tabMode; // t3056: opened from the dock (a tab, not a sheet)
    private PriveWebHealth health; // t3056
    private static final int DIM = 0x99000000;

    // ---- dock + auto-hide (iPhone t2862u: scroll / keyboard / sheet / page reasons; handle tap brings it back) ----
    private PriveDock dock;
    private PriveWebChrome chrome; // t289 (LCWT-158): file inputs in the Website tab
    private PriveSiteCodeGate codeGate; // t3007u: the fan's optional website code (lock screen over the page)
    private View dockHandle;
    private boolean hideScroll, hideKeyboard, hideSheet, hidePage, dockShown = true;
    /** t3088u (Mark, "disable the flip when scrolling down"): false = scrolling down no longer slides the dock away (keyboard / sheet / page still hide it). */
    private static final boolean SCROLL_HIDE_DOCK = true; // t3088u Mark: keep slide-away, only the flip is off
    private int insetBottom, imeBottom, insetTop, insetLeft, insetRight;
    private String lastInsetJs, lastInsetKey;
    private volatile long pageDoneAt; // t3068
    private long lastNoNavAt;
    private volatile int noNavAnswers; // t3068: idle answers without a nav contract after the page finished

    /** t3068: tab mode is edge to edge. The page learns what covers it: status bar (top), floating dock + navigation bar (bottom).
     *  Same contract as the iPhone (--prive-sat / --prive-sab / --prive-dock-h / --prive-bottom-bar, CSS px) plus the WebView's own
     *  safe-area insets, so env(safe-area-inset-*) on the page is right too. */
    private void pushInsets(boolean dockVisible, boolean force) {
        if (!tabMode || webView == null || !e2eSite) return;
        float d = getResources().getDisplayMetrics().density;
        int cover = imeBottom > 0 ? imeBottom : insetBottom + (dock != null && dockVisible ? dp(72) : 0);
        String key = insetLeft + "," + insetTop + "," + insetRight + "," + insetBottom + "," + imeBottom + "," + dockVisible;
        if (!force && key.equals(lastInsetKey)) return;
        lastInsetKey = key;
        try {
            WindowInsetsCompat wi = new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), androidx.core.graphics.Insets.of(insetLeft, insetTop, insetRight, imeBottom > 0 ? 0 : cover))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(insetLeft, insetTop, insetRight, imeBottom > 0 ? 0 : cover))
                    .build();
            ViewCompat.dispatchApplyWindowInsets(webView, wi);
        } catch (Throwable ignore) {}
        int sat = Math.round(insetTop / d), sab = Math.round(insetBottom / d), dh = dock != null && dockVisible && imeBottom == 0 ? Math.round((insetBottom + dp(72)) / d) : 0;
        String js = "(function(){var d=document.documentElement;if(!d)return;window.__priveSat=" + sat + ";window.__priveSab=" + sab + ";window.__priveDockH=" + dh + ";" +
                "d.style.setProperty('--prive-sat','" + sat + "px');d.style.setProperty('--prive-sab','" + sab + "px');" +
                "d.style.setProperty('--prive-dock-h','" + dh + "px');d.style.setProperty('--prive-bottom-bar','" + dh + "px');" +
                "if(window.__priveVars)try{window.__priveVars();}catch(e){}})()";
        lastInsetJs = js;
        webView.evaluateJavascript(js, null);
    }
    private String dockJs;
    /** A dock item picked here for the main screen (Chats / Channels / Settings); MainTabsActivity takes it on resume. */
    public static volatile int pendingMainTab = -1;

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        org.telegram.messenger.ApplicationLoader.postInitApplication(); // merge-285: a cold start straight into this screen (notification, restored task) must load the signed-in account first
        org.telegram.prive.PriveDemo.maybeInstall(org.telegram.messenger.UserConfig.selectedAccount); // debug-only demo placeholder user (no-op in normal use)
        String url = getIntent().getStringExtra("url");
        String name = getIntent().getStringExtra("name");
        final boolean light = !org.telegram.ui.ActionBar.Theme.isCurrentThemeDark(); // follow the app's day / night theme
        // t3056 (Mark): opened from the dock = the Website / Account / Live TAB, like the iPhone: the page fills the tab under the
        // status bar, no sheet chrome (no X, site title or menu, no progress line), no slide-up, the dock stays below
        tabMode = getIntent().getIntExtra("dock", -1) >= 0;
        int bg = light ? 0xFFF8F4F4 : 0xFF110C0D, fg = light ? 0xFF110C0D : 0xFFF8F2F3, gold = light ? 0xFFC4193A : 0xFFFF7A8A;

        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (tabMode) { // t3068 (Mark): edge to edge like the iPhone: no coloured strip under the clock or behind the dock
            try {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                getWindow().setStatusBarColor(Color.TRANSPARENT);
                getWindow().setNavigationBarColor(Color.TRANSPARENT);
                if (android.os.Build.VERSION.SDK_INT >= 29) { getWindow().setStatusBarContrastEnforced(false); getWindow().setNavigationBarContrastEnforced(false); }
                if (android.os.Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            } catch (Throwable ignore) {}
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(tabMode ? bg : 0);

        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(bg);
        float r = dp(12);
        if (!tabMode) sbg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(sbg);
        sheet.setClipToOutline(true);

        // --- mini-app top bar: ✕ · favicon + title · ⋮ ---
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(icon(R.drawable.ic_layer_close, fg, v -> dismiss(), "Close"), new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));
        favView = new ImageView(this);
        favView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable fbg = new GradientDrawable();
        fbg.setShape(GradientDrawable.OVAL);
        fbg.setColor(light ? 0xFFFFFFFF : 0xFF1C1416);
        favView.setBackground(fbg);
        favView.setClipToOutline(true);
        favView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline o) { o.setOval(0, 0, view.getWidth(), view.getHeight()); }
        });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(26), dp(26));
        flp.rightMargin = dp(10);
        bar.addView(favView, flp);
        titleView = new TextView(this);
        titleView.setTextColor(fg);
        titleView.setTextSize(17);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setText(TextUtils.isEmpty(name) ? hostOf(url) : name);
        bar.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView more = icon(R.drawable.ic_ab_other, fg, null, "More");
        more.setOnClickListener(this::showMenu);
        bar.addView(more, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT));
        sheet.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        if (tabMode) bar.setVisibility(View.GONE);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(gold));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        sheet.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        if (tabMode) progress.setVisibility(View.GONE);

        webView = new WebView(this);
        webView.setBackgroundColor(bg);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(s.getUserAgentString() + " PriveApp");
        // t289 (LCWT-158): file inputs (change photo, Studio / admin uploads), camera / mic permission and Location work in the
        // Website tab too: same chrome as the website chats (PriveWebChrome), plus this tab's progress / title / favicon.
        chrome = new PriveWebChrome(this, u2 -> { try { String cur = webView == null ? null : webView.getUrl(); return cur != null && sameHost(cur, String.valueOf(u2)); } catch (Throwable t) { return false; } }) {
            @Override public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                progress.setVisibility(tabMode ? View.GONE : p >= 100 ? View.INVISIBLE : View.VISIBLE);
            }
            @Override public void onReceivedTitle(WebView view, String t) {
                if (TextUtils.isEmpty(getIntent().getStringExtra("name")) && !TextUtils.isEmpty(t) && !t.startsWith("http")) titleView.setText(t);
            }
            @Override public void onReceivedIcon(WebView view, Bitmap icon) {
                if (!haveFavicon && icon != null) { favView.setImageBitmap(icon); haveFavicon = true; }
            }
        };
        webView.setWebChromeClient(chrome);
        webView.addJavascriptInterface(new DockBridge(), "PriveDockNative");
        // PRIVE t2849u: links the website's manifest maps to native screens open natively (fragment links too, via a click hook)
        webView.addJavascriptInterface(new RouteBridge(), "PriveSiteRoute");
        webView.addJavascriptInterface(new AdminChatBridge(), "PriveAdminChat"); // t2903u
        webView.addJavascriptInterface(new ChatOpenBridge(), "PriveChatOpen"); // t3062: every website chat button -> native chat
        installChatHook();
        PriveSiteApp.prefetch(url);
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageCommitVisible(WebView view, String u) { if (health != null) health.committed(); injectDockScript(); if (tabMode) { pushInsets(dockShown, true); probeTopColor(); } }
            @Override public void onPageFinished(WebView view, String u) { pageDoneAt = android.os.SystemClock.elapsedRealtime(); if (health != null) health.loaded(); injectDockScript(); if (tabMode) pushInsets(dockShown, true); injectRouteScript(); injectAdminChatScript(); injectChatHook(); probeLive(); if (codeGate != null) codeGate.probe(); }
            @Override public void onPageStarted(WebView view, String u, Bitmap f) { if (health != null) health.nav(); hideScroll = false; hideSheet = false; hidePage = false; applyDock(); }
            // t3056: the shared web renderer hung or crashed: rebuild this screen with a fresh one instead of a blank page / app crash
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (health != null) health.stop();
                return PriveWebHealth.onGone(PriveSiteBrowserActivity.this, view, detail, "site");
            }
            // t2911u: a domain that does not exist (DNS) -> our own "Website not found" message with Retry, same wording as the iPhone
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request == null || !request.isForMainFrame() || error == null) return;
                if (error.getErrorCode() == WebViewClient.ERROR_HOST_LOOKUP) {
                    String h = request.getUrl() != null ? request.getUrl().getHost() : null;
                    showNotFound(h);
                }
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
                // t3033: the site asks for the app's own Chats (same contract as the iPhone: a main-frame navigation to a URL with ?prive_open=chats):
                // switch to the Chats tab and stay on the current page
                if (request.isForMainFrame() && ("http".equals(sc) || "https".equals(sc)) && "chats".equals(u.getQueryParameter("prive_open"))) {
                    PriveDebugLog.log("site: prive_open=chats (link) -> native Chats tab");
                    AndroidUtilities.runOnUIThread(() -> onDockTab(PriveDock.CHATS));
                    return true;
                }
                if (PriveInvite.handle(PriveSiteBrowserActivity.this, u)) return true; // t2914: an invite / connect link opens the native Accept invite screen, never a mini app or a page
                if (isTelegramLink(u)) { openInPrive(u); return true; } // t.me / telegram.me / tg:// open inside Prive+, never in Telegram or a browser
                // t2903u: a chat hand-off link to the Prive+ web app (priveconnect.com/web/?wc_site=&wc_ref=&wc_listing=) opens that
                // website chat inside Prive+ instead of loading the web app (its Telegram login) in the Website tab
                if (request.isForMainFrame() && openAdminChatForPriveWebLink(u)) return true;
                // t3062: a website web-chat page (/chat/..., /open-chat.html, /app/?creator=) never opens in the app: the page's chat
                // hook opens the native chat instead (if this page has no hook, the chat page itself redirects to it, see prive_chathook.js)
                if (request.isForMainFrame() && isSiteChatPage(u)) { openChatUrlNatively(u.toString()); return true; }
                if (("http".equals(sc) || "https".equals(sc)) && request.isForMainFrame() && PriveSiteApp.openIfNative(PriveSiteBrowserActivity.this, u.toString())) return true; // t2849u
                if ("http".equals(sc) || "https".equals(sc)) return false; // stay in-app
                if ("prive".equals(sc) || "intent".equals(sc)) {
                    // A "Chat on Prive" button on this site: hand it to Website Connect.
                    Intent i = new Intent(PriveSiteBrowserActivity.this, PriveWebsiteConnectActivity.class);
                    if ("intent".equals(sc)) {
                        try { Intent it = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME); if (it.getData() != null) i.setData(it.getData()); } catch (Exception ignore) {}
                    } else i.setData(u);
                    startActivity(i);
                    return true;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignore) {}
                return true;
            }
        });
        // t2911u: the web view and the "Website not found" message share one area (message on top when the domain does not exist)
        FrameLayout webArea = new FrameLayout(this);
        webArea.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildNotFoundView(webArea, bg, fg, gold);
        buildSignInOffer(webArea, bg, fg, gold); // t2911u
        sheet.addView(webArea, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(sheet, slp);
        final int dockTab = getIntent().getIntExtra("dock", -1);
        if (dockTab >= 0) websiteTabRef = new java.lang.ref.WeakReference<>(this); // t2849u: this is the Website tab
        if (dockTab >= 0) {
            PriveNativeSite.attach(this, root, url, dockTab); // t289: native website Home / Account (the manifest is the switch)
            dock = new PriveDock(this, this::onDockTab);
            dock.setLiveAvailable(PriveDock.liveAvailable(url)); // t2953u: same bar as the main screen
            dock.setSelected(dockTab);
            liveProbe = new Runnable() { @Override public void run() { probeLive(); if (!isFinishing()) AndroidUtilities.runOnUIThread(this, 3000); } };
            AndroidUtilities.runOnUIThread(liveProbe, 3000);
            if (tabMode) { // t3068: the space around the floating dock takes the page's bottom colour (sites without the insets contract)
                // t3191: when the native website screen covers the page, the strip around the dock takes the native colour
                // (it read the hidden web page's bottom colour: a black strip under the dock on the day native Home)
                // t3232 (b29, Mark's phone): over the native website screen the strip stays see-through: the page runs edge to edge
                // behind the floating dock like the website / iPhone (b28i painted a solid page-colour band around the dock)
                bottomFill = new View(this) {
                    @Override public void draw(android.graphics.Canvas c) {
                        PriveNativeSiteView nv = PriveNativeSite.find(PriveSiteBrowserActivity.this);
                        if (nv != null && nv.getVisibility() == View.VISIBLE) return;
                        super.draw(c);
                    }
                };
                bottomFill.setWillNotDraw(false);
                bottomFill.setTag("prive_bottom_fill");
                bottomFill.setBackgroundColor(bg);
                root.addView(bottomFill, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72), Gravity.BOTTOM));
            }
            root.addView(dock, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72), Gravity.BOTTOM));
            dockHandle = new View(this) {
                final android.graphics.Paint hp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(android.graphics.Canvas c) {
                    hp.setColor(light ? 0x66110C0D : 0x99FFFFFF);
                    float w = dp(44), h = dp(5), x = (getWidth() - w) / 2f, y = getHeight() - h - dp(8);
                    c.drawRoundRect(x, y, x + w, y + h, h / 2f, h / 2f, hp);
                }
            };
            dockHandle.setContentDescription("Show dock");
            dockHandle.setOnClickListener(v -> { hideScroll = false; hidePage = false; nativeScrollHide = false; resetScrollJs(); applyDock(); });
            dockHandle.setVisibility(View.GONE);
            root.addView(dockHandle, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28), Gravity.BOTTOM));
            try (InputStream in = getAssets().open("prive_dockhide.js")) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                dockJs = bo.toString("UTF-8");
            } catch (Exception ignore) {}
        }
        setContentView(root);
        // t3007u: fan-only website code. The lock sits over the page area (the top bar and the dock stay usable).
        codeGate = new PriveSiteCodeGate(this, webView, url, new PriveSiteCodeGate.Host() {
            @Override public int bottomReserve() { return dock != null ? dp(72) + insetBottom : 0; }
            @Override public void signOutAndReload(String key) { signOutAfterForgottenCode(key); }
        });
        if (light && android.os.Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
            // sheet: like Telegram's full-size mini app sheet, just below the status bar. t3068 tab: edge to edge like the iPhone, the page
            // runs under the status bar and under the floating dock; the page gets the real insets (env(safe-area-inset-*) + --prive-sat...)
            lp.topMargin = tabMode ? (e2eSite ? 0 : b.top) : b.top + dp(6);
            lp.leftMargin = tabMode && e2eSite ? 0 : b.left; lp.rightMargin = tabMode && e2eSite ? 0 : b.right;
            insetTop = b.top; insetLeft = b.left; insetRight = b.right;
            sheet.setLayoutParams(lp);
            insetBottom = b.bottom;
            imeBottom = ime.bottom;
            if (dock != null) {
                hideKeyboard = ime.bottom > 0;
                dock.setPadding(0, 0, 0, 0);
                ((FrameLayout.LayoutParams) dock.getLayoutParams()).bottomMargin = b.bottom;
                ((FrameLayout.LayoutParams) dockHandle.getLayoutParams()).bottomMargin = b.bottom;
                applyDock();
            } else {
                sheet.setPadding(0, 0, 0, Math.max(b.bottom, ime.bottom));
            }
            if (codeGate != null) codeGate.refreshInsets(); // t3007u
            return WindowInsetsCompat.CONSUMED;
        });

        // swipe the top bar down to close, like a Telegram mini app
        bar.setOnTouchListener(new View.OnTouchListener() {
            float startY; boolean dragging; VelocityTracker vt;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: startY = e.getRawY(); dragging = false; vt = VelocityTracker.obtain(); vt.addMovement(e); return true;
                    case MotionEvent.ACTION_MOVE: {
                        vt.addMovement(e);
                        float dy = e.getRawY() - startY;
                        if (!dragging && dy > dp(6)) dragging = true;
                        if (dragging) setOffset(Math.max(0, dy));
                        return true;
                    }
                    case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: {
                        vt.addMovement(e); vt.computeCurrentVelocity(1000);
                        float vy = vt.getYVelocity(); vt.recycle();
                        if (dragging && (sheet.getTranslationY() > sheet.getHeight() * 0.25f || vy > 2500)) dismiss();
                        else if (dragging) animateTo(0, null);
                        return true;
                    }
                }
                return false;
            }
        });

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        }
        loadFavicon(getIntent().getStringExtra("icon"));
        // t2953u: opened from the main screen's Live item: the "url" extra stays the site home (Website goes there), the first load is the live page
        final String liveFirst = getIntent().getIntExtra("dock", -1) == PriveDock.LIVE ? PriveDock.liveUrl(url) : null;
        if (liveFirst != null) liveTapAt = android.os.SystemClock.elapsedRealtime();
        // t2953u-account-route: opened from the main screen's Account item (url carries ?prive_open=account): load the site home, keep the page
        // invisible, and let routeAccount() send it to the role's account page as soon as the site's nav is known
        final boolean accountFirst = liveFirst == null && getIntent().getIntExtra("dock", -1) == PriveDock.ACCOUNT && url != null && url.contains("prive_open=account");
        if (accountFirst) {
            pendingAccount = true;
            webView.setAlpha(0f);
            final String plain = url.replace("?prive_open=account", "").replace("&prive_open=account", "");
            final long t0 = android.os.SystemClock.elapsedRealtime();
            Runnable quick = new Runnable() { @Override public void run() {
                if (isFinishing() || !pendingAccount) return;
                // t3068: 6 s after the page FINISHED loading (was 6 s after the tap: a slow phone / heavy page loaded everything twice)
                long nowT = android.os.SystemClock.elapsedRealtime();
                // and only when the page is idle enough to ANSWER "no contract" several times (a busy page does not answer at all)
                if ((pageDoneAt > t0 && nowT - pageDoneAt > 6000 && noNavAnswers >= 6) || nowT - t0 > 40000) { // no nav contract on this site: the old account load
                    pendingAccount = false; PriveDebugLog.log("site: Account: no nav contract after 6 s, loading ?prive_open=account");
                    if (webView != null) webView.loadUrl(url);
                    revealPage(400); return;
                }
                probeLive(); AndroidUtilities.runOnUIThread(this, 350);
            } };
            AndroidUtilities.runOnUIThread(quick, 700);
            loadSite(plain);
        } else
        loadSite(liveFirst != null ? liveFirst : url);

        // slide up
        if (!tabMode) root.post(() -> { setOffset(root.getHeight()); animateTo(0, null); });
        health = new PriveWebHealth(this, webView, "site"); // t3056
    }

    /** b29 (Mark 12:58): the native website pages report the same reasons as the page script: "scroll" (down = hide, up = show),
     *  "sheet" (a native bottom sheet / modal is open). Keyboard is already followed (insets). */
    private boolean nativeScrollHide, nativeSheetHide;
    public void nativeDock(String k, boolean hidden) {
        if ("refresh".equals(k)) { applyDock(); return; }
        if ("sheet".equals(k)) { if (nativeSheetHide == hidden) return; nativeSheetHide = hidden; }
        else { if (nativeScrollHide == hidden) return; nativeScrollHide = hidden; }
        PriveDebugLog.log("dock: native " + k + " -> " + (hidden ? "hide" : "show"));
        applyDock();
    }

    /** Show or hide the dock for the current reasons; the page's bottom inset follows the dock. */
    private void applyDock() {
        if (dock == null) return;
        final boolean nat = nativeShowing();
        final boolean show = !(hideKeyboard || (nat ? (nativeScrollHide || nativeSheetHide) : (hideScroll || hideSheet || hidePage)));
        if (show != dockShown) {
            dockShown = show;
            dock.animate().translationY(show ? 0 : dp(72) + insetBottom).alpha(show ? 1f : 0f).setDuration(220)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
            dock.setEnabled(show);
        }
        // the handle only when the dock is hidden by scrolling or by the page (not under the keyboard or a sheet)
        dockHandle.setVisibility(!show && !hideKeyboard && !hideSheet ? View.VISIBLE : View.GONE);
        int pad = tabMode && e2eSite ? imeBottom : Math.max(imeBottom, insetBottom + (show ? dp(72) : 0)); // t3068 tab: the page continues under the dock (sites that say they handle it)
        if (sheet.getPaddingBottom() != pad) sheet.setPadding(0, 0, 0, pad);
        if (bottomFill != null) {
            int fh = e2eSite ? 0 : pad;
            ViewGroup.LayoutParams flp = bottomFill.getLayoutParams();
            if (flp.height != fh) { flp.height = Math.max(0, fh); bottomFill.setLayoutParams(flp); }
            bottomFill.setVisibility(fh > 0 ? View.VISIBLE : View.GONE);
        }
        if (tabMode) pushInsets(show, false);
        try { PriveNativeSiteView nv = PriveNativeSite.find(this); if (nv != null) nv.groupFloatUpdate("dock"); } catch (Throwable ignore) {}
    }

    /** b29 (LCWT-165): the floating Models' group chip follows the dock and hides under the keyboard. */
    boolean dockShownNow() { return dock == null || dockShown; }
    boolean keyboardUp() { return hideKeyboard; }

    private boolean nativeShowing() {
        try { PriveNativeSiteView v = PriveNativeSite.find(this); return v != null && v.getVisibility() == View.VISIBLE && !v.suspended; } catch (Throwable t) { return false; }
    }

    // ---- t2849u (M0, A6): native website screens ----
    private static java.lang.ref.WeakReference<PriveSiteBrowserActivity> websiteTabRef;

    /** The open Website tab (the dock's Website / Account page), null when none. */
    public static PriveSiteBrowserActivity websiteTab() {
        PriveSiteBrowserActivity a = websiteTabRef == null ? null : websiteTabRef.get();
        return a == null || a.isFinishing() || a.webView == null ? null : a;
    }

    /** true when url belongs to the site open in this tab (same host and port). */
    public boolean showsSite(String url) {
        if (webView == null) return false;
        String cur = webView.getUrl();
        if (cur == null) cur = getIntent().getStringExtra("url");
        if (cur == null || url == null) return false;
        Uri a = Uri.parse(cur), b = Uri.parse(url);
        return a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost()) && a.getPort() == b.getPort();
    }

    /** t3232: a native website screen hands this tab's page to the user (sign-in, membership): hide the native screen, Back returns. */
    void revealWebForNative(String why) {
        PriveNativeSiteView nv = PriveNativeSite.find(this);
        if (nv == null || nv.getVisibility() != View.VISIBLE) return;
        try { nativeBaseIdx = webView.copyBackForwardList().getCurrentIndex(); } catch (Throwable t) { nativeBaseIdx = -1; }
        nv.hideForWeb(why);
    }

    /** t3232 (b29): a native page's Chat for a creator (website slug): the page's own chat hook opens the app's native chat (fan: her
     *  thread, admin: her Support thread, the website's rules), the native page stays on screen. No hook on the current page (not the
     *  site yet): the site loads with ?prive_chat=<slug> and the hook opens the chat as soon as the page knows the session. */
    void openCreatorChatFromNative(final String slug, final String origin, final String why) {
        if (webView == null || slug == null || !validSlug(slug)) return;
        final String js = "(function(){try{return window.__priveChatOpenSlug?(window.__priveChatOpenSlug(" + org.json.JSONObject.quote(slug) + ")?'ok':'no'):'none';}catch(e){return 'err';}})()";
        webView.evaluateJavascript(js, res -> {
            if (res != null && res.contains("ok")) { PriveDebugLog.log("site: " + why + " -> native chat (page hook)"); return; }
            String u = origin + "/?prive_chat=" + Uri.encode(slug) + "#/creator/" + Uri.encode(slug);
            PriveDebugLog.log("site: " + why + ", no hook on this page (" + res + "), site with prive_chat");
            PriveNativeSiteView nv = PriveNativeSite.find(this);
            if (nv != null) nv.openWeb(u, why + " via the site"); else loadFromNative(u);
        });
    }

    /** t3232: the website's page title (logo text of the native Home when the site sends the old layout). */
    public String pageTitle() {
        try { return webView != null ? webView.getTitle() : null; } catch (Throwable t) { return null; }
    }

    /** A native website screen's web fallback / "Open on website": load it here. */
    public void loadFromNative(String url) {
        if (webView != null) {
            try { nativeBaseIdx = webView.copyBackForwardList().getCurrentIndex(); } catch (Throwable t) { nativeBaseIdx = -1; }
            webView.loadUrl(url);
        }
    }

    /** t3217 (b28): history index of the page the web view showed when a native screen sent the user to the web; Back from the first
     *  page loaded that way returns to the native screen (as on iPhone) instead of the website's own web home. */
    private int nativeBaseIdx = -1;

    private static final String ROUTE_JS = "(function(){if(window.__priveRoute)return;window.__priveRoute=1;document.addEventListener('click',function(e){" +
            "var a=e.target&&e.target.closest?e.target.closest('a[href]'):null;if(!a||a.target==='_blank'||!window.PriveSiteRoute)return;" +
            "try{if(PriveSiteRoute.route(a.href)){e.preventDefault();e.stopPropagation();}}catch(x){}},true);})();";

    private void injectRouteScript() {
        if (webView != null && !PriveSiteApp.webOnly()) webView.evaluateJavascript(ROUTE_JS, null);
    }

    private final class RouteBridge {
        @android.webkit.JavascriptInterface
        public boolean route(String href) {
            return href != null && PriveSiteApp.openIfNative(PriveSiteBrowserActivity.this, href);
        }
    }

    private void injectDockScript() {
        if (dock == null || webView == null || dockJs == null) return;
        webView.evaluateJavascript(dockJs, null);
    }

    private void resetScrollJs() {
        if (webView != null) webView.evaluateJavascript("window.__priveDockScrollReset && window.__priveDockScrollReset();", null);
    }

    /** JS -> native: {k:"scroll"|"sheet", hidden} from the injected script; {hidden} without k = the page's own request. */
    private final class DockBridge {
        /** t3033: JS -> native, the site's "open the app's own Chats" (window.PriveDockNative.openChats()); a site detects support with typeof. */
        @android.webkit.JavascriptInterface
        public void openChats() {
            PriveDebugLog.log("site: openChats (bridge) -> native Chats tab");
            AndroidUtilities.runOnUIThread(() -> onDockTab(PriveDock.CHATS));
        }

        @android.webkit.JavascriptInterface
        public void post(String json) {
            try {
                org.json.JSONObject o = new org.json.JSONObject(json);
                final String k = o.optString("k", "page");
                final boolean hidden = o.optBoolean("hidden", false);
                AndroidUtilities.runOnUIThread(() -> {
                    if ("scroll".equals(k)) { if (!(hidden && !SCROLL_HIDE_DOCK)) hideScroll = hidden; } // t3088u (Mark): the dock stays put while scrolling down
                    else if ("sheet".equals(k)) hideSheet = hidden;
                    else hidePage = hidden;
                    applyDock();
                });
            } catch (Exception ignore) {}
        }
    }

    // ---- t2953u: Live, generic. The site's nav contract (window.PriveNav.items(), PRIVE-NATIVE-NAV.md section 4) is read every
    // 3 s and after each page load; an item with icon "live" (or id "live") = the site offers Live. Remembered per site.
    private Runnable liveProbe;
    private static final String LIVE_PROBE_JS = "(function(){try{var n=window.PriveNav;if(!n||typeof n.items!=='function')return '';var p=n.items();" +
            "var it=Array.isArray(p)?p:(p&&p.items)||[];return JSON.stringify(it.map(function(i){return {id:String(i.id||''),icon:String(i.icon||''),href:i.href||'',label:i.label||'',active:!!i.active,badge:i.badge==null?'':String(i.badge),action:String(i.action||''),screen:String(i.screen||'')};}));}catch(e){return '';}})()";

    // t3068 (Mark): no coloured strips. A site that says it handles the Prive insets (<meta name="prive-edge-to-edge" content="yes"> or
    // window.PriveEdgeToEdge = true; it then reads --prive-sat / --prive-sab / --prive-dock-h, like the iPhone's html.prive-native-nav
    // pages) runs under the clock and under the floating dock. Any other site keeps its layout (a header under the clock would be covered)
    // but the strip under the clock takes the page's own top colour and the space around the floating dock its bottom colour, so it looks
    // edge to edge; the clock / navigation icons follow those colours (dark page -> white icons).
    private static final String EDGE_JS = "(function(){try{function col(y){var e=document.elementFromPoint(innerWidth/2,y);while(e){var c=getComputedStyle(e).backgroundColor;" +
            "var m=c&&c.match(/rgba?\\(([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)(?:,\\s*([\\d.]+))?/);if(m&&(m[4]===undefined||+m[4]>0.5))return (m[1]|0)+','+(m[2]|0)+','+(m[3]|0);e=e.parentElement;}" +
            "var b=document.body&&getComputedStyle(document.body).backgroundColor;var n=b&&b.match(/rgba?\\(([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)(?:,\\s*([\\d.]+))?/);" +
            "if(n&&(n[4]===undefined||+n[4]>0.5))return (n[1]|0)+','+(n[2]|0)+','+(n[3]|0);return '';}" +
            "var mt=document.querySelector('meta[name=\"prive-edge-to-edge\"]');var e2e=(mt&&/^(yes|1|true)$/i.test(mt.content||''))||window.PriveEdgeToEdge===true;" +
            "return (e2e?'1':'0')+'|'+col(1)+'|'+col(innerHeight-2);}catch(x){return '';}})()";
    private boolean e2eSite;
    private int lastTopColor = 1, lastBottomColor = 1;
    private View bottomFill;

    private static int parseRgb(String s) {
        try { String[] p = s.split(","); if (p.length != 3) return 1; return 0xFF000000 | (Integer.parseInt(p[0].trim()) << 16) | (Integer.parseInt(p[1].trim()) << 8) | Integer.parseInt(p[2].trim()); } catch (Throwable t) { return 1; }
    }

    private static boolean isLight(int c) { return (0.299 * ((c >> 16) & 0xff) + 0.587 * ((c >> 8) & 0xff) + 0.114 * (c & 0xff)) > 150; }

    private void probeTopColor() {
        if (!tabMode || webView == null || android.os.Build.VERSION.SDK_INT < 23) return;
        webView.evaluateJavascript(EDGE_JS, res -> {
            try {
                if (res == null || res.length() < 4 || webView == null) return;
                String v = new org.json.JSONTokener(res).nextValue().toString();
                String[] p = v.split("\\|", -1);
                if (p.length < 3) return;
                boolean e2e = "1".equals(p[0]);
                if (e2e != e2eSite) {
                    e2eSite = e2e;
                    PriveDebugLog.log("site: edge to edge " + (e2e ? "by the page (insets contract)" : "by colour (page keeps its layout)"));
                    lastInsetKey = null;
                    ViewCompat.requestApplyInsets(root);
                }
                int top = parseRgb(p[1]), bot = parseRgb(p[2]);
                if (top == 1) top = bot; if (bot == 1) bot = top;
                if (top == 1) return;
                if (top != lastTopColor || bot != lastBottomColor) {
                    lastTopColor = top; lastBottomColor = bot;
                    root.setBackgroundColor(top);
                    if (bottomFill != null) bottomFill.setBackgroundColor(bot);
                    View d = getWindow().getDecorView();
                    int f = d.getSystemUiVisibility();
                    f = isLight(top) ? f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (android.os.Build.VERSION.SDK_INT >= 26) f = isLight(bot) ? f | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : f & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    d.setSystemUiVisibility(f);
                }
            } catch (Throwable ignore) {}
        });
    }

    private void probeLive() {
        probeTopColor(); // t3068
        if (codeGate != null) codeGate.probe(); // t3007u: the signed-in role (fans only are asked about a code)
        if (dock == null || webView == null) return;
        final String site = getIntent().getStringExtra("url");
        webView.evaluateJavascript(LIVE_PROBE_JS, res -> {
            try {
                if (res == null || res.length() < 4) { if (pageDoneAt > 0) { long nt = android.os.SystemClock.elapsedRealtime(); if (nt - lastNoNavAt > 700) { lastNoNavAt = nt; noNavAnswers++; } } return; } // no contract on this page: keep the last answer
                String json = new org.json.JSONTokener(res).nextValue().toString();
                org.json.JSONArray a = new org.json.JSONArray(json);
                if (a.length() == 0) { // signed out / gate: keep the last answer (same as the iPhone)
                    if (pendingAccount && pageDoneAt > 0 && android.os.SystemClock.elapsedRealtime() - pageDoneAt > 3000 && ++emptyNavAnswers >= 3) { /* t3068: only once the page is loaded and idle (a busy page may answer [] before it knows the user) */ pendingAccount = false; accountItem = null; siteNavReady = true; routeAccount(); } // t2953u: signed out = the site home
                    return;
                }
                org.json.JSONObject live = null, acct = null, staff = null, nativeSlot = null, activeItem = null; boolean liveActive = false;
                for (int i = 0; i < a.length(); i++) {
                    org.json.JSONObject o = a.getJSONObject(i);
                    String ic = o.optString("icon").toLowerCase(), id = o.optString("id").toLowerCase();
                    // t289: the website's Account slot asks for a native screen (e.g. admin -> "admin", creator -> "studio")
                    if (nativeSlot == null && "native:screen".equals(o.optString("action")) && !o.optString("screen").isEmpty() && ("account".equals(id) || "person".equals(ic) || "person.crop.circle".equals(ic) || "shield".equals(ic))) nativeSlot = o;
                    if (live == null && ("live".equals(ic) || "live".equals(id))) { live = o; liveActive = o.optBoolean("active"); }
                    else if (acct == null && ("person".equals(ic) || "person.crop.circle".equals(ic) || "account".equals(id))) acct = o;
                    else if (staff == null && ("shield".equals(ic) || "admin".equals(id))) staff = o;
                    if (o.optBoolean("active")) activeItem = o;
                }
                // t2953u-account-route: the site's own account item (else its staff / admin item), as on the iPhone
                siteNavReady = true;
                accountItem = acct != null ? acct : staff;
                nativeAccountSlot = nativeSlot;
                if (pendingAccount) { pendingAccount = false; routeAccount(); }
                if (PriveDock.storeLive(site, live)) PriveDebugLog.log("site: live " + (live != null ? "available" : "not offered"));
                dock.setLiveAvailable(live != null);
                String b = live == null ? null : live.optString("badge", "");
                dock.setBadge(PriveDock.LIVE, b == null || b.isEmpty() || "0".equals(b) ? null : (b.length() > 4 ? b.substring(0, 4) : b));
                if (live != null && liveActive && dock.getSelected() == PriveDock.WEBSITE) dock.setSelected(PriveDock.LIVE);
                else if (live != null && !liveActive && dock.getSelected() == PriveDock.LIVE && liveTapAt + 2500 < android.os.SystemClock.elapsedRealtime()) dock.setSelected(PriveDock.WEBSITE);
                if (activeItem != null && liveTapAt + 2500 < android.os.SystemClock.elapsedRealtime()) { // the lit item follows the site's own route
                    String ic = activeItem.optString("icon").toLowerCase(), id = activeItem.optString("id").toLowerCase();
                    if (activeItem == acct || activeItem == staff) dock.setSelected(PriveDock.ACCOUNT);
                    else if (activeItem != live && ("globe".equals(ic) || "house".equals(ic) || "gallery".equals(ic) || "home".equals(id))) dock.setSelected(PriveDock.WEBSITE);
                }
            } catch (Throwable ignore) {}
        });
    }
    private long liveTapAt;

    // t2953u-account-route (Mark): Account opens the website's account page for the signed-in role (fan account / creator Studio / admin
    // panel) = the site's own account (else staff) nav item, through PriveNav.go, with its href as the fallback. No such item (signed out) =
    // the site home. From the main screen the page loads at the site home, stays invisible until its nav is known, then goes there
    // (no home-page flash). A site without the nav contract keeps the old "?prive_open=account" load after 6 s.
    private volatile boolean siteNavReady, pendingAccount;
    private int emptyNavAnswers;
    private org.json.JSONObject accountItem;

    private void goSiteItem(final String id, final String href) {
        if (webView == null) return;
        webView.evaluateJavascript("(function(){try{var n=window.PriveNav;if(n&&typeof n.go==='function')return n.go(" + org.json.JSONObject.quote(id) + ")===false?'no':'ok';}catch(e){return 'err';}return 'none';})()", res -> {
            if (res != null && res.contains("ok")) return;
            String base = webView == null ? null : webView.getUrl();
            if (href != null && !href.isEmpty() && base != null && webView != null) {
                try { webView.loadUrl(new java.net.URI(base).resolve(href).toString()); } catch (Throwable ignore) {}
            }
        });
    }

    private void routeAccount() {
        final org.json.JSONObject it = accountItem;
        dock.setSelected(it != null ? PriveDock.ACCOUNT : PriveDock.WEBSITE);
        liveTapAt = android.os.SystemClock.elapsedRealtime();
        if (it != null) {
            PriveDebugLog.log("site: Account -> site item " + it.optString("id"));
            goSiteItem(it.optString("id"), it.optString("href", ""));
        } else {
            PriveDebugLog.log("site: Account: the site offers no account item (signed out), site home");
        }
        revealPage(it != null ? 260 : 0);
    }

    private void revealPage(long delay) {
        if (webView == null || webView.getAlpha() >= 1f) return;
        AndroidUtilities.runOnUIThread(() -> { if (webView != null) webView.animate().alpha(1f).setDuration(120).start(); }, delay);
    }

    // ---- t289: the Account tab without a dev switch: the site's native:screen slot, else the manifest + signed-in role pick the
    // native screen (admin / moderator / editor -> admin hub, creator -> Studio, fan -> native Account page, else account_more);
    // nothing native (or slower than 8 s) -> the web route as before.
    private volatile org.json.JSONObject nativeAccountSlot;
    private boolean accountWebRoute;
    private int accountSeq;

    private boolean nativeAccountTab() {
        final String site = getIntent().getStringExtra("url");
        if (site == null || PriveSiteApp.webOnly()) return false;
        final String plain = site.replace("?prive_open=account", "").replace("&prive_open=account", "");
        org.json.JSONObject slot = nativeAccountSlot;
        if (slot != null) {
            PriveDebugLog.log("dock: Account tab -> site slot native screen " + slot.optString("screen"));
            String href = slot.optString("href", "");
            String fb = null;
            try { if (!href.isEmpty()) fb = new java.net.URI(webView != null && webView.getUrl() != null ? webView.getUrl() : plain).resolve(href).toString(); } catch (Throwable ignore) {}
            PriveSiteApp.open(this, slot.optString("screen"), null, plain, fb);
            return true;
        }
        PriveDebugLog.log("dock: Account tab -> native lookup");
        if (dock != null) dock.setSelected(PriveDock.ACCOUNT);
        final int seq = ++accountSeq;
        final long started = android.os.SystemClock.elapsedRealtime();
        final boolean[] done = new boolean[1];
        final Runnable late = () -> { if (done[0] || seq != accountSeq || isFinishing()) return; done[0] = true; PriveDebugLog.log("dock: Account tab -> too slow, web route"); accountWeb(); };
        AndroidUtilities.runOnUIThread(late, 8000);
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            final String target = PriveSiteApp.accountTarget(PriveNativeSite.fixture() != null && !PriveNativeSite.fixture().isEmpty() ? PriveNativeSite.fixture() : plain);
            AndroidUtilities.runOnUIThread(() -> {
                if (done[0] || seq != accountSeq || isFinishing()) return;
                done[0] = true;
                AndroidUtilities.cancelRunOnUIThread(late);
                if (PriveSiteApp.HOST_ACCOUNT.equals(target)) {
                    PriveNativeSiteView v = PriveNativeSite.find(this);
                    if (v != null && v.manifest != null) {
                        v.wantAccount = true;
                        if (v.showAccount()) { PriveDebugLog.log("dock: Account tab -> native Account page"); getIntent().putExtra("dock", PriveDock.ACCOUNT); dock.setSelected(PriveDock.ACCOUNT); hideScroll = false; hidePage = false; nativeScrollHide = false; applyDock(); return; }
                    }
                    PriveDebugLog.log("dock: Account tab -> native Account page not ready, web route");
                } else if (target != null) {
                    PriveDebugLog.log("dock: Account tab -> native screen " + target + " (" + (android.os.SystemClock.elapsedRealtime() - started) + " ms)");
                    PriveSiteApp.open(this, target, null, plain, null);
                    return;
                } else PriveDebugLog.log("dock: Account tab -> no native screen, web route");
                accountWeb();
            });
        });
        return true;
    }

    private void accountWeb() {
        PriveNativeSiteView v = PriveNativeSite.find(this);
        if (v != null) { v.wantAccount = false; v.leaveAccount(); v.hideForWeb("account"); }
        accountWebRoute = true;
        try { onDockTab(PriveDock.ACCOUNT); } finally { accountWebRoute = false; }
    }

    private void onDockTab(int item) {
        nativeScrollHide = false; // b29: a tab change always brings the dock back
        if (item != PriveDock.ACCOUNT) { accountSeq++; PriveNativeSite.dockTab(this, item); } // t289: native website screens follow the dock
        if (item == PriveDock.ACCOUNT && !accountWebRoute && nativeAccountTab()) return;
        if (item == PriveDock.ACCOUNT && siteNavReady && webView != null) {
            hideScroll = false; hidePage = false; nativeScrollHide = false; applyDock();
            getIntent().putExtra("dock", item);
            routeAccount();
            return;
        }
        if (item == PriveDock.LIVE) {
            final String site = getIntent().getStringExtra("url");
            org.json.JSONObject li = PriveDock.liveItem(site);
            final String id = li == null ? "live" : li.optString("id", "live");
            final String href = PriveDock.liveUrl(site);
            dock.setSelected(PriveDock.LIVE);
            liveTapAt = android.os.SystemClock.elapsedRealtime();
            hideScroll = false; hidePage = false; nativeScrollHide = false; applyDock();
            if (webView == null) return;
            // the site's own router first (PriveNav.go), its href when that is missing or says false
            webView.evaluateJavascript("(function(){try{var n=window.PriveNav;if(n&&typeof n.go==='function')return n.go(" + org.json.JSONObject.quote(id) + ")===false?'no':'ok';}catch(e){return 'err';}return 'none';})()", res -> {
                if (res != null && res.contains("ok")) return;
                if (href != null && webView != null) webView.loadUrl(href);
            });
            return;
        }
        if (item == PriveDock.WEBSITE || item == PriveDock.ACCOUNT) {
            int cur = getIntent().getIntExtra("dock", -1);
            String base = getIntent().getStringExtra("url");
            if (base != null) base = base.replace("?prive_open=account", "").replace("&prive_open=account", "");
            if (item == PriveDock.ACCOUNT && base != null) base = base + (base.contains("?") ? "&" : "?") + "prive_open=account";
            if (base != null && webView != null) loadSite(base); // t2911u
            getIntent().putExtra("dock", item);
            dock.setSelected(item);
            hideScroll = false; hidePage = false; nativeScrollHide = false; applyDock();
            return;
        }
        pendingMainTab = item;
        finish();
        overridePendingTransition(0, 0);
    }

    private static String hostOf(String url) {
        try { String h = Uri.parse(url).getHost(); return h == null ? "" : h.replaceFirst("^www\\.", ""); } catch (Exception e) { return ""; }
    }

    private void setOffset(float y) {
        sheet.setTranslationY(y);
        float h = Math.max(1, root.getHeight());
        int a = (int) (((DIM >>> 24) & 0xff) * Math.max(0f, 1f - y / h));
        root.setBackgroundColor(a << 24);
    }

    private void animateTo(float target, Runnable end) {
        ValueAnimator va = ValueAnimator.ofFloat(sheet.getTranslationY(), target);
        va.setDuration(target == 0 ? 280 : 220);
        va.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        va.addUpdateListener(an -> setOffset((float) an.getAnimatedValue()));
        if (end != null) va.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator animation) { end.run(); } });
        va.start();
    }

    private void dismiss() {
        if (closing) return;
        closing = true;
        if (tabMode) { // t3056: leaving the tab (Back on the first page) = the Chats tab, no sheet animation
            pendingMainTab = PriveDock.CHATS;
            finish(); overridePendingTransition(0, 0);
            return;
        }
        animateTo(root.getHeight(), () -> { finish(); overridePendingTransition(0, 0); });
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor, Gravity.END);
        m.getMenu().add(0, 1, 0, "Reload");
        m.getMenu().add(0, 2, 1, "Open in browser");
        m.getMenu().add(0, 3, 2, "Copy link");
        m.setOnMenuItemClickListener(it -> {
            String cur = webView == null ? null : webView.getUrl();
            if (cur == null) cur = getIntent().getStringExtra("url");
            if (it.getItemId() == 1) webView.reload();
            else if (it.getItemId() == 2) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cur))); } catch (Exception ignore) {} }
            else if (it.getItemId() == 3) { AndroidUtilities.addToClipboard(cur); Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show(); }
            return true;
        });
        m.show();
    }

    private void loadFavicon(String icon) {
        if (TextUtils.isEmpty(icon) || !icon.startsWith("https://")) return;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(icon).openConnection();
                c.setConnectTimeout(5000); c.setReadTimeout(5000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    if (b != null) AndroidUtilities.runOnUIThread(() -> { favView.setImageBitmap(b); haveFavicon = true; });
                }
            } catch (Exception ignore) {}
        });
    }

    private ImageView icon(int res, int color, View.OnClickListener l, String desc) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setColorFilter(color);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(org.telegram.ui.ActionBar.Theme.createSelectorDrawable(0x22FF7A8A, 1));
        v.setContentDescription(desc);
        if (l != null) v.setOnClickListener(l);
        return v;
    }

    @Override
    public void onBackPressed() {
        try {
            PriveNativeSiteView nv = PriveNativeSite.find(this);
            if (nv != null && nv.getVisibility() == View.VISIBLE && !nv.onAccount && nv.pop()) return; // a native screen is showing: Back closes it
            if (nv != null && nv.suspended && nativeBaseIdx >= 0 && webView != null
                    && webView.copyBackForwardList().getCurrentIndex() <= nativeBaseIdx + 1 && nv.resumeFromWeb()) { nativeBaseIdx = -1; return; }
        } catch (Throwable ignore) { }
        if (webView != null && webView.canGoBack()) webView.goBack(); else dismiss();
    }

    @Override
    protected void onDestroy() {
        if (liveProbe != null) AndroidUtilities.cancelRunOnUIThread(liveProbe); // t2953u
        if (codeGate != null) codeGate.stop(); // t3007u
        if (websiteTabRef != null && websiteTabRef.get() == this) websiteTabRef = null;
        if (health != null) health.stop(); // t3056
        if (chrome != null) { chrome.destroy(); chrome = null; } // t289
        if (webView != null) { webView.destroy(); webView = null; }
        super.onDestroy();
    }

    /** t.me, telegram.me, telegram.dog (any path: usernames, +invites, joinchat, posts, bot ?start=) and tg:// links. */
    static boolean isTelegramLink(Uri u) {
        if (u == null) return false;
        String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        if ("tg".equals(sc)) return true;
        if (!"http".equals(sc) && !"https".equals(sc)) return false;
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
        if (h.startsWith("www.")) h = h.substring(4);
        return h.equals("t.me") || h.equals("telegram.me") || h.equals("telegram.dog") || h.endsWith(".t.me");
    }

    /** Hands the link to Prive+'s own Telegram link handling (LaunchActivity resolves usernames, invites, posts, bot starts). */
    // ---- t2911u: "Website not found" (the domain does not exist, e.g. a typo like memberprivee.com) ----
    private LinearLayout notFoundView;
    private TextView notFoundText;
    private String retryUrl;

    // ---- t2911u: Sign in with Prive for the Website / Account tab, and the one-time question when the silent code is refused ----

    private int loadGen, doneGen;
    private LinearLayout offerCard;
    private TextView offerTitle;
    private String offerUrl;
    private int offerShownGen = -1;
    private static final java.util.HashSet<String> offerDeclined = new java.util.HashSet<>(); // "Not now": until the app process ends

    private static android.content.SharedPreferences offerPrefs() {
        return org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("prive_firstsignin", Context.MODE_PRIVATE);
    }

    /** Loads a page of the followed site. In the dock tabs the silent Sign in with Prive code goes first (capped at 4 s, then the plain
     *  address). When the server says 403 not_previously_signed_in the page opens signed out and ONE question is shown (see below). */
    private void loadSite(String target) {
        if (webView == null || target == null) return;
        if (getIntent().getIntExtra("dock", -1) >= 0 && PriveSiteCode.isSilentSignInHeld(PriveSiteCode.key(target))) {
            // t3007u: after "Forgot code" the page opens signed out; the fan signs in again with one tap on the question
            final int g = ++loadGen;
            doneGen = g;
            hideSignInOffer();
            webView.loadUrl(target);
            offerShownGen = g;
            offerUrl = target;
            offerTitle.setText("Sign in to " + hostOf(target).toLowerCase(java.util.Locale.ROOT) + "?");
            offerCard.setAlpha(0f);
            offerCard.setVisibility(View.VISIBLE);
            offerCard.animate().alpha(1f).setDuration(200).start();
            return;
        }
        if (getIntent().getIntExtra("dock", -1) < 0 || !target.startsWith("https://")) { webView.loadUrl(target); return; }
        final int gen = ++loadGen;
        hideSignInOffer();
        Utilities.globalQueue.postRunnable(() -> {
            PriveNativeApi.SignIn s = PriveNativeApi.siteSignIn(target, false);
            AndroidUtilities.runOnUIThread(() -> finishLoad(gen, target, s));
        });
        AndroidUtilities.runOnUIThread(() -> finishLoad(gen, target, null), 4000);
    }

    private void finishLoad(int gen, String target, PriveNativeApi.SignIn s) {
        if (gen != loadGen || isFinishing() || webView == null) return;
        if (doneGen >= gen) {
            // merge-285: the plain page already opened (4 s cap) and the server's "first sign-in needed" answer came later: still ask once
            if (s != null && s.firstSignInNeeded) { PriveDebugLog.log("site: late first sign-in answer, asking once"); queueSignInOffer(target, gen); }
            return;
        }
        doneGen = gen;
        if (s != null) PriveDebugLog.log("site: sign-in answer code=" + (s.url != null) + " firstSignInNeeded=" + s.firstSignInNeeded);
        webView.loadUrl(s != null && s.url != null ? s.url : target);
        if (s != null && s.firstSignInNeeded) queueSignInOffer(target, gen);
    }

    /** t3007u: "Forgot code": the website's cookies and storage are removed in Prive+; the page reloads signed out and the silent
     *  sign-in waits for the fan's tap on the sign-in question (see loadSite). */
    private void signOutAfterForgottenCode(String key) {
        if (webView == null) return;
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            String site = getIntent().getStringExtra("url");
            int n = 0;
            for (String u : new String[]{site, "https://" + key + "/", "https://www." + key + "/", "http://" + key + "/"}) {
                String ck = u == null ? null : cm.getCookie(u);
                if (ck == null) continue;
                for (String part : ck.split(";")) {
                    String name = part.trim();
                    int eq = name.indexOf('=');
                    if (eq > 0) name = name.substring(0, eq);
                    if (name.isEmpty()) continue;
                    cm.setCookie(u, name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/");
                    cm.setCookie(u, name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Domain=" + key);
                    cm.setCookie(u, name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Domain=." + key);
                    n++;
                }
            }
            cm.flush();
            android.webkit.WebStorage.getInstance().deleteAllData();
            PriveDebugLog.log("sitecode: website cookies cleared (" + n + "), reloading signed out");
        } catch (Throwable t) {
            PriveDebugLog.log("sitecode: clearing the website data failed: " + t.getClass().getSimpleName());
        }
        loadSite(getIntent().getStringExtra("url"));
    }

    private void queueSignInOffer(String target, int gen) {
        String host = hostOf(target).toLowerCase(java.util.Locale.ROOT);
        if (host.isEmpty() || offerShownGen == gen || offerDeclined.contains(host)) return;
        long at = offerPrefs().getLong("o:" + host, 0);
        if (at > 0 && System.currentTimeMillis() - at < 24L * 3600 * 1000) return; // agreed in the last 24 h
        offerShownGen = gen;
        offerUrl = target;
        offerTitle.setText("Sign in to " + host + "?");
        offerCard.setAlpha(0f);
        offerCard.setVisibility(View.VISIBLE);
        offerCard.animate().alpha(1f).setDuration(200).start();
    }

    private void hideSignInOffer() {
        if (offerCard != null) offerCard.setVisibility(View.GONE);
        offerUrl = null;
    }

    private void buildSignInOffer(FrameLayout area, int bg, int fg, int gold) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(bg);
        g.setStroke(dp(1), (fg & 0x00FFFFFF) | 0x40000000);
        card.setBackground(g);
        card.setElevation(dp(6));
        TextView t = new TextView(this);
        t.setTextColor(fg);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
        t.setSingleLine(true);
        card.addView(t);
        TextView body = new TextView(this);
        body.setText("Use your Prive+ account to sign in there. You only do this once.");
        body.setTextColor((fg & 0x00FFFFFF) | 0xB3000000);
        body.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
        card.addView(body);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView no = new TextView(this);
        no.setText("Not now");
        no.setTextColor(fg);
        no.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);
        no.setPadding(dp(14), dp(8), dp(14), dp(8));
        no.setOnClickListener(v -> {
            if (offerUrl != null) offerDeclined.add(hostOf(offerUrl).toLowerCase(java.util.Locale.ROOT));
            hideSignInOffer();
        });
        TextView yes = new TextView(this);
        yes.setText("Sign in");
        yes.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        yes.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);
        yes.setTextColor(0xFF110C0D);
        yes.setGravity(Gravity.CENTER);
        yes.setPadding(dp(22), dp(8), dp(22), dp(8));
        GradientDrawable yg = new GradientDrawable();
        yg.setCornerRadius(dp(17));
        yg.setColor(gold);
        yes.setBackground(yg);
        yes.setOnClickListener(v -> {
            final String target = offerUrl;
            hideSignInOffer();
            if (target == null || webView == null) return;
            offerPrefs().edit().putLong("o:" + hostOf(target).toLowerCase(java.util.Locale.ROOT), System.currentTimeMillis()).apply();
            PriveSiteCode.releaseSilentSignIn(PriveSiteCode.key(target)); // t3007u
            final int gen = ++loadGen;
            doneGen = gen - 1;
            Utilities.globalQueue.postRunnable(() -> {
                PriveNativeApi.SignIn s = PriveNativeApi.siteSignIn(target, true);
                AndroidUtilities.runOnUIThread(() -> finishLoad(gen, target, s));
            });
            AndroidUtilities.runOnUIThread(() -> finishLoad(gen, target, null), 8000);
        });
        row.addView(no);
        row.addView(yes);
        card.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        lp.setMargins(dp(12), dp(8), dp(12), 0);
        card.setVisibility(View.GONE);
        area.addView(card, lp);
        offerCard = card;
        offerTitle = t;
    }

    private void buildNotFoundView(FrameLayout area, int bg, int fg, int gold) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(bg);
        box.setPadding(dp(30), dp(24), dp(30), dp(24));
        TextView t = new TextView(this);
        t.setTextColor(fg);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView retry = new TextView(this);
        retry.setText("Retry");
        retry.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        retry.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
        retry.setTextColor(0xFF110C0D);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(dp(30), dp(10), dp(30), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(gold);
        retry.setBackground(g);
        retry.setOnClickListener(v -> {
            hideNotFound();
            if (webView != null) {
                String u = retryUrl != null ? retryUrl : webView.getUrl();
                if (u != null && !u.startsWith("data:") && !u.startsWith("chrome-error:")) webView.loadUrl(u); else webView.reload();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(18);
        box.addView(retry, rlp);
        box.setVisibility(View.GONE);
        area.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        notFoundView = box;
        notFoundText = t;
        retryUrl = getIntent().getStringExtra("url");
    }

    private void showNotFound(String host) {
        if (notFoundView == null) return;
        String h = host == null ? "" : host.toLowerCase(java.util.Locale.ROOT);
        String sug = nearMissSuggestion(h);
        String text;
        if (sug != null) {
            text = "Website not found: " + h + " does not exist. Did you mean " + sug + "? To remove the wrong website: Settings > Website Connect > Websites, open it, tap the bell, then \"Unfollow this website\".";
        } else if (h.isEmpty()) {
            text = "Website not found. Check the address in Settings > Website Connect.";
        } else {
            text = "Website not found: " + h + " does not exist. Check the address in Settings > Website Connect.";
        }
        notFoundText.setText(text);
        notFoundView.setVisibility(View.VISIBLE);
        PriveDebugLog.log("site: host not found (DNS)");
    }

    private void hideNotFound() {
        if (notFoundView != null) notFoundView.setVisibility(View.GONE);
    }

    @Override protected void onPause() {
        super.onPause();
        if (health != null) health.stop(); // t3056
        if (codeGate != null) codeGate.onPause(); // t3007u: Recents shows no page
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (chrome != null && chrome.onActivityResult(requestCode, resultCode, data)) return; // t289: file chooser answer
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (chrome != null && chrome.onRequestPermissionsResult(requestCode, permissions, grantResults)) return;
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    /** t3232 (Mark 10:54): a native profile button runs on the website page (its session and the site's own code, see prive_chathook.js). */
    public interface ActDone { void done(boolean ok, org.json.JSONObject data, String err, int status); }
    private final java.util.Map<Integer, ActDone> acts = new java.util.HashMap<>();
    private int actSeq;

    void siteAct(String name, String slug, org.json.JSONObject args, ActDone cb) {
        if (webView == null || !validSlug(slug)) { if (cb != null) cb.done(false, null, "no page", 0); return; }
        final int id = ++actSeq;
        if (cb != null) acts.put(id, cb);
        String a = args == null ? "{}" : args.toString();
        PriveDebugLog.log("site: act " + id + " " + name);
        String js = "(function(){if(!window.__priveAct)return 'none';window.__priveAct(" + id + "," + org.json.JSONObject.quote(name) + "," + org.json.JSONObject.quote(slug) + "," + a + ");return 'ok';})()";
        try {
            webView.evaluateJavascript(js, r -> { if (r != null && r.contains("none")) { ActDone c = acts.remove(id); if (c != null) c.done(false, null, "no page", 0); } });
        } catch (Throwable t) { ActDone c = acts.remove(id); if (c != null) c.done(false, null, "no page", 0); }
        AndroidUtilities.runOnUIThread(() -> { ActDone c = acts.remove(id); if (c != null) c.done(false, null, "timeout", 0); }, 20000);
    }

    /** t3232: app theme -> the website page (its own switch, same storage key mp_theme). */
    void syncWebTheme(boolean dark, String why) {
        if (webView == null) return;
        String t = dark ? "dark" : "light";
        PriveDebugLog.log("site: theme -> website " + t + " (" + why + ")");
        try { webView.evaluateJavascript("(function(){try{if(window.__priveSetTheme)__priveSetTheme('" + t + "')}catch(e){}})()", null); } catch (Throwable ignore) {}
    }

    @Override protected void onResume() {
        try { syncWebTheme(org.telegram.ui.ActionBar.Theme.isCurrentThemeDark(), "resume"); } catch (Throwable ignore) {}
        super.onResume();
        String fg = getIntent().getStringExtra("url");
        if (fg != null && getIntent().getIntExtra("dock", -1) >= 0) PriveSiteApp.prefetch(fg); // t289: manifest on every return to the foreground (cache-aware)
        if (health != null && webView != null) health.start(); // t3056
        if (codeGate != null) codeGate.onResume(); // t3007u
        // t2911u: back from Website Connect (the wrong website may have been unfollowed): load this tab's website again
        if (notFoundView != null && notFoundView.getVisibility() == View.VISIBLE && retryUrl != null) {
            String first = firstConfiguredSite();
            if (first != null && !sameHost(first, retryUrl)) { retryUrl = first; }
            hideNotFound();
            if (webView != null) webView.loadUrl(retryUrl);
        }
    }

    private static String firstConfiguredSite() {
        try { org.json.JSONArray a = PriveConfig.sites(); if (a != null && a.length() > 0) { org.json.JSONObject o = a.optJSONObject(0); return o == null ? null : o.optString("url", null); } } catch (Throwable ignore) {}
        return null;
    }

    private static boolean sameHost(String a, String b) {
        try { String ha = Uri.parse(a).getHost(), hb = Uri.parse(b).getHost(); return ha != null && ha.equalsIgnoreCase(hb); } catch (Throwable e) { return false; }
    }

    /** Near miss among the websites this account follows (PriveConfig sites, server order). */
    static String nearMissSuggestion(String host) {
        String h = host.startsWith("www.") ? host.substring(4) : host;
        if (h.isEmpty()) return null;
        String best = null;
        int bestD = Integer.MAX_VALUE;
        try {
            org.json.JSONArray a = PriveConfig.sites();
            for (int i = 0; a != null && i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                String u = o == null ? null : o.optString("url", null);
                String k = u == null ? null : Uri.parse(u).getHost();
                if (k == null) continue;
                k = k.toLowerCase(java.util.Locale.ROOT);
                if (k.startsWith("www.")) k = k.substring(4);
                if (k.equals(h)) continue;
                int d = editDistance(h, k);
                if (d < bestD) { bestD = d; best = k; }
            }
        } catch (Throwable ignore) {}
        String label = h.contains(".") ? h.substring(0, h.indexOf('.')) : h;
        int maxD = label.length() >= 8 ? 2 : 1;
        return bestD <= maxD ? best : null;
    }

    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int diag = prev[0];
            prev[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int tmp = prev[j];
                prev[j] = Math.min(Math.min(prev[j] + 1, prev[j - 1] + 1), diag + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diag = tmp;
            }
        }
        return prev[b.length()];
    }

    private void openInPrive(Uri u) {
        try {
            Intent i = new Intent(this, org.telegram.ui.LaunchActivity.class);
            i.setAction(Intent.ACTION_VIEW);
            i.setData(u);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception ignore) {}
    }

    // ---------- t2903u: admin "chat with this creator" (memberprive.com Admin -> Creators) opens inside Prive+ ----------
    private static final String ADMIN_CHAT_JS = "(function(){if(window.__priveAdminChatHook)return;window.__priveAdminChatHook=1;" +
            "var h=location.hostname.toLowerCase().replace(/^www\\./,'');if(!(h==='memberprive.com'||h.slice(-16)==='.memberprive.com'||(window.__priveAdminDbg&&(h==='10.0.2.2'||h==='localhost'||h==='127.0.0.1'))))return;" +
            "document.addEventListener('click',function(e){try{if(e.button>0)return;var t=e.target;" +
            "var b=t&&t.closest?t.closest('[data-scc-go], a.scc-btn[href]'):null;if(!b)return;" +
            "var slug=b.getAttribute('data-scc-go')||'';if(!slug){var m=/^#\\/admin\\/support\\/([a-z0-9][a-z0-9_-]{0,62})$/.exec(b.getAttribute('href')||'');if(m)slug=m[1];}" +
            "if(!/^[a-z0-9][a-z0-9_-]{0,62}$/.test(slug)||!window.PriveAdminChat)return;" +
            "e.preventDefault();e.stopPropagation();e.stopImmediatePropagation();PriveAdminChat.open(slug);}catch(x){}},true);})();";

    private void injectAdminChatScript() {
        // Emulator test fixture (10.0.2.2 / localhost) counts as the site only in the offline demo mode (debug build + files/prive_demo.json), never in a shipped beta
        if (webView != null) webView.evaluateJavascript((PriveDemo.enabled() ? "window.__priveAdminDbg=1;" : "") + ADMIN_CHAT_JS, null);
    }

    /** memberprive.com (release); the offline demo mode (debug + files/prive_demo.json) also accepts the local emulator test host. */
    private static boolean isAdminChatHost(String host) {
        if (host == null) return false;
        host = host.toLowerCase();
        if (host.equals("memberprive.com") || host.endsWith(".memberprive.com")) return true;
        return PriveDemo.enabled() && (host.equals("10.0.2.2") || host.equals("localhost") || host.equals("127.0.0.1"));
    }

    /** Where the website support thread lives: this page's origin when it is the (debug) test host, else memberprive.com. */
    private String supportBase() {
        try {
            String cur = webView != null ? webView.getUrl() : null;
            Uri cu = cur == null ? null : Uri.parse(cur);
            if (cu != null && cu.getHost() != null && isAdminChatHost(cu.getHost()) && !cu.getHost().toLowerCase().endsWith("memberprive.com")) {
                return cu.getScheme() + "://" + cu.getAuthority();
            }
        } catch (Throwable ignore) {}
        return "https://memberprive.com";
    }

    private static boolean validSlug(String s) {
        return s != null && s.matches("^[a-z0-9][a-z0-9_-]{0,62}$");
    }

    private final class AdminChatBridge {
        @android.webkit.JavascriptInterface
        public void open(String slug) {
            if (!validSlug(slug)) return;
            AndroidUtilities.runOnUIThread(() -> {
                String cur = webView != null ? webView.getUrl() : null;
                String host = cur != null ? Uri.parse(cur).getHost() : null;
                if (host == null) return;
                if (!isAdminChatHost(host)) return;
                openAdminCreatorChat(null, "prive-0b941f", null, slug, "admin creators button");
            });
        }
    }

    private String adminChatBusy;

    /** priveconnect.com/web/?wc_site=&wc_ref=&wc_listing= : true when handled (chat opened natively or website support thread). */
    private boolean openAdminChatForPriveWebLink(Uri u) {
        if (u == null || !u.isHierarchical()) return false;
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
        if (!(h.equals("priveconnect.com") || h.equals("www.priveconnect.com"))) return false;
        String p = u.getPath() == null ? "" : u.getPath();
        if (!(p.equals("/web") || p.startsWith("/web/"))) return false;
        if (u.getQueryParameter("prive_signin") != null || u.getQueryParameter("connect") != null || u.getQueryParameter("add_site") != null) return false;
        String ref = u.getQueryParameter("wc_ref"), listing = u.getQueryParameter("wc_listing"), site = u.getQueryParameter("wc_site");
        if (TextUtils.isEmpty(ref) && TextUtils.isEmpty(listing)) return false;
        openAdminCreatorChat(u.toString(), site, ref, listing, "wc link");
        return true;
    }

    /**
     * Asks the Prive server which website chat this is (GET /api/bridge/find, same as tweb wcOpen.ts) and opens it in the
     * app's website chat. Not found / offline: the website's own support thread (/chat/#/support/<slug>) in this viewer.
     */
    private void openAdminCreatorChat(final String originalLink, final String site, final String ref, final String listing, final String source) {
        final String key = site + "|" + ref + "|" + listing;
        if (key.equals(adminChatBusy)) return;
        adminChatBusy = key;
        Utilities.globalQueue.postRunnable(() -> {
            String convId = null;
            try {
                StringBuilder q = new StringBuilder();
                if (!TextUtils.isEmpty(site)) q.append("site=").append(Uri.encode(site));
                if (!TextUtils.isEmpty(ref)) q.append(q.length() > 0 ? "&" : "").append("ref=").append(Uri.encode(ref));
                if (!TextUtils.isEmpty(listing)) q.append(q.length() > 0 ? "&" : "").append("listing_id=").append(Uri.encode(listing));
                org.json.JSONObject j = PriveServer.api("GET", "/api/bridge/find?" + q, null);
                if (j != null && j.optBoolean("ok", false)) convId = j.optString("convId", null);
                if (convId == null && !TextUtils.isEmpty(ref) && j != null && "not_found".equals(j.optString("error", ""))) {
                    // t3062: a thread the website created a moment ago: ask once more
                    try { Thread.sleep(1200); } catch (InterruptedException ignore) {}
                    j = PriveServer.api("GET", "/api/bridge/find?" + q, null);
                    if (j != null && j.optBoolean("ok", false)) convId = j.optString("convId", null);
                }
                PriveDebugLog.log("site: admin chat find (" + source + "): " + (j == null ? "no answer" : j.optBoolean("ok", false) ? "found" : j.optString("error", "not found")));
            } catch (Throwable t) {
                PriveDebugLog.log("site: admin chat find (" + source + ") failed: " + t.getClass().getSimpleName());
                convId = null;
            }
            final String id = convId;
            AndroidUtilities.runOnUIThread(() -> {
                PriveWebsiteChats.Chat chat = findWebsiteChat(id);
                if (chat == null && id != null && !PriveWebsiteChats.isLoaded()) {
                    // list not read yet: read it once, then look again
                    PriveWebsiteChats.refresh();
                    AndroidUtilities.runOnUIThread(() -> finishAdminCreatorChat(findWebsiteChat(id), listing, source), 2500);
                    return;
                }
                finishAdminCreatorChat(chat, listing, source);
            });
        });
    }

    private static PriveWebsiteChats.Chat findWebsiteChat(String id) {
        if (id == null) return null;
        for (PriveWebsiteChats.Chat c : PriveWebsiteChats.visible()) if (id.equals(c.id)) return c;
        return null;
    }

    private void finishAdminCreatorChat(PriveWebsiteChats.Chat chat, String listing, String source) {
                adminChatBusy = null;
                if (isFinishing()) return;
                if (chat != null) {
                    PriveDebugLog.log("site: admin chat -> website chat (" + source + ")");
                    PriveWebsiteConnectActivity.openChat(PriveSiteBrowserActivity.this, chat);
                    return;
                }
                // t3062: never the website's web chat: the app's Chats tab, with a short note
                PriveDebugLog.log("site: chat not in Prive+ (" + source + "), native Chats tab");
                try { Toast.makeText(PriveSiteBrowserActivity.this, "This chat isn't in Prive+ yet. Try again in a moment.", Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
                onDockTab(PriveDock.CHATS);
    }

    // ---------- t3062: every website chat button / link opens the app's native website chat (never the web chat page) ----------
    private String chatHookJs;

    private String chatHookSource() {
        if (chatHookJs == null) {
            try (InputStream in = getAssets().open("prive_chathook.js")) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                chatHookJs = (PriveDemo.enabled() ? "window.__priveChatDbg=1;" : "") + bo.toString("UTF-8");
            } catch (Exception e) { chatHookJs = ""; }
        }
        return chatHookJs;
    }

    /** Document start where the WebView supports it (the hook then runs before the site's own click handlers and routes). */
    private void installChatHook() {
        try {
            if (webView == null || !androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return;
            String js = chatHookSource();
            if (TextUtils.isEmpty(js)) return;
            java.util.Set<String> rules = new java.util.HashSet<>();
            rules.add("https://memberprive.com"); rules.add("https://*.memberprive.com");
            if (PriveDemo.enabled()) rules.add("*"); // emulator test host (the script itself still checks the host)
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(webView, js, rules);
            PriveDebugLog.log("site: chat hook at document start");
        } catch (Throwable t) {
            PriveDebugLog.log("site: chat hook document start unavailable: " + t.getClass().getSimpleName());
        }
    }

    /** Also after every page load (older WebViews without document-start scripts; a no-op when already there). */
    private void injectChatHook() {
        if (webView == null) return;
        String js = chatHookSource();
        if (!TextUtils.isEmpty(js)) webView.evaluateJavascript(js, null);
    }

    /** memberprive.com /chat/..., /open-chat.html, /app/?creator=|c= (the website's own chat pages). */
    private static boolean isSiteChatPage(Uri u) {
        if (u == null || !u.isHierarchical()) return false;
        String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        if (!"https".equals(sc) && !"http".equals(sc)) return false;
        if (!isAdminChatHost(u.getHost())) return false;
        String p = u.getPath() == null ? "/" : u.getPath();
        if (p.equals("/chat") || p.equals("/chat/") || p.equals("/open-chat.html")) return true;
        return (p.equals("/app") || p.equals("/app/")) && (u.getQueryParameter("creator") != null || u.getQueryParameter("c") != null);
    }

    private void openChatUrlNatively(final String url) {
        if (webView == null) return;
        String js = "(function(){try{return window.__priveChatOpenUrl?(window.__priveChatOpenUrl(" + org.json.JSONObject.quote(url) + ")?'ok':'no'):'none';}catch(e){return 'err';}})()";
        webView.evaluateJavascript(js, res -> {
            if (res != null && res.contains("ok")) { PriveDebugLog.log("site: chat page link -> native chat (hook)"); return; }
            // no hook on this page: load it; the chat page redirects to the site with ?prive_chat= and the hook opens the chat there
            PriveDebugLog.log("site: chat page link, no hook here (" + res + "), loading it for the redirect");
            if (webView != null) webView.loadUrl(url);
        });
    }

    private void showNotConnected(String slug, boolean disabled) {
        try {
            String who = slug == null || slug.isEmpty() ? "This creator" : slug;
            String msg = disabled
                    ? who + "'s creator account is switched off on the website, so there is no Support chat for her in Prive+."
                    : who + " isn't connected yet: she has no creator account on the website, so there is no Support chat for her in Prive+ yet. Connect her first (for example /connect " + (slug == null ? "" : slug) + "), then tap Chat again.";
            new android.app.AlertDialog.Builder(this, org.telegram.ui.ActionBar.Theme.isCurrentThemeDark() ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("Not connected yet").setMessage(msg).setPositiveButton("OK", null).show();
        } catch (Throwable t) {
            try { Toast.makeText(this, "Not connected yet: no Support chat for this creator.", Toast.LENGTH_LONG).show(); } catch (Throwable ignore) {}
        }
    }

    private final class ChatOpenBridge {
        /** t3232: the app's day/night theme for the website's switch (read by prive_chathook.js at page start). */
        @android.webkit.JavascriptInterface
        public String theme() { return org.telegram.ui.ActionBar.Theme.isCurrentThemeDark() ? "dark" : "light"; }

        @android.webkit.JavascriptInterface
        public void open(String json) {
            final org.json.JSONObject m;
            try { m = new org.json.JSONObject(String.valueOf(json)); } catch (Throwable t) { return; }
            AndroidUtilities.runOnUIThread(() -> {
                String cur = webView != null ? webView.getUrl() : null;
                String host = cur != null ? Uri.parse(cur).getHost() : null;
                if (host == null || !isAdminChatHost(host) || isFinishing()) return;
                String kind = m.optString("kind", ""), src = "chat hook " + m.optString("src", "?");
                String slug = m.optString("slug", ""), ref = m.optString("ref", "");
                if ("null".equals(ref)) ref = "";
                if (!ref.isEmpty() && !ref.matches("^mp-(conv|fansuppconv|staffconv)-\\d{1,12}$")) ref = "";
                if (!slug.isEmpty() && !validSlug(slug)) slug = "";
                PriveDebugLog.log("site: " + src + ": " + kind + (ref.isEmpty() ? "" : " ref") + (slug.isEmpty() ? "" : " slug") + (m.optBoolean("staff", false) ? " staff" : "") + (m.has("err") ? " err=" + m.optString("err") : ""));
                // t3232: the page needs to be seen (sign-in / membership for a chat a native page asked for): show it over the native screen
                if ("web".equals(kind)) { revealWebForNative("chat " + m.optString("why", "")); return; }
                if ("act".equals(kind)) { // t3232: answer to a native profile button (siteAct)
                    ActDone cb = acts.remove(m.optInt("id"));
                    PriveDebugLog.log("site: act " + m.optInt("id") + (m.optBoolean("ok") ? " ok" : " failed " + m.optString("err", "") + " " + m.optInt("status")));
                    if (cb != null) cb.done(m.optBoolean("ok"), m.optJSONObject("data"), m.optString("err", ""), m.optInt("status"));
                    return;
                }
                if ("theme".equals(kind)) { // t3232: the website's day/night switch -> the app (native pages follow on layout)
                    boolean dk = !"light".equals(m.optString("theme"));
                    PriveDebugLog.log("site: website theme switch -> " + (dk ? "night" : "day"));
                    if (org.telegram.ui.ActionBar.Theme.isCurrentThemeDark() != dk) PriveWelcomeHooks.setAppTheme(dk);
                    final PriveNativeSiteView nv = PriveNativeSite.find(PriveSiteBrowserActivity.this); // the native pages re-check the theme on layout
                    if (nv != null) for (int k = 1; k <= 8; k++) nv.postDelayed(nv::requestLayout, 250L * k);
                    return;
                }
                if ("unlock".equals(kind)) { PriveDebugLog.log("site: website unlock flow " + (m.optBoolean("ok") ? "opened (" + m.optString("src") + ")" : "not found on the page")); return; }
                if ("list".equals(kind)) { onDockTab(PriveDock.CHATS); return; }
                if ("support".equals(kind)) { if (ref.isEmpty()) { onDockTab(PriveDock.CHATS); return; } openAdminCreatorChat(null, "prive-0b941f", ref, "support", src); return; }
                if ("ref".equals(kind)) { if (ref.isEmpty()) return; openAdminCreatorChat(null, "prive-0b941f", ref, null, src); return; }
                if ("creator".equals(kind)) {
                    if (ref.isEmpty() && slug.isEmpty()) { onDockTab(PriveDock.CHATS); return; }
                    String err = m.optString("err", "");
                    // t3062 (Michelle): admin Chat on a creator with no creator account / Support thread -> say so natively; never look her up
                    // by listing (that can land on the admin's own fan thread, where the website refuses replies) and never the web chat
                    if (m.optBoolean("staff", false) && ref.isEmpty() && ("no_account".equals(err) || "account_disabled".equals(err))) {
                        showNotConnected(slug, "account_disabled".equals(err));
                        return;
                    }
                    openAdminCreatorChat(null, "prive-0b941f", ref.isEmpty() ? null : ref, slug.isEmpty() ? null : slug, src);
                }
            });
        }
    }
}
