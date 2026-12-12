package com.alamin7ah.duotalk;

import androidx.core.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class DuoTalkNotificationActionReceiver extends BroadcastReceiver {
    public static final String ACTION_REPLY = "com.alamin7ah.duotalk.NOTIFICATION_REPLY";
    public static final String EXTRA_REPLY = "duotalk_reply_text";
    public static final String EXTRA_PEER_UID = "peerUid";
    public static final String EXTRA_GROUP_ID = "groupId";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if ("com.alamin7ah.duotalk.ACTION_CALL_ANSWER".equals(action)
                || "com.alamin7ah.duotalk.ACTION_CALL_DECLINE".equals(action)) {
            String callId = intent.getStringExtra("callId");
            String activeId = context.getSharedPreferences("duotalk_call_state", Context.MODE_PRIVATE)
                    .getString("active_call_id", "");
            if (callId == null || callId.isEmpty()) return;
            if ("com.alamin7ah.duotalk.ACTION_CALL_DECLINE".equals(action)) {
                context.getSharedPreferences("duotalk_call_state", Context.MODE_PRIVATE)
                        .edit().remove("active_call_id").apply();
                androidx.core.app.NotificationManagerCompat.from(context).cancel(9001);
                Intent decline = new Intent(action);
                decline.setPackage(context.getPackageName());
                decline.putExtra("callId", callId);
                context.sendBroadcast(decline);
            } else {
                context.getSharedPreferences("duotalk_call_state", Context.MODE_PRIVATE)
                        .edit().remove("active_call_id").apply();
                Intent openCall = new Intent(context, MainActivity.class);
                openCall.setAction("com.alamin7ah.duotalk.PUSH_ANSWER");
                openCall.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                openCall.putExtra("callId", callId);
                context.startActivity(openCall);
            }
            return;
        }
        CharSequence reply = RemoteInput.getResultsFromIntent(intent) == null
                ? null
                : RemoteInput.getResultsFromIntent(intent).getCharSequence(EXTRA_REPLY);
        if (reply == null || reply.toString().trim().isEmpty()) return;

        Intent open = new Intent(context, MainActivity.class);
        open.setAction("com.alamin7ah.duotalk.PUSH_REPLY");
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra(EXTRA_PEER_UID, intent.getStringExtra(EXTRA_PEER_UID));
        open.putExtra(EXTRA_GROUP_ID, intent.getStringExtra(EXTRA_GROUP_ID));
        open.putExtra(EXTRA_REPLY, reply.toString());
        context.startActivity(open);
    }
}
