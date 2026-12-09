package com.alamin7ah.duotalk;

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

public class DuoTalkFirebaseMessagingService extends FirebaseMessagingService {
    private static final String CALL_CHANNEL = "duotalk_incoming_call_channel";
    private static final String MESSAGE_CHANNEL = "duotalk_messages_channel";
    private static final int CALL_ID = 9001;

    @Override
    public void onNewToken(String token) {
        getSharedPreferences("duotalk_push", MODE_PRIVATE).edit().putString("fcm_token", token).apply();
    }

    @Override
    public void onMessageReceived(RemoteMessage remoteMessage) {
        Map<String, String> data = remoteMessage.getData();
        String type = data.get("type");
        if (type == null || isAppForeground()) return;
        ensureChannels();
        String title = safe(data.get("senderName"), "Duo Talk");
        String body = safe(data.get("preview"), type.equals("call") ? "Incoming call" : "New message");
        Bitmap avatar = downloadAvatar(data.get("avatarUrl"));
        if ("call".equals(type)) {
            showCall(title, body, safe(data.get("callId"), ""), avatar);
        } else if ("message".equals(type)) {
            showMessage(title, body, safe(data.get("messageId"), ""), avatar);
        }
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
        android.net.Uri ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        AudioAttributes callAudio = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        if (ringtone != null) call.setSound(ringtone, callAudio);
        NotificationChannel message = new NotificationChannel(MESSAGE_CHANNEL, "Message notifications", NotificationManager.IMPORTANCE_HIGH);
        message.setDescription("Incoming Duo Talk messages");
        manager.createNotificationChannel(call);
        manager.createNotificationChannel(message);
    }

    private void showCall(String title, String body, String callId, Bitmap avatar) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("callId", callId);
        PendingIntent content = PendingIntent.getActivity(this, 9001, open, flags);

        Intent answer = new Intent(this, MainActivity.class);
        answer.setAction("com.alamin7ah.duotalk.PUSH_ANSWER");
        answer.setData(Uri.parse("duotalk://call/answer/" + callId));
        answer.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        answer.putExtra("callId", callId);
        PendingIntent answerPending = PendingIntent.getActivity(this, 9002, answer, flags);

        Intent decline = new Intent(this, MainActivity.class);
        decline.setAction("com.alamin7ah.duotalk.PUSH_DECLINE");
        decline.setData(Uri.parse("duotalk://call/decline/" + callId));
        decline.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        decline.putExtra("callId", callId);
        PendingIntent declinePending = PendingIntent.getActivity(this, 9003, decline, flags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CALL_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(title)
                .setContentText(body)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .addAction(android.R.drawable.sym_call_outgoing, "Accept", answerPending)
                .addAction(android.R.drawable.sym_call_missed, "Decline", declinePending)
                .setContentIntent(content);
        if (avatar != null) builder.setLargeIcon(avatar);
        try { NotificationManagerCompat.from(this).notify(CALL_ID, builder.build()); }
        catch (SecurityException error) { Log.w("DuoTalkPush", "Notification permission denied", error); }
    }

    private void showMessage(String title, String body, String messageId, Bitmap avatar) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("msgId", messageId);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent content = PendingIntent.getActivity(this, messageId.hashCode(), open, flags);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MESSAGE_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(content);
        if (avatar != null) builder.setLargeIcon(avatar);
        try { NotificationManagerCompat.from(this).notify(messageId.hashCode(), builder.build()); }
        catch (SecurityException error) { Log.w("DuoTalkPush", "Notification permission denied", error); }
    }

    private Bitmap downloadAvatar(String avatarUrl) {
        if (avatarUrl == null || !avatarUrl.startsWith("https://")) return null;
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
