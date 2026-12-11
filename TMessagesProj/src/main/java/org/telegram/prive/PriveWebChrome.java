package org.telegram.prive;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * PRIVE t3071: send media / voice / audio / location from the Prive+ website chat and Support chat screens (server /bridge page in a
 * WebView). Plain WebChromeClient ignored the page's file inputs (paperclip did nothing) and denied the microphone (hold-mic voice
 * messages failed). This client:
 *  - onShowFileChooser: Photo or video (gallery + camera photo/video), Audio file (audio picker), any accept list the page asks for;
 *  - onPermissionRequest: microphone / camera for our own server origin only, after the Android runtime permission;
 *  - window.PriveLocation (own origin only): one-shot current location + confirm, then the page sends it as a map link
 *    (prive_bridge_attach.js adds "Location" to the paperclip menu and draws location messages as a card).
 * Generic: no website names.
 */
public class PriveWebChrome extends WebChromeClient {
    public interface OriginCheck { boolean own(String url); }

    private static final int REQ_FILE = 30711, REQ_PERM_MEDIA = 30712, REQ_PERM_LOC = 30713, REQ_PERM_CAM_FILE = 30714;
    private final Activity act;
    private final OriginCheck origin;
    private WebView webView;
    private ValueCallback<Uri[]> fileCb;
    private Uri cameraOut;
    private FileChooserParams pendingParams;
    private PermissionRequest pendingPerm;
    private String[] pendingPermRes;
    private boolean locBusy;

    public PriveWebChrome(Activity act, OriginCheck origin) { this.act = act; this.origin = origin; }

    /** Call after setWebChromeClient: adds window.PriveLocation. */
    public void attach(WebView wv) {
        this.webView = wv;
        wv.addJavascriptInterface(new LocBridge(), "PriveLocation");
        wv.addJavascriptInterface(new LockedBridge(), "PriveLockedVideo"); // t3161
    }

    /** From WebViewClient.onPageFinished: on our /bridge chat page, inject the paperclip Location item + location card renderer. */
    public void onPageFinished(WebView view, String url) {
        if (view == null || url == null || !origin.own(url)) return;
        Uri u = Uri.parse(url);
        String p = u.getPath() == null ? "" : u.getPath();
        if (!(p.equals("/bridge") || p.startsWith("/bridge/") || p.startsWith("/bridge."))) return;
        try (InputStream in = act.getAssets().open("prive_bridge_attach.js")) {
            byte[] b = new byte[in.available()]; int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            view.evaluateJavascript(new String(b, 0, n, "UTF-8"), null);
        } catch (Exception e) { PriveDebugLog.log("t3071 attach js: " + e); }
        // t3161: locked (paid) video cards + t3130 "AI reply" tags on the same page
        try (InputStream in = act.getAssets().open("prive_locked_video.js")) {
            byte[] b = new byte[in.available()]; int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            view.evaluateJavascript(new String(b, 0, n, "UTF-8"), null);
        } catch (Exception e) { PriveDebugLog.log("t3161 locked js: " + e); }
        // t3191: drag the list down with the keyboard open = keyboard closes once, no re-open, no list jump
        try (InputStream in = act.getAssets().open("prive_kbdrag.js")) {
            byte[] b = new byte[in.available()]; int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            view.evaluateJavascript(new String(b, 0, n, "UTF-8"), null);
        } catch (Exception e) { PriveDebugLog.log("t3191 kbdrag js: " + e); }
    }

    private boolean ownPage() { return webView != null && origin.own(String.valueOf(webView.getUrl())); }

    // ---------- file inputs (photo / video / audio) ----------

    @Override
    public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
        if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
        if (!origin.own(String.valueOf(view.getUrl()))) { PriveDebugLog.log("site: file chooser refused (not this site)"); cb.onReceiveValue(null); return true; }
        fileCb = cb;
        boolean wantsVisual = wantsVisual(params);
        if (wantsVisual && Build.VERSION.SDK_INT >= 23 && act.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingParams = params;   // ask once for the camera so the chooser can offer it; denied -> gallery only
            act.requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM_CAM_FILE);
            return true;
        }
        launchChooser(params);
        return true;
    }

    private static String[] accepts(FileChooserParams p) {
        ArrayList<String> out = new ArrayList<>();
        if (p != null && p.getAcceptTypes() != null) for (String a : p.getAcceptTypes()) {
            if (a == null) continue;
            for (String x : a.split(",")) { x = x.trim().toLowerCase(Locale.ROOT); if (x.contains("/")) out.add(x);
                else if (x.startsWith(".")) { String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(x.substring(1)); if (m != null && !out.contains(m)) out.add(m); } }
        }
        return out.toArray(new String[0]);
    }

    private static boolean wantsVisual(FileChooserParams p) {
        String[] a = accepts(p);
        if (a.length == 0) return true;
        for (String x : a) if (x.startsWith("image/") || x.startsWith("video/")) return true;
        return false;
    }

    private void launchChooser(FileChooserParams params) {
        String[] mimes = accepts(params);
        boolean audioOnly = mimes.length > 0;
        for (String m : mimes) if (!m.startsWith("audio/")) { audioOnly = false; break; }
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        // b29 (Mark 13:34, admin "Free videos" Upload): <input multiple> may pick several files (all go back to the page)
        if (params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        PriveDebugLog.log("site: file chooser opened (" + (mimes.length == 0 ? "any" : String.join(",", mimes)) + (params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE ? ", multiple" : "") + ")");
        if (mimes.length == 1) pick.setType(mimes[0]);
        else { pick.setType(audioOnly ? "audio/*" : "*/*"); if (mimes.length > 1) pick.putExtra(Intent.EXTRA_MIME_TYPES, mimes); }
        if (mimes.length == 0) { pick.setType("*/*"); pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"}); }
        ArrayList<Intent> extra = new ArrayList<>();
        cameraOut = null;
        if (!audioOnly && (Build.VERSION.SDK_INT < 23 || act.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) {
            try {
                File dir = new File(act.getFilesDir(), "cache"); dir.mkdirs();
                File f = new File(dir, "prive-cam-" + System.currentTimeMillis() + ".jpg");
                cameraOut = FileProvider.getUriForFile(act, ApplicationLoader.getApplicationId() + ".provider", f);
                Intent photo = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                photo.putExtra(MediaStore.EXTRA_OUTPUT, cameraOut);
                photo.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                photo.setClipData(ClipData.newRawUri("", cameraOut));
                extra.add(photo);
                extra.add(new Intent(MediaStore.ACTION_VIDEO_CAPTURE));
            } catch (Exception e) { cameraOut = null; PriveDebugLog.log("t3071 camera intent: " + e); }
        }
        Intent chooser = Intent.createChooser(pick, audioOnly ? "Audio file" : "Photo or video");
        if (!extra.isEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.toArray(new Intent[0]));
        try { act.startActivityForResult(chooser, REQ_FILE); }
        catch (Exception e) { if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; } }
    }

    /** Forward from Activity.onActivityResult. Returns true when handled. */
    public boolean onActivityResult(int req, int res, Intent data) {
        if (req != REQ_FILE) return false;
        ValueCallback<Uri[]> cb = fileCb; fileCb = null;
        if (cb == null) return true;
        Uri[] out = null;
        if (res == Activity.RESULT_OK) {
            if (data != null && data.getClipData() != null && data.getClipData().getItemCount() > 0 && data.getClipData().getItemAt(0).getUri() != null
                    && !data.getClipData().getItemAt(0).getUri().equals(cameraOut)) {
                ArrayList<Uri> all = new ArrayList<>();
                for (int i = 0; i < data.getClipData().getItemCount(); i++) { Uri x = data.getClipData().getItemAt(i).getUri(); if (x != null) all.add(x); }
                out = all.toArray(new Uri[0]);
            } else if (data != null && data.getData() != null) {
                out = new Uri[]{data.getData()};   // gallery / file pick / video capture
            } else if (cameraOut != null) {
                out = new Uri[]{cameraOut};          // photo capture writes to our file
            }
        }
        PriveDebugLog.log("site: file chooser " + (out == null ? "cancelled" : "returned " + out.length + " file(s)"));
        cb.onReceiveValue(out);
        return true;
    }

    // ---------- microphone / camera for getUserMedia (voice messages, round video) ----------

    @Override
    public void onPermissionRequest(PermissionRequest request) {
        new Handler(Looper.getMainLooper()).post(() -> {
            Uri o = request.getOrigin();
            if (o == null || !origin.own(o.toString())) { request.deny(); return; }
            ArrayList<String> want = new ArrayList<>(), android = new ArrayList<>();
            for (String r : request.getResources()) {
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) { want.add(r); android.add(Manifest.permission.RECORD_AUDIO); }
                else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) { want.add(r); android.add(Manifest.permission.CAMERA); }
            }
            if (want.isEmpty()) { request.deny(); return; }
            ArrayList<String> missing = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 23) for (String a : android) if (act.checkSelfPermission(a) != PackageManager.PERMISSION_GRANTED) missing.add(a);
            if (missing.isEmpty()) { request.grant(want.toArray(new String[0])); return; }
            if (pendingPerm != null) pendingPerm.deny();
            pendingPerm = request; pendingPermRes = want.toArray(new String[0]);
            act.requestPermissions(missing.toArray(new String[0]), REQ_PERM_MEDIA);
        });
    }

    @Override
    public void onPermissionRequestCanceled(PermissionRequest request) {
        if (request == pendingPerm) { pendingPerm = null; pendingPermRes = null; }
    }

    /** Forward from Activity.onRequestPermissionsResult. Returns true when handled. */
    public boolean onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_PERM_MEDIA) {
            PermissionRequest p = pendingPerm; String[] res = pendingPermRes; pendingPerm = null; pendingPermRes = null;
            if (p == null) return true;
            ArrayList<String> ok = new ArrayList<>();
            for (String r : res) {
                String a = PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) ? Manifest.permission.RECORD_AUDIO : Manifest.permission.CAMERA;
                if (Build.VERSION.SDK_INT < 23 || act.checkSelfPermission(a) == PackageManager.PERMISSION_GRANTED) ok.add(r);
            }
            if (ok.isEmpty()) {
                p.deny();
                Toast.makeText(act, "Allow the microphone for Prive+ in Settings to send voice messages.", Toast.LENGTH_LONG).show();
            } else p.grant(ok.toArray(new String[0]));
            return true;
        }
        if (req == REQ_PERM_CAM_FILE) {
            FileChooserParams fp = pendingParams; pendingParams = null;
            if (fileCb != null) launchChooser(fp);
            return true;
        }
        if (req == REQ_PERM_LOC) {
            boolean granted = false;
            for (int r : results) if (r == PackageManager.PERMISSION_GRANTED) granted = true;
            if (granted) fetchLocation();
            else { locBusy = false; Toast.makeText(act, "Allow location for Prive+ in Settings to send your location.", Toast.LENGTH_LONG).show(); }
            return true;
        }
        return false;
    }

    // ---------- location ----------

    /** t3161: window.PriveLockedVideo for locked video cards (own pages only). */
    private final class LockedBridge {
        @JavascriptInterface public void log(String t) { if (t != null && t.length() < 200) PriveDebugLog.log(t); }
        /** http only for the made-up test server in demo mode (never in normal use). */
        @JavascriptInterface public boolean allowHttp() { String s = PriveDemo.serverOverride(); return s != null && s.startsWith("http://10.0.2.2"); }
        @JavascriptInterface public void play(String url) {
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!ownPage() || url == null) return;
                Uri u = Uri.parse(url);
                boolean ok = "https".equalsIgnoreCase(u.getScheme()) || ("http".equalsIgnoreCase(u.getScheme()) && allowHttp());
                if (!ok) return;
                PriveVideoPlayerActivity.open(act, url);
            });
        }
        /** Stars invoice (https://t.me/$...): opened by Prive+ itself (Telegram's own invoice screen), never an outside app. */
        @JavascriptInterface public void openTelegram(String link) {
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!ownPage() || link == null) return;
                Uri u = Uri.parse(link);
                String h = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
                if (!"https".equalsIgnoreCase(u.getScheme()) || !(h.equals("t.me") || h.equals("telegram.me"))) return;
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, u);
                    i.setClassName(act, "org.telegram.ui.LaunchActivity");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(i);
                } catch (Exception e) { PriveDebugLog.log("t3161 open invoice: " + e); }
            });
        }
        /** Top up / Sign in / Terms: the website's own https page in the in-app site view. */
        @JavascriptInterface public void openSite(String url) {
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!ownPage() || url == null) return;
                Uri u = Uri.parse(url);
                if (!"https".equalsIgnoreCase(u.getScheme()) && !("http".equalsIgnoreCase(u.getScheme()) && allowHttp())) return;
                PriveSiteApp.openWeb(act, url);
            });
        }
    }

    private final class LocBridge {
        @JavascriptInterface public void pick() {
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!ownPage() || locBusy) return;
                locBusy = true;
                if (Build.VERSION.SDK_INT >= 23 && act.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                        && act.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    act.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM_LOC);
                    return;
                }
                fetchLocation();
            });
        }
    }

    @SuppressWarnings("MissingPermission")
    private void fetchLocation() {
        LocationManager lm = (LocationManager) act.getSystemService(Activity.LOCATION_SERVICE);
        if (lm == null) { locBusy = false; return; }
        Toast.makeText(act, "Finding your location\u2026", Toast.LENGTH_SHORT).show();
        final Handler h = new Handler(Looper.getMainLooper());
        final boolean[] done = {false};
        final Runnable fallback = () -> {
            if (done[0]) return; done[0] = true;
            Location best = null;
            try { for (String p : lm.getProviders(true)) { Location l = lm.getLastKnownLocation(p); if (l != null && (best == null || l.getTime() > best.getTime())) best = l; } } catch (Exception ignore) {}
            confirm(best);
        };
        try {
            String prov = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                    : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
            if (prov == null) { done[0] = true; locBusy = false; Toast.makeText(act, "Turn on Location in your phone settings.", Toast.LENGTH_LONG).show(); return; }
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(prov, null, act.getMainExecutor(), l -> { if (done[0]) return; if (l == null) { fallback.run(); return; } done[0] = true; confirm(l); });
            } else {
                lm.requestSingleUpdate(prov, new android.location.LocationListener() {
                    @Override public void onLocationChanged(Location l) { if (done[0]) return; done[0] = true; confirm(l); }
                    @Override public void onStatusChanged(String p, int s, android.os.Bundle b) {}
                    @Override public void onProviderEnabled(String p) {}
                    @Override public void onProviderDisabled(String p) {}
                }, Looper.getMainLooper());
            }
            h.postDelayed(fallback, 12000);
        } catch (Exception e) { PriveDebugLog.log("t3071 location: " + e); fallback.run(); }
    }

    /** Same text format as Prive+ for iPhone: "📍 Location\nhttps://maps.google.com/?q=<lat>,<lng>" (4 decimals, ~11 m). */
    public static String locationText(double lat, double lng) {
        return "\uD83D\uDCCD Location\nhttps://maps.google.com/?q=" + String.format(Locale.US, "%.4f,%.4f", lat, lng);
    }

    private void confirm(Location l) {
        if (act.isFinishing()) { locBusy = false; return; }
        if (l == null) { locBusy = false; Toast.makeText(act, "Couldn\u2019t find your location. Try again outside or with Wi\u2011Fi on.", Toast.LENGTH_LONG).show(); return; }
        final String text = locationText(l.getLatitude(), l.getLongitude());
        String acc = l.hasAccuracy() ? String.format(Locale.US, " (accurate to %d m)", Math.round(l.getAccuracy())) : "";
        AlertDialog d = new AlertDialog.Builder(act)
                .setTitle("Send your current location?")
                .setMessage(String.format(Locale.US, "%.4f, %.4f", l.getLatitude(), l.getLongitude()) + acc + "\n\nIt is sent as a map link in this chat.")
                .setPositiveButton("Send", (x, w) -> {
                    locBusy = false;
                    if (webView != null && ownPage()) webView.evaluateJavascript("window.__pvSendLocation && window.__pvSendLocation(" + org.json.JSONObject.quote(text) + ")", null);
                })
                .setNegativeButton("Cancel", (x, w) -> locBusy = false)
                .setOnCancelListener(x -> locBusy = false)
                .create();
        d.show();
    }

    public void destroy() {
        if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
        if (pendingPerm != null) { pendingPerm.deny(); pendingPerm = null; }
        webView = null;
    }

    static boolean empty(String s) { return TextUtils.isEmpty(s); }
}
