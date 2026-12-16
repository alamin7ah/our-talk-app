package com.alamin7ah.duotalk

import android.os.Bundle
import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private val DuoBlue = Color(0xFF1877F2)
private val DuoDark = Color.Black
private val DuoGreen = Color(0xFF20D68A)

class MainActivity : ComponentActivity() {
    private var pendingIncomingCallId by mutableStateOf<String?>(null)
    private var pendingOpenPeerId by mutableStateOf<String?>(null)
    private var pendingOpenGroupId by mutableStateOf<String?>(null)
    private var pendingRedialPeerId by mutableStateOf<String?>(null)
    private var pendingOpenCalls by mutableStateOf(false)
    private var pendingReplyPeerId by mutableStateOf<String?>(null)
    private var pendingReplyGroupId by mutableStateOf<String?>(null)
    private var pendingReplyText by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7001)
        }
        val options = FirebaseOptions.Builder()
            .setApiKey("AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwO8t4")
            .setApplicationId("1:601502509760:android:abe3062f943e87e60c5b25")
            .setProjectId("duo-talks")
            .setStorageBucket("duo-talks.firebasestorage.app")
            .setGcmSenderId("601502509760")
            .build()
        if (FirebaseApp.getApps(this).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(this, options)
        }
        window.statusBarColor = android.graphics.Color.rgb(255,255,255)
        window.navigationBarColor = android.graphics.Color.rgb(255,255,255)
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        handleNativeIntent(intent)
        setContent { DuoTalkNativeApp(pendingIncomingCallId, pendingOpenPeerId, pendingOpenGroupId, pendingRedialPeerId, pendingOpenCalls, pendingReplyPeerId, pendingReplyGroupId, pendingReplyText) {
            pendingIncomingCallId = null; pendingOpenPeerId = null; pendingOpenGroupId = null; pendingRedialPeerId = null; pendingOpenCalls = false; pendingReplyPeerId = null; pendingReplyGroupId = null; pendingReplyText = null
        } }
    }
    override fun onStart() {
        super.onStart()
        updatePresence(true)
    }

    override fun onStop() {
        updatePresence(false)
        super.onStop()
    }

    private fun updatePresence(online: Boolean) {
        val id = getSharedPreferences("duotalk_native_session", 0).getString("userId", "").orEmpty()
        if (id.isBlank() || FirebaseAuth.getInstance().currentUser == null) return
        runCatching {
            FirebaseFirestore.getInstance().collection("users").document(id).set(
                mapOf("online" to online, "lastSeenAt" to System.currentTimeMillis()),
                com.google.firebase.firestore.SetOptions.merge()
            )
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNativeIntent(intent)
    }
    private fun handleNativeIntent(intent: android.content.Intent?) {
        when (intent?.action) {
            "com.alamin7ah.duotalk.PUSH_ANSWER" -> pendingIncomingCallId = intent.getStringExtra("callId")
            "com.alamin7ah.duotalk.PUSH_OPEN_MESSAGE" -> {
                pendingOpenPeerId = intent.getStringExtra("senderUid")
                pendingOpenGroupId = intent.getStringExtra("groupId")?.takeIf { it.isNotBlank() }
            }
            "com.alamin7ah.duotalk.PUSH_OPEN_CALLS" -> pendingOpenCalls = true
            "com.alamin7ah.duotalk.PUSH_REDIAL" -> pendingRedialPeerId = intent.getStringExtra("peerUid")
            "com.alamin7ah.duotalk.PUSH_REPLY" -> {
                pendingReplyPeerId = intent.getStringExtra("peerUid")
                pendingReplyGroupId = intent.getStringExtra("groupId")?.takeIf { it.isNotBlank() }
                pendingReplyText = intent.getStringExtra("duotalk_reply_text")
            }
        }
    }
}

@Composable
private fun DuoTalkNativeApp(incomingCallId: String?, openPeerId: String?, openGroupId: String?, redialPeerId: String?, openCalls: Boolean, replyPeerId: String?, replyGroupId: String?, replyText: String?, onIncomingHandled: () -> Unit) {
    val auth = remember { FirebaseAuth.getInstance() }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("duotalk_native_session", 0) }
    var signedIn by remember { mutableStateOf(auth.currentUser != null && !prefs.getString("userId", "").isNullOrBlank()) }
    var sessionLoading by remember { mutableStateOf(auth.currentUser != null && prefs.getString("userId", "").isNullOrBlank()) }
    var displayName by remember { mutableStateOf(prefs.getString("displayName", "").orEmpty()) }
    var userId by remember { mutableStateOf(prefs.getString("userId", "").orEmpty()) }
    var dark by remember { mutableStateOf(prefs.getBoolean("darkMode", false)) }
    val view = LocalView.current
    SideEffect {
        val window = (view.context as Activity).window
        window.statusBarColor = if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        window.navigationBarColor = if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        window.decorView.systemUiVisibility = if (dark) 0 else android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
    LaunchedEffect(auth.currentUser?.uid) {
        val uid = auth.currentUser?.uid
        if (uid != null) {
            sessionLoading = true
            try {
                val profile = FirebaseFirestore.getInstance().collection("users").whereEqualTo("uid", uid).limit(1).get().await().documents.firstOrNull()
                if (profile != null) {
                    displayName = profile.getString("name").orEmpty()
                    userId = profile.getString("userId") ?: profile.id
                    prefs.edit().putString("displayName", displayName).putString("userId", userId).apply()
                    // Register the current installation token after every authenticated session restore/login.
                    // onNewToken alone is insufficient when the token was issued before the user signed in.
                    runCatching {
                        val token = FirebaseMessaging.getInstance().token.await()
                        profile.reference.collection("private").document("push").set(
                            mapOf(
                                "fcmTokens" to FieldValue.arrayUnion(token),
                                "updatedAt" to System.currentTimeMillis()
                            ),
                            com.google.firebase.firestore.SetOptions.merge()
                        ).await()
                    }
                    signedIn = true
                } else {
                    prefs.edit().remove("userId").remove("displayName").apply()
                    userId = ""
                    displayName = ""
                    signedIn = false
                    auth.signOut()
                }
            } catch (_: Exception) {
                val cachedId = prefs.getString("userId", "").orEmpty()
                if (cachedId.isNotBlank()) {
                    userId = cachedId
                    displayName = prefs.getString("displayName", "").orEmpty()
                    signedIn = true
                } else signedIn = false
            }
            sessionLoading = false
        } else {
            signedIn = false
            sessionLoading = false
            userId = ""
            displayName = ""
            prefs.edit().remove("userId").remove("displayName").apply()
        }
    }
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(primary = DuoGreen, background = Color.Black, surface = Color.Black)
                      else lightColorScheme(primary = DuoBlue, background = Color(0xFFF7F9FC), surface = Color.White)
    ) {
        Surface(Modifier.fillMaxSize()) {
            if (sessionLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (signedIn && userId.isNotBlank()) {
                NativeHome(
                    name = displayName.ifBlank { auth.currentUser?.displayName ?: "Duo Talk" },
                    userId = userId,
                    dark = dark,
                    incomingCallId = incomingCallId,
                    openPeerId = openPeerId,
                    openGroupId = openGroupId,
                    redialPeerId = redialPeerId,
                    openCalls = openCalls,
                    replyPeerId = replyPeerId,
                    replyGroupId = replyGroupId,
                    replyText = replyText,
                    onIncomingHandled = onIncomingHandled,
                    onTheme = { dark = !dark; prefs.edit().putBoolean("darkMode", dark).apply() },
                    onLogout = {
                        FirebaseFirestore.getInstance().collection("users").document(userId).set(
                            mapOf("online" to false, "lastSeenAt" to System.currentTimeMillis()),
                            com.google.firebase.firestore.SetOptions.merge()
                        )
                        prefs.edit().remove("userId").remove("displayName").apply()
                        auth.signOut()
                        signedIn = false
                        displayName = ""
                        userId = ""
                    }
                )
            } else {
                NativeLogin(onSignedIn = { name, id ->
                    displayName = name
                    userId = id
                    prefs.edit().putString("displayName", name).putString("userId", id).apply()
                    signedIn = true
                    FirebaseFirestore.getInstance().collection("users").document(id).set(
                        mapOf("online" to true, "lastSeenAt" to System.currentTimeMillis()),
                        com.google.firebase.firestore.SetOptions.merge()
                    )
                })
            }
        }
    }
}

@Composable
private fun NativeLogin(onSignedIn: (String, String) -> Unit) {
    var signup by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var newUserId by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient() }
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFFF7F9FC)).padding(horizontal = 26.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(Modifier.height(30.dp))
        Image(painterResource(R.drawable.duotalk_logo), contentDescription = "Duo Talk", modifier = Modifier.size(82.dp))
        Spacer(Modifier.height(18.dp))
        Text("Duo Talk", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFF101828))
        Text(if (signup) "Create your Duo Talk account" else "Stay connected, always.", color = Color(0xFF667085))
        Spacer(Modifier.height(28.dp))
        if (signup) {
            OutlinedTextField(name, { name = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Display name") }, singleLine = true)
            Spacer(Modifier.height(9.dp))
            OutlinedTextField(email, { email = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true)
            Spacer(Modifier.height(9.dp))
            OutlinedTextField(phone, { phone = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Phone number") }, singleLine = true)
            Spacer(Modifier.height(9.dp))
            OutlinedTextField(newUserId, { newUserId = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Choose username") }, singleLine = true)
        } else {
            OutlinedTextField(identifier, { identifier = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Username, email or phone") }, singleLine = true)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(password, { password = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        if (!signup) {
            TextButton(onClick = {
                if (identifier.isBlank()) { error = "Enter your username or email first."; return@TextButton }
                loading = true
                scope.launch {
                    try {
                        val raw = identifier.trim()
                        val profile = if (raw.contains("@")) null else if (raw.matches(Regex("[+0-9() .-]{7,24}"))) {
                            db.collection("users").whereEqualTo("phone", raw).limit(1).get().await().documents.firstOrNull()
                        } else db.collection("users").document(raw).get().await().takeIf { it.exists() }
                        val resetEmail = if (raw.contains("@")) raw else profile?.getString("email")
                        if (resetEmail.isNullOrBlank()) error = "Could not find an email for this account."
                        else { auth.sendPasswordResetEmail(resetEmail).await(); error = "Password reset link sent to " + resetEmail }
                    } catch (e: Exception) { error = e.localizedMessage ?: "Could not send reset email." }
                    finally { loading = false }
                }
            }, enabled = !loading) { Text("Forgot password?") }
        }
        if (error.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                if (!signup) {
                    if (identifier.isBlank() || password.length < 6) { error = "Enter your username/email/phone and password."; return@Button }
                    loading = true
                    error = ""
                    scope.launch {
                        try {
                            val payload = JSONObject().put("identifier", identifier.trim()).put("password", password)
                            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                            val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/auth/login").post(body).build()
                            val response = withContext(Dispatchers.IO) { client.newCall(request).execute().use { it.code to it.body?.string().orEmpty() } }
                            val json = JSONObject(response.second)
                            if (response.first !in 200..299 || !json.has("customToken")) error = json.optString("error", "Wrong User ID or Password")
                            else {
                                auth.signInWithCustomToken(json.getString("customToken")).await()
                                val uid = auth.currentUser?.uid.orEmpty()
                                val profile = db.collection("users").whereEqualTo("uid", uid).limit(1).get().await().documents.firstOrNull()
                                if (profile == null) { auth.signOut(); error = "Account profile not found." }
                                else onSignedIn(profile.getString("name").orEmpty(), profile.getString("userId") ?: profile.id)
                            }
                        } catch (e: Exception) { error = e.localizedMessage ?: "Login failed. Please try again." }
                        finally { loading = false }
                    }
                } else {
                    val cleanId = newUserId.trim()
                    if (name.trim().length < 2 || !email.trim().contains("@") || phone.trim().length < 7 || !cleanId.matches(Regex("[A-Za-z0-9._-]{3,40}")) || password.length < 6) {
                        error = "Check your name, email, phone, username and password (6+ characters)."
                        return@Button
                    }
                    loading = true
                    error = ""
                    scope.launch {
                        try {
                            val availabilityBody = JSONObject().put("userId", cleanId).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                            val availabilityRequest = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/auth/availability").post(availabilityBody).build()
                            val availabilityResponse = withContext(Dispatchers.IO) { client.newCall(availabilityRequest).execute().use { it.code to it.body?.string().orEmpty() } }
                            val availability = JSONObject(availabilityResponse.second)
                            if (availabilityResponse.first !in 200..299 || !availability.optBoolean("usernameAvailable", false)) {
                                error = availability.optString("error", "That username is already taken.")
                            } else {
                                val credential = auth.createUserWithEmailAndPassword(email.trim().lowercase(), password).await()
                                val now = System.currentTimeMillis()
                                db.collection("users").document(cleanId).set(mapOf(
                                    "uid" to credential.user!!.uid, "userId" to cleanId, "name" to name.trim(),
                                    "email" to email.trim().lowercase(), "phone" to phone.trim(), "photoURL" to "",
                                    "bio" to "Hello! I'm using Duo Talk", "gender" to "Male", "dob" to "Jan 1, 2000",
                                    "location" to "Bangladesh", "following" to emptyList<String>(), "online" to true,
                                    "lastSeenAt" to now, "createdAt" to now
                                )).await()
                                val idToken = credential.user!!.getIdToken(true).await().token
                                val claimBody = JSONObject().put("userId", cleanId).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                                val claimRequest = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/auth/claim")
                                    .header("Authorization", "Bearer " + idToken).post(claimBody).build()
                                val claimResponse = withContext(Dispatchers.IO) { client.newCall(claimRequest).execute().use { it.code to it.body?.string().orEmpty() } }
                                val claim = JSONObject(claimResponse.second)
                                if (claimResponse.first !in 200..299 || !claim.has("customToken")) error = claim.optString("error", "Could not finish account setup.")
                                else {
                                    auth.signInWithCustomToken(claim.getString("customToken")).await()
                                    onSignedIn(name.trim(), cleanId)
                                }
                            }
                        } catch (e: Exception) { error = e.localizedMessage ?: "Registration failed." }
                        finally { loading = false }
                    }
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            if (loading) CircularProgressIndicator(Modifier.size(21.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(if (signup) "Create account" else "Continue", fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { signup = !signup; error = "" }) {
            Text(if (signup) "Already have an account? Sign in" else "Create a new account")
        }
        Spacer(Modifier.height(18.dp))
        Text("Your Duo Talk account and Firebase data stay connected.", color = Color(0xFF667085), fontSize = 12.sp)
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun NativeHome(name: String, userId: String, dark: Boolean, incomingCallId: String?, openPeerId: String?, openGroupId: String?, redialPeerId: String?, openCalls: Boolean, replyPeerId: String?, replyGroupId: String?, replyText: String?, onIncomingHandled: () -> Unit, onTheme: () -> Unit, onLogout: () -> Unit) {
    NativeMainHome(name, userId, dark, incomingCallId, openPeerId, openGroupId, redialPeerId, openCalls, replyPeerId, replyGroupId, replyText, onIncomingHandled, onTheme, onLogout)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopAppBarCompat(title: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit) {
    TopAppBar(title = title, actions = actions)
}
