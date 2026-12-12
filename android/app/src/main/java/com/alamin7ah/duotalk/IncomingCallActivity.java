package com.alamin7ah.duotalk;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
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

        TextView title = new TextView(this);
        if (callerTitle.endsWith(" ✓")) {
            SpannableString verifiedTitle = new SpannableString(callerTitle);
            verifiedTitle.setSpan(new ForegroundColorSpan(Color.rgb(34, 197, 94)), callerTitle.length() - 1, callerTitle.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            title.setText(verifiedTitle);
        } else {
            title.setText(callerTitle);
        }
        title.setTextColor(Color.WHITE);
        title.setTextSize(29);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(0);
        root.addView(title, titleParams);

        TextView subtitle = new TextView(this);
        subtitle.setText("Incoming Audio Call");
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

        LinearLayout answerColumn = actionColumn("☎", "Answer", Color.rgb(30, 190, 112));
        LinearLayout declineColumn = actionColumn("✕", "Decline", Color.rgb(229, 65, 78));
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0, -1, 1);
        actions.addView(answerColumn, colParams);
        actions.addView(declineColumn, new LinearLayout.LayoutParams(0, -1, 1));
        answerColumn.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_ANSWER"));
        declineColumn.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_DECLINE"));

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
        if ("com.alamin7ah.duotalk.PUSH_DECLINE".equals(action)) {
            Intent decline = new Intent(this, DuoTalkNotificationActionReceiver.class);
            decline.setAction("com.alamin7ah.duotalk.ACTION_CALL_DECLINE");
            decline.putExtra("callId", callId);
            sendBroadcast(decline);
            finish();
            return;
        }
        getSharedPreferences("duotalk_call_state", MODE_PRIVATE).edit().remove("active_call_id").apply();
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
