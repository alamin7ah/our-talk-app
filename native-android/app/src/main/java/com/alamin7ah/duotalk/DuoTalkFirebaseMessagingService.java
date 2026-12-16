package com.alamin7ah.duotalk;

import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.auth.FirebaseAuth;

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import androidx.core.app.RemoteInput;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.graphics.Color;
import android.util.Log;
import android.util.Base64;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.HashMap;

public class DuoTalkFirebaseMessagingService extends com.google.firebase.messaging.FirebaseMessagingService {
    private static final String CALL_CHANNEL = "duotalk_incoming_call_channel";
    private static final String MESSAGE_CHANNEL = "duotalk_messages_channel";
    private static final int CALL_ID = 9001;
    private static final int MISSED_CALL_ID = 9003;
    private static final String MISSED_CALL_CHANNEL = "duotalk_missed_call_channel";

    @Override
    public void onNewToken(String token) {
        getSharedPreferences("duotalk_push", MODE_PRIVATE).edit().putString("fcm_token", token).apply();
        com.google.firebase.auth.FirebaseUser current = FirebaseAuth.getInstance().getCurrentUser();
        if (current == null) return;
        FirebaseFirestore.getInstance().collection("users")
            .whereEqualTo("uid", current.getUid()).limit(1).get()
            .addOnSuccessListener(snapshot -> {
                if (snapshot.isEmpty()) return;
                Map<String, Object> payload = new HashMap<>();
                payload.put("fcmTokens", FieldValue.arrayUnion(token));
                payload.put("updatedAt", System.currentTimeMillis());
                snapshot.getDocuments().get(0).getReference()
                    .collection("private").document("push")
                    .set(payload, SetOptions.merge());
            });
    }

    @Override
    public void onMessageReceived(com.google.firebase.messaging.RemoteMessage remoteMessage) {
        Map<String, String> data = remoteMessage.getData();
        String type = data.get("type");
        if (type == null) return;
        android.content.SharedPreferences preferences = getSharedPreferences("duotalk_native_preferences", MODE_PRIVATE);
        if ("message".equals(type) && !preferences.getBoolean("messageNotifications", true)) return;
        if ("call".equals(type) && !preferences.getBoolean("callNotifications", true)) return;
        if ("call_cancel".equals(type) && !preferences.getBoolean("callNotifications", true)) {
            NotificationManagerCompat.from(this).cancel(CALL_ID);
            return;
        }
        if (("call".equals(type) || "message".equals(type)) && isAppForeground() && isScreenInteractive() && !isDeviceLocked()) return;
        ensureChannels();
        String title = safe(data.get("senderName"), "New message");
        String body = safe(data.get("preview"), "New message");
        String senderUid = safe(data.get("senderId"), "");
        boolean senderVerified = "alamin_7ah".equalsIgnoreCase(senderUid) || "priya_moni62".equalsIgnoreCase(senderUid);
        if (senderVerified && !title.endsWith(" ✓")) title = title + " ✓";
        String avatarUrl = data.get("avatarUrl");
        String callId = safe(data.get("callId"), "");
        String messageId = safe(data.get("messageId"), "");
        String groupId = safe(data.get("groupId"), "");
        final String notificationTitle = title;
        final String notificationBody = body;
        final String notificationSenderUid = senderUid;
        final String notificationCallId = callId;
        final String notificationMessageId = messageId;
        final String notificationGroupId = groupId;
        final String notificationType = type;
        if ("call".equals(type)) {
            showCall(title, body, callId, null);
        } else if ("call_cancel".equals(type)) {
            Intent cancelled = new Intent(IncomingCallActivity.ACTION_CALL_CANCELLED);
            cancelled.setPackage(getPackageName());
            sendBroadcast(cancelled);
            NotificationManagerCompat.from(this).cancel(CALL_ID);
            if (!(isAppForeground() && isScreenInteractive() && !isDeviceLocked())) {
                showMissedCallIfActuallyMissed(title, body, senderUid, callId, null);
            }
        } else if ("call_end".equals(type)) {
            Intent cancelled = new Intent(IncomingCallActivity.ACTION_CALL_CANCELLED);
            cancelled.setPackage(getPackageName());
            sendBroadcast(cancelled);
            Intent ended = new Intent("com.alamin7ah.duotalk.ACTION_CALL_ENDED");
            ended.setPackage(getPackageName());
            ended.putExtra("callId", callId);
            sendBroadcast(ended);
            NotificationManagerCompat.from(this).cancel(CALL_ID);
        } else if ("message".equals(type)) {
            showMessage(title, body, messageId, senderUid, groupId, null);
        }
        if (avatarUrl != null && (avatarUrl.startsWith("https://") || avatarUrl.startsWith("data:image/"))) {
            new Thread(() -> {
                Bitmap avatar = downloadAvatar(avatarUrl);
                if (avatar == null) return;
                if ("call".equals(notificationType)) showCall(notificationTitle, notificationBody, notificationCallId, avatar);
                else if ("call_cancel".equals(notificationType) && !(isAppForeground() && isScreenInteractive() && !isDeviceLocked())) {
                    showMissedCallIfActuallyMissed(notificationTitle, notificationBody, notificationSenderUid, notificationCallId, avatar);
                }
                else if ("message".equals(notificationType)) showMessage(notificationTitle, notificationBody, notificationMessageId, notificationSenderUid, notificationGroupId, avatar);
            }).start();
        }
    }

    private boolean isScreenInteractive() {
        try {
            PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return power == null || power.isInteractive();
        } catch (Exception ignored) { return true; }
    }

    private boolean isDeviceLocked() {
        try {
            KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            return keyguard != null && keyguard.isKeyguardLocked();
        } catch (Exception ignored) { return false; }
    }

    private boolean isAppForeground() {
        try {
            ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return false;
            for (ActivityManager.RunningAppProcessInfo process : manager.getRunningAppProcesses()) {
                if (getPackageName().equals(process.processName)) {
                    return process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    private void ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel call = new NotificationChannel(CALL_CHANNEL, "Call notifications", NotificationManager.IMPORTANCE_HIGH);
        call.setDescription("Incoming Duo Talk calls");
        call.enableVibration(true);
        call.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        Uri ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        AudioAttributes callAudio = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        if (ringtone != null) call.setSound(ringtone, callAudio);
        NotificationChannel message = new NotificationChannel(MESSAGE_CHANNEL, "Message notifications", NotificationManager.IMPORTANCE_HIGH);
        message.setDescription("Incoming Duo Talk messages");
        NotificationChannel missed = new NotificationChannel(MISSED_CALL_CHANNEL, "Missed call alerts", NotificationManager.IMPORTANCE_HIGH);
        missed.setDescription("Missed Duo Talk calls with quick redial");
        missed.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(call);
        manager.createNotificationChannel(message);
        manager.createNotificationChannel(missed);
    }

    private CharSequence verifiedTitle(String title) {
        String value = title == null ? "Duo Talk" : title;
        if (!value.endsWith(" ✓")) return value;
        SpannableString styled = new SpannableString(value);
        styled.setSpan(new ForegroundColorSpan(Color.rgb(34, 197, 94)), value.length() - 1, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    private void showCall(String title, String body, String callId, Bitmap avatar) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Intent open = new Intent(this, IncomingCallActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("callId", callId);
        open.putExtra("callerTitle", title);
        open.putExtra("isVideoCall", body != null && body.toLowerCase().contains("video"));
        PendingIntent content = PendingIntent.getActivity(this, 9001, open, flags);

        Intent answer = new Intent(this, MainActivity.class);
        answer.setAction("com.alamin7ah.duotalk.PUSH_ANSWER");
        answer.setData(Uri.parse("duotalk://call/answer/" + callId));
        answer.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        answer.putExtra("callId", callId);
        PendingIntent answerPending = PendingIntent.getActivity(this, 9002, answer, flags);

        Intent decline = new Intent(this, DuoTalkNotificationActionReceiver.class);
        decline.setAction("com.alamin7ah.duotalk.ACTION_CALL_DECLINE");
        decline.setData(Uri.parse("duotalk://call/decline/" + callId));
        decline.putExtra("callId", callId);
        PendingIntent declinePending = PendingIntent.getBroadcast(this, 9003, decline, flags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CALL_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(verifiedTitle(title))
                .setContentText(body == null || body.trim().isEmpty() ? "Incoming Audio Call" : body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body == null || body.trim().isEmpty() ? "Incoming Audio Call" : body))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.sym_call_outgoing, "Answer", answerPending)
                .addAction(android.R.drawable.sym_call_missed, "Decline", declinePending)
                .setContentIntent(content)
                .setFullScreenIntent(content, true);
        if (avatar != null) builder.setLargeIcon(avatar);
        try { NotificationManagerCompat.from(this).notify(CALL_ID, builder.build()); }
        catch (SecurityException error) { Log.w("DuoTalkPush", "Notification permission denied", error); }
    }

    private void showMissedCallIfActuallyMissed(String title, String body, String senderUid, String callId, Bitmap avatar) {
        if (callId == null || callId.isEmpty()) return;
        FirebaseFirestore.getInstance().collection("callSessions").document(callId).get()
            .addOnSuccessListener(snapshot -> {
                String status = snapshot.getString("status");
                if ("declined".equals(status) || "missed".equals(status)) {
                    showMissedCall(title, body, senderUid, callId, avatar);
                }
            })
            .addOnFailureListener(error -> Log.w("DuoTalkPush", "Could not verify cancelled call status", error));
    }

    private void showMissedCall(String title, String body, String peerUid, String callId, Bitmap avatar) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Intent openCalls = new Intent(this, MainActivity.class);
        openCalls.setAction("com.alamin7ah.duotalk.PUSH_OPEN_CALLS");
        openCalls.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 9104, openCalls, flags);

        Intent redial = new Intent(this, MainActivity.class);
        redial.setAction("com.alamin7ah.duotalk.PUSH_REDIAL");
        redial.setData(Uri.parse("duotalk://call/redial/" + callId));
        redial.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        redial.putExtra("peerUid", peerUid);
        PendingIntent redialPending = PendingIntent.getActivity(this, 9105, redial, flags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MISSED_CALL_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_missed)
                .setContentTitle(verifiedTitle(title))
                .setContentText(body)
                .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setColor(Color.rgb(0, 112, 255))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(content)
                .addAction(android.R.drawable.sym_call_outgoing, "Tap to call", redialPending);
        if (avatar != null) builder.setLargeIcon(avatar);
        try { NotificationManagerCompat.from(this).notify(MISSED_CALL_ID, builder.build()); }
        catch (SecurityException error) { Log.w("DuoTalkPush", "Missed-call notification permission denied", error); }
    }

    private void showMessage(String title, String body, String messageId, String senderUid, String groupId, Bitmap avatar) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Intent open = new Intent(this, MainActivity.class);
        open.setAction("com.alamin7ah.duotalk.PUSH_OPEN_MESSAGE");
        open.setData(Uri.parse("duotalk://message/open/" + messageId));
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("msgId", messageId);
        open.putExtra("senderUid", senderUid);
        open.putExtra("groupId", groupId);
        PendingIntent content = PendingIntent.getActivity(this, messageId.hashCode(), open, flags);

        Intent replyIntent = new Intent(this, DuoTalkNotificationActionReceiver.class);
        replyIntent.setAction(DuoTalkNotificationActionReceiver.ACTION_REPLY);
        replyIntent.setData(Uri.parse("duotalk://message/reply/" + messageId));
        replyIntent.putExtra(DuoTalkNotificationActionReceiver.EXTRA_PEER_UID, senderUid);
        replyIntent.putExtra(DuoTalkNotificationActionReceiver.EXTRA_GROUP_ID, groupId);
        int replyFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) replyFlags |= PendingIntent.FLAG_MUTABLE;
        PendingIntent replyPending = PendingIntent.getBroadcast(this, messageId.hashCode() ^ 0x51A7, replyIntent, replyFlags);
        RemoteInput remoteInput = new RemoteInput.Builder(DuoTalkNotificationActionReceiver.EXTRA_REPLY)
                .setLabel("Type a reply…")
                .build();

        NotificationCompat.Action replyAction = new NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send, "Reply", replyPending)
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(true)
                .build();

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MESSAGE_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(verifiedTitle(title))
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(content)
                .addAction(replyAction);
        if (avatar != null) builder.setLargeIcon(avatar);
        try { NotificationManagerCompat.from(this).notify(messageId.hashCode(), builder.build()); }
        catch (SecurityException error) { Log.w("DuoTalkPush", "Notification permission denied", error); }
    }

    private Bitmap downloadAvatar(String avatarUrl) {
        if (avatarUrl == null) return null;
        if (avatarUrl.startsWith("data:image/")) {
            try {
                int comma = avatarUrl.indexOf(",");
                if (comma < 0) return null;
                byte[] bytes = Base64.decode(avatarUrl.substring(comma + 1), Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            } catch (Exception ignored) { return null; }
        }
        if (!avatarUrl.startsWith("https://")) return null;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(avatarUrl).openConnection();
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(2500);
            connection.setInstanceFollowRedirects(true);
            connection.connect();
            if (connection.getResponseCode() != 200) return null;
            try (InputStream input = connection.getInputStream()) {
                return BitmapFactory.decodeStream(input);
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }
}
