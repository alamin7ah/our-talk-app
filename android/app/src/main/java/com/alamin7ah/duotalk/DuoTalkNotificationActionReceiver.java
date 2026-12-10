package com.alamin7ah.duotalk;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class DuoTalkNotificationActionReceiver extends BroadcastReceiver {
    public static final String ACTION_REPLY = "com.alamin7ah.duotalk.NOTIFICATION_REPLY";
    public static final String EXTRA_REPLY = "duotalk_reply_text";
    public static final String EXTRA_PEER_UID = "peerUid";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        CharSequence reply = RemoteInput.getResultsFromIntent(intent) == null
                ? null
                : RemoteInput.getResultsFromIntent(intent).getCharSequence(EXTRA_REPLY);
        if (reply == null || reply.toString().trim().isEmpty()) return;

        Intent open = new Intent(context, MainActivity.class);
        open.setAction("com.alamin7ah.duotalk.PUSH_REPLY");
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra(EXTRA_PEER_UID, intent.getStringExtra(EXTRA_PEER_UID));
        open.putExtra(EXTRA_REPLY, reply.toString());
        context.startActivity(open);
    }
}
