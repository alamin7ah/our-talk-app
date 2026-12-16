package com.alamin7ah.duotalk;

import androidx.core.app.RemoteInput;
import androidx.core.app.NotificationManagerCompat;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class DuoTalkNotificationActionReceiver extends BroadcastReceiver {
    public static final String ACTION_REPLY = "com.alamin7ah.duotalk.NOTIFICATION_REPLY";
    public static final String EXTRA_REPLY = "duotalk_reply_text";
    public static final String EXTRA_PEER_UID = "peerUid";
    public static final String EXTRA_GROUP_ID = "groupId";
    private static final String TAG = "DuoTalkCallAction";
    private static final String API_KEY = "AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfO8t4";
    private static final String PROJECT_ID = "duo-talks";
    private static final String WORKER_NOTIFY = "https://duotalk-notifications.alamin-7ah.workers.dev/notify";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if ("com.alamin7ah.duotalk.ACTION_CALL_DECLINE".equals(action)) {
            String callId = intent.getStringExtra("callId");
            if (callId == null || callId.isEmpty()) return;
            context.getSharedPreferences("duotalk_call_state", Context.MODE_PRIVATE)
                    .edit().remove("active_call_id").apply();
            NotificationManagerCompat.from(context).cancel(9001);
            PendingResult pending = goAsync();
            new Thread(() -> {
                try {
                    declineCallOnServer(context, callId);
                } catch (Exception e) {
                    Log.e(TAG, "Background decline failed for " + callId, e);
                } finally {
                    pending.finish();
                }
            }, "DuoTalk-Decline").start();
            return;
        }
        if ("com.alamin7ah.duotalk.ACTION_CALL_ANSWER".equals(action)) {
            String callId = intent.getStringExtra("callId");
            if (callId == null || callId.isEmpty()) return;
            context.getSharedPreferences("duotalk_call_state", Context.MODE_PRIVATE).edit().remove("active_call_id").apply();
            Intent openCall = new Intent(context, MainActivity.class);
            openCall.setAction("com.alamin7ah.duotalk.PUSH_ANSWER");
            openCall.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            openCall.putExtra("callId", callId);
            context.startActivity(openCall);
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

    private void declineCallOnServer(Context context, String callId) throws Exception {
        String refreshToken = context.getSharedPreferences("duotalk_call_auth", Context.MODE_PRIVATE)
                .getString("refresh_token", "");
        if (refreshToken.isEmpty()) throw new IllegalStateException("No stored Firebase refresh token");
        JSONObject tokenResult = refreshFirebaseIdToken(refreshToken);
        String idToken = tokenResult.optString("id_token", "");
        String newRefreshToken = tokenResult.optString("refresh_token", refreshToken);
        if (idToken.isEmpty()) throw new IllegalStateException("Firebase token refresh returned no ID token");
        context.getSharedPreferences("duotalk_call_auth", Context.MODE_PRIVATE).edit()
                .putString("refresh_token", newRefreshToken).apply();

        String encodedId = URLEncoder.encode(callId, "UTF-8");
        String firestoreUrl = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                + "/databases/(default)/documents/callSessions/" + encodedId
                + "?updateMask.fieldPaths=status&updateMask.fieldPaths=endedAt";
        JSONObject fields = new JSONObject();
        fields.put("status", new JSONObject().put("stringValue", "declined"));
        fields.put("endedAt", new JSONObject().put("integerValue", String.valueOf(System.currentTimeMillis())));
        JSONObject patchBody = new JSONObject().put("fields", fields);
        HttpURLConnection patch = (HttpURLConnection) new URL(firestoreUrl).openConnection();
        patch.setRequestMethod("PATCH");
        patch.setConnectTimeout(5000);
        patch.setReadTimeout(5000);
        patch.setDoOutput(true);
        patch.setRequestProperty("Authorization", "Bearer " + idToken);
        patch.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = patch.getOutputStream()) { out.write(patchBody.toString().getBytes(StandardCharsets.UTF_8)); }
        int patchCode = patch.getResponseCode();
        String patchResponse = readResponse(patch);
        patch.disconnect();
        if (patchCode < 200 || patchCode >= 300) throw new IllegalStateException("Firestore decline rejected (" + patchCode + "): " + patchResponse);

        JSONObject notifyBody = new JSONObject();
        notifyBody.put("kind", "call_cancel");
        notifyBody.put("documentId", callId);
        JSONObject notifyResult = postJson(WORKER_NOTIFY, notifyBody, idToken);
        Log.i(TAG, "Decline synced; push result: " + notifyResult);
    }

    private JSONObject refreshFirebaseIdToken(String refreshToken) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "https://securetoken.googleapis.com/v1/token?key=" + API_KEY).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        String form = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refreshToken, "UTF-8");
        try (OutputStream out = connection.getOutputStream()) {
            out.write(form.getBytes(StandardCharsets.UTF_8));
        }
        int code = connection.getResponseCode();
        String response = readResponse(connection);
        connection.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException("Firebase token refresh HTTP " + code + ": " + response);
        return new JSONObject(response);
    }

    private JSONObject postJson(String url, JSONObject body, String idToken) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        if (idToken != null) connection.setRequestProperty("Authorization", "Bearer " + idToken);
        try (OutputStream out = connection.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = connection.getResponseCode();
        String response = readResponse(connection);
        connection.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code + ": " + response);
        return new JSONObject(response);
    }

    private String readResponse(HttpURLConnection connection) throws Exception {
        java.io.InputStream stream = connection.getResponseCode() >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) return "";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096]; int count;
        while ((count = stream.read(buffer)) != -1) out.write(buffer, 0, count);
        stream.close();
        return out.toString("UTF-8");
    }
}