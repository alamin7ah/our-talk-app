package com.alamin7ah.duotalk;

import android.Manifest;
import android.app.AlertDialog;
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
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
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
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BridgeActivity {
    private static final int REQ_NOTIF_PERM = 2001;
    private static final int REQ_VOICE_PERM = 2002;
    private static final int REQ_PHOTOS_PERM = 2003;
    private static final int REQ_CALL_PERM = 2004;
    private static final String CALL_CHANNEL_ID = "duotalk_incoming_call_channel";
    private static final String MISSED_CALL_CHANNEL_ID = "duotalk_missed_call_channel";
    private static final String MSG_CHANNEL_ID = "duotalk_messages_channel";
    private static final String GROUP_CHANNEL_ID = "duotalk_group_alerts_channel";
    private static final String ACTION_CALL_ANSWER = "com.alamin7ah.duotalk.ACTION_CALL_ANSWER";
    private static final String ACTION_CALL_DECLINE = "com.alamin7ah.duotalk.ACTION_CALL_DECLINE";
    private static final String ACTION_CALL_REDIAL = "com.alamin7ah.duotalk.ACTION_CALL_REDIAL";
    private static final String ACTION_CALL_END = "com.alamin7ah.duotalk.ACTION_CALL_END";
    private static final String ACTION_PUSH_ANSWER = "com.alamin7ah.duotalk.PUSH_ANSWER";
    private static final String ACTION_PUSH_DECLINE = "com.alamin7ah.duotalk.PUSH_DECLINE";
    private static final int CALL_NOTIFICATION_ID = 9001;
    private static final int MSG_NOTIFICATION_ID = 9002;
    private static final int MISSED_CALL_NOTIFICATION_ID = 9003;
    private PermissionRequest pendingWebPermissionRequest;
    private boolean callActionReceiverRegistered = false;

    private final BroadcastReceiver callActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String act = intent.getAction();
            String callId = intent.getStringExtra("callId");
            String peerUid = intent.getStringExtra("peerUid");

            NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID);
            NotificationManagerCompat.from(context).cancel(MISSED_CALL_NOTIFICATION_ID);

            Intent launchIntent = new Intent(context, MainActivity.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(launchIntent);

            if (ACTION_CALL_ANSWER.equals(act)) {
                dispatchJsCallAction("answer", callId != null ? callId : "");
            } else if (ACTION_CALL_DECLINE.equals(act)) {
                dispatchJsCallAction("decline", callId != null ? callId : "");
            } else if (ACTION_CALL_REDIAL.equals(act)) {
                dispatchJsCallAction("redial", peerUid != null ? peerUid : "");
            } else if (ACTION_CALL_END.equals(act)) {
                dispatchJsCallAction("end", callId != null ? callId : "");
            }
        }
    };

    private void dispatchJsCallAction(final String action, final String param) {
        runOnUiThread(() -> {
            if (this.bridge != null && this.bridge.getWebView() != null) {
                String safeAction = action != null ? action.replace("'", "") : "";
                String safeParam = param != null ? param.replace("'", "") : "";
                String js = "(function(){var n=0;var t=setInterval(function(){if(typeof window.DuoNativeCallAction==='function'){clearInterval(t);window.DuoNativeCallAction('" + safeAction + "','" + safeParam + "');}else if(++n>24){clearInterval(t);}},500);})();";
                this.bridge.getWebView().evaluateJavascript(js, null);
            }
        });
    }

    private void dispatchJsMessageAction(final String action, final String peerUid, final String value) {
        runOnUiThread(() -> {
            if (this.bridge != null && this.bridge.getWebView() != null) {
                String js = "if(window." + action + "){window." + action + "("
                        + JSONObject.quote(peerUid == null ? "" : peerUid) + ","
                        + JSONObject.quote(value == null ? "" : value) + ");}";
                this.bridge.getWebView().evaluateJavascript(js, null);
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);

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

        if (this.bridge != null && this.bridge.getWebView() != null) {
            this.bridge.getWebView().addJavascriptInterface(this, "MainActivity");
            this.bridge.getWebView().setWebChromeClient(new WebChromeClient() {
                @Override
                public void onPermissionRequest(final PermissionRequest request) {
                    runOnUiThread(() -> {
                        if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            request.grant(request.getResources());
                        } else {
                            pendingWebPermissionRequest = request;
                            requestVoicePermissionIfNeeded();
                        }
                    });
                }
            });
        }
        handlePushAction(getIntent());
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
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("answer", callId == null ? "" : callId), 900);
        } else if (ACTION_PUSH_DECLINE.equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("decline", callId == null ? "" : callId), 900);
        } else if ("com.alamin7ah.duotalk.PUSH_OPEN_CALL".equals(action)) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsCallAction("open", callId == null ? "" : callId), 1100);
        } else if ("com.alamin7ah.duotalk.PUSH_OPEN_MESSAGE".equals(action)) {
            String peerUid = intent.getStringExtra("senderUid");
            String msgId = intent.getStringExtra("msgId");
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsMessageAction("DuoNativeOpenChat", peerUid, msgId), 1100);
        } else if ("com.alamin7ah.duotalk.PUSH_REPLY".equals(action)) {
            String peerUid = intent.getStringExtra("peerUid");
            String reply = intent.getStringExtra(DuoTalkNotificationActionReceiver.EXTRA_REPLY);
            new Handler(Looper.getMainLooper()).postDelayed(() -> dispatchJsMessageAction("DuoNativeMessageReply", peerUid, reply), 1100);
        }
    }

    @JavascriptInterface
    public void registerFcmToken() {
        try {
            FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                if (!task.isSuccessful() || task.getResult() == null) return;
                final String token = task.getResult();
                runOnUiThread(() -> {
                    if (this.bridge != null && this.bridge.getWebView() != null) {
                        String js = "if(window.DuoTalkOnFcmToken){window.DuoTalkOnFcmToken(" + JSONObject.quote(token) + ");}";
                        this.bridge.getWebView().evaluateJavascript(js, null);
                    }
                });
            });
        } catch (Exception ignored) { }
    }

    private void registerCallActionReceiver() {
        if (callActionReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_CALL_ANSWER);
        filter.addAction(ACTION_CALL_DECLINE);
        filter.addAction(ACTION_CALL_REDIAL);
        filter.addAction(ACTION_CALL_END);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(callActionReceiver, filter);
        }
        callActionReceiverRegistered = true;
    }

    @Override
    public void onDestroy() {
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
    public void requestFullScreenIntentPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 34) return;
        runOnUiThread(() -> {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null || manager.canUseFullScreenIntent()) return;
            android.content.SharedPreferences prefs = getSharedPreferences("duotalk_permissions", MODE_PRIVATE);
            if (prefs.getBoolean("full_screen_intent_prompt_shown", false)) return;
            prefs.edit().putBoolean("full_screen_intent_prompt_shown", true).apply();
            new AlertDialog.Builder(this)
                    .setTitle("Enable incoming call pop-ups")
                    .setMessage("Allow Duo Talk to show incoming calls over other screens. This helps call alerts appear like WhatsApp while your phone is unlocked.")
                    .setPositiveButton("Allow", (dialog, which) -> {
                        try {
                            Intent settingsIntent = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(settingsIntent);
                        } catch (Exception ignored) { }
                    })
                    .setNegativeButton("Not now", null)
                    .show();
        });
    }

    @JavascriptInterface
    public void requestVoicePermissionIfNeeded() {
        runOnUiThread(() -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        REQ_VOICE_PERM
                );
            }
        });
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

    @JavascriptInterface
    public void showIncomingCallNotification(final String title, final String message, final String callId, final String photoData) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.setAction("com.alamin7ah.duotalk.PUSH_OPEN_CALL");
            openIntent.setData(Uri.parse("duotalk://call/open/" + (callId == null ? "" : callId)));
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            openIntent.putExtra("callId", callId);

            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

            PendingIntent contentPendingIntent = PendingIntent.getActivity(
                    this,
                    CALL_NOTIFICATION_ID,
                    openIntent,
                    pendingFlags
            );

            Intent answerIntent = new Intent(ACTION_CALL_ANSWER);
            answerIntent.setPackage(getPackageName());
            answerIntent.putExtra("callId", callId != null ? callId : "");
            PendingIntent answerPendingIntent = PendingIntent.getBroadcast(this, 9101, answerIntent, pendingFlags);

            Intent declineIntent = new Intent(ACTION_CALL_DECLINE);
            declineIntent.setPackage(getPackageName());
            declineIntent.putExtra("callId", callId != null ? callId : "");
            PendingIntent declinePendingIntent = PendingIntent.getBroadcast(this, 9102, declineIntent, pendingFlags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CALL_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle(title != null ? title : "Incoming Call")
                    .setContentText(message != null ? message : "Incoming audio call")
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setDefaults(Notification.DEFAULT_ALL)
                    .setOngoing(true)
                    .addAction(android.R.drawable.sym_call_outgoing, "Answer", answerPendingIntent)
                    .addAction(android.R.drawable.sym_call_missed, "Decline", declinePendingIntent)
                    .setAutoCancel(false)
                    .setContentIntent(contentPendingIntent)
                    .setFullScreenIntent(contentPendingIntent, true);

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

            Intent redialIntent = new Intent(ACTION_CALL_REDIAL);
            redialIntent.setPackage(getPackageName());
            redialIntent.putExtra("peerUid", peerUid != null ? peerUid : "");
            PendingIntent redialPendingIntent = PendingIntent.getBroadcast(this, 9103, redialIntent, pendingFlags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MISSED_CALL_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_call_missed)
                    .setContentTitle(title != null ? title : "Duo Talk")
                    .setContentText(message != null ? message : "Missed Call • Tap to call")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .addAction(android.R.drawable.sym_call_outgoing, "Tap to call", redialPendingIntent)
                    .setAutoCancel(true)
                    .setContentIntent(redialPendingIntent);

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
    public void showMessageNotification(final String senderName, final String messageBody, final String msgId, final String photoData, final String senderUid) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.setAction("com.alamin7ah.duotalk.PUSH_OPEN_MESSAGE");
            openIntent.setData(Uri.parse("duotalk://message/open/" + (msgId == null ? "" : msgId)));
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            openIntent.putExtra("msgId", msgId);
            openIntent.putExtra("senderUid", senderUid);
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pendingIntent = PendingIntent.getActivity(this, MSG_NOTIFICATION_ID, openIntent, pendingFlags);

            Intent replyIntent = new Intent(this, DuoTalkNotificationActionReceiver.class);
            replyIntent.setAction(DuoTalkNotificationActionReceiver.ACTION_REPLY);
            replyIntent.setData(Uri.parse("duotalk://message/reply/" + (msgId == null ? "" : msgId)));
            replyIntent.putExtra(DuoTalkNotificationActionReceiver.EXTRA_PEER_UID, senderUid);
            int replyFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) replyFlags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent replyPending = PendingIntent.getBroadcast(this, (msgId == null ? 0 : msgId.hashCode()) ^ 0x51A7, replyIntent, replyFlags);
            androidx.core.app.RemoteInput remoteInput = new androidx.core.app.RemoteInput.Builder(DuoTalkNotificationActionReceiver.EXTRA_REPLY)
                    .setLabel("Type a reply…").build();
            NotificationCompat.Action replyAction = new NotificationCompat.Action.Builder(
                    android.R.drawable.ic_menu_send, "Reply", replyPending)
                    .addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build();

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, MSG_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle(senderName != null ? senderName : "New message")
                    .setContentText(messageBody != null ? messageBody : "New message")
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(messageBody != null ? messageBody : "New message"))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setDefaults(Notification.DEFAULT_ALL)
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true)
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent)
                    .addAction(replyAction);

            Bitmap av = decodeAvatarBitmap(photoData);
            if (av != null) builder.setLargeIcon(av);
            try { NotificationManagerCompat.from(this).notify(MSG_NOTIFICATION_ID, builder.build()); }
            catch (SecurityException ignored) { }
        });
    }

    @JavascriptInterface
    public void showOutgoingCallNotification(final String title, final String message, final String callId, final String photoData) {
        runOnUiThread(() -> {
            ensureSystemChannelsRegistered();
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            Intent open = new Intent(this, MainActivity.class);
            open.setAction("com.alamin7ah.duotalk.PUSH_OPEN_CALL");
            open.setData(Uri.parse("duotalk://call/open/" + (callId == null ? "" : callId)));
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            open.putExtra("callId", callId);
            PendingIntent content = PendingIntent.getActivity(this, CALL_NOTIFICATION_ID, open, flags);

            Intent end = new Intent(ACTION_CALL_END);
            end.setPackage(getPackageName());
            end.setData(Uri.parse("duotalk://call/end/" + (callId == null ? "" : callId)));
            end.putExtra("callId", callId);
            PendingIntent endPending = PendingIntent.getBroadcast(this, 9104, end, flags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CALL_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_call_outgoing)
                    .setContentTitle(title != null ? title : "Calling")
                    .setContentText(message != null ? message : "Calling…")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setContentIntent(content)
                    .addAction(android.R.drawable.sym_call_missed, "Cancel", endPending);
            Bitmap av = decodeAvatarBitmap(photoData);
            if (av != null) builder.setLargeIcon(av);
            try { NotificationManagerCompat.from(this).notify(CALL_NOTIFICATION_ID, builder.build()); }
            catch (SecurityException ignored) { }
        });
    }

    @JavascriptInterface
    public void startCallForegroundService(final boolean video) {
        runOnUiThread(() -> {
            Intent service = new Intent(this, DuoTalkCallForegroundService.class);
            service.putExtra("video", video);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
                else startService(service);
            } catch (Exception ignored) { }
        });
    }

    @JavascriptInterface
    public void stopCallForegroundService() {
        runOnUiThread(() -> {
            try {
                stopService(new Intent(this, DuoTalkCallForegroundService.class));
                NotificationManagerCompat.from(this).cancel(9010);
            } catch (Exception ignored) { }
        });
    }

    @JavascriptInterface
    public void dismissCallNotification() {
        runOnUiThread(() -> {
            try {
                NotificationManagerCompat.from(this).cancel(CALL_NOTIFICATION_ID);
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if ((requestCode == REQ_VOICE_PERM || requestCode == REQ_CALL_PERM) && pendingWebPermissionRequest != null) {
            boolean audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
            if (audioGranted) {
                pendingWebPermissionRequest.grant(pendingWebPermissionRequest.getResources());
            } else {
                pendingWebPermissionRequest.deny();
            }
            pendingWebPermissionRequest = null;
        }
    }
}
