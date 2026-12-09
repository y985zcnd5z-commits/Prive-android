/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.text.TextUtils;
import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

public class GcmPushListenerService extends FirebaseMessagingService {

    @Override
    public void onMessageReceived(RemoteMessage message) {
        String from = message.getFrom();
        Map<String, String> data = message.getData();
        long time = message.getSentTime();

        if (BuildVars.LOGS_ENABLED) {
            FileLog.d("FCM received data keys: " + (data == null ? "none" : data.keySet())); // PRIVE: keys only
        }

        if (data != null && data.containsKey("prive_update")) { // Prive server: a followed website posted an update
            org.telegram.prive.PriveUpdatesNotifier.show(data.get("feed"), data.get("site"), data.get("title"), data.get("body"));
            return;
        }
        if (data != null && data.containsKey("prive_wc")) { // Prive server: Website Connect wake-up, not a Telegram push
            org.telegram.prive.PriveWcNotifier.onFcmWake();
            return;
        }
        if (data != null && "bridge".equals(data.get("prive"))) { // PRIVE t2886u: website-chat push from the relay
            // t2901u realtime: the push already carries title/body/thread, so show it NOW instead of waiting for a second HTTP round trip
            // (/api/wc/pending), which only knows Website Connect chats the user is a member of and showed nothing for the other website chats.
            org.telegram.prive.PriveWcNotifier.onBridgePush(data.get("thread"), data.get("title"), data.get("body"));
            return;
        }
        if (data != null && "test".equals(data.get("prive"))) { // PRIVE t2886u: relay test push, nothing Telegram to process
            org.telegram.prive.PriveDebugLog.log("FCM relay test push received");
            return;
        }
        org.telegram.prive.PriveDebugLog.log("FCM push received (keys: " + (data == null ? "none" : data.keySet()) + ")"); // PRIVE
        PushListenerController.processRemoteMessage(PushListenerController.PUSH_TYPE_FIREBASE, data.get("p"), time);
    }

    @Override
    public void onNewToken(@NonNull String token) {
        AndroidUtilities.runOnUIThread(() -> {
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("Refreshed FCM token: " + (TextUtils.isEmpty(token) ? "(empty)" : "(present)")); // PRIVE: never log the token
            }
            ApplicationLoader.postInitApplication();
            org.telegram.prive.PriveDebugLog.log("FCM token " + (TextUtils.isEmpty(token) ? "EMPTY" : "present") + " (refreshed)"); // PRIVE
            PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_FIREBASE, token);
        });
    }
}
