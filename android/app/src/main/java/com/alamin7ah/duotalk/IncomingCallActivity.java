package com.alamin7ah.duotalk;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.app.NotificationManagerCompat;
import java.io.InputStream;

public class IncomingCallActivity extends Activity {
    public static final String ACTION_CALL_CANCELLED = "com.alamin7ah.duotalk.CALL_CANCELLED";
    private String callId = "";

    private final BroadcastReceiver callCancelledReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            finish();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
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

        String callerTitle = getIntent().getStringExtra("callerTitle");
        if (callerTitle == null || callerTitle.trim().isEmpty()) callerTitle = "Incoming call";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(28), dp(36), dp(28), dp(36));
        root.setBackgroundColor(Color.rgb(9, 18, 34));

        ImageView brandLogo = new ImageView(this);
        try (InputStream logoStream = getAssets().open("public/icon.png")) {
            brandLogo.setImageBitmap(BitmapFactory.decodeStream(logoStream));
        } catch (Exception ignored) { }
        brandLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams brandLogoParams = new LinearLayout.LayoutParams(dp(92), dp(92));
        brandLogoParams.gravity = Gravity.CENTER;
        root.addView(brandLogo, brandLogoParams);

        TextView title = new TextView(this);
        title.setText(callerTitle);
        title.setTextColor(Color.WHITE);
        title.setTextSize(27);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(52);
        root.addView(title, titleParams);

        TextView subtitle = new TextView(this);
        subtitle.setText("Incoming call");
        subtitle.setTextColor(Color.rgb(190, 204, 222));
        subtitle.setTextSize(16);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, dp(42));
        subParams.topMargin = dp(8);
        root.addView(subtitle, subParams);

        LinearLayout spacer = new LinearLayout(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1));

        Button answer = makeButton("Answer", Color.rgb(28, 178, 103));
        answer.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_ANSWER"));
        root.addView(answer, buttonParams());

        Button decline = makeButton("Decline", Color.rgb(224, 62, 67));
        LinearLayout.LayoutParams declineParams = buttonParams();
        declineParams.topMargin = dp(16);
        decline.setOnClickListener(v -> launchCallAction("com.alamin7ah.duotalk.PUSH_DECLINE"));
        root.addView(decline, declineParams);

        LinearLayout bottomSpacer = new LinearLayout(this);
        root.addView(bottomSpacer, new LinearLayout.LayoutParams(1, 0, 1));
        setContentView(root);
    }

    private Button makeButton(String label, int color) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(17);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(32));
        button.setBackground(background);
        return button;
    }

    private LinearLayout.LayoutParams buttonParams() {
        return new LinearLayout.LayoutParams(-1, dp(60));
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

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(ACTION_CALL_CANCELLED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callCancelledReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(callCancelledReceiver, filter);
        }
    }

    @Override
    protected void onStop() {
        try { unregisterReceiver(callCancelledReceiver); } catch (Exception ignored) { }
        super.onStop();
    }
}
