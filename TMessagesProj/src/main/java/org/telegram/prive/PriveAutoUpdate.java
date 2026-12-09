/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * In-app update for the sideloaded Android beta (no Google Play, not the stock BetaUpdaterController / HockeyApp).
 *
 * On launch and on resume (at most every 6 hours) it reads a small JSON from the Prive server:
 *   {"versionCode": 74089, "versionName": "13.4.4 (b19)", "url": "https://…/x.apk", "sha256": "<hex>", "notes": "…"}
 * When versionCode is higher than the installed one it downloads the APK in the background into the app cache,
 * checks the sha256 (and that it is this app's package), then opens the system installer through the FileProvider.
 * If "Install unknown apps" is off for Prive+, a short gold prompt opens that setting; if the prompt is dismissed,
 * a small "Update ready – Install" banner stays at the top until it is used. After the update the cached APK is removed.
 * DEBUG builds can point at a local test server with files/prive_update.json {"url":"http://10.0.2.2:8290/android-update.json"}.
 */
package org.telegram.prive;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.Utilities;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

public final class PriveAutoUpdate {
    private PriveAutoUpdate() {}

    public static final String UPDATE_URL = "https://priveconnect.com/_install/n015b515e97dbd24517bc53f3/android-update.json";
    private static final long INTERVAL = 6L * 60 * 60 * 1000;
    private static final long MAX_APK = 400L * 1024 * 1024;
    private static final String TAG_BANNER = "prive_update_banner";

    private static volatile boolean busy;
    private static boolean promptedThisRun;     // the installer / settings prompt opens by itself once per app run
    private static boolean waitingForSettings;  // came back from "Install unknown apps" → go straight on to the installer
    private static boolean bannerClosed;        // ✕ on the banner: hide it until the next app run

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("prive_update", Context.MODE_PRIVATE);
    }

    private static long installedCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return Long.MAX_VALUE; // unknown: never offer an update
        }
    }

    private static String feedUrl(Context c) {
        if (BuildConfig.DEBUG) {
            try {
                File f = new File(c.getFilesDir(), "prive_update.json");
                if (f.exists()) {
                    String u = new JSONObject(new String(readAll(new FileInputStream(f), 64 * 1024), "UTF-8")).optString("url", "");
                    if (!TextUtils.isEmpty(u)) return u;
                }
            } catch (Exception ignore) {}
        }
        return UPDATE_URL;
    }

    /** https only; DEBUG builds may use http on the emulator's host / localhost for tests. */
    private static boolean allowed(String u) {
        if (u == null) return false;
        Uri p = Uri.parse(u);
        if ("https".equals(p.getScheme())) return true;
        if (BuildConfig.DEBUG && "http".equals(p.getScheme())) {
            String h = p.getHost();
            return "10.0.2.2".equals(h) || "127.0.0.1".equals(h) || "localhost".equals(h);
        }
        return false;
    }

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "prive-update");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** LaunchActivity.onResume: check (throttled), then prompt / show the banner for a verified download. */
    public static void onResume(Activity a) {
        if (a == null) return;
        final Context c = a.getApplicationContext();
        final SharedPreferences p = prefs();
        final long installed = installedCode(c);
        long readyCode = p.getLong("ready_code", 0);
        if (readyCode > 0 && readyCode <= installed) {
            clear(c); // updated (or downgraded build installed) — drop the old download
            readyCode = 0;
        }
        File ready = readyCode > 0 ? new File(p.getString("ready_file", "")) : null;
        if (ready != null && ready.exists()) {
            if (waitingForSettings && canInstall(a)) {
                waitingForSettings = false;
                launchInstaller(a, ready);
            } else if (!promptedThisRun && firstPrompt(readyCode)) {
                promptedThisRun = true;
                startInstall(a);
            } else {
                showBanner(a);
            }
        } else {
            removeBanner(a);
        }
        final long now = System.currentTimeMillis();
        boolean force = BuildConfig.DEBUG && new File(c.getFilesDir(), "prive_update.force").exists();
        if (busy || (!force && now - p.getLong("last_check", 0) < INTERVAL)) return;
        busy = true;
        p.edit().putLong("last_check", now).apply();
        final java.lang.ref.WeakReference<Activity> ref = new java.lang.ref.WeakReference<>(a);
        Utilities.globalQueue.postRunnable(() -> {
            try {
                check(c, installed);
            } catch (Throwable e) {
                PriveDebugLog.log("update: check failed " + e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                busy = false;
            }
            AndroidUtilities.runOnUIThread(() -> {
                Activity act = ref.get();
                if (act == null || act.isFinishing()) return;
                File f = readyFile(c);
                if (f != null && !promptedThisRun && firstPrompt(prefs().getLong("ready_code", 0))) {
                    promptedThisRun = true;
                    startInstall(act);
                } else if (f != null) {
                    showBanner(act);
                }
            });
        });
    }

    /** The prompt opens by itself once per downloaded version; after that only the banner (and its Install) remain. */
    private static boolean firstPrompt(long code) {
        SharedPreferences p = prefs();
        if (p.getLong("prompted_code", 0) == code) return false;
        p.edit().putLong("prompted_code", code).apply();
        return true;
    }

    private static File readyFile(Context c) {
        SharedPreferences p = prefs();
        long code = p.getLong("ready_code", 0);
        if (code <= installedCode(c)) return null;
        File f = new File(p.getString("ready_file", ""));
        return f.exists() ? f : null;
    }

    private static void check(Context c, long installed) throws Exception {
        String feed = feedUrl(c);
        if (!allowed(feed)) return;
        HttpURLConnection h = (HttpURLConnection) new URL(feed).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setUseCaches(false);
        h.setRequestProperty("Cache-Control", "no-cache");
        int code = h.getResponseCode();
        if (code != 200) { PriveDebugLog.log("update: feed HTTP " + code); h.disconnect(); return; }
        JSONObject j = new JSONObject(new String(readAll(h.getInputStream(), 64 * 1024), "UTF-8"));
        h.disconnect();
        long vc = j.optLong("versionCode", 0);
        String url = j.optString("url", "");
        String sha = j.optString("sha256", "").trim().toLowerCase(Locale.US);
        PriveDebugLog.log("update: feed versionCode " + vc + " installed " + installed);
        if (vc <= installed || !allowed(url) || !sha.matches("[0-9a-f]{64}")) return;
        SharedPreferences p = prefs();
        p.edit().putString("name", j.optString("versionName", "")).putString("notes", j.optString("notes", "")).apply();
        File target = new File(dir(c), "prive-" + vc + ".apk");
        if (p.getLong("ready_code", 0) == vc && target.exists() && sha.equals(sha256(target))) return; // already here
        // clean older downloads
        File[] old = dir(c).listFiles();
        if (old != null) for (File f : old) f.delete();
        File part = new File(dir(c), "prive-" + vc + ".part");
        HttpURLConnection d = (HttpURLConnection) new URL(url).openConnection();
        d.setConnectTimeout(15000);
        d.setReadTimeout(60000);
        if (d.getResponseCode() != 200) { PriveDebugLog.log("update: apk HTTP " + d.getResponseCode()); d.disconnect(); return; }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream in = d.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_APK) throw new java.io.IOException("too big");
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        } finally {
            d.disconnect();
        }
        String got = hex(md.digest());
        if (!sha.equals(got)) {
            PriveDebugLog.log("update: sha256 mismatch, discarded");
            part.delete();
            return;
        }
        PackageInfo info = c.getPackageManager().getPackageArchiveInfo(part.getAbsolutePath(), 0);
        if (info == null || !c.getPackageName().equals(info.packageName)) {
            PriveDebugLog.log("update: not this app's package, discarded");
            part.delete();
            return;
        }
        if (!part.renameTo(target)) { part.delete(); return; }
        p.edit().putLong("ready_code", vc).putString("ready_file", target.getAbsolutePath()).apply();
        PriveDebugLog.log("update: downloaded + verified " + vc + " (" + total + " bytes)");
    }

    private static void clear(Context c) {
        File[] old = dir(c).listFiles();
        if (old != null) for (File f : old) f.delete();
        prefs().edit().remove("ready_code").remove("ready_file").apply();
    }

    private static boolean canInstall(Context c) {
        return Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls();
    }

    /** Banner tap / first prompt: the installer, or first the gold "allow updates" prompt. */
    public static void startInstall(Activity a) {
        File f = readyFile(a);
        if (f == null) { removeBanner(a); return; }
        if (canInstall(a)) launchInstaller(a, f);
        else showAllowPrompt(a);
    }

    private static void launchInstaller(Activity a, File f) {
        try {
            Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".provider", f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
            PriveDebugLog.log("update: installer opened");
            showBanner(a); // still there if the installer is cancelled
        } catch (Exception e) {
            PriveDebugLog.log("update: installer failed " + e.getMessage());
            showBanner(a);
        }
    }

    // ---- UI ----

    private static String versionText() {
        String n = prefs().getString("name", "");
        return TextUtils.isEmpty(n) ? "A new version of Prive+" : "Prive+ " + n;
    }

    private static void showAllowPrompt(Activity a) {
        if (a.isFinishing()) return;
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(22), AndroidUtilities.dp(22), AndroidUtilities.dp(22), AndroidUtilities.dp(16));
        box.setBackground(PriveNativeUi.round(PriveNativeUi.card(), 18));
        int gold = PriveNativeUi.gold();
        TextView t = PriveNativeUi.label(a, "Update ready", 19, PriveNativeUi.text(), true);
        box.addView(t);
        TextView m = PriveNativeUi.label(a, versionText() + " is downloaded. To install it, allow Prive+ to install apps: turn on \u201CAllow from this source\u201D, then come back.", 15, PriveNativeUi.secondary(), false);
        m.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(18));
        box.addView(m);
        String notes = prefs().getString("notes", "");
        if (!TextUtils.isEmpty(notes)) {
            TextView nv = PriveNativeUi.label(a, notes, 14, PriveNativeUi.secondary(), false);
            nv.setPadding(0, 0, 0, AndroidUtilities.dp(16));
            box.addView(nv, 1 + 1);
        }
        box.addView(PriveNativeUi.primaryButton(a, "Open settings", gold, v -> {
            d.dismiss();
            waitingForSettings = true;
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            } catch (Exception e) {
                a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            }
        }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));
        TextView later = PriveNativeUi.label(a, "Not now", 15, gold, true);
        later.setGravity(Gravity.CENTER);
        later.setPadding(0, AndroidUtilities.dp(14), 0, AndroidUtilities.dp(6));
        later.setOnClickListener(v -> d.cancel());
        box.addView(later, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(box);
        d.setOnCancelListener(x -> showBanner(a));
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(Math.min(AndroidUtilities.displaySize.x - AndroidUtilities.dp(48), AndroidUtilities.dp(380)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    public static void showBanner(Activity a) {
        if (bannerClosed || a.isFinishing() || readyFile(a) == null) return;
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return;
        View old = content.findViewWithTag(TAG_BANNER);
        if (old != null) content.removeView(old);
        int gold = PriveNativeUi.gold();
        LinearLayout b = new LinearLayout(a);
        b.setTag(TAG_BANNER);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(PriveNativeUi.round(PriveNativeUi.dark() ? 0xF22A1F22 : 0xF7FFFFFF, 22));
        b.setElevation(AndroidUtilities.dp(6));
        b.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(4), 0);
        View dot = new View(a);
        dot.setBackground(PriveNativeUi.round(gold, 4));
        b.addView(dot, new LinearLayout.LayoutParams(AndroidUtilities.dp(8), AndroidUtilities.dp(8)));
        TextView t = PriveNativeUi.label(a, "Update ready", 14, PriveNativeUi.text(), true);
        t.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(6), 0);
        b.addView(t);
        TextView install = PriveNativeUi.label(a, "Install", 14, gold, true);
        install.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(10));
        install.setOnClickListener(v -> startInstall(a));
        b.addView(install);
        TextView x = PriveNativeUi.label(a, "\u2715", 14, PriveNativeUi.secondary(), false);
        x.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        x.setContentDescription("Close");
        x.setOnClickListener(v -> { bannerClosed = true; removeBanner(a); });
        b.addView(x);
        b.setOnClickListener(v -> startInstall(a));
        // just above the dock (dock 72dp + the navigation bar), out of the way of the title and search
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, AndroidUtilities.dp(44), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = AndroidUtilities.navigationBarHeight + AndroidUtilities.dp(84);
        content.addView(b, lp);
    }

    private static void removeBanner(Activity a) {
        ViewGroup content = a.findViewById(android.R.id.content);
        View old = content == null ? null : content.findViewWithTag(TAG_BANNER);
        if (old != null) content.removeView(old);
    }

    // ---- utils ----

    private static byte[] readAll(InputStream in, int max) throws java.io.IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > max) throw new java.io.IOException("too big");
            }
            return o.toByteArray();
        }
    }

    private static String sha256(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.US, "%02x", x));
        return s.toString();
    }
}
