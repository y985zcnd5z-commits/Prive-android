/*
 * Prive — unofficial Telegram client. GPL v2 or later.
 * Prive secure connection (Europe): Prive's own MTProto proxy in Europe is preconfigured as Telegram's proxy and
 * switched on at first start, so Telegram sees the proxy's European address instead of the user's. It is a normal
 * Telegram proxy entry (Settings > Data and Storage > Proxy) plus a Prive row in Settings to turn it off and on.
 * Host, port and secret come from build-time config (PRIVE_PROXY_HOST / PRIVE_PROXY_PORT / PRIVE_PROXY_SECRET, see
 * prive.gradle); nothing is in git. Without them the feature is off and the row is hidden.
 */
package org.telegram.prive;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.util.Objects;

public final class PriveSecureConnection {
    private PriveSecureConnection() {}

    private static final String SEEDED = "prive_secure_conn_seeded_v1";

    public static boolean configured() {
        return !TextUtils.isEmpty(BuildConfig.PRIVE_PROXY_HOST) && BuildConfig.PRIVE_PROXY_PORT > 0 && !TextUtils.isEmpty(BuildConfig.PRIVE_PROXY_SECRET);
    }

    public static ProxySettings settings() {
        return ProxySettings.builder()
                .setType(ProxySettings.Type.MTPROTO)
                .setAddress(BuildConfig.PRIVE_PROXY_HOST)
                .setPort(BuildConfig.PRIVE_PROXY_PORT)
                .setSecret(BuildConfig.PRIVE_PROXY_SECRET)
                .build();
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    /** Once per install, before the first Telegram connection: make Prive's proxy the current one and enable it. */
    public static void ensureDefault() {
        if (!configured() || ApplicationLoader.applicationContext == null) return;
        SharedPreferences p = prefs();
        if (p.getBoolean(SEEDED, false)) return;
        SharedPreferences.Editor e = p.edit();
        // a proxy the user already chose (e.g. updated from a build without this) is left alone
        if (!p.getBoolean("proxy_enabled", false)) {
            settings().toSharedPreferences(e);
            e.putBoolean("proxy_enabled", true);
        }
        e.putBoolean(SEEDED, true);
        e.commit();
    }

    public static boolean isOn() {
        if (!configured()) return false;
        SharedPreferences p = prefs();
        return p.getBoolean("proxy_enabled", false) && Objects.equals(ProxySettings.fromSharedPreferences(p), settings());
    }

    public static void setOn(boolean on) {
        if (!configured()) return;
        ProxySettings s = settings();
        SharedPreferences.Editor e = prefs().edit();
        if (on) {
            s.toSharedPreferences(e);
            SharedConfig.currentProxy = SharedConfig.addProxy(new SharedConfig.ProxyInfo(s));
        }
        e.putBoolean("proxy_enabled", on);
        e.apply();
        ConnectionsManager.setProxySettings(on, on ? s : null);
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
    }
}
