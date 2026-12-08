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

    /** dockTab = PriveDock.WEBSITE / ACCOUNT when opened from the dock: the page shows the dock (with auto-hide), like the iPhone tabs. */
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
    private static final int DIM = 0x99000000;

    // ---- dock + auto-hide (iPhone t2862u: scroll / keyboard / sheet / page reasons; handle tap brings it back) ----
    private PriveDock dock;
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
        String url = getIntent().getStringExtra("url");
        String name = getIntent().getStringExtra("name");
        final boolean light = !org.telegram.ui.ActionBar.Theme.isCurrentThemeDark(); // follow the app's day / night theme
        int bg = light ? 0xFFF7F5F0 : 0xFF0A0B12, fg = light ? 0xFF0A0B12 : 0xFFF3EDE2, gold = light ? 0xFFA87508 : 0xFFF0C060;

        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        root = new FrameLayout(this);
        root.setBackgroundColor(0);

        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(bg);
        float r = dp(12);
        sbg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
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
        fbg.setColor(light ? 0xFFFFFFFF : 0xFF10121C);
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

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(gold));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        sheet.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));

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
                progress.setVisibility(p >= 100 ? View.INVISIBLE : View.VISIBLE);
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
        PriveSiteApp.prefetch(url);
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageCommitVisible(WebView view, String u) { injectDockScript(); }
            @Override public void onPageFinished(WebView view, String u) { injectDockScript(); injectRouteScript(); }
            @Override public void onPageStarted(WebView view, String u, Bitmap f) { hideScroll = false; hideSheet = false; hidePage = false; applyDock(); }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
                if (isTelegramLink(u)) { openInPrive(u); return true; } // t.me / telegram.me / tg:// open inside Prive+, never in Telegram or a browser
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
        sheet.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(sheet, slp);
        final int dockTab = getIntent().getIntExtra("dock", -1);
        if (dockTab >= 0) websiteTabRef = new java.lang.ref.WeakReference<>(this); // t2849u: this is the Website tab
        if (dockTab >= 0) {
            dock = new PriveDock(this, this::onDockTab);
            dock.setSelected(dockTab);
            root.addView(dock, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72), Gravity.BOTTOM));
            dockHandle = new View(this) {
                final android.graphics.Paint hp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(android.graphics.Canvas c) {
                    hp.setColor(light ? 0x660A0B12 : 0x99FFFFFF);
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
        if (light && android.os.Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
            lp.topMargin = b.top + dp(6);   // like Telegram's full-size mini app sheet: just below the status bar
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
        webView.loadUrl(url);

        // slide up
        root.post(() -> { setOffset(root.getHeight()); animateTo(0, null); });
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

    private void onDockTab(int item) {
        if (item == PriveDock.WEBSITE || item == PriveDock.ACCOUNT) {
            int cur = getIntent().getIntExtra("dock", -1);
            String base = getIntent().getStringExtra("url");
            if (base != null) base = base.replace("?prive_open=account", "").replace("&prive_open=account", "");
            if (item == PriveDock.ACCOUNT && base != null) base = base + (base.contains("?") ? "&" : "?") + "prive_open=account";
            if (base != null && webView != null) webView.loadUrl(base);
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
        v.setBackground(org.telegram.ui.ActionBar.Theme.createSelectorDrawable(0x22C9A86A, 1));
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
        if (websiteTabRef != null && websiteTabRef.get() == this) websiteTabRef = null;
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
    private void openInPrive(Uri u) {
        try {
            Intent i = new Intent(this, org.telegram.ui.LaunchActivity.class);
            i.setAction(Intent.ACTION_VIEW);
            i.setData(u);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception ignore) {}
    }
}
