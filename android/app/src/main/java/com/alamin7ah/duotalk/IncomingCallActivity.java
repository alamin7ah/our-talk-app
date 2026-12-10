package com.alamin7ah.duotalk;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.app.NotificationManagerCompat;
import java.io.InputStream;

public class IncomingCallActivity extends Activity {
    public static final String ACTION_CALL_CANCELLED = "com.alamin7ah.duotalk.CALL_CANCELLED";
    private String callId = "";

    private final BroadcastReceiver callCancelledReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { finish(); }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        callId = getIntent().getStringExtra("callId");
        if (callId == null) callId = "";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        getWindow().setStatusBarColor(Color.rgb(7, 15, 31));
        getWindow().setNavigationBarColor(Color.rgb(7, 15, 31));

        String callerTitle = getIntent().getStringExtra("callerTitle");
        if (callerTitle == null || callerTitle.trim().isEmpty()) callerTitle = "Unknown caller";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(26), dp(26), dp(26), dp(24));
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(8, 24, 48), Color.rgb(10, 18, 36), Color.rgb(5, 13, 27)});
        root.setBackground(background);

        TextView topLabel = new TextView(this);
        topLabel.setText("DUO TALK  •  CALLING");
        topLabel.setTextColor(Color.rgb(117, 190, 255));
        topLabel.setTextSize(12);
        topLabel.setLetterSpacing(0.18f);
        topLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        topLabel.setGravity(Gravity.CENTER);
        root.addView(topLabel, new LinearLayout.LayoutParams(-1, dp(34)));

        FrameLayout avatarFrame = new FrameLayout(this);
        LinearLayout.LayoutParams avatarFrameParams = new LinearLayout.LayoutParams(dp(164), dp(164));
        avatarFrameParams.gravity = Gravity.CENTER;
        avatarFrameParams.topMargin = dp(42);
        root.addView(avatarFrame, avatarFrameParams);

        View outerRing = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(dp(2), Color.rgb(43, 139, 255));
        outerRing.setBackground(ring);
        FrameLayout.LayoutParams ringParams = new FrameLayout.LayoutParams(-1, -1);
        avatarFrame.addView(outerRing, ringParams);

        ImageView avatar = new ImageView(this);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(Color.rgb(22, 75, 132));
        avatarBg.setStroke(dp(4), Color.rgb(91, 174, 255));
        avatar.setBackground(avatarBg);
        avatar.setClipToOutline(true);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try (InputStream stream = getAssets().open("public/icon.png")) {
            avatar.setImageBitmap(BitmapFactory.decodeStream(stream));
        } catch (Exception ignored) { }
        FrameLayout.LayoutParams avatarParams = new FrameLayout.LayoutParams(dp(136), dp(136), Gravity.CENTER);
        avatarFrame.addView(avatar, avatarParams);

        TextView status = new TextView(this);
        status.setText("●  INCOMING CALL");
        status.setTextColor(Color.rgb(79, 220, 158));
        status.setTextSize(12);
        status.setLetterSpacing(0.12f);
        status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, dp(34));
        statusParams.topMargin = dp(30);
        root.addView(status, statusParams);

        TextView title = new TextView(this);
        title.setText(callerTitle);
        title.setTextColor(Color.WHITE);
        title.setTextSize(29);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(8);
        root.addView(title, titleParams);

        TextView subtitle = new TextView(this);
        subtitle.setText("Duo Talk voice / video call");
        subtitle.setTextColor(Color.rgb(167, 187, 213));
        subtitle.setTextSize(14);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, dp(38));
        subParams.topMargin = dp(5);
        root.addView(subtitle, subParams);

        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, dp(92));
        actionsParams.bottomMargin = dp(12);
        root.addView(actions, actionsParams);

        LinearLayout declineColumn = actionColumn("✕", "Decline", Color.rgb(229, 65, 78));
        LinearLayout answerColumn = actionColumn("☎", "Answer", Color.rgb(30, 190, 112));
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0, -1, 1);
        actions.addView(declineColumn, colParams);
        actions.addView(answerColumn, new LinearLayout.LayoutParams(0, -1, 1));
        declineColumn.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_DECLINE"));
        answerColumn.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_ANSWER"));

        TextView footer = new TextView(this);
        footer.setText("Secure calls • Stay connected");
        footer.setTextColor(Color.rgb(102, 125, 154));
        footer.setTextSize(11);
        footer.setGravity(Gravity.CENTER);
        root.addView(footer, new LinearLayout.LayoutParams(-1, dp(26)));

        setContentView(root);
    }

    private LinearLayout actionColumn(String symbol, String label, int color) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        TextView circle = new TextView(this);
        circle.setText(symbol);
        circle.setTextColor(Color.WHITE);
        circle.setTextSize(27);
        circle.setGravity(Gravity.CENTER);
        circle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(color);
        circle.setBackground(circleBg);
        column.addView(circle, new LinearLayout.LayoutParams(dp(62), dp(62)));
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextColor(Color.WHITE);
        caption.setTextSize(13);
        caption.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        caption.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-1, dp(26));
        captionParams.topMargin = dp(4);
        column.addView(caption, captionParams);
        return column;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void launchCallAction(String action) {
        NotificationManagerCompat.from(this).cancel(9001);
        Intent launch = new Intent(this, MainActivity.class);
        launch.setAction(action);
        launch.putExtra("callId", callId);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(launch);
        finish();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(ACTION_CALL_CANCELLED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callCancelledReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(callCancelledReceiver, filter);
        }
    }

    @Override protected void onStop() {
        try { unregisterReceiver(callCancelledReceiver); } catch (Exception ignored) { }
        super.onStop();
    }
}
