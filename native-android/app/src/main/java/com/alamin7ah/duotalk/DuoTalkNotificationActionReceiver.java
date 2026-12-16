package com.alamin7ah.duotalk;

import androidx.core.app.RemoteInput;
import androidx.core.app.NotificationManagerCompat;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.SetOptions;
import com.google.android.gms.tasks.Tasks;
import android.net.Uri;
import android.util.Log;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
        com.google.firebase.auth.FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) throw new IllegalStateException("No active Firebase session");
        String idToken = Tasks.await(currentUser.getIdToken(false)).getToken();
        if (idToken == null || idToken.isEmpty()) throw new IllegalStateException("Firebase session token unavailable");

        try {
            FirebaseFirestore db = FirebaseFirestore.getInstance();
            DocumentSnapshot callSnap = Tasks.await(db.collection("callSessions").document(callId).get());
            Map<String, Object> call = callSnap.getData();
            if (call != null) {
                String callerId = String.valueOf(call.get("callerId"));
                String receiverId = String.valueOf(call.get("receiverId"));
                String mode = String.valueOf(call.getOrDefault("mode", "Audio Call"));
                Long answeredAt = call.get("answeredAt") instanceof Number ? ((Number) call.get("answeredAt")).longValue() : null;
                long now = System.currentTimeMillis();
                long duration = answeredAt == null ? 0L : Math.max(0L, (now - answeredAt) / 1000L);
                boolean connected = answeredAt != null;
                boolean video = mode.toLowerCase(Locale.ROOT).contains("video");
                String label = video ? "Video call" : "Audio call";
                String durationLabel = String.format(Locale.getDefault(), "%02d:%02d", duration / 60L, duration % 60L);
                String logText = connected ? label + " • " + durationLabel : "Missed " + label.toLowerCase(Locale.getDefault());
                String clock = new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(now));
                DocumentSnapshot callerProfile = Tasks.await(db.collection("users").document(callerId).get());
                DocumentSnapshot receiverProfile = Tasks.await(db.collection("users").document(receiverId).get());
                String callerName = callerProfile.getString("name") == null ? callerId : callerProfile.getString("name");
                String receiverName = receiverProfile.getString("name") == null ? receiverId : receiverProfile.getString("name");
                List<String> roomIds = new ArrayList<>(); roomIds.add(callerId); roomIds.add(receiverId); Collections.sort(roomIds);
                String roomKey = roomIds.get(0) + "__" + roomIds.get(1);
                Map<String, Object> callLog = new HashMap<>();
                callLog.put("id", callId); callLog.put("roomKey", roomKey); callLog.put("callerId", callerId);
                callLog.put("callerName", callerName); callLog.put("receiverId", receiverId); callLog.put("receiverName", receiverName);
                callLog.put("mode", mode); callLog.put("status", connected ? "connected" : "missed");
                callLog.put("durationSec", duration); callLog.put("logText", logText); callLog.put("time", clock); callLog.put("createdAt", now);
                Tasks.await(db.collection("callLogs").document(callId).set(callLog, SetOptions.merge()));
                Map<String, Object> callMessage = new HashMap<>();
                callMessage.put("id", "callmsg_" + callId); callMessage.put("roomKey", roomKey); callMessage.put("senderId", callerId);
                callMessage.put("senderName", callerName); callMessage.put("receiverId", receiverId); callMessage.put("kind", "call_log");
                callMessage.put("text", logText); callMessage.put("callMode", mode); callMessage.put("callStatus", connected ? "connected" : "missed");
                callMessage.put("durationSec", duration); callMessage.put("time", clock); callMessage.put("createdAt", now);
                callMessage.put("deletedFor", new ArrayList<String>()); callMessage.put("deletedForEveryone", false);
                Tasks.await(db.collection("messages").document("callmsg_" + callId).set(callMessage, SetOptions.merge()));
            }
        } catch (Exception historyError) {
            Log.w(TAG, "Could not write background decline call history", historyError);
        }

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