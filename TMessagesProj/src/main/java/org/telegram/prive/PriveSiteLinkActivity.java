/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, A7): DEBUG builds only — prive://siteapp?… deep link for emulator tests (native website screens, the native
 * consent / Connect your website, and the PriveConsentWeb / PriveSiteAppWeb switches). Release builds ignore it.
 */
package org.telegram.prive;

import android.app.Activity;
import android.os.Bundle;

import org.telegram.messenger.BuildConfig;

public class PriveSiteLinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (BuildConfig.DEBUG) PriveSiteApp.openDebugLink(this, getIntent().getData());
        finish();
        overridePendingTransition(0, 0);
    }
}
