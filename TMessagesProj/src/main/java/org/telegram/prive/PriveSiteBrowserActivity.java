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
    private PriveSiteCodeGate codeGate; // t3007u: the fan's optional website code (lock screen over the page)
    private View dockHandle;
    private boolean hideScroll, hideKeyboard, hideSheet, hidePage, dockShown = true;
    private int insetBottom, imeBottom;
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
        webView.setWebChromeClient(new WebChromeClient() {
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
        });
        webView.addJavascriptInterface(new DockBridge(), "PriveDockNative");
        // PRIVE t2849u: links the website's manifest maps to native screens open natively (fragment links too, via a click hook)
        webView.addJavascriptInterface(new RouteBridge(), "PriveSiteRoute");
        webView.addJavascriptInterface(new AdminChatBridge(), "PriveAdminChat"); // t2903u
        PriveSiteApp.prefetch(url);
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageCommitVisible(WebView view, String u) { if (health != null) health.nav(); injectDockScript(); }
            @Override public void onPageFinished(WebView view, String u) { injectDockScript(); injectRouteScript(); injectAdminChatScript(); probeLive(); if (codeGate != null) codeGate.probe(); }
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
            dock = new PriveDock(this, this::onDockTab);
            dock.setLiveAvailable(PriveDock.liveAvailable(url)); // t2953u: same bar as the main screen
            dock.setSelected(dockTab);
            liveProbe = new Runnable() { @Override public void run() { probeLive(); if (!isFinishing()) AndroidUtilities.runOnUIThread(this, 3000); } };
            AndroidUtilities.runOnUIThread(liveProbe, 3000);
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
            dockHandle.setOnClickListener(v -> { hideScroll = false; hidePage = false; resetScrollJs(); applyDock(); });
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
            lp.topMargin = b.top + (tabMode ? 0 : dp(6));   // sheet: like Telegram's full-size mini app sheet, just below the status bar; tab: right under it
            lp.leftMargin = b.left; lp.rightMargin = b.right;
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
                if (android.os.SystemClock.elapsedRealtime() - t0 > 6000) { // no nav contract on this site: the old account load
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

    /** Show or hide the dock for the current reasons; the page's bottom inset follows the dock. */
    private void applyDock() {
        if (dock == null) return;
        final boolean show = !(hideScroll || hideKeyboard || hideSheet || hidePage);
        if (show != dockShown) {
            dockShown = show;
            dock.animate().translationY(show ? 0 : dp(72) + insetBottom).alpha(show ? 1f : 0f).setDuration(220)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
            dock.setEnabled(show);
        }
        // the handle only when the dock is hidden by scrolling or by the page (not under the keyboard or a sheet)
        dockHandle.setVisibility(!show && !hideKeyboard && !hideSheet ? View.VISIBLE : View.GONE);
        int pad = Math.max(imeBottom, insetBottom + (show ? dp(72) : 0));
        if (sheet.getPaddingBottom() != pad) sheet.setPadding(0, 0, 0, pad);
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

    /** A native website screen's web fallback / "Open on website": load it here. */
    public void loadFromNative(String url) {
        if (webView != null) webView.loadUrl(url);
    }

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
                    if ("scroll".equals(k)) hideScroll = hidden;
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
            "var it=Array.isArray(p)?p:(p&&p.items)||[];return JSON.stringify(it.map(function(i){return {id:String(i.id||''),icon:String(i.icon||''),href:i.href||'',label:i.label||'',active:!!i.active,badge:i.badge==null?'':String(i.badge)};}));}catch(e){return '';}})()";

    private void probeLive() {
        if (codeGate != null) codeGate.probe(); // t3007u: the signed-in role (fans only are asked about a code)
        if (dock == null || webView == null) return;
        final String site = getIntent().getStringExtra("url");
        webView.evaluateJavascript(LIVE_PROBE_JS, res -> {
            try {
                if (res == null || res.length() < 4) return; // no contract on this page: keep the last answer
                String json = new org.json.JSONTokener(res).nextValue().toString();
                org.json.JSONArray a = new org.json.JSONArray(json);
                if (a.length() == 0) { // signed out / gate: keep the last answer (same as the iPhone)
                    if (pendingAccount && ++emptyNavAnswers >= 3) { pendingAccount = false; accountItem = null; siteNavReady = true; routeAccount(); } // t2953u: signed out = the site home
                    return;
                }
                org.json.JSONObject live = null, acct = null, staff = null, activeItem = null; boolean liveActive = false;
                for (int i = 0; i < a.length(); i++) {
                    org.json.JSONObject o = a.getJSONObject(i);
                    String ic = o.optString("icon").toLowerCase(), id = o.optString("id").toLowerCase();
                    if (live == null && ("live".equals(ic) || "live".equals(id))) { live = o; liveActive = o.optBoolean("active"); }
                    else if (acct == null && ("person".equals(ic) || "person.crop.circle".equals(ic) || "account".equals(id))) acct = o;
                    else if (staff == null && ("shield".equals(ic) || "admin".equals(id))) staff = o;
                    if (o.optBoolean("active")) activeItem = o;
                }
                // t2953u-account-route: the site's own account item (else its staff / admin item), as on the iPhone
                siteNavReady = true;
                accountItem = acct != null ? acct : staff;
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

    private void onDockTab(int item) {
        if (item == PriveDock.ACCOUNT && siteNavReady && webView != null) {
            hideScroll = false; hidePage = false; applyDock();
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
            hideScroll = false; hidePage = false; applyDock();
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
            hideScroll = false; hidePage = false; applyDock();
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
        if (webView != null && webView.canGoBack()) webView.goBack(); else dismiss();
    }

    @Override
    protected void onDestroy() {
        if (liveProbe != null) AndroidUtilities.cancelRunOnUIThread(liveProbe); // t2953u
        if (codeGate != null) codeGate.stop(); // t3007u
        if (websiteTabRef != null && websiteTabRef.get() == this) websiteTabRef = null;
        if (health != null) health.stop(); // t3056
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

    @Override protected void onResume() {
        super.onResume();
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
                PriveDebugLog.log("site: admin chat not in Prive+ (" + source + "), website support thread in the viewer");
                if (webView != null && validSlug(listing)) webView.loadUrl(supportBase() + "/chat/#/support/" + listing);
    }
}
