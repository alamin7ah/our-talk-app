package com.alamin7ah.duotalk

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

class DuoTalkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (FirebaseApp.getApps(this).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            val options = FirebaseOptions.Builder()
                .setApiKey("AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwO8t4")
                .setApplicationId("1:601502509760:android:abe3062f943e87e60c5b25")
                .setProjectId("duo-talks")
                .setStorageBucket("duo-talks.firebasestorage.app")
                .setGcmSenderId("601502509760")
                .build()
            FirebaseApp.initializeApp(this, options)
        }
    }
}
