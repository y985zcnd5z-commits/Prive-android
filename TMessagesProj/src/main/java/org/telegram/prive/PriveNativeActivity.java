/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0): base screen for the native Prive+ screens (consent, Connect your website, website screens): top bar
 * (back or Close, centred title, optional globe = "Open on website"), pull to refresh, scrolling body, day / night
 * fan palette, edge-to-edge insets, predictive back.
 */
package org.telegram.prive;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;

import static org.telegram.messenger.AndroidUtilities.dp;

public abstract class PriveNativeActivity extends Activity {
    protected LinearLayout root;
    protected LinearLayout body;
    protected ScrollView scroll;
    protected SwipeRefreshLayout refresher;
    protected TextView titleView;
    protected ImageView leftButton, rightButton;
    protected int accent = PriveNativeUi.PINK;
    private boolean darkAtCreate;

    /** true = the left button is a Close (✕) for a screen shown on its own; false = back arrow. */
    protected boolean closeStyle() { return false; }
    protected boolean pullToRefresh() { return false; }
    protected void onPulled() {}

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        org.telegram.messenger.ApplicationLoader.postInitApplication(); // merge-285: a cold start straight into this screen (notification, restored task) must load the signed-in account first
        darkAtCreate = PriveNativeUi.dark();
        int bg = PriveNativeUi.bg(), fg = PriveNativeUi.text();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        FrameLayout bar = new FrameLayout(this);
        bar.setBackgroundColor(PriveNativeUi.bar());
        leftButton = new ImageView(this);
        leftButton.setImageResource(closeStyle() ? R.drawable.ic_layer_close : R.drawable.ic_ab_back);
        leftButton.setScaleType(ImageView.ScaleType.CENTER);
        leftButton.setContentDescription(closeStyle() ? "Close" : "Back");
        leftButton.setBackground(org.telegram.ui.ActionBar.Theme.createSelectorDrawable(0x22FFFFFF, 1));
        leftButton.setOnClickListener(v -> onBackPressed());
        bar.addView(leftButton, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.START | Gravity.CENTER_VERTICAL));
        titleView = PriveNativeUi.label(this, "", 17, fg, true);
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        tlp.leftMargin = tlp.rightMargin = dp(60);
        bar.addView(titleView, tlp);
        rightButton = new ImageView(this);
        rightButton.setImageResource(R.drawable.msg_language);
        rightButton.setScaleType(ImageView.ScaleType.CENTER);
        rightButton.setContentDescription("Open on website");
        rightButton.setBackground(org.telegram.ui.ActionBar.Theme.createSelectorDrawable(0x22FFFFFF, 1));
        rightButton.setVisibility(View.GONE);
        bar.addView(rightButton, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(32));
        scroll.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (pullToRefresh()) {
            refresher = new SwipeRefreshLayout(this);
            refresher.addView(scroll);
            refresher.setOnRefreshListener(this::onPulled);
            root.addView(refresher, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        setContentView(root);
        applyColors();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        }
    }

    /** Re-applies the day / night colours to the frame; subclasses re-render their body. */
    protected void applyColors() {
        int bg = PriveNativeUi.bg();
        root.setBackgroundColor(bg);
        ((View) titleView.getParent()).setBackgroundColor(PriveNativeUi.bar());
        titleView.setTextColor(PriveNativeUi.text());
        leftButton.setColorFilter(accent);
        rightButton.setColorFilter(accent);
        if (refresher != null) { refresher.setColorSchemeColors(accent); refresher.setProgressBackgroundColorSchemeColor(PriveNativeUi.card()); }
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        int f = getWindow().getDecorView().getSystemUiVisibility();
        boolean light = !PriveNativeUi.dark();
        f = light ? (f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().getDecorView().setSystemUiVisibility(f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (darkAtCreate != PriveNativeUi.dark()) { darkAtCreate = PriveNativeUi.dark(); applyColors(); render(); }
    }

    protected abstract void render();

    protected void setScreenTitle(String t) { titleView.setText(t == null ? "" : t); }

    protected View spinner() {
        ProgressBar p = new ProgressBar(this);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
        FrameLayout f = new FrameLayout(this);
        f.addView(p, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        f.setPadding(0, dp(40), 0, dp(40));
        return f;
    }

    /** Centered message (+ optional button) for loading errors. */
    protected void showMessage(String text, String button, View.OnClickListener l) {
        body.removeAllViews();
        TextView t = PriveNativeUi.label(this, text, 16, PriveNativeUi.secondary(), false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(32), dp(60), dp(32), dp(20));
        body.addView(t);
        if (button != null) {
            TextView b = PriveNativeUi.primaryButton(this, button, accent, l);
            LinearLayout.LayoutParams lp = PriveNativeUi.cardParams();
            lp.leftMargin = lp.rightMargin = dp(32);
            body.addView(b, lp);
        }
    }

    protected void addSection(String title, View card, String footer) {
        if (title != null) body.addView(PriveNativeUi.header(this, title));
        else if (body.getChildCount() > 0) body.addView(new View(this), new LinearLayout.LayoutParams(1, dp(16)));
        body.addView(card, PriveNativeUi.cardParams());
        if (footer != null && !footer.isEmpty()) body.addView(PriveNativeUi.footer(this, footer));
    }

    protected void dialog(String title, String message, String ok, Runnable onOk, String cancel) {
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(this);
        if (title != null) b.setTitle(title);
        if (message != null) b.setMessage(message);
        b.setPositiveButton(ok, (d, w) -> { if (onOk != null) onOk.run(); });
        if (cancel != null) b.setNegativeButton(cancel, null);
        b.show();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
