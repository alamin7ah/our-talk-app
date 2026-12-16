package com.alamin7ah.duotalk;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;
import com.google.firebase.messaging.FirebaseMessaging;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BridgeActivity {
    private static final int REQ_NOTIF_PERM = 2001;
    private static final int REQ_VOICE_PERM = 2002;
    private static final int REQ_PHOTOS_PERM = 2003;
    private static final int REQ_CALL_PERM = 2004;
    private static final int REQ_PROFILE_PHOTO = 2005;
    private static final int REQ_CHAT_PHOTOS = 2006;
    private static final String CALL_CHANNEL_ID = "duotalk_incoming_call_channel";
    private static final String MISSED_CALL_CHANNEL_ID = "duotalk_missed_call_channel";
    private static final String MSG_CHANNEL_ID = "duotalk_messages_channel";
    private static final String GROUP_CHANNEL_ID = "duotalk_group_alerts_channel";
    private static final String ACTION_CALL_ANSWER = "com.alamin7ah.duotalk.ACTION_CALL_ANSWER";
    private static final String ACTION_CALL_DECLINE = "com.alamin7ah.duotalk.ACTION_CALL_DECLINE";
    private static final String ACTION_CALL_REDIAL = "com.alamin7ah.duotalk.ACTION_CALL_REDIAL";
    private static final String ACTION_PUSH_ANSWER = "com.alamin7ah.duotalk.PUSH_ANSWER";
    private static final String ACTION_PUSH_DECLINE = "com.alamin7ah.duotalk.PUSH_DECLINE";
    private static final String ACTION_CALL_ENDED = "com.alamin7ah.duotalk.ACTION_CALL_ENDED";
    private static final int CALL_NOTIFICATION_ID = 9001;
    private static final int MSG_NOTIFICATION_ID = 9002;
    private static final int MISSED_CALL_NOTIFICATION_ID = 9003;
    private PermissionRequest pendingWebPermissionRequest;
    private boolean pendingVoicePermissionCallback = false;
    private boolean callActionReceiverRegistered = false;
    private Ringtone callRingtone;
    private ToneGenerator outgoingRingback;
    private final Handler ringbackHandler = new Handler(Looper.getMainLooper());
    private Runnable ringbackRunnable;
    private AudioManager callAudioManager;
    private int previousAudioMode = AudioManager.MODE_NORMAL;
    private int previousVolumeControlStream = -1;
    private boolean callAudioActive = false;
    private boolean callSpeakerOn = false;

    private final BroadcastReceiver callActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String act = intent.getAction();
            String callId = intent.getStringExtra("callId");
            String peerUid = intent.getStringExtra("peerUid");

            if (ACTION_CALL_ENDED.equals(act)) {
                NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID);
                context.getSharedPreferences("duotalk_call_state", MODE_PRIVATE).edit().remove("active_call_id").apply();
                dispatchJsCallAction("remoteEnded", callId != null ? callId : "");
                return;
            }

            String activeId = context.getSharedPreferences("duotalk_call_state", MODE_PRIVATE).getString("active_call_id", "");
            if (callId == null || callId.isEmpty()) return;
            // Decline must work even when no active_call_id was stored by the FCM path.
            if (!ACTION_CALL_DECLINE.equals(act) && !callId.equals(activeId)) return;
            context.getSharedPreferences("duotalk_call_state", MODE_PRIVATE).edit().remove("active_call_id").apply();
            NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID);
            NotificationManagerCompat.from(context).cancel(MISSED_CALL_NOTIFICATION_ID);

            if (ACTION_CALL_ANSWER.equals(act)) {
                Intent launchIntent = new Intent(context, MainActivity.class);
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(launchIntent);
                dispatchJsCallAction("answer", callId != null ? callId : "");
            } else if (ACTION_CALL_DECLINE.equals(act)) {
                dispatchJsCallAction("decline", callId != null ? callId : "");
            } else if (ACTION_CALL_REDIAL.equals(act)) {
                Intent launchIntent = new Intent(context, MainActivity.class);
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(launchIntent);
                dispatchJsCallAction("redial", peerUid != null ? peerUid : "");
            }
        }
    };

    private void dispatchJsCallAction(final String action, final String param) {
        runOnUiThread(() -> dispatchJsCallActionAttempt(action, param, 0));
    }

    private void dispatchJsCallActionAttempt(final String action, final String param, final int attempt) {
        if (this.bridge == null || this.bridge.getWebView() == null) {
            if (attempt < 24) ringbackHandler.postDelayed(() -> dispatchJsCallActionAttempt(action, param, attempt + 1), 500);
            return;
        }
        String js = "(function(){if(typeof window.DuoNativeCallAction!=='function')return 'pending';window.DuoNativeCallAction("
                + JSONObject.quote(action == null ? "" : action) + ","
                + JSONObject.quote(param == null ? "" : param) + ");return 'done';})()";
        this.bridge.getWebView().evaluateJavascript(js, result -> {
            if ((result == null || result.contains("pending")) && attempt < 24) {
                ringbackHandler.postDelayed(() -> dispatchJsCallActionAttempt(action, param, attempt + 1), 500);
            }
        });
    }

    // Keep the v1.4.4 WebView navigation stack unchanged.
    // If no page callback is registered, let the existing browser-history
    // popstate handler process Back before allowing the Activity to exit.
    private long lastUnhandledBackAt = 0L;

    @Override
    public void onBackPressed() {
        if (this.bridge != null && this.bridge.getWebView() != null) {
            final android.webkit.WebView webView = this.bridge.getWebView();
            webView.evaluateJavascript(
                    "(function(){return (typeof window.DuoHandleNativeBack==='function' && window.DuoHandleNativeBack()) ? 'handled' : 'fallback';})()",
                    value -> {
                        if ("\"handled\"".equals(value)) {
                            lastUnhandledBackAt = 0L;
                            return;
                        }
                        long now = System.currentTimeMillis();
                        if (lastUnhandledBackAt > 0L && now - lastUnhandledBackAt <= 2200L) {
                            lastUnhandledBackAt = 0L;
                            MainActivity.super.onBackPressed();
                        } else {
                            lastUnhandledBackAt = now;
                            webView.evaluateJavascript("history.back();", null);
                        }
                    }
            );
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Start with a stable light system-bar palette; JavaScript applies the saved theme
        // as soon as the web app initializes. Avoid transparent bars over an unpainted WebView.
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.WHITE));
        if (this.bridge != null && this.bridge.getWebView() != null) {
            this.bridge.getWebView().setBackgroundColor(Color.WHITE);
        }

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.WHITE);
        window.setNavigationBarColor(Color.WHITE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }

        View decorView = window.getDecorView();
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(window, decorView);
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);

        registerCallActionReceiver();
        ensureSystemChannelsRegistered();

        installDuoTalkJavascriptBridge();
        handlePushAction(getIntent());
    }

    @JavascriptInterface
    public void storeCallCredentials(String userId, String refreshToken) {
        getSharedPreferences("duotalk_call_auth", MODE_PRIVATE).edit()
                .putString("user_id", userId == null ? "" : userId)
                .putString("refresh_token", refreshToken == null ? "" : refreshToken)
                .apply();
    }

    @JavascriptInterface
    public void clearCallCredentials() {
        getSharedPreferences("duotalk_call_auth", MODE_PRIVATE).edit().clear().apply();
    }

    private void installDuoTalkJavascriptBridge() {
        if (this.bridge == null || this.bridge.getWebView() == null) {
            Log.e("DuoTalkFCM", "Capacitor WebView is not ready; JS bridge install skipped");
            return;
        }
        this.bridge.getWebView().setLongClickable(false);
        this.bridge.getWebView().addJavascriptInterface(this, "MainActivity");
        this.bridge.getWebView().setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    List<String> needed = new ArrayList<>();
                    boolean wantsAudio = false;
                    boolean wantsVideo = false;
                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) wantsAudio = true;
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) wantsVideo = true;
                    }
                    if (wantsAudio && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                            != PackageManager.PERMISSION_GRANTED) {
                        needed.add(Manifest.permission.RECORD_AUDIO);
                    }
                    if (wantsVideo && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.CAMERA)
                            != PackageManager.PERMISSION_GRANTED) {
                        needed.add(Manifest.permission.CAMERA);
                    }
                    if (needed.isEmpty()) {
                        request.grant(request.getResources());
                    } else {
                        if (pendingWebPermissionRequest != null) pendingWebPermissionRequest.deny();
                        pendingWebPermissionRequest = request;
                        ActivityCompat.requestPermissions(MainActivity.this, needed.toArray(new String[0]), REQ_CALL_PERM);
                    }
                });
            }
        });
        Log.i("DuoTalkFCM", "MainActivity JavascriptInterface installed");
    }

    @Override
    public void onResume() {
        super.onResume();
        installDuoTalkJavascriptBridge();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            installDuoTalkJavascriptBridge();
            registerFcmToken();
        }, 1200);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePushAction(intent);
    }

    private void handlePushAction(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String callId = intent.getStringExtra("callId");
        if (ACTION_PUSH_ANSWER.equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("answer", callId == null ? "" : callId), 1000);
        } else if (ACTION_PUSH_DECLINE.equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("decline", callId == null ? "" : callId), 1000);
        } else if ("com.alamin7ah.duotalk.PUSH_OPEN_CALL".equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("open", callId == null ? "" : callId), 1000);
        } else if ("com.alamin7ah.duotalk.PUSH_OPEN_CALLS".equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("openCalls", ""), 700);
        } else if ("com.alamin7ah.duotalk.PUSH_REDIAL".equals(action)) {
            String peerUid = intent.getStringExtra("peerUid");
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("redial", peerUid == null ? "" : peerUid), 700);
        } else if ("com.alamin7ah.duotalk.PUSH_OPEN_MESSAGE".equals(action)) {
            String peerUid = intent.getStringExtra("senderUid");
            String msgId = intent.getStringExtra("msgId");
            String groupId = intent.getStringExtra("groupId");
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsMessageAction("DuoNativeOpenChat", peerUid, msgId, groupId), 1100);
        } else if ("com.alamin7ah.duotalk.PUSH_REPLY".equals(action)) {
            String peerUid = intent.getStringExtra("peerUid");
            String reply = intent.getStringExtra(DuoTalkNotificationActionReceiver.EXTRA_REPLY);
            String groupId = intent.getStringExtra(DuoTalkNotificationActionReceiver.EXTRA_GROUP_ID);
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsMessageAction("DuoNativeMessageReply", peerUid, reply, groupId), 1100);
        }
    }

    private void dispatchJsMessageAction(final String action, final String peerUid, final String value, final String groupId) {
        runOnUiThread(() -> dispatchJsMessageActionAttempt(action, peerUid, value, groupId, 0));
    }

    private void dispatchJsMessageActionAttempt(final String action, final String peerUid, final String value, final String groupId, final int attempt) {
        if (this.bridge == null || this.bridge.getWebView() == null) {
            if (attempt < 24) ringbackHandler.postDelayed(() -> dispatchJsMessageActionAttempt(action, peerUid, value, groupId, attempt + 1), 500);
            return;
        }
        String js = "(function(){if(typeof window." + action + "!=='function')return 'pending';window." + action + "("
                + JSONObject.quote(peerUid == null ? "" : peerUid) + ","
                + JSONObject.quote(value == null ? "" : value) + ","
                + JSONObject.quote(groupId == null ? "" : groupId) + ");return 'done';})()";
        this.bridge.getWebView().evaluateJavascript(js, result -> {
            if ((result == null || result.contains("pending")) && attempt < 24) {
                ringbackHandler.postDelayed(() -> dispatchJsMessageActionAttempt(action, peerUid, value, groupId, attempt + 1), 500);
            }
        });
    }

    @JavascriptInterface
    public void registerFcmToken() {
        Log.i("DuoTalkFCM", "registerFcmToken called");
        try {
            FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                if (!task.isSuccessful()) {
                    Log.e("DuoTalkFCM", "FCM getToken failed", task.getException());
                    return;
                }
                final String token = task.getResult();
                if (token == null || token.isEmpty()) {
                    Log.e("DuoTalkFCM", "FCM returned an empty token");
                    return;
                }
                getSharedPreferences("duotalk_push", MODE_PRIVATE).edit().putString("fcm_token", token).apply();
                Log.i("DuoTalkFCM", "FCM token received and stored locally");
                runOnUiThread(() -> deliverFcmTokenToWebView(token, 0));
            });
        } catch (Exception error) {
            Log.e("DuoTalkFCM", "registerFcmToken exception", error);
        }
    }

    private void deliverFcmTokenToWebView(final String token, final int attempt) {
        if (attempt >= 24) {
            Log.e("DuoTalkFCM", "Giving up WebView token delivery after retries");
            return;
        }
        if (this.bridge == null || this.bridge.getWebView() == null) {
            Log.w("DuoTalkFCM", "WebView not ready for FCM token; retry " + attempt);
            new Handler(Looper.getMainLooper()).postDelayed(() -> deliverFcmTokenToWebView(token, attempt + 1), 750);
            return;
        }
        String js = "(function(){if(typeof window.DuoTalkOnFcmToken==='function'){window.DuoTalkOnFcmToken("
                + JSONObject.quote(token) + ");return 'callback-called';}return 'callback-not-ready';})();";
        this.bridge.getWebView().evaluateJavascript(js, value -> {
            Log.i("DuoTalkFCM", "Web token callback delivery: " + value);
            if (value == null || value.indexOf("callback-not-ready") >= 0) {
                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> deliverFcmTokenToWebView(token, attempt + 1), 750);
            }
        });
    }

    private void registerCallActionReceiver() {
        if (callActionReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_CALL_ANSWER);
        filter.addAction(ACTION_CALL_DECLINE);
        filter.addAction(ACTION_CALL_REDIAL);
        filter.addAction(ACTION_CALL_ENDED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(callActionReceiver, filter);
        }
        callActionReceiverRegistered = true;
    }

    @Override
    public void onDestroy() {
        stopOutgoingRingbackInternal();
        try { if (callRingtone != null && callRingtone.isPlaying()) callRingtone.stop(); } catch (Exception ignored) { }
        callRingtone = null;
        if (callActionReceiverRegistered) {
            try {
                unregisterReceiver(callActionReceiver);
            } catch (Exception ignored) {
            }
            callActionReceiverRegistered = false;
        }
        super.onDestroy();
    }

    @JavascriptInterface
    public void ensureSystemChannelsRegistered() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) return;

            Uri ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            AudioAttributes callAudioAttrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();

            NotificationChannel callChannel = new NotificationChannel(
                    CALL_CHANNEL_ID,
                    "Call notifications",
                    NotificationManager.IMPORTANCE_HIGH
            );
            callChannel.setDescription("Incoming audio and video call notifications");
            callChannel.enableVibration(true);
            callChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            if (ringtoneUri != null) {
                callChannel.setSound(ringtoneUri, callAudioAttrs);
            }
            manager.createNotificationChannel(callChannel);

            NotificationChannel missedChannel = new NotificationChannel(
                    MISSED_CALL_CHANNEL_ID,
                    "Missed call alerts",
                    NotificationManager.IMPORTANCE_HIGH
            );
            missedChannel.setDescription("Missed call alerts with quick redial");
            missedChannel.enableVibration(true);
            missedChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            manager.createNotificationChannel(missedChannel);

            Uri msgSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            NotificationChannel msgChannel = new NotificationChannel(
                    MSG_CHANNEL_ID,
                    "Message notifications",
                    NotificationManager.IMPORTANCE_HIGH
            );
            msgChannel.setDescription("Incoming chat message notifications");
            msgChannel.enableVibration(true);
            msgChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            if (msgSoundUri != null) {
                msgChannel.setSound(msgSoundUri, Notification.AUDIO_ATTRIBUTES_DEFAULT);
            }
            manager.createNotificationChannel(msgChannel);

            NotificationChannel groupChannel = new NotificationChannel(
                    GROUP_CHANNEL_ID,
                    "Group & system notifications",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            groupChannel.setDescription("Group updates and system alerts");
            groupChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            manager.createNotificationChannel(groupChannel);
        }
    }

    private Bitmap decodeAvatarBitmap(String photoData) {
        if (photoData == null || !photoData.startsWith("data:image/")) return null;
        try {
            int commaIdx = photoData.indexOf(",");
            if (commaIdx < 0) return null;
            String b64 = photoData.substring(commaIdx + 1);
            byte[] decoded = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(decoded, 0, decoded.length);
        } catch (Exception ignored) {
            return null;
        }
    }

    @JavascriptInterface
    public void requestNotificationPermissionIfNeeded() {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(
                            this,
                            new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            REQ_NOTIF_PERM
                    );
                }
            }
        });
    }

    @JavascriptInterface
    public void requestVoicePermissionIfNeeded() {
        runOnUiThread(() -> {
            pendingVoicePermissionCallback = true;
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                notifyVoicePermissionResult(true);
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        REQ_VOICE_PERM
                );
            } else {
                pendingVoicePermissionCallback = false;
                notifyVoicePermissionResult(true);
            }
        });
    }

    private void notifyVoicePermissionResult(boolean granted) {
        if (!pendingVoicePermissionCallback) return;
        pendingVoicePermissionCallback = false;
        if (this.bridge != null && this.bridge.getWebView() != null) {
            this.bridge.getWebView().evaluateJavascript(
                    "window.DuoNativeVoicePermissionResult && window.DuoNativeVoicePermissionResult(" + granted + ");",
                    null
            );
        }
    }

    @JavascriptInterface
    public void requestPhotosPermissionIfNeeded() {
        runOnUiThread(() -> {
            List<String> needed = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                        != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_MEDIA_IMAGES);
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                        != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_MEDIA_VIDEO);
                }
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                }
            }

            if (!needed.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_PHOTOS_PERM);
            }
        });
    }

    @JavascriptInterface
    public void requestCallPermissionsIfNeeded() {
        runOnUiThread(() -> {
            List<String> needed = new ArrayList<>();
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.RECORD_AUDIO);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.CAMERA);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.POST_NOTIFICATIONS);
                }
            }

            if (!needed.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_CALL_PERM);
            }
        });
    }

    // v1.1.8: Keep caller name and incoming call type on separate notification lines.
    @JavascriptInterface
    public void showIncomingCallNotification(final String title, final String message, final String callId, final String photoData) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            if (callId == null || callId.trim().isEmpty()) return;
            getSharedPreferences("duotalk_call_state", MODE_PRIVATE).edit().putString("active_call_id", callId).apply();
            int callRequestCode = 9100 + (callId.hashCode() & 0x0fffffff);
            Intent openIntent = new Intent(this, IncomingCallActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            openIntent.putExtra("callId", callId);
            openIntent.putExtra("callerTitle", title);
            openIntent.putExtra("isVideoCall", message != null && message.toLowerCase().contains("video"));

            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

            PendingIntent contentPendingIntent = PendingIntent.getActivity(
                    this,
                    callRequestCode,
                    openIntent,
                    pendingFlags
            );

            Intent answerIntent = new Intent(this, DuoTalkNotificationActionReceiver.class);
            answerIntent.setAction(ACTION_CALL_ANSWER);
            answerIntent.putExtra("callId", callId);
            PendingIntent answerPendingIntent = PendingIntent.getBroadcast(this, callRequestCode + 1, answerIntent, pendingFlags);

            Intent declineIntent = new Intent(this, DuoTalkNotificationActionReceiver.class);
            declineIntent.setAction(ACTION_CALL_DECLINE);
            declineIntent.putExtra("callId", callId);
            PendingIntent declinePendingIntent = PendingIntent.getBroadcast(this, callRequestCode + 2, declineIntent, pendingFlags);

            CharSequence notificationTitle = title != null ? title : "Incoming Call";
            if (notificationTitle.toString().endsWith(" ✓")) {
                String plainTitle = notificationTitle.toString();
                android.text.SpannableString styledTitle = new android.text.SpannableString(plainTitle);
                int tickStart = plainTitle.length() - 1;
                styledTitle.setSpan(new android.text.style.ForegroundColorSpan(Color.rgb(22, 163, 74)), tickStart, plainTitle.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styledTitle.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), tickStart, plainTitle.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                notificationTitle = styledTitle;
            }

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CALL_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle(notificationTitle)
                    .setContentText(message != null && !message.trim().isEmpty() ? message : "Incoming Call")
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setDefaults(Notification.DEFAULT_ALL)
                    .setFullScreenIntent(contentPendingIntent, true)
                    .setOnlyAlertOnce(true)
                    .addAction(android.R.drawable.sym_call_outgoing, "Answer", answerPendingIntent)
                    .addAction(android.R.drawable.sym_call_missed, "Decline", declinePendingIntent)
                    .setAutoCancel(true)
                    .setContentIntent(contentPendingIntent);

            Bitmap av = decodeAvatarBitmap(photoData);
            if (av != null) {
                builder.setLargeIcon(av);
            }

            try {
                NotificationManagerCompat.from(this).notify(CALL_NOTIFICATION_ID, builder.build());
            } catch (SecurityException ignored) {
            }
        });
    }

    @JavascriptInterface
    public void showMissedCallNotification(final String title, final String message, final String peerUid, final String photoData) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

            Intent redialIntent = new Intent(this, MainActivity.class);
            redialIntent.setAction("com.alamin7ah.duotalk.PUSH_REDIAL");
            redialIntent.setData(Uri.parse("duotalk://call/redial/" + (peerUid != null ? peerUid : "")));
            redialIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            redialIntent.putExtra("peerUid", peerUid != null ? peerUid : "");
            PendingIntent redialPendingIntent = PendingIntent.getActivity(this, 9105, redialIntent, pendingFlags);

            Intent openCallsIntent = new Intent(this, MainActivity.class);
            openCallsIntent.setAction("com.alamin7ah.duotalk.PUSH_OPEN_CALLS");
            openCallsIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent openCallsPendingIntent = PendingIntent.getActivity(this, 9104, openCallsIntent, pendingFlags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MISSED_CALL_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_call_missed)
                    .setContentTitle(title != null ? title : "Duo Talk")
                    .setContentText(message != null ? message : "Missed Call • Tap to call")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setColor(Color.rgb(0, 112, 255))
                    .addAction(android.R.drawable.sym_call_outgoing, "Tap to call", redialPendingIntent)
                    .setAutoCancel(true)
                    .setContentIntent(openCallsPendingIntent);

            Bitmap av = decodeAvatarBitmap(photoData);
            if (av != null) {
                builder.setLargeIcon(av);
            }

            try {
                NotificationManagerCompat.from(this).notify(MISSED_CALL_NOTIFICATION_ID, builder.build());
            } catch (SecurityException ignored) {
            }
        });
    }

    @JavascriptInterface
    public void showMessageNotification(final String senderName, final String messageBody, final String msgId, final String photoData) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            openIntent.putExtra("msgId", msgId);

            PendingIntent pendingIntent = PendingIntent.getActivity(
                    this,
                    MSG_NOTIFICATION_ID,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0)
            );

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MSG_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle(senderName != null ? senderName : "Duo Talk")
                    .setContentText(messageBody != null ? messageBody : "New message")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setDefaults(Notification.DEFAULT_ALL)
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent);

            Bitmap av = decodeAvatarBitmap(photoData);
            if (av != null) {
                builder.setLargeIcon(av);
            }

            try {
                NotificationManagerCompat.from(this).notify(MSG_NOTIFICATION_ID, builder.build());
            } catch (SecurityException ignored) {
            }
        });
    }

    @JavascriptInterface
    public void dismissCallNotification() {
        runOnUiThread(() -> {
            try {
                NotificationManagerCompat.from(this).cancel(CALL_NOTIFICATION_ID);
                getSharedPreferences("duotalk_call_state", MODE_PRIVATE).edit().remove("active_call_id").apply();
            } catch (Exception ignored) {
            }
        });
    }

    @JavascriptInterface
    public void startCallRingtone() {
        runOnUiThread(() -> {
            try {
                if (callRingtone != null && callRingtone.isPlaying()) return;
                Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                if (uri == null) return;
                callRingtone = RingtoneManager.getRingtone(this, uri);
                if (callRingtone == null) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    callRingtone.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) callRingtone.setLooping(true);
                callRingtone.play();
            } catch (Exception error) {
                Log.w("DuoTalkCall", "Unable to start ringtone", error);
            }
        });
    }

    @JavascriptInterface
    public void stopCallRingtone() {
        runOnUiThread(() -> {
            try { if (callRingtone != null && callRingtone.isPlaying()) callRingtone.stop(); }
            catch (Exception ignored) { }
            callRingtone = null;
        });
    }

    @JavascriptInterface
    public void startOutgoingRingback() {
        runOnUiThread(() -> {
            try {
                stopOutgoingRingbackInternal();
                if (callAudioManager == null) callAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (callAudioManager == null) return;
                callAudioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
                applyCallAudioRoute(callSpeakerOn);
                outgoingRingback = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70);
                ringbackRunnable = new Runnable() {
                    @Override
                    public void run() {
                        if (outgoingRingback == null) return;
                        try {
                            outgoingRingback.startTone(ToneGenerator.TONE_SUP_RINGTONE, 2000);
                            ringbackHandler.postDelayed(this, 4000);
                        } catch (Exception error) {
                            Log.w("DuoTalkCall", "Unable to play outgoing ringback", error);
                            stopOutgoingRingbackInternal();
                        }
                    }
                };
                ringbackRunnable.run();
            } catch (Exception error) {
                Log.w("DuoTalkCall", "Unable to start outgoing ringback", error);
                stopOutgoingRingbackInternal();
            }
        });
    }

    @JavascriptInterface
    public void stopOutgoingRingback() {
        runOnUiThread(this::stopOutgoingRingbackInternal);
    }

    private void stopOutgoingRingbackInternal() {
        if (ringbackRunnable != null) {
            ringbackHandler.removeCallbacks(ringbackRunnable);
            ringbackRunnable = null;
        }
        if (outgoingRingback != null) {
            try {
                outgoingRingback.stopTone();
                outgoingRingback.release();
            } catch (Exception ignored) { }
            outgoingRingback = null;
        }
    }

    @JavascriptInterface
    public void setCallAudioActive(final boolean active) {
        runOnUiThread(() -> {
            try {
                if (callAudioManager == null) callAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (callAudioManager == null) return;
                if (active) {
                    if (!callAudioActive) previousAudioMode = callAudioManager.getMode();
                    if (previousVolumeControlStream < 0) previousVolumeControlStream = getVolumeControlStream();
                    callAudioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    applyCallAudioRoute(callSpeakerOn);
                    setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);
                    callAudioActive = true;
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) callAudioManager.clearCommunicationDevice();
                    else callAudioManager.setSpeakerphoneOn(false);
                    callAudioManager.setMode(previousAudioMode);
                    setVolumeControlStream(previousVolumeControlStream >= 0 ? previousVolumeControlStream : AudioManager.STREAM_MUSIC);
                    previousVolumeControlStream = -1;
                    callAudioActive = false;
                }
            } catch (Exception error) {
                Log.w("DuoTalkCall", "Unable to change call audio mode", error);
            }
        });
    }

    @JavascriptInterface
    public void setCallAudioRoute(final boolean speakerOn) {
        runOnUiThread(() -> {
            try {
                if (callAudioManager == null) callAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (callAudioManager == null) return;
                callAudioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
                callSpeakerOn = speakerOn;
                applyCallAudioRoute(callSpeakerOn);
            } catch (Exception error) {
                Log.w("DuoTalkCall", "Unable to change speaker route", error);
            }
        });
    }

    private void applyCallAudioRoute(boolean speakerOn) {
        if (callAudioManager == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            int wantedType = speakerOn ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
            for (AudioDeviceInfo device : callAudioManager.getAvailableCommunicationDevices()) {
                if (device.getType() == wantedType) {
                    if (callAudioManager.setCommunicationDevice(device)) return;
                }
            }
        }
        callAudioManager.setSpeakerphoneOn(speakerOn);
    }

    @JavascriptInterface
    public void setStatusBarTheme(final String mode) {
        runOnUiThread(() -> {
            boolean darkTheme = "dark".equalsIgnoreCase(mode);
            Window window = getWindow();
            if (window == null) return;
            window.setStatusBarColor(Color.parseColor(darkTheme ? "#0b1b34" : "#ffffff"));
            WindowInsetsControllerCompat controller =
                    new WindowInsetsControllerCompat(window, window.getDecorView());
            controller.setAppearanceLightStatusBars(!darkTheme);
        });
    }

    @JavascriptInterface
    public void pickChatPhotos(final int requestedMax) {
        runOnUiThread(() -> requestChatPhotoPermissionThenOpen(requestedMax));
    }

    private boolean hasChatPhotoPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestChatPhotoPermissionThenOpen(final int requestedMax) {
        if (hasChatPhotoPermission()) { launchChatPhotoPicker(requestedMax); return; }
        if (Build.VERSION.SDK_INT >= 34) {
            ActivityCompat.requestPermissions(this, new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            }, REQ_CHAT_PHOTOS);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_MEDIA_IMAGES}, REQ_CHAT_PHOTOS);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_CHAT_PHOTOS);
        } else {
            launchChatPhotoPicker(requestedMax);
        }
    }

    private void launchChatPhotoPicker(final int requestedMax) {
        final int maxItems = Math.max(1, Math.min(5, requestedMax));
        try {
            Intent pick;
            if (Build.VERSION.SDK_INT >= 33) {
                pick = new Intent(MediaStore.ACTION_PICK_IMAGES);
                pick.setType("image/*");
                if (Build.VERSION.SDK_INT >= 34) pick.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, maxItems);
            } else {
                pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.setType("image/*");
                pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            startActivityForResult(pick, REQ_CHAT_PHOTOS);
        } catch (Exception error) {
            notifyChatPhotoError();
        }
    }

    private void notifyChatPhotoError() {
        runOnUiThread(() -> {
            if (this.bridge != null && this.bridge.getWebView() != null) {
                this.bridge.getWebView().evaluateJavascript(
                        "window.DuoNativeChatPhotoError && window.DuoNativeChatPhotoError();", null);
            }
        });
    }

    @JavascriptInterface
    public void pickProfilePhoto() {
        runOnUiThread(this::requestProfilePhotoPermissionThenOpen);
    }

    private boolean hasProfilePhotoPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestProfilePhotoPermissionThenOpen() {
        if (hasProfilePhotoPermission()) { launchProfileGallery(); return; }
        if (Build.VERSION.SDK_INT >= 34) {
            ActivityCompat.requestPermissions(this, new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            }, REQ_PROFILE_PHOTO);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_MEDIA_IMAGES}, REQ_PROFILE_PHOTO);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PROFILE_PHOTO);
        } else { launchProfileGallery(); }
    }

    private void launchProfileGallery() {
        try {
            Intent pick = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            pick.setType("image/*");
            startActivityForResult(pick, REQ_PROFILE_PHOTO);
        } catch (Exception error) {
            notifyProfilePhotoError();
        }
    }

    private void notifyProfilePhotoError() {
        runOnUiThread(() -> {
            if (this.bridge != null && this.bridge.getWebView() != null) {
                this.bridge.getWebView().evaluateJavascript(
                        "window.DuoNativeProfilePhotoError && window.DuoNativeProfilePhotoError();", null);
            }
        });
    }

    private String readProfilePhotoDataUrl(Uri uri) {
        Bitmap bitmap = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) return "";
                BitmapFactory.decodeStream(stream, null, bounds);
            }
            int sample = 1;
            while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > 1600) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) return "";
                bitmap = BitmapFactory.decodeStream(stream, null, options);
            }
            if (bitmap == null) return "";
            int maxSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
            if (maxSide > 1280) {
                float scale = 1280f / maxSide;
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(bitmap.getWidth() * scale)),
                        Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
                if (scaled != bitmap) {
                    bitmap.recycle();
                    bitmap = scaled;
                }
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output);
            return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
        } catch (Exception error) {
            Log.e("DuoTalkPhoto", "Unable to read selected profile photo", error);
            return "";
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CHAT_PHOTOS) {
            if (resultCode != RESULT_OK || data == null) return;
            try {
                ArrayList<Uri> selectedUris = new ArrayList<>();
                if (data.getClipData() != null) {
                    android.content.ClipData clip = data.getClipData();
                    for (int i = 0; i < clip.getItemCount() && selectedUris.size() < 5; i++) {
                        Uri uri = clip.getItemAt(i).getUri();
                        if (uri != null) selectedUris.add(uri);
                    }
                } else if (data.getData() != null) {
                    selectedUris.add(data.getData());
                }
                org.json.JSONArray result = new org.json.JSONArray();
                for (Uri uri : selectedUris) {
                    String photo = readProfilePhotoDataUrl(uri);
                    if (!photo.isEmpty()) result.put(photo);
                }
                if (this.bridge != null && this.bridge.getWebView() != null && result.length() > 0) {
                    this.bridge.getWebView().evaluateJavascript(
                            "window.DuoNativeChatPhotosPicked && window.DuoNativeChatPhotosPicked("
                                    + JSONObject.quote(result.toString()) + " && JSON.parse(" + JSONObject.quote(result.toString()) + "));", null);
                } else if (result.length() == 0) {
                    notifyChatPhotoError();
                }
            } catch (Exception error) {
                Log.e("DuoTalkPhoto", "Unable to process selected chat photos", error);
                notifyChatPhotoError();
            }
            return;
        }
        if (requestCode != REQ_PROFILE_PHOTO) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String photoData = readProfilePhotoDataUrl(data.getData());
        if (photoData.isEmpty()) {
            notifyProfilePhotoError();
            return;
        }
        if (this.bridge != null && this.bridge.getWebView() != null) {
            this.bridge.getWebView().evaluateJavascript(
                    "window.DuoNativeProfilePhotoPicked && window.DuoNativeProfilePhotoPicked("
                            + JSONObject.quote(photoData) + ");", null);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CHAT_PHOTOS) {
            if (hasChatPhotoPermission()) launchChatPhotoPicker(5);
            else notifyChatPhotoError();
            return;
        }
        if (requestCode == REQ_PROFILE_PHOTO) {
            if (hasProfilePhotoPermission()) launchProfileGallery();
            else notifyProfilePhotoError();
            return;
        }
        if (requestCode == REQ_VOICE_PERM && pendingVoicePermissionCallback) {
            notifyVoicePermissionResult(ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED);
            return;
        }
        if ((requestCode == REQ_VOICE_PERM || requestCode == REQ_CALL_PERM) && pendingWebPermissionRequest != null) {
            boolean allGranted = true;
            for (String resource : pendingWebPermissionRequest.getResources()) {
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                }
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource) &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                }
            }
            if (allGranted) {
                pendingWebPermissionRequest.grant(pendingWebPermissionRequest.getResources());
            } else {
                pendingWebPermissionRequest.deny();
            }
            pendingWebPermissionRequest = null;
        }
    }
}
