/*
 * t3232 (b29, Mark 10:54): the native creator profile buttons run natively.
 *  Tip        -> native tip sheet (amount, message, balance) -> native confirm (balance / cost / after). Only "Send tip" pays,
 *                through the website's own tip code on the website tab's page (its session), never from here.
 *  Follow, ♥  -> native toggles (the site's own API on the website page: /api/fan/follows, /api/me/favorites).
 *  Video call -> native sheet (availability + the site's live quote) -> "Request video call" hands to the site's booking sheet.
 *  Call       -> native sheet (Elite voice call, audio only, the site's quote) -> "Call now" hands to the site's call request.
 *  Signed out -> the site's own sign-in (shown over the app), like the website.
 * Same on iPhone 291 (PriveNativeSiteActions.swift).
 */
package org.telegram.prive;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;

import static org.telegram.prive.PriveNativeSiteView.*;

final class PriveNativeSiteActions {
    private PriveNativeSiteActions() {}

    interface Done { void done(boolean ok, JSONObject data, String err, int status); }

    static void act(String name, String slug, JSONObject args, Done d) {
        PriveSiteBrowserActivity tab = null;
        try { tab = PriveSiteBrowserActivity.websiteTab(); } catch (Throwable ignore) {}
        if (tab == null) { if (d != null) d.done(false, null, "no page", 0); return; }
        tab.siteAct(name, slug, args, (ok, data, err, st) -> { if (d != null) d.done(ok, data, err, st); });
    }

    static JSONObject o(Object... kv) { JSONObject j = new JSONObject(); try { for (int i = 0; i + 1 < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]); } catch (Exception ignore) {} return j; }

    static void toast(Context c, String s) { try { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {} }

    static void signIn(PriveNativeSiteView host, String slug, String why) {
        PriveDebugLog.log("nativesite: " + why + " -> the site's sign-in");
        act("login", slug, null, null);
    }

    // ------------------------------------------------------------ toggles

    interface Toggled { void now(boolean on); }

    static void toggle(PriveNativeSiteView host, String kind, String slug, boolean cur, Toggled ui) {
        act("state", slug, null, (ok, st, err, s) -> {
            if (!ok || st == null) { toast(host.getContext(), "Couldn't reach the website. Try again."); return; }
            if (!st.optBoolean("signedIn")) { signIn(host, slug, kind); return; }
            boolean now = "fav".equals(kind) ? st.optBoolean("favorite", cur) : st.optBoolean("following", cur);
            final boolean want = !now;
            ui.now(want); // instant, like the site
            act(kind, slug, o("on", want), (ok2, d2, e2, s2) -> {
                PriveDebugLog.log("nativesite: " + kind + " " + slug + " -> " + (want ? "on" : "off") + (ok2 ? "" : " failed " + e2));
                if (!ok2) { ui.now(now); toast(host.getContext(), "Couldn't save. Try again."); }
            });
        });
    }

    // ------------------------------------------------------------ sheet

    static int openSheets;

    static final class Sheet {
        final FrameLayout root; final LinearLayout card; final PriveNativeSiteView host; final boolean d;
        Sheet(PriveNativeSiteView host, String title, String sub) {
            this.host = host; d = host.dark;
            Context c = host.getContext();
            root = new FrameLayout(c);
            root.setBackgroundColor(0x99000000);
            root.setClickable(true);
            root.setOnClickListener(v -> close());
            card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClickable(true);
            card.setPadding(dp(20), dp(18), dp(20), dp(18) + host.bottomInset);
            GradientDrawable g = new GradientDrawable();
            g.setColor(d ? 0xFF15110A : 0xFFFFFFFF);
            g.setCornerRadii(new float[]{dp(22), dp(22), dp(22), dp(22), 0, 0, 0, 0});
            g.setStroke(dp(1), d ? 0x33F0C060 : 0x22000000);
            card.setBackground(g);
            card.setTag("prive-sheet");
            TextView t = text(c, title, 18, true, text(d), 0, false);
            card.addView(t);
            if (sub != null && !sub.isEmpty()) { TextView st = text(c, sub, 12.5f, false, muted(d), 0, false); st.setLineSpacing(0, 1.2f); card.addView(st, lp(-1, -2, 6)); }
            root.addView(card, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            host.addView(root, new FrameLayout.LayoutParams(-1, -1));
            openSheets++; PriveNativeSiteView.dock("sheet", true); // b29: the dock stays away while a native sheet is open
            card.setTranslationY(dp(300)); card.animate().translationY(0).setDuration(180).start();
        }
        LinearLayout.LayoutParams lp(int w, int h, int top) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h); l.topMargin = dp(top); return l; }
        void close() {
            if (root.getParent() == null) return;
            ((ViewGroup) root.getParent()).removeView(root);
            openSheets = Math.max(0, openSheets - 1);
            if (openSheets == 0) PriveNativeSiteView.dock("sheet", false);
        }
        void row(String k, String v, boolean strong) {
            Context c = host.getContext();
            LinearLayout r = new LinearLayout(c);
            r.addView(text(c, k, 13, strong, strong ? text(d) : muted(d), 0, false), new LinearLayout.LayoutParams(0, -2, 1f));
            r.addView(text(c, v, 13, true, text(d), 0, false));
            card.addView(r, lp(-1, -2, 10));
        }
        EditText field(String label, String hint, boolean number) {
            Context c = host.getContext();
            card.addView(text(c, label, 11, true, goldText(d), 0.8f, true), lp(-1, -2, 14));
            EditText e = new EditText(c);
            e.setHint(hint); e.setSingleLine(true); e.setTextSize(15);
            e.setTextColor(text(d)); e.setHintTextColor(muted(d));
            e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setPadding(dp(12), 0, dp(12), 0);
            e.setBackground(rounded(d ? 0xFF1E1810 : 0xFFF4F0E8, dp(12), d ? 0x33F0C060 : 0x22000000));
            card.addView(e, lp(-1, dp(44), 6));
            return e;
        }
        LinearLayout buttons(String ghost, Runnable g, String gold, Runnable go) {
            Context c = host.getContext();
            LinearLayout r = new LinearLayout(c);
            if (ghost != null) {
                TextView b = text(c, ghost, 14, true, text(d), 0, false);
                b.setGravity(Gravity.CENTER); b.setBackground(rounded(0, dp(14), d ? 0x55F0C060 : 0x33000000));
                b.setOnClickListener(v -> { if (g != null) g.run(); else close(); });
                r.addView(b, new LinearLayout.LayoutParams(0, dp(46), 1f));
            }
            if (gold != null) {
                TextView b = text(c, gold, 14, true, 0xFF120D05, 0, false);
                b.setGravity(Gravity.CENTER); b.setBackground(goldFill(dp(14))); b.setSingleLine(true);
                b.setContentDescription(gold);
                b.setOnClickListener(v -> { if (go != null) go.run(); });
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, dp(46), 1.4f); if (ghost != null) l.leftMargin = dp(10);
                r.addView(b, l);
            }
            card.addView(r, lp(-1, dp(46), 18));
            return r;
        }
    }

    static String coins(int n) { return n + (n == 1 ? " coin" : " coins"); }

    // ------------------------------------------------------------ tip

    static void tip(PriveNativeSiteView host, String slug, String name) {
        PriveDebugLog.log("nativesite: tip sheet " + slug);
        act("state", slug, null, (ok, st, err, s) -> {
            if (!ok || st == null) { toast(host.getContext(), "Couldn't reach the website. Try again."); return; }
            if (!st.optBoolean("signedIn")) { signIn(host, slug, "tip"); return; }
            final int bal = st.isNull("credits") ? -1 : st.optInt("credits", -1);
            Sheet sh = new Sheet(host, "Tip " + name, "Goes to the creator, minus the platform fee");
            sh.card.setTag("prive-sheet-tip");
            LinearLayout quick = new LinearLayout(host.getContext());
            final EditText amt = sh.field("Amount (coins)", "Any amount", true);
            for (int v : new int[]{5, 10, 25, 50, 100}) {
                TextView q = text(host.getContext(), String.valueOf(v), 13, true, goldText(sh.d), 0, false);
                q.setGravity(Gravity.CENTER); q.setBackground(rounded(0, dp(16), sh.d ? 0x66F0C060 : 0x55A87508));
                q.setOnClickListener(x -> amt.setText(String.valueOf(v)));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, dp(32), 1f); if (quick.getChildCount() > 0) l.leftMargin = dp(8);
                quick.addView(q, l);
            }
            sh.card.addView(quick, sh.lp(-1, dp(32), 8));
            final EditText msg = sh.field("Message (optional)", "Say something nice…", false);
            if (bal >= 0) { TextView b = text(host.getContext(), "Your balance: " + coins(bal) + " · paid from your coins", 11.5f, false, muted(sh.d), 0, false); sh.card.addView(b, sh.lp(-1, -2, 10)); }
            sh.buttons("Cancel", null, "Continue", () -> {
                int a = 0; try { a = Integer.parseInt(amt.getText().toString().trim()); } catch (Exception ignore) {}
                if (a < 1) { toast(host.getContext(), "Enter an amount"); return; }
                if (a > 10000) { toast(host.getContext(), "Max 10,000 coins per tip"); return; }
                AndroidUtilities.hideKeyboard(amt);
                sh.close();
                tipConfirm(host, slug, name, a, msg.getText().toString().trim(), bal);
            });
        });
    }

    static void tipConfirm(PriveNativeSiteView host, String slug, String name, int a, String note, int bal) {
        PriveDebugLog.log("nativesite: tip confirm " + slug + " " + a);
        Sheet sh = new Sheet(host, "Send a " + coins(a) + " tip", "To " + name + (note.isEmpty() ? "" : " · “" + note + "”"));
        sh.card.setTag("prive-sheet-tipconfirm");
        if (bal >= 0) {
            sh.row("Current balance", coins(bal), false);
            sh.row("Cost", "−" + coins(a), false);
            sh.row("Balance after", coins(bal - a), true);
        }
        if (bal >= 0 && bal < a) {
            sh.buttons("Cancel", null, "Top up coins", () -> { sh.close(); host.openWeb(PriveSiteManifest.resolve(host.manifest.origin, "/#/wallet/topup"), "tip top up"); });
            return;
        }
        sh.buttons("Cancel", null, "Send tip · " + coins(a), () -> {
            sh.close();
            PriveDebugLog.log("nativesite: tip SEND " + slug + " " + a + " (fan confirmed)");
            act("tip", slug, o("amt", a, "note", note), (ok, d, err, s) -> toast(host.getContext(), ok ? (d != null && d.optBoolean("sent") ? "💛 Tip sent to " + name : "Finish on the website") : "Couldn't send the tip. Try again."));
        });
    }

    // ------------------------------------------------------------ calls

    static void call(PriveNativeSiteView host, String slug, String name, boolean elite) {
        final String kind = elite ? "elitecall" : "live";
        PriveDebugLog.log("nativesite: call sheet " + kind + " " + slug);
        act("callinfo", slug, o("kind", kind), (ok, ci, err, s) -> {
            if (!ok || ci == null) { toast(host.getContext(), "Couldn't reach the website. Try again."); return; }
            if (ci.optBoolean("unavailable")) {
                Sheet sh = new Sheet(host, name + " isn't available for video calls yet.", "Try again soon — you can still chat with her.");
                sh.card.setTag("prive-sheet-callunavail");
                sh.buttons("OK", null, "Chat with her", () -> { sh.close(); host.openModelChat("", null, slug, "call unavailable chat"); });
                return;
            }
            if (!ci.optBoolean("signedIn")) { signIn(host, slug, kind); return; }
            JSONObject q = ci.optJSONObject("quote");
            String sub = elite ? "Voice call (audio only). 5 coins per minute" : "Private video call with " + name;
            Sheet sh = new Sheet(host, elite ? "Call " + name : "Video call " + name, sub);
            sh.card.setTag(elite ? "prive-sheet-elitecall" : "prive-sheet-videocall");
            boolean done = false;
            if (q != null && !q.has("_err")) {
                if (elite) { // the site's quote: {elite, available, balanceCredits, minCredits, minMinutes}
                    if (!q.optBoolean("elite")) {
                        sh.row("Members only", "Elite membership", true);
                        sh.buttons("Not now", null, "Become Elite", () -> { sh.close(); host.openWeb(PriveSiteManifest.resolve(host.manifest.origin, "/#/membership"), "elite call upgrade"); });
                        done = true;
                    } else if (!q.optBoolean("available")) {
                        sh.row(name + " is not taking calls right now", "", true);
                        sh.buttons("Close", null, null, null);
                        done = true;
                    } else {
                        int min = q.optInt("minCredits", 0), mm = q.optInt("minMinutes", 0), bc = q.optInt("balanceCredits", -1);
                        if (min > 0) sh.row("When she answers", coins(min) + (mm > 0 ? " (" + mm + " min)" : ""), false);
                        if (bc >= 0) sh.row("Your balance", coins(bc), true);
                        if (bc >= 0 && bc < min) { sh.buttons("Not now", null, "Top up coins", () -> { sh.close(); host.openWeb(PriveSiteManifest.resolve(host.manifest.origin, "/#/wallet"), "elite call top up"); }); done = true; }
                    }
                } else { // live quote: {credits, priceLabel, eliteFree}
                    String pl = q.optString("priceLabel", "");
                    if (!pl.isEmpty()) sh.row("Price", pl, false); else if (q.optInt("credits", 0) > 0) sh.row("Price", coins(q.optInt("credits")), false);
                    if (q.optBoolean("eliteFree")) sh.row("Elite", "Free for you", true);
                }
            }
            if (done) return;
            int bal = ci.isNull("credits") ? -1 : ci.optInt("credits", -1);
            if (bal >= 0) sh.row("Your balance", coins(bal), true);
            sh.buttons("Cancel", null, elite ? "Call now" : "Request video call", () -> {
                sh.close();
                PriveDebugLog.log("nativesite: " + kind + " GO " + slug + " (fan confirmed)");
                act("callgo", slug, o("kind", kind), (ok2, d2, e2, s2) -> { if (!ok2) toast(host.getContext(), "Couldn't start the call. Try again."); });
            });
        });
    }

}
