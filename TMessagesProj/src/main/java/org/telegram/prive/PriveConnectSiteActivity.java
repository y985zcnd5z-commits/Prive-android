/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A3; Android port of PriveConnectSiteController.swift): native "Connect your website" for owners. Replaces the
 * Prive server's /app/?tab=websites&as=connect page with the same API and steps:
 *  start: type the website address -> POST /api/sites/auto -> the setup of that website (owned websites listed below);
 *  setup: 1 the one script line (Copy / Share / WordPress plugin / "Can't add scripts?"), live verification (auto poll + Check now),
 *         2 listing pages (detected kinds, pick or type a pattern, Use these pages, re-scan), 3 the Chat on Prive+ button position +
 *         "Chat with us" switch, 4 Advertisers (one link for all unclaimed, per-listing Invite link, site API hint),
 *         Connect API key (create new = replaces old), Website updates.
 * Polls every 4 s while verification / detection / import is pending. Creator pink. Every name and value comes from the server.
 */
package org.telegram.prive;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;

import static org.telegram.messenger.AndroidUtilities.dp;

public class PriveConnectSiteActivity extends PriveNativeActivity {

    public static void open(Context ctx, String siteKey) { open(ctx, siteKey, null); }

    static void open(Context ctx, String siteKey, JSONObject setup) {
        Intent i = new Intent(ctx, PriveConnectSiteActivity.class);
        if (siteKey != null) i.putExtra("key", siteKey);
        if (setup != null) i.putExtra("setup", setup.toString());
        if (!(ctx instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    private String key;
    private JSONArray owned = new JSONArray();
    private JSONObject setup;
    private boolean busy, showAlt, changePattern;
    private String errorText, selectedPattern, typedAddress = "";
    private EditText address;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable pollRun = () -> load(verified() ? null : "verify");
    private boolean resumed;

    @Override protected boolean pullToRefresh() { return getIntent().getStringExtra("key") != null; }
    @Override protected void onPulled() { load("verify"); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        accent = PriveNativeUi.PINK;
        super.onCreate(savedInstanceState);
        key = getIntent().getStringExtra("key");
        try { String s = getIntent().getStringExtra("setup"); if (s != null) setup = new JSONObject(s); } catch (Exception ignore) {}
        setScreenTitle(key == null ? "Connect your website" : "Automatic setup");
        render();
        if (key == null || setup == null) load(null); else schedulePoll();
    }

    @Override protected void onResume() { super.onResume(); resumed = true; if (key == null) load(null); else schedulePoll(); }
    @Override protected void onPause() { super.onPause(); resumed = false; handler.removeCallbacks(pollRun); }
    @Override protected void onDestroy() { handler.removeCallbacks(pollRun); super.onDestroy(); }

    private boolean verified() { return "verified".equals(PriveSiteJson.string(PriveSiteJson.get(setup, "verify.status"))); }

    private void load(String action) {
        Utilities.globalQueue.postRunnable(() -> {
            if (key == null) {
                JSONArray o = null;
                try { o = PriveNativeApi.websites().optJSONArray("owned"); } catch (Exception ignore) {}
                final JSONArray fo = o;
                AndroidUtilities.runOnUIThread(() -> { if (fo != null) owned = fo; if (!isFinishing()) render(); });
                return;
            }
            JSONObject d = null; String err = null;
            try { d = PriveNativeApi.websiteSetup(key, action, action == null ? null : new JSONObject()); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fd = d; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                if (fd != null) { setup = fd; errorText = null; } else if (setup == null) errorText = fe;
                if (refresher != null) refresher.setRefreshing(false);
                render();
                schedulePoll();
            });
        });
    }

    private void schedulePoll() {
        handler.removeCallbacks(pollRun);
        if (setup == null || !resumed) return;
        boolean detecting = PriveSiteJson.bool(PriveSiteJson.get(setup, "detect.running"));
        boolean importing = PriveSiteJson.get(setup, "importing") != null && !PriveSiteJson.bool(PriveSiteJson.get(setup, "importing.finished"));
        if (verified() && !detecting && !importing) return;
        handler.postDelayed(pollRun, 4000);
    }

    // ---- render ----

    @Override
    protected void render() {
        if (address != null) typedAddress = address.getText().toString();
        body.removeAllViews();
        if (key == null) { renderStart(); return; }
        if (setup == null) {
            if (errorText != null) showMessage(errorText, null, null); else body.addView(spinner());
            return;
        }
        JSONObject d = setup;
        String domain = PriveSiteJson.string(PriveSiteJson.get(d, "site.domain"));
        String name = PriveSiteJson.string(PriveSiteJson.get(d, "site.name"));
        if (name != null) setScreenTitle(name);

        // 1 · script line + verification
        LinearLayout one = PriveNativeUi.card(this);
        TextView snip = PriveNativeUi.label(this, d.optString("snippet", ""), 12, PriveNativeUi.text(), false);
        snip.setTypeface(android.graphics.Typeface.MONOSPACE);
        snip.setPadding(dp(16), dp(12), dp(16), dp(12));
        snip.setTextIsSelectable(true);
        PriveNativeUi.addRow(one, snip);
        PriveNativeUi.addRow(one, PriveNativeUi.actionRow(this, "Copy", accent, true, v -> copy(d.optString("snippet", ""))));
        PriveNativeUi.addRow(one, PriveNativeUi.actionRow(this, "Share", accent, true, v -> share(d.optString("snippet", ""))));
        if (PriveSiteJson.nonEmpty(d.optString("plugin", null)) != null) {
            PriveNativeUi.addRow(one, PriveNativeUi.actionRow(this, "WordPress plugin", accent, true, v -> {
                String u = PriveSiteManifest.resolve(PriveServer.baseUrl(), d.optString("plugin"));
                if (u != null) PriveSiteBrowserActivity.open(this, u, "WordPress plugin");
            }));
        }
        if (verified()) {
            String how = PriveSiteJson.string(PriveSiteJson.get(d, "verify.method"));
            how = "script".equals(how) ? "script found on your homepage" : "meta".equals(how) ? "meta tag found" : "dns".equals(how) ? "DNS record found" : "";
            String at = PriveSiteJson.format(PriveSiteJson.get(d, "verify.at"), "ago");
            String sub = how + (!how.isEmpty() && !at.isEmpty() ? " \u00B7 " : "") + at;
            LinearLayout r = PriveNativeUi.row(this, null, "\u2713 Verified", sub, null, null, null, false);
            TextView t = r.findViewWithTag("title");
            t.setTextColor(PriveNativeUi.tagColor("green", accent)); t.setTypeface(AndroidUtilities.bold());
            PriveNativeUi.addRow(one, r);
        } else {
            Object lc = PriveSiteJson.get(d, "verify.lastCheck");
            LinearLayout r = PriveNativeUi.row(this, null, "Waiting for the script on " + (domain == null ? "your website" : domain), lc == null ? null : "checked " + PriveSiteJson.format(lc, "ago"), null, smallSpinner(PriveNativeUi.gold()), null, false);
            TextView t = r.findViewWithTag("title");
            t.setTextColor(PriveNativeUi.gold()); t.setTypeface(AndroidUtilities.bold());
            PriveNativeUi.addRow(one, r);
            PriveNativeUi.addRow(one, PriveNativeUi.actionRow(this, "Check now", accent, true, v -> checkNow()));
            PriveNativeUi.addRow(one, PriveNativeUi.actionRow(this, showAlt ? "Hide other ways" : "Can\u2019t add scripts?", accent, true, v -> { showAlt = !showAlt; render(); }));
            if (showAlt) {
                PriveNativeUi.addRow(one, mono(PriveSiteJson.string(PriveSiteJson.get(d, "verify.meta")), "Add this meta tag to your homepage <head>", v -> copy(PriveSiteJson.string(PriveSiteJson.get(d, "verify.meta")))));
                PriveNativeUi.addRow(one, mono("Name: " + nz(PriveSiteJson.string(PriveSiteJson.get(d, "verify.dns.name"))) + "\nType: TXT\nValue: " + nz(PriveSiteJson.string(PriveSiteJson.get(d, "verify.dns.value"))), "or a DNS TXT record", null));
            }
        }
        String verifyFoot = "Paste this one line before </body> on every page (or in your theme footer).";
        if (!verified()) {
            String err = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(d, "verify.error")));
            verifyFoot += " " + (err == null ? "Prive+ checks automatically as soon as the line is live." : err);
        }
        addSection("1 \u00B7 Add Prive+ to your website", one, verifyFoot);

        if (!verified()) {
            LinearLayout two = PriveNativeUi.card(this);
            PriveNativeUi.addRow(two, PriveNativeUi.row(this, null, "Waiting for verification", null, null, null, null, false));
            ((TextView) two.findViewWithTag("title")).setTextColor(PriveNativeUi.secondary());
            addSection("2 \u00B7 Listing pages", two, "After verification Prive+ finds your listing pages automatically.");
            return;
        }
        // 2 · listing pages
        String pattern = PriveSiteJson.string(PriveSiteJson.get(d, "pattern.pattern"));
        LinearLayout two = PriveNativeUi.card(this);
        String foot = null;
        JSONArray listings = d.optJSONArray("listings");
        if (listings == null) listings = new JSONArray();
        if (pattern != null) {
            int n = listings.length();
            String sub = n + " listing" + (n == 1 ? "" : "s") + " found";
            JSONObject im = d.optJSONObject("importing");
            if (im != null && !PriveSiteJson.bool(im.opt("finished"))) sub += " \u00B7 importing " + nz(PriveSiteJson.string(im.opt("done"))) + "/" + (im.has("total") ? PriveSiteJson.string(im.opt("total")) : "?") + "\u2026";
            sub += ". New pages are added automatically when they\u2019re published or visited.";
            PriveNativeUi.addRow(two, PriveNativeUi.row(this, null, "\u2713 Pages like " + pattern + " are listings", sub, null, null, null, false));
            PriveNativeUi.addRow(two, PriveNativeUi.actionRow(this, "Re-scan", accent, true, v -> post("detect", new JSONObject(), null, null)));
            PriveNativeUi.addRow(two, PriveNativeUi.actionRow(this, changePattern ? "Keep this pattern" : "Change pattern", accent, true, v -> { changePattern = !changePattern; render(); }));
        }
        if (pattern == null || changePattern) {
            JSONObject det = d.optJSONObject("detect");
            if (det == null) det = new JSONObject();
            JSONArray cands = det.optJSONArray("candidates");
            if (cands == null) cands = new JSONArray();
            if (PriveSiteJson.bool(det.opt("running")) || det.isNull("at") || !det.has("at")) {
                PriveNativeUi.addRow(two, PriveNativeUi.row(this, null, "Looking for listing pages (sitemap, links, schema.org)\u2026", null, null, smallSpinner(accent), null, false));
            } else if (cands.length() == 0) {
                foot = "No listing pages found yet (" + nz(PriveSiteJson.string(det.opt("urls"))) + " pages scanned). Add a sitemap.xml, or type the pattern of your listing addresses.";
            } else {
                foot = "Prive+ found these kinds of pages on your site (" + nz(PriveSiteJson.string(det.opt("source"))) + ", " + nz(PriveSiteJson.string(det.opt("urls"))) + " pages). Which ones are listings or advertiser pages?";
                if (selectedPattern == null) selectedPattern = cands.optJSONObject(0).optString("pattern", null);
                for (int i = 0; i < cands.length(); i++) {
                    JSONObject c = cands.optJSONObject(i);
                    if (c == null) continue;
                    String p = c.optString("pattern", "");
                    StringBuilder sub = new StringBuilder();
                    String sample = PriveSiteJson.nonEmpty(c.optString("sampleTitle", null));
                    if (sample != null) sub.append(sample);
                    JSONArray ex = c.optJSONArray("examples");
                    StringBuilder exs = new StringBuilder();
                    for (int k = 0; ex != null && k < Math.min(2, ex.length()); k++) { if (k > 0) exs.append("  "); exs.append(ex.optString(k)); }
                    if (exs.length() > 0) { if (sub.length() > 0) sub.append(" \u00B7 "); sub.append(exs); }
                    JSONArray sg = c.optJSONArray("signals");
                    StringBuilder sgs = new StringBuilder();
                    for (int k = 0; sg != null && k < sg.length(); k++) { if (k > 0) sgs.append(", "); sgs.append(sg.optString(k)); }
                    if (sgs.length() > 0) { if (sub.length() > 0) sub.append(" \u00B7 "); sub.append(sgs); }
                    TextView tick = PriveNativeUi.label(this, p.equals(selectedPattern) ? "\u2713" : "", 18, accent, true);
                    PriveNativeUi.addRow(two, PriveNativeUi.row(this, null, p + " \u00B7 " + nz(PriveSiteJson.string(c.opt("count"))) + " pages" + (i == 0 ? " (suggested)" : ""), sub.toString(), null, tick, v -> { selectedPattern = p; render(); }, false));
                }
            }
            PriveNativeUi.addRow(two, PriveNativeUi.row(this, null, "Type a pattern\u2026", "e.g. /listing/*", null, null, v -> typePattern(), false));
            ((TextView) ((LinearLayout) two.getChildAt(two.getChildCount() - 1)).findViewWithTag("title")).setTextColor(accent);
            PriveNativeUi.addRow(two, PriveNativeUi.actionRow(this, busy ? "Importing\u2026" : "Use these pages", accent, !busy, v -> usePattern()));
        }
        addSection("2 \u00B7 Listing pages", two, foot);

        // 3 · button
        LinearLayout three = PriveNativeUi.card(this);
        String pos = PriveSiteJson.string(PriveSiteJson.get(d, "button.position"));
        PriveNativeUi.addRow(three, PriveNativeUi.valueRow(this, "Position", positionName(pos == null ? "auto" : pos), v -> pickPosition()));
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(PriveSiteJson.bool(PriveSiteJson.get(d, "button.floating")));
        tintSwitch(sw, accent);
        sw.setOnCheckedChangeListener((b, on) -> saveButton(null, on));
        PriveNativeUi.addRow(three, PriveNativeUi.row(this, null, "\u201CChat with us\u201D button on other pages", null, null, sw, null, false));
        addSection("3 \u00B7 Chat on Prive+ button", three, "Added automatically on every listing page. Pages where you placed your own data-prive-listing button are left as they are.");

        // 4 · advertisers
        if (pattern != null || listings.length() > 0) {
            LinearLayout four = PriveNativeUi.card(this);
            int un = 0;
            for (int i = 0; i < listings.length(); i++) if (!PriveSiteJson.bool(listings.optJSONObject(i).opt("claimed"))) un++;
            final int fun = un;
            PriveNativeUi.addRow(four, PriveNativeUi.actionRow(this, "One link for all " + un + " unclaimed", accent, un > 0, v -> invite(null, fun + " listings")));
            for (int i = 0; i < Math.min(40, listings.length()); i++) {
                JSONObject l = listings.optJSONObject(i);
                boolean claimed = PriveSiteJson.bool(l.opt("claimed"));
                String state = claimed ? "\u2713 " + (PriveSiteJson.nonEmpty(l.optString("advertiser", null)) == null || l.isNull("advertiser") ? "advertiser" : l.optString("advertiser"))
                        : (l.opt("invite") instanceof JSONObject ? "invite sent, not claimed yet" : "chats come to you");
                String title = PriveSiteJson.string(l.opt("title"));
                String img = l.isNull("image") ? null : l.optString("image", null);
                TextView inv = null;
                if (!claimed) {
                    inv = PriveNativeUi.label(this, "Invite link", 14, accent, true);
                    inv.setPadding(dp(8), dp(8), dp(4), dp(8));
                    final String id = PriveSiteJson.string(l.opt("id"));
                    inv.setOnClickListener(v -> invite(id, "\u201C" + nz(title) + "\u201D"));
                }
                PriveNativeUi.addRow(four, PriveNativeUi.row(this, PriveNativeUi.avatar(this, img, title, 30, true, accent), title, nz(PriveSiteJson.string(l.opt("id"))) + " \u00B7 " + state, null, inv, null, false));
            }
            if (listings.length() > 40) PriveNativeUi.addRow(four, PriveNativeUi.row(this, null, (listings.length() - 40) + " more on the website", null, null, null, null, false));
            String api = PriveSiteJson.nonEmpty(d.optString("siteApi", null));
            if (api != null) PriveNativeUi.addRow(four, mono(api, "Your website can also fetch a listing\u2019s invite link to email it", v -> copy(api)));
            addSection("4 \u00B7 Advertisers", four, "Send each advertiser their invite link. They open it, log in to Prive+ with Telegram and accept once, and chats for their listings go to them. Until then chats come to you and your moderators.");
        }
        LinearLayout k = PriveNativeUi.card(this);
        PriveNativeUi.addRow(k, PriveNativeUi.actionRow(this, "Create new key", accent, true, v -> newKey()));
        addSection("Connect API key", k, "Lets your website\u2019s server create an advertiser\u2019s Prive+ account and connect their listing in one step. Keep the key secret; it works only for this website. Creating a new key replaces the old one.");
        LinearLayout u = PriveNativeUi.card(this);
        PriveNativeUi.addRow(u, PriveNativeUi.row(this, null, "On", null, null, null, null, false));
        addSection("Website updates", u, "On automatically: Prive+ watches your RSS/Atom feed or sitemap.xml and notifies everyone who chatted from your site. You can also post an update under Setup & team.");
    }

    private void renderStart() {
        LinearLayout c = PriveNativeUi.card(this);
        address = new EditText(this);
        address.setHint("mywebsite.com");
        address.setHintTextColor(PriveNativeUi.secondary());
        address.setTextColor(PriveNativeUi.text());
        address.setBackground(null);
        address.setSingleLine(true);
        address.setTextSize(16);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setPadding(dp(16), dp(12), dp(16), dp(12));
        address.setText(typedAddress);
        address.setContentDescription("Website address");
        address.setOnEditorActionListener((v, id, e) -> { connect(); return true; });
        PriveNativeUi.addRow(c, address);
        addSection(null, c, "Type your website address. Prive+ sets everything up: one line to paste, automatic verification, Chat on Prive+ buttons on your listing pages, and update notifications.");
        LinearLayout c2 = PriveNativeUi.card(this);
        PriveNativeUi.addRow(c2, PriveNativeUi.actionRow(this, busy ? "Setting up\u2026" : "Continue", accent, !busy, v -> connect()));
        addSection(null, c2, null);
        if (owned.length() > 0) {
            LinearLayout c3 = PriveNativeUi.card(this);
            for (int i = 0; i < owned.length(); i++) {
                JSONObject o = owned.optJSONObject(i);
                if (o == null) continue;
                String sub = nz(PriveSiteJson.string(o.opt("domain")));
                String role = PriveSiteJson.string(o.opt("role"));
                if (role != null) sub += " \u00B7 " + role;
                final String k = o.has("key") ? o.optString("key") : o.optString("id");
                PriveNativeUi.addRow(c3, PriveNativeUi.row(this, null, PriveSiteJson.string(o.opt("name")), sub, null, null, v -> open(this, k), true));
            }
            addSection("Your websites", c3, null);
        }
    }

    // ---- actions ----

    private void connect() {
        String text = address == null ? null : PriveSiteJson.nonEmpty(address.getText().toString());
        if (busy) return;
        if (text == null) { if (address != null) { address.requestFocus(); AndroidUtilities.showKeyboard(address); } return; }
        AndroidUtilities.hideKeyboard(address);
        busy = true;
        render();
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null; String err = null;
            try { r = PriveNativeApi.connectWebsite(text); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fr = r; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                if (isFinishing()) return;
                if (fr == null) { render(); dialog("Could not connect that website", fe, "OK", null, null); return; }
                String k = PriveSiteJson.string(PriveSiteJson.get(fr, "site.key"));
                if (k == null) k = PriveSiteJson.string(PriveSiteJson.get(fr, "site.id"));
                PriveDebugLog.log("connect-site: native created");
                typedAddress = "";
                render();
                if (k != null) open(this, k, fr.optJSONObject("setup"));
            });
        });
    }

    private void checkNow() {
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null;
            try { r = PriveNativeApi.websiteSetup(key, "verify", new JSONObject()); } catch (Exception ignore) {}
            final JSONObject fr = r;
            AndroidUtilities.runOnUIThread(() -> {
                if (fr == null) { PriveNativeUi.toast(this, "No connection. Try again."); return; }
                setup = fr;
                if (!verified()) {
                    String e = PriveSiteJson.nonEmpty(PriveSiteJson.string(PriveSiteJson.get(fr, "verify.error")));
                    PriveNativeUi.toast(this, "Not found yet" + (e == null ? "" : ": " + e));
                }
                render();
                schedulePoll();
            });
        });
    }

    private void post(String action, JSONObject body, String ok, Runnable then) {
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null; String err = null;
            try { r = PriveNativeApi.websiteSetup(key, action, body); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fr = r; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                if (fr != null) {
                    if (fr.has("site") || fr.has("verify")) setup = fr;
                    if (ok != null) PriveNativeUi.toast(this, ok);
                    if (then != null) then.run();
                } else PriveNativeUi.toast(this, fe);
                busy = false;
                render();
                schedulePoll();
            });
        });
    }

    private void typePattern() {
        EditText f = new EditText(this);
        f.setHint("/listing/*");
        f.setSingleLine(true);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(f, new LinearLayout.LayoutParams(-1, -2));
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this)
                .setTitle("Listing pages")
                .setMessage("Type the pattern of your listing addresses.")
                .setView(wrap)
                .setPositiveButton("Use", (d, w) -> { String t = PriveSiteJson.nonEmpty(f.getText().toString()); if (t != null) { selectedPattern = t; usePattern(); } })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void usePattern() {
        if (selectedPattern == null || selectedPattern.isEmpty() || busy) { if (!busy) PriveNativeUi.toast(this, "Pick the kind of page that shows a listing"); return; }
        busy = true;
        render();
        try { post("pattern", new JSONObject().put("pattern", selectedPattern), "Listing pages confirmed", () -> changePattern = false); } catch (Exception ignore) {}
    }

    private static String positionName(String v) {
        switch (v) {
            case "floating": return "Floating, bottom right";
            case "end": return "End of the page content";
            case "off": return "Off (my own buttons only)";
            default: return "Under the page title";
        }
    }

    private void pickPosition() {
        final String[] vals = {"auto", "floating", "end", "off"};
        CharSequence[] names = new CharSequence[vals.length];
        for (int i = 0; i < vals.length; i++) names[i] = positionName(vals[i]);
        new org.telegram.ui.ActionBar.AlertDialog.Builder(this)
                .setTitle("Chat on Prive+ button")
                .setItems(names, (d, w) -> saveButton(vals[w], null))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveButton(String position, Boolean floating) {
        String pos = position != null ? position : PriveSiteJson.string(PriveSiteJson.get(setup, "button.position"));
        if (pos == null) pos = "auto";
        boolean fl = floating != null ? floating : PriveSiteJson.bool(PriveSiteJson.get(setup, "button.floating"));
        try { post("button", new JSONObject().put("position", pos).put("floating", fl), "Saved \u00B7 live on your site within 2 minutes", null); } catch (Exception ignore) {}
    }

    private void invite(String id, String what) {
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null; String err = null;
            try {
                JSONObject b = id == null ? new JSONObject().put("all", true) : new JSONObject().put("listingIds", new JSONArray().put(id));
                r = PriveNativeApi.websiteSetup(key, "invites", b);
            } catch (PriveNativeApi.ApiException e) { err = e.text(); } catch (Exception ignore) {}
            final JSONObject fr = r; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                if (fr == null) { PriveNativeUi.toast(this, fe); return; }
                String link = fr.optString("link", null);
                if (link == null) return;
                load(null);
                new org.telegram.ui.ActionBar.AlertDialog.Builder(this)
                        .setTitle("Advertiser invite")
                        .setMessage("Send this link to the advertiser for " + what + ". It works once: the first Prive+ account that accepts it gets these chats.")
                        .setPositiveButton("Copy link", (d, w) -> copy(link))
                        .setNeutralButton("Share", (d, w) -> share(link))
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    private void newKey() {
        dialog("Create a new key?", "The current key stops working.", "Create", () -> Utilities.globalQueue.postRunnable(() -> {
            JSONObject r = null; String err = null;
            try { r = PriveNativeApi.websiteSetup(key, "connect-key", new JSONObject()); } catch (PriveNativeApi.ApiException e) { err = e.text(); }
            final JSONObject fr = r; final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing()) return;
                if (fr == null) { PriveNativeUi.toast(this, fe); return; }
                String k = fr.optString("key", null);
                if (k == null) return;
                String ep = PriveSiteJson.string(fr.opt("endpoint"));
                new org.telegram.ui.ActionBar.AlertDialog.Builder(this)
                        .setTitle("Connect API key")
                        .setMessage("Copy it now: it is shown only once. Use it as Authorization: Bearer KEY on " + (ep == null ? "the Connect API" : ep) + ".")
                        .setPositiveButton("Copy key", (d, w) -> copy(k))
                        .setNegativeButton("Close", null)
                        .show();
            });
        }), "Cancel");
    }

    // ---- helpers ----

    private void copy(String s) {
        if (s == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Prive+", s));
        PriveNativeUi.toast(this, "Copied");
    }

    private void share(String s) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s);
        try { startActivity(Intent.createChooser(i, "Share")); } catch (Exception ignore) {}
    }

    private LinearLayout mono(String title, String sub, View.OnClickListener l) {
        LinearLayout r = PriveNativeUi.row(this, null, title, sub, null, null, l, false);
        TextView t = r.findViewWithTag("title");
        if (t != null) { t.setTypeface(android.graphics.Typeface.MONOSPACE); t.setTextSize(12); }
        return r;
    }

    private View smallSpinner(int color) {
        android.widget.ProgressBar p = new android.widget.ProgressBar(this);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(color));
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
        LinearLayout w = new LinearLayout(this);
        w.addView(p, new LinearLayout.LayoutParams(dp(20), dp(20)));
        return w;
    }

    static void tintSwitch(android.widget.Switch sw, int accent) {
        int off = PriveNativeUi.dark() ? 0xFF8A8174 : 0xFFBDB6AA;
        sw.setThumbTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0xFFFFFFFF, 0xFFF3F1EC}));
        sw.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accent, off}));
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
