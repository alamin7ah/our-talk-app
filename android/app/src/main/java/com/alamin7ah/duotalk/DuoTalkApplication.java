package com.alamin7ah.duotalk;

import android.app.Application;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;

public class DuoTalkApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        if (FirebaseApp.getApps(this).isEmpty()) {
            FirebaseOptions options = new FirebaseOptions.Builder()
                    .setApplicationId("1:601502509760:android:7e8142b6b4f113ae0c5b25")
                    .setApiKey("AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwO8t4")
                    .setProjectId("duo-talks")
                    .setGcmSenderId("601502509760")
                    .setStorageBucket("duo-talks.firebasestorage.app")
                    .build();
            FirebaseApp.initializeApp(this, options);
        }
    }
}
