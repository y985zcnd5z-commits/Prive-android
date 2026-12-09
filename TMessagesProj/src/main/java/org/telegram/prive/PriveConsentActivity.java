/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A2; Android port of PriveConsentController.swift): native invite / connect consent. Replaces the Prive
 * server's /app/?claim= and /app/?as=offer web pages with the same API and wording:
 *  - connect link (connect: true, pcl_ token): "Connect <listing> to your Prive account", ONE Confirm tap connects at once
 *    (also hidden / unverified listings: the server decides), no checkbox;
 *  - advertiser invite: "Advertiser invite", the listings, one consent checkbox, "Accept & link my listings" / "Not now";
 *  - website offers (GET /api/identity/offers): the same invite with "<site> says this Telegram account is <listings>.";
 *    "Not now" dismisses the offer, several offers follow one another.
 * After accepting: the website is followed (if not yet) and website chats refresh at once. Creator pink. Generic names only.
 * Pref "PriveConsentWeb" = true (prefs "prive") opens the old web pages instead (PriveWebsiteConnectActivity decides).
 */
package org.telegram.prive;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;

import java.util.ArrayList;
import java.util.List;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveConsentActivity extends PriveNativeActivity {

    public static boolean useWebScreens() {
        return org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("prive", Context.MODE_PRIVATE).getBoolean("PriveConsentWeb", false);
    }

    /** token = an invite / connect token; null = the pending website offers. */
    public static void open(Context ctx, String token) {
        Intent i = new Intent(ctx, PriveConsentActivity.class);
        if (token != null) i.putExtra("token", token);
        if (!(ctx instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    private boolean offersMode;
    private final List<JSONObject> offers = new ArrayList<>();
    private String token, intro, username, errorText, doneText;
    private JSONObject info;
    private boolean agreed, busy = true, acceptedAny;
    private volatile String openAfterUrl; // t2914: the claimed website (with ?prive_sso=<code>) to open in the Website tab when this screen closes

    private boolean connect() { return info != null && info.optBoolean("connect", false); }
    private JSONArray listings() { JSONArray a = info == null ? null : info.optJSONArray("listings"); return a == null ? new JSONArray() : a; }
    private String siteName() { String s = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(info, "site.name"))); return s == null ? "This website" : s; }
    private String siteDomain() { return PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(info, "site.domain"))); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        accent = PriveNativeUi.PINK;
        super.onCreate(savedInstanceState);
        setScreenTitle("Website invite");
        String t = getIntent().getStringExtra("token");
        offersMode = t == null;
        render();
        Utilities.globalQueue.postRunnable(() -> {
            String u = PriveNativeApi.myUsername();
            if (offersMode) {
                JSONArray a = PriveNativeApi.identityOffers();
                AndroidUtilities.runOnUIThread(() -> {
                    username = u;
                    for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) offers.add(a.optJSONObject(i));
                    nextOffer();
                });
            } else {
                AndroidUtilities.runOnUIThread(() -> { username = u; show(t, null); });
            }
        });
    }

    private void nextOffer() {
        if (offers.isEmpty()) { finishFlow(); return; }
        JSONObject o = offers.remove(0);
        String t = o.optString("token", null);
        if (t == null) { nextOffer(); return; }
        List<String> titles = new ArrayList<>();
        JSONArray ls = o.optJSONArray("listings");
        for (int i = 0; ls != null && i < ls.length(); i++) { String s = PriveSiteJson.string(ls.opt(i)); if (s != null) titles.add(s); }
        String site = o.opt("site") instanceof String ? o.optString("site") : PriveSiteJson.string(PriveSiteJson.get(o, "site.name"));
        if (site == null) site = "This website";
        show(t, site + " says this Telegram account is " + android.text.TextUtils.join(", ", titles) + ".");
    }

    private void show(String t, String introText) {
        token = t; intro = introText; agreed = false; errorText = null; doneText = null; busy = true; info = null;
        render();
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject d = null; String err = null;
            try { d = PriveNativeApi.claimDetails(t); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fd = d; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                info = fd; errorText = fe; busy = false;
                PriveDebugLog.log(fd != null ? "consent: native " + (connect() ? "connect" : "invite") + " " + listings().length() : "consent: native details failed");
                render();
            });
        });
    }

    private void accept() {
        if (token == null || busy || !(connect() || agreed)) return;
        busy = true;
        render();
        final String t = token;
        final boolean isConnect = connect();
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null; String err = null;
            try { r = PriveNativeApi.acceptClaim(t); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fr = r; final String fe = err;
            if (fr != null) {
                PriveWebsiteChats.refresh();
                if (PriveNativeApi.followClaimedWebsite(t)) PriveWebsiteChats.refresh();
                // t2914: accepting the invite is the consent for the first Sign in with Prive: get the signed-in address of the website now
                if (openAfterUrl == null) openAfterUrl = PriveNativeApi.claimedSiteSignInUrl(t);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                busy = false;
                if (fr == null) {
                    PriveDebugLog.log("consent: native accept failed");
                    dialog(isConnect ? "Could not connect" : "Could not link", fe, "OK", null, null);
                } else {
                    acceptedAny = true;
                    if (isConnect) {
                        JSONObject l = listings().optJSONObject(0);
                        String title = l == null ? null : PriveSiteJson.nonEmpty(l.optString("title", null));
                        doneText = "Connected: " + (title == null ? "your listing" : title) + ". Its chats now come to you.";
                    } else {
                        Double n = PriveSiteJson.number(fr.opt("listings"));
                        int c = n == null ? listings().length() : n.intValue();
                        String site = PriveSiteJson.string(fr.opt("site"));
                        doneText = "Linked: " + c + " listing" + (c == 1 ? "" : "s") + " on " + (site == null ? siteName() : site) + ". Their chats now come to you.";
                    }
                    PriveDebugLog.log("consent: native accepted");
                }
                render();
            });
        });
    }

    private void notNow() {
        if (offersMode && token != null) {
            final String t = token;
            busy = true; info = null;
            render();
            Utilities.globalQueue.postRunnable(() -> { PriveNativeApi.dismissOffer(t); AndroidUtilities.runOnUIThread(this::nextOffer); });
            return;
        }
        finishFlow();
    }

    private void afterDone() {
        if (offersMode && !offers.isEmpty()) { busy = true; info = null; doneText = null; render(); nextOffer(); return; }
        finishFlow();
    }

    private void finishFlow() {
        if (acceptedAny) setResult(RESULT_OK);
        final String open = acceptedAny ? openAfterUrl : null;
        finish();
        if (open != null) {
            String host = android.net.Uri.parse(open).getHost();
            PriveDebugLog.log("consent: opening the claimed website in the Website tab");
            PriveSiteBrowserActivity.open(this, open, host, null, PriveDock.WEBSITE);
        }
    }

    @Override
    public void onBackPressed() { finishFlow(); }

    // ---- render ----

    @Override
    protected void render() {
        body.removeAllViews();
        int text = PriveNativeUi.text();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(20), dp(16), dp(20), dp(4));
        body.addView(head);
        if (busy && info == null && doneText == null) {
            body.addView(spinner());
            return;
        }
        if (doneText != null) {
            TextView check = PriveNativeUi.label(this, "\u2713", 30, 0xFFFFFFFF, true);
            check.setGravity(Gravity.CENTER);
            check.setBackground(roundOval(accent));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(12);
            head.addView(check, lp);
            TextView l = PriveNativeUi.label(this, doneText, 17, text, true);
            l.setGravity(Gravity.CENTER);
            l.setPadding(0, dp(14), 0, dp(10));
            head.addView(l);
            addButtons(PriveNativeUi.primaryButton(this, "Done", accent, v -> afterDone()), null);
            return;
        }
        if (errorText != null) {
            TextView l = PriveNativeUi.label(this, errorText, 16, text, false);
            l.setGravity(Gravity.CENTER);
            l.setPadding(0, dp(30), 0, dp(10));
            head.addView(l);
            addButtons(PriveNativeUi.secondaryButton(this, "Close", v -> notNow()), null);
            return;
        }
        if (info == null) return;
        boolean isConnect = connect();
        if (isConnect) {
            JSONObject l0 = listings().optJSONObject(0);
            String t = l0 == null ? null : PriveSiteJson.nonEmpty(l0.optString("title", null));
            head.addView(PriveNativeUi.label(this, "Connect " + (t == null ? "your listing" : t) + " to your Prive account", 22, text, true));
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append(siteName());
            sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, sb.length(), 0);
            sb.append(" will send the chats for this listing to this Prive+ account").append(username != null ? " (@" + username + ")" : "").append(", including earlier chats.");
            TextView p = PriveNativeUi.label(this, sb, 15, text, false);
            p.setPadding(0, dp(10), 0, dp(6));
            head.addView(p);
        } else {
            head.addView(PriveNativeUi.label(this, "Advertiser invite", 22, text, true));
            if (intro != null) { TextView i = PriveNativeUi.label(this, intro, 15, text, false); i.setPadding(0, dp(10), 0, 0); head.addView(i); }
            Double n = PriveSiteJson.number(info.opt("count"));
            int c = n == null ? listings().length() : n.intValue();
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append(siteName());
            sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, sb.length(), 0);
            String domain = siteDomain();
            sb.append(domain != null ? " (" + domain + ")" : "").append(" invites you to answer Website Connect chats for ").append(c == 1 ? "your listing" : "your " + c + " listings").append(":");
            TextView p = PriveNativeUi.label(this, sb, 15, text, false);
            p.setPadding(0, dp(10), 0, dp(6));
            head.addView(p);
        }
        // listings
        LinearLayout card = PriveNativeUi.card(this);
        int max = isConnect ? Math.min(1, listings().length()) : listings().length();
        for (int i = 0; i < max; i++) {
            JSONObject l = listings().optJSONObject(i);
            if (l == null) continue;
            String title = PriveSiteJson.string(l.opt("title"));
            String sub = PriveSiteJson.string(l.opt("url"));
            if (sub == null) sub = PriveSiteJson.string(l.opt("id"));
            String img = l.optString("image", null);
            if (img != null && !img.startsWith("http")) img = PriveSiteManifest.resolve(PriveServer.baseUrl(), img);
            View av = PriveNativeUi.avatar(this, img, title, 30, false, accent);
            LinearLayout row = PriveNativeUi.row(this, av, title, sub, null, null, null, false);
            PriveNativeUi.addRow(card, row);
        }
        if (card.getChildCount() > 0) addSection(null, card, isConnect ? info.optString("consentText", null) : null);
        if (!isConnect) {
            LinearLayout agree = PriveNativeUi.card(this);
            TextView box = PriveNativeUi.label(this, agreed ? "\u2713" : "", 16, 0xFFFFFFFF, true);
            box.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = PriveNativeUi.round(agreed ? accent : 0, 5);
            if (!agreed) g.setStroke(dp(2), accent);
            box.setBackground(g);
            LinearLayout r = PriveNativeUi.row(this, box, null, null, null, null, v -> { if (!busy) { agreed = !agreed; render(); } }, false);
            TextView ct = PriveNativeUi.label(this, info.optString("consentText", ""), 14, text, true);
            ((LinearLayout) r.getChildAt(1)).addView(ct);
            r.setContentDescription(agreed ? "Consent, checked" : "Consent, not checked");
            ((LinearLayout.LayoutParams) box.getLayoutParams()).width = dp(24);
            ((LinearLayout.LayoutParams) box.getLayoutParams()).height = dp(24);
            PriveNativeUi.addRow(agree, r);
            addSection(null, agree, "The website\u2019s chat moderators can read these chats and may reply for moderation & support. Visitors never see your username or number.");
        }
        TextView primary = PriveNativeUi.primaryButton(this, busy ? (isConnect ? "Connecting\u2026" : "Linking\u2026") : (isConnect ? "Confirm" : "Accept & link my listings"), accent, v -> accept());
        boolean enabled = !busy && (isConnect || agreed);
        primary.setEnabled(enabled);
        primary.setAlpha(enabled ? 1f : 0.5f);
        TextView secondary = PriveNativeUi.secondaryButton(this, isConnect ? "Cancel" : "Not now", v -> notNow());
        secondary.setEnabled(!busy);
        addButtons(primary, secondary);
    }

    private void addButtons(View a, View b) {
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(16), dp(20), dp(16), dp(16));
        foot.addView(a, new LinearLayout.LayoutParams(-1, -2));
        if (b != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            foot.addView(b, lp);
        }
        body.addView(foot);
    }

    private static android.graphics.drawable.GradientDrawable roundOval(int c) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(c);
        return g;
    }
}
