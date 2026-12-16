# Duo Talk Native Android

This is the parallel Kotlin/Jetpack Compose migration project. The existing Capacitor/WebView app remains untouched while native screens are implemented and validated.

## Current native migration slice
- Standalone Android Gradle project using Kotlin and Jetpack Compose.
- Firebase initialized against the existing `duo-talks` project.
- Existing Cloudflare username/email login endpoint is reused to obtain the Firebase custom token.
- Firebase Auth signs in with that token; the existing Firestore `users` collection is read to resolve the current profile.
- Native Compose shell for Chats, Calls, Discover, and Profile with light/dark theme switching.

This is an incremental migration foundation, not yet a replacement for the current production APK. Chat, calls, stories, groups, notifications, and the remaining existing screens must be ported before switching the release build.
