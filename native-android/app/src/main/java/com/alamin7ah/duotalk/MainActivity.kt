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
        if (intent?.action == "com.alamin7ah.duotalk.PUSH_ANSWER") pendingIncomingCallId = intent.getStringExtra("callId")
        setContent { DuoTalkNativeApp(pendingIncomingCallId) { pendingIncomingCallId = null } }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == "com.alamin7ah.duotalk.PUSH_ANSWER") pendingIncomingCallId = intent.getStringExtra("callId")
    }
}

@Composable
private fun DuoTalkNativeApp(incomingCallId: String?, onIncomingHandled: () -> Unit) {
    val auth = remember { FirebaseAuth.getInstance() }
    var signedIn by remember { mutableStateOf(auth.currentUser != null) }
    var sessionLoading by remember { mutableStateOf(auth.currentUser != null) }
    var displayName by remember { mutableStateOf("") }
    var userId by remember { mutableStateOf("") }
    var dark by remember { mutableStateOf(false) }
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
                if (profile != null) { displayName = profile.getString("name").orEmpty(); userId = profile.getString("userId") ?: profile.id; signedIn = true }
                else { auth.signOut(); signedIn = false }
            } catch (_: Exception) { auth.signOut(); signedIn = false }
            sessionLoading = false
        } else { signedIn = false; sessionLoading = false }
    }
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(primary = DuoGreen, background = Color.Black, surface = Color.Black)
                      else lightColorScheme(primary = DuoBlue, background = Color(0xFFF7F9FC), surface = Color.White)
    ) {
        Surface(Modifier.fillMaxSize()) {
            if (sessionLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (signedIn) {
                NativeHome(
                    name = displayName.ifBlank { auth.currentUser?.displayName ?: "Duo Talk" },
                    userId = userId,
                    dark = dark,
                    incomingCallId = incomingCallId,
                    onIncomingHandled = onIncomingHandled,
                    onTheme = { dark = !dark },
                    onLogout = { auth.signOut(); signedIn = false; displayName = ""; userId = "" }
                )
            } else {
                NativeLogin(onSignedIn = { name, id -> displayName = name; userId = id; signedIn = true })
            }
        }
    }
}

@Composable
private fun NativeLogin(onSignedIn: (String, String) -> Unit) {
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient() }
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFFF7F9FC)).padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(76.dp).background(DuoBlue, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Chat, null, tint = Color.White, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Duo Talk", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFF101828))
        Text("Stay connected, always.", color = Color(0xFF667085))
        Spacer(Modifier.height(34.dp))
        OutlinedTextField(identifier, { identifier = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("User ID or Email") }, singleLine = true)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(password, { password = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (identifier.isBlank() || password.length < 6) { error = "Enter your User ID/email and password."; return@Button }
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
                            val snap = db.collection("users").whereEqualTo("uid", uid).limit(1).get().await()
                            val profile = snap.documents.firstOrNull()
                            if (profile == null) { auth.signOut(); error = "Account profile not found." }
                            else onSignedIn(profile.getString("name").orEmpty(), profile.getString("userId") ?: profile.id)
                        }
                    } catch (e: Exception) { error = e.localizedMessage ?: "Login failed. Please try again." }
                    finally { loading = false }
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            if (loading) CircularProgressIndicator(Modifier.size(21.dp), color = Color.White, strokeWidth = 2.dp)
            else Text("Continue", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(14.dp))
        Text("Your existing Duo Talk account and Firebase data are used.", color = Color(0xFF667085), fontSize = 12.sp)
    }
}

@Composable
private fun NativeHome(name: String, userId: String, dark: Boolean, incomingCallId: String?, onIncomingHandled: () -> Unit, onTheme: () -> Unit, onLogout: () -> Unit) {
    NativeMainHome(name, userId, dark, incomingCallId, onIncomingHandled, onTheme, onLogout)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopAppBarCompat(title: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit) {
    TopAppBar(title = title, actions = actions)
}
