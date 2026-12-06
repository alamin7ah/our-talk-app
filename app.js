const firebaseConfig = {
  apiKey: "AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwO8t4",
  authDomain: "duo-talks.firebaseapp.com",
  projectId: "duo-talks",
  storageBucket: "duo-talks.firebasestorage.app",
  messagingSenderId: "601502509760",
  appId: "1:601502509760:web:abe3062f943e87e60c5b25",
  measurementId: "G-BBLVMT32KF"
};

let auth = null;
let db = null;
let firebaseReady = false;

try {
  if (typeof firebase !== "undefined" && firebaseConfig.apiKey && !firebaseConfig.apiKey.startsWith("YOUR_")) {
    if (!firebase.apps || !firebase.apps.length) {
      firebase.initializeApp(firebaseConfig);
    }
    auth = firebase.auth();
    db = firebase.firestore();
    firebaseReady = true;
  }
} catch (err) {
  console.warn("Firebase init error:", err);
}

const memoryStorage = new Map();

function safeGetStorage(key) {
  try {
    if (typeof localStorage !== "undefined" && localStorage) {
      return localStorage.getItem(key);
    }
  } catch {
    // ignore
  }
  return memoryStorage.has(key) ? memoryStorage.get(key) : null;
}

function safeSetStorage(key, value) {
  memoryStorage.set(key, String(value));
  try {
    if (typeof localStorage !== "undefined" && localStorage) {
      localStorage.setItem(key, String(value));
    }
  } catch {
    // ignore
  }
}

const STORAGE_KEYS = {
  theme: "duotalk_theme_mode_v2",
  localMessages: "duotalk_auth_msgs_v3"
};

function sanitizeId(raw) {
  return (raw || "")
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_]/g, "_")
    .replace(/^_+|_+$/g, "");
}

function isValidEmail(val) {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(val || "").trim());
}

const state = {
  loggedIn: false,
  authUid: "",
  myUserId: "",
  myName: "",
  myEmail: "",
  darkMode: safeGetStorage(STORAGE_KEYS.theme) === "dark",
  isSignupMode: false,
  authBusy: false,
  activePeerId: "prity_02",
  activePeerName: "Prity",
  sortByOnline: false,
  usersMap: new Map(),
  messagesByRoom: new Map(),
  unsubscribeUsers: null,
  unsubscribeMessages: null,
  mediaRecorder: null,
  audioChunks: [],
  isRecording: false,
  peer: null,
  peerOpen: false,
  activeCall: null,
  localStream: null,
  callTimerId: null,
  callSeconds: 0,
  micMuted: false
};

const $ = (id) => document.getElementById(id);

function showToast(msg) {
  const el = $("toastBanner");
  if (!el) return;
  el.textContent = msg;
  el.classList.remove("hidden");
  clearTimeout(showToast._t);
  showToast._t = setTimeout(() => el.classList.add("hidden"), 2800);
}

function applyThemeMode(isDark) {
  state.darkMode = Boolean(isDark);
  safeSetStorage(STORAGE_KEYS.theme, state.darkMode ? "dark" : "light");
  if (typeof document !== "undefined" && document.body) {
    document.body.classList.toggle("dark-mode", state.darkMode);
  }
  if ($("meThemeBtn")) {
    $("meThemeBtn").textContent = state.darkMode ? "☀️" : "🌙";
  }
  if ($("themeModeLabel")) {
    $("themeModeLabel").textContent = state.darkMode ? "Dark Mode" : "Light Mode";
  }
}

function toggleThemeMode() {
  applyThemeMode(!state.darkMode);
  showToast(state.darkMode ? "Dark Mode enabled" : "Light Mode enabled");
}

function nowTimeLabel() {
  return new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

function getRoomId(uidA, uidB) {
  return [sanitizeId(uidA), sanitizeId(uidB)].sort().join("__");
}

function loadLocalMessages() {
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.localMessages) || "{}");
    Object.entries(raw).forEach(([roomId, list]) => {
      if (Array.isArray(list)) {
        state.messagesByRoom.set(roomId, list);
      }
    });
  } catch {
    // ignore
  }
}

function saveLocalMessages(roomId, list) {
  state.messagesByRoom.set(roomId, list);
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.localMessages) || "{}");
    raw[roomId] = list.slice(-100);
    safeSetStorage(STORAGE_KEYS.localMessages, JSON.stringify(raw));
  } catch {
    // ignore
  }
}

async function restoreUserChatsFromFirestore(userId) {
  if (!firebaseReady || !db || !userId) return;
  try {
    const [sentSnap, recvSnap] = await Promise.all([
      db.collection("messages").where("senderId", "==", userId).limit(120).get(),
      db.collection("messages").where("receiverId", "==", userId).limit(120).get()
    ]);

    const grouped = new Map();
    const ingest = (doc) => {
      const m = doc.data();
      if (!m || !m.roomId) return;
      if (!grouped.has(m.roomId)) grouped.set(m.roomId, []);
      grouped.get(m.roomId).push(m);
    };

    sentSnap.forEach(ingest);
    recvSnap.forEach(ingest);

    grouped.forEach((items, roomId) => {
      items.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
      const existing = state.messagesByRoom.get(roomId) || [];
      const merged = existing.length >= items.length ? existing : items;
      saveLocalMessages(roomId, merged);
    });
  } catch (err) {
    console.warn("Chat restore warning:", err);
  }
}

/* Back Button / Gesture Handling (Prevents instant app exit) */
function isAnyOverlayOpen() {
  if (!state.loggedIn) return true;
  const overlayIds = ["chatSettingsScreen", "chatScreen", "searchScreen", "meScreen"];
  return overlayIds.some((id) => {
    const el = $(id);
    return el && !el.classList.contains("hidden");
  });
}

function closeTopOverlay() {
  if (!state.loggedIn) {
    if ($("authScreen")) $("authScreen").classList.remove("hidden");
    return true;
  }
  const order = ["chatSettingsScreen", "chatScreen", "searchScreen", "meScreen"];
  for (const id of order) {
    const el = $(id);
    if (el && !el.classList.contains("hidden")) {
      el.classList.add("hidden");
      return true;
    }
  }
  if ($("plusPopover") && !$("plusPopover").classList.contains("hidden")) {
    $("plusPopover").classList.add("hidden");
    return true;
  }
  return false;
}

function setupBackNavigationGuard() {
  if (typeof window === "undefined" || !window.history) return;
  try {
    window.history.pushState({ duoGuard: true }, "");
  } catch {
    // ignore
  }

  window.addEventListener("popstate", () => {
    if (isAnyOverlayOpen()) {
      closeTopOverlay();
      try {
        window.history.pushState({ duoGuard: true }, "");
      } catch {
        // ignore
      }
    } else {
      try {
        window.history.pushState({ duoGuard: true }, "");
      } catch {
        // ignore
      }
      showToast("অ্যাপের ভেতরে আছেন—বাইরে যেতে হোম বাটন ব্যবহার করুন");
    }
  });
}

/* Auth UI & Resilient Verification */
function setAuthMode(signup) {
  state.isSignupMode = Boolean(signup);
  if ($("authTitle")) {
    $("authTitle").textContent = state.isSignupMode ? "Create Duo talk Account" : "Duo talk Login";
  }
  if ($("authSubtitle")) {
    $("authSubtitle").innerHTML = state.isSignupMode
      ? "Choose a unique <strong>User ID</strong>, <strong>Email</strong>, and <strong>Password</strong> (at least 6 characters)."
      : "Sign in with your registered <strong>User ID or Email</strong> and <strong>Password</strong> to restore your chats and files.";
  }
  if ($("signupFieldsGroup")) {
    $("signupFieldsGroup").classList.toggle("hidden", !state.isSignupMode);
  }
  if ($("authIdentifierLabel")) {
    $("authIdentifierLabel").textContent = state.isSignupMode ? "Unique User ID" : "User ID or Email";
  }
  if ($("authIdentifierInput")) {
    $("authIdentifierInput").placeholder = state.isSignupMode
      ? "e.g. alamin_01"
      : "e.g. alamin_01 or alamin@example.com";
  }
  if ($("authSubmitBtn")) {
    $("authSubmitBtn").textContent = state.isSignupMode ? "Create Account" : "Login";
  }
  if ($("toggleAuthModeBtn")) {
    $("toggleAuthModeBtn").textContent = state.isSignupMode
      ? "Already have an account? Login"
      : "Don't have an account? Create New Account";
  }
}

function openAuthScreen(signup = false) {
  setAuthMode(signup);
  if ($("authIdentifierInput")) $("authIdentifierInput").value = "";
  if ($("authPasswordInput")) $("authPasswordInput").value = "";
  if ($("authNameInput")) $("authNameInput").value = "";
  if ($("authEmailSignupInput")) $("authEmailSignupInput").value = "";
  if ($("authScreen")) $("authScreen").classList.remove("hidden");
}

function setAuthLoading(busy) {
  state.authBusy = busy;
  if ($("authSubmitBtn")) {
    $("authSubmitBtn").disabled = busy;
    $("authSubmitBtn").textContent = busy
      ? "Please wait..."
      : state.isSignupMode
      ? "Create Account"
      : "Login";
  }
}

async function resolveEmailFromIdentifier(identifier) {
  const trimmed = String(identifier || "").trim();
  if (isValidEmail(trimmed)) {
    return trimmed.toLowerCase();
  }
  const cleanId = sanitizeId(trimmed);
  if (!cleanId || !db) return "";

  const doc = await db.collection("users").doc(cleanId).get();
  if (!doc.exists) return "";
  const data = doc.data() || {};
  return String(data.email || "").trim().toLowerCase();
}

async function handleAuthSubmit() {
  if (state.authBusy) return;

  if (!firebaseReady || !auth || !db) {
    showToast("Firebase Auth/Firestore ready নয়—কনফিগ ও সার্ভিস চেক করুন");
    return;
  }

  const identifierRaw = ($("authIdentifierInput") ? $("authIdentifierInput").value : "").trim();
  const password = $("authPasswordInput") ? $("authPasswordInput").value : "";

  if (!password || password.length < 6) {
    showToast("Password কমপক্ষে ৬ অক্ষরের হতে হবে");
    return;
  }

  setAuthLoading(true);
  try {
    if (state.isSignupMode) {
      const displayName = ($("authNameInput") ? $("authNameInput").value : "").trim();
      const email = ($("authEmailSignupInput") ? $("authEmailSignupInput").value : "").trim().toLowerCase();
      const userId = sanitizeId(identifierRaw);

      if (!displayName || displayName.length < 2) {
        showToast("আপনার Display Name লিখুন");
        return;
      }
      if (!userId || userId.length < 3) {
        showToast("User ID কমপক্ষে ৩ অক্ষরের হতে হবে (যেমন: alamin_01)");
        return;
      }
      if (!isValidEmail(email)) {
        showToast("সঠিক Email Address লিখুন");
        return;
      }

      let existingUserDoc = null;
      try {
        existingUserDoc = await db.collection("users").doc(userId).get();
      } catch {
        existingUserDoc = null;
      }

      if (existingUserDoc && existingUserDoc.exists) {
        showToast(`@${userId} ইতিমধ্যে নেওয়া হয়েছে—অন্য User ID দিন`);
        return;
      }

      const cred = await auth.createUserWithEmailAndPassword(email, password);
      const uid = cred.user.uid;

      const userProfile = {
        uid,
        userId,
        name: displayName,
        email,
        peerId: "kotha_peer_" + userId,
        online: true,
        createdAt: Date.now(),
        updatedAt: Date.now()
      };

      try {
        await db.collection("users").doc(userId).set(userProfile);
      } catch (fsErr) {
        console.warn("Firestore user doc save skipped:", fsErr);
      }

      await applyAuthenticatedSession(userProfile);
      showToast(`Account created! Logged in as @${userId}`);
    } else {
      if (!identifierRaw) {
        showToast("User ID বা Email লিখুন");
        return;
      }

      let resolvedEmail = "";
      try {
        resolvedEmail = await resolveEmailFromIdentifier(identifierRaw);
      } catch {
        resolvedEmail = isValidEmail(identifierRaw) ? identifierRaw.toLowerCase() : "";
      }

      if (!resolvedEmail) {
        showToast("এই User ID বা Email-এ কোনো অ্যাকাউন্ট পাওয়া যায়নি");
        return;
      }

      const cred = await auth.signInWithEmailAndPassword(resolvedEmail, password);
      const uid = cred.user.uid;
      const fallbackId = sanitizeId(identifierRaw.split("@")[0] || "user_" + uid.slice(0, 6));

      let updatedProfile = {
        uid,
        userId: fallbackId,
        name: fallbackId,
        email: resolvedEmail,
        peerId: "kotha_peer_" + fallbackId,
        online: true,
        updatedAt: Date.now()
      };

      try {
        let matchedDoc = null;
        const byUidSnap = await db.collection("users").where("uid", "==", uid).limit(1).get();
        if (!byUidSnap.empty) {
          matchedDoc = byUidSnap.docs[0];
        } else {
          const byEmailSnap = await db.collection("users").where("email", "==", resolvedEmail).limit(1).get();
          if (!byEmailSnap.empty) {
            matchedDoc = byEmailSnap.docs[0];
          }
        }

        if (matchedDoc) {
          const data = matchedDoc.data() || {};
          const userId = sanitizeId(data.userId || matchedDoc.id) || fallbackId;
          updatedProfile = {
            ...data,
            uid,
            userId,
            name: data.name || userId,
            email: resolvedEmail,
            peerId: "kotha_peer_" + userId,
            online: true,
            updatedAt: Date.now()
          };
          await db.collection("users").doc(userId).set(updatedProfile, { merge: true });
        } else {
          await db.collection("users").doc(fallbackId).set(updatedProfile, { merge: true });
        }
      } catch (fsErr) {
        console.warn("Firestore profile sync skipped:", fsErr);
      }

      await applyAuthenticatedSession(updatedProfile);
      showToast(`Welcome back, ${updatedProfile.name} (@${updatedProfile.userId})`);
    }
  } catch (err) {
    const code = (err && err.code) || "";
    if (code === "auth/wrong-password" || code === "auth/invalid-credential") {
      showToast("ভুল Password দিয়েছেন—আবার চেষ্টা করুন");
    } else if (code === "auth/email-already-in-use") {
      showToast("এই Email দিয়ে আগে থেকেই অ্যাকাউন্ট আছে—Login করুন বা অন্য Email দিন");
    } else if (code === "auth/invalid-email") {
      showToast("Email ফরম্যাট সঠিক নয়");
    } else if (code === "auth/weak-password") {
      showToast("Password আরও শক্তিশালী করুন (কমপক্ষে ৬ অক্ষর)");
    } else {
      showToast((code ? code + ": " : "") + (err && err.message ? err.message : "Authentication ব্যর্থ হয়েছে"));
    }
  } finally {
    setAuthLoading(false);
  }
}

async function applyAuthenticatedSession(profile) {
  state.loggedIn = true;
  state.authUid = profile.uid || "";
  state.myUserId = sanitizeId(profile.userId);
  state.myName = profile.name || state.myUserId;
  state.myEmail = profile.email || "";

  state.usersMap.set(state.myUserId, {
    ...profile,
    userId: state.myUserId,
    online: true
  });

  if ($("authScreen")) $("authScreen").classList.add("hidden");
  updateProfileUI();
  await restoreUserChatsFromFirestore(state.myUserId);
  listenToUsers();
  initPeerConnection();
  renderThreadsList();
  renderContactsList();
}

async function handleLogout() {
  try {
    if (firebaseReady && db && state.myUserId) {
      await db.collection("users").doc(state.myUserId).set({ online: false, updatedAt: Date.now() }, { merge: true });
    }
    if (firebaseReady && auth) {
      await auth.signOut();
    }
  } catch {
    // ignore
  }

  if (state.unsubscribeUsers) {
    state.unsubscribeUsers();
    state.unsubscribeUsers = null;
  }
  if (state.unsubscribeMessages) {
    state.unsubscribeMessages();
    state.unsubscribeMessages = null;
  }
  if (state.peer) {
    try {
      state.peer.destroy();
    } catch {
      // ignore
    }
    state.peer = null;
    state.peerOpen = false;
  }

  state.loggedIn = false;
  state.authUid = "";
  state.myUserId = "";
  state.myName = "";
  state.myEmail = "";
  state.usersMap.clear();

  if ($("meScreen")) $("meScreen").classList.add("hidden");
  if ($("chatScreen")) $("chatScreen").classList.add("hidden");
  if ($("searchScreen")) $("searchScreen").classList.add("hidden");
  if ($("chatSettingsScreen")) $("chatSettingsScreen").classList.add("hidden");

  updateProfileUI();
  openAuthScreen(false);
  showToast("Logged out");
}

window.duoHandleAuth = handleAuthSubmit;
window.duoToggleAuthMode = () => setAuthMode(!state.isSignupMode);

function updateProfileUI() {
  if (!state.loggedIn) {
    if ($("myUserIdLabel")) $("myUserIdLabel").textContent = "Not logged in";
    if ($("meDisplayName")) $("meDisplayName").textContent = "Guest";
    if ($("meDisplayUserId")) $("meDisplayUserId").textContent = "User ID: not signed in";
    if ($("headerMyAvatar")) $("headerMyAvatar").textContent = "?";
    if ($("meBigAvatar")) $("meBigAvatar").textContent = "?";
    if ($("mePeerStatus")) $("mePeerStatus").textContent = "Login required";
    return;
  }

  if ($("myUserIdLabel")) $("myUserIdLabel").textContent = state.myUserId;
  if ($("meDisplayName")) $("meDisplayName").textContent = state.myName;
  if ($("meDisplayUserId")) $("meDisplayUserId").textContent = `User ID: ${state.myUserId}`;
  if ($("headerMyAvatar")) $("headerMyAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  if ($("meBigAvatar")) $("meBigAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  if ($("mePeerStatus")) $("mePeerStatus").textContent = "Authenticated • Live Sync ✔";
}

function listenToUsers() {
  if (!state.loggedIn || !firebaseReady || !db) return;
  if (state.unsubscribeUsers) {
    state.unsubscribeUsers();
  }

  state.unsubscribeUsers = db.collection("users").onSnapshot(
    (snap) => {
      snap.forEach((doc) => {
        const data = doc.data();
        const uid = sanitizeId((data && data.userId) || doc.id);
        if (uid) {
          state.usersMap.set(uid, {
            ...data,
            userId: uid
          });
        }
      });
      renderThreadsList();
      renderContactsList();
    },
    (err) => console.warn("Users listener warning:", err)
  );
}

function getOtherUsers() {
  const arr = Array.from(state.usersMap.values()).filter((u) => u.userId !== state.myUserId);
  if (state.sortByOnline) {
    arr.sort((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));
  }
  return arr;
}

function renderThreadsList() {
  const box = $("homeThreadList");
  if (!box) return;
  const users = getOtherUsers();
  if ($("chatsBadge")) $("chatsBadge").textContent = String(users.length);
  box.innerHTML = "";

  if (!users.length) {
    box.innerHTML = `<div class="section-banner"><p>No other registered User ID yet. Share your ID: <strong>@${state.myUserId}</strong> or search a User ID.</p></div>`;
    return;
  }

  users.forEach((u) => {
    const roomId = getRoomId(state.myUserId, u.userId);
    const msgs = state.messagesByRoom.get(roomId) || [];
    const last = msgs[msgs.length - 1];
    const preview = last
      ? last.audioData
        ? "🎤 Voice message"
        : last.text || "Tap to chat"
      : `User ID: @${u.userId}`;

    const row = document.createElement("div");
    row.className = "list-row";
    row.innerHTML = `
      <div class="row-pic-box">
        <div class="row-pic ${u.online ? "green-ring" : ""}">${(u.name || u.userId).slice(0, 2).toUpperCase()}</div>
        ${u.online ? '<i class="row-status-dot"></i>' : ""}
      </div>
      <div class="row-info">
        <div class="row-name">${u.name || u.userId} <small class="muted-sub">@${u.userId}</small></div>
        <div class="row-sub">${preview}</div>
      </div>
      <div class="row-right">
        <span class="row-time-txt">${last ? last.time : ""}</span>
        <button type="button" class="row-call-ico" title="Call">📞</button>
      </div>
    `;
    row.querySelector(".row-call-ico").addEventListener("click", (e) => {
      e.stopPropagation();
      startLiveCall(u.userId, u.name || u.userId);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, u.name || u.userId));
    box.appendChild(row);
  });
}

function renderContactsList() {
  const box = $("contactListBox");
  if (!box) return;
  const users = getOtherUsers();
  box.innerHTML = "";

  users.forEach((u) => {
    const row = document.createElement("div");
    row.className = "list-row";
    row.innerHTML = `
      <div class="row-pic-box">
        <div class="row-pic ${u.online ? "green-ring" : ""}">${(u.name || u.userId).slice(0, 2).toUpperCase()}</div>
        ${u.online ? '<i class="row-status-dot"></i>' : ""}
      </div>
      <div class="row-info">
        <div class="row-name">${u.name || u.userId}</div>
        <div class="row-sub">@${u.userId} • ${u.online ? "Online" : "Offline"}</div>
      </div>
      <button type="button" class="row-call-ico" title="Call">📞</button>
    `;
    row.querySelector(".row-call-ico").addEventListener("click", (e) => {
      e.stopPropagation();
      startLiveCall(u.userId, u.name || u.userId);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, u.name || u.userId));
    box.appendChild(row);
  });
}

async function searchUserIdQuery(rawQuery) {
  const q = sanitizeId(rawQuery);
  const box = $("searchResultsBox");
  if (!box) return;
  box.innerHTML = "";

  const matches = Array.from(state.usersMap.values()).filter(
    (u) =>
      u.userId !== state.myUserId &&
      (!q || u.userId.includes(q) || (u.name || "").toLowerCase().includes(rawQuery.trim().toLowerCase()))
  );

  if (q && firebaseReady && db) {
    try {
      const doc = await db.collection("users").doc(q).get();
      if (doc.exists && q !== state.myUserId && !matches.some((m) => m.userId === q)) {
        const d = doc.data();
        state.usersMap.set(q, { ...d, userId: q });
        matches.unshift({ ...d, userId: q });
      }
    } catch {
      // ignore
    }
  }

  if (!matches.length) {
    box.innerHTML = `<div class="section-banner"><p>${q ? `No registered user found for @${q}` : "Type a registered User ID to search"}</p></div>`;
    return;
  }

  matches.forEach((u) => {
    const row = document.createElement("div");
    row.className = "list-row";
    row.innerHTML = `
      <div class="row-pic-box"><div class="row-pic">${(u.name || u.userId).slice(0, 2).toUpperCase()}</div></div>
      <div class="row-info">
        <div class="row-name">${u.name || u.userId}</div>
        <div class="row-sub">@${u.userId} • Tap to message</div>
      </div>
    `;
    row.addEventListener("click", () => {
      $("searchScreen").classList.add("hidden");
      openChatWithUser(u.userId, u.name || u.userId);
    });
    box.appendChild(row);
  });
}

function openChatWithUser(peerId, peerName) {
  if (!state.loggedIn) {
    openAuthScreen(false);
    return;
  }

  state.activePeerId = sanitizeId(peerId);
  state.activePeerName = peerName || state.activePeerId;
  const known = state.usersMap.get(state.activePeerId);
  if (known && known.name) state.activePeerName = known.name;

  if ($("activeChatName")) $("activeChatName").textContent = state.activePeerName;
  if ($("activeChatSub")) {
    $("activeChatSub").textContent = `@${state.activePeerId} • ${known && known.online ? "Online" : "Offline"}`;
  }
  if ($("callHubTargetLabel")) $("callHubTargetLabel").textContent = `${state.activePeerName} (@${state.activePeerId})`;
  if ($("chatScreen")) $("chatScreen").classList.remove("hidden");

  const roomId = getRoomId(state.myUserId, state.activePeerId);
  renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || []);

  if (state.unsubscribeMessages) {
    state.unsubscribeMessages();
    state.unsubscribeMessages = null;
  }

  if (firebaseReady && db) {
    state.unsubscribeMessages = db
      .collection("messages")
      .where("roomId", "==", roomId)
      .limit(100)
      .onSnapshot(
        (snap) => {
          const list = [];
          snap.forEach((doc) => list.push(doc.data()));
          list.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
          if (list.length) {
            saveLocalMessages(roomId, list);
          }
          if (getRoomId(state.myUserId, state.activePeerId) === roomId) {
            renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || list);
          }
          renderThreadsList();
        },
        (err) => {
          console.warn("Messages listener warning:", err);
          showToast("মেসেজ সিঙ্ক এরর—Firestore Rules চেক করুন");
        }
      );
  }
}

function renderRoomMessages(roomId, list) {
  const area = $("chatMessagesArea");
  if (!area) return;
  area.innerHTML = "";

  if (!list.length) {
    const hint = document.createElement("div");
    hint.className = "date-chip";
    hint.textContent = `Room: @${state.myUserId} ↔ @${state.activePeerId}`;
    area.appendChild(hint);
    return;
  }

  list.forEach((m) => {
    const dir = m.senderId === state.myUserId ? "out" : "in";
    const row = document.createElement("div");
    row.className = `msg-row ${dir}`;

    if (dir === "in") {
      const av = document.createElement("div");
      av.className = "msg-tiny-av";
      av.textContent = (m.senderName || m.senderId || "U").slice(0, 1).toUpperCase();
      row.appendChild(av);
    }

    const bubble = document.createElement("div");
    bubble.className = "msg-bubble";
    if (m.audioData) {
      bubble.innerHTML = `
        <div>🎤 Voice Note</div>
        <audio controls src="${m.audioData}" style="max-width:190px;height:30px;margin-top:4px;"></audio>
        <span class="msg-stamp">${m.time || ""}</span>
      `;
    } else {
      bubble.innerHTML = `${m.text || ""}<span class="msg-stamp">${m.time || ""}</span>`;
    }
    row.appendChild(bubble);
    area.appendChild(row);
  });

  area.scrollTop = area.scrollHeight;
}

async function pushMessageToRoom({ text = "", audioData = "" }) {
  if (!state.loggedIn) {
    openAuthScreen(false);
    return;
  }

  const roomId = getRoomId(state.myUserId, state.activePeerId);
  const payload = {
    roomId,
    senderId: state.myUserId,
    senderName: state.myName,
    receiverId: state.activePeerId,
    text,
    audioData,
    time: nowTimeLabel(),
    createdAt: Date.now()
  };

  const current = [...(state.messagesByRoom.get(roomId) || []), payload];
  saveLocalMessages(roomId, current);
  renderRoomMessages(roomId, current);
  renderThreadsList();

  if (firebaseReady && db) {
    try {
      await db.collection("messages").add(payload);
    } catch (e) {
      console.warn("Firestore send error:", e);
      showToast("Saved locally—Firestore Rules চেক করুন");
    }
  }
}

function updateComposerMode() {
  const hasText = $("chatTextInput").value.trim().length > 0;
  $("sendTextBtn").classList.toggle("hidden", !hasText);
  $("voiceRecordBtn").classList.toggle("hidden", hasText);
}

async function sendTextMessage() {
  const input = $("chatTextInput");
  const text = input.value.trim();
  if (!text) return;
  input.value = "";
  updateComposerMode();
  await pushMessageToRoom({ text });
}

async function toggleVoiceRecording() {
  if (!state.loggedIn) {
    openAuthScreen(false);
    return;
  }
  const btn = $("voiceRecordBtn");
  if (!state.isRecording) {
    if (typeof navigator === "undefined" || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      showToast("Microphone unavailable");
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.audioChunks = [];
      state.mediaRecorder = new MediaRecorder(stream);
      state.mediaRecorder.ondataavailable = (e) => state.audioChunks.push(e.data);
      state.mediaRecorder.onstop = () => {
        const blob = new Blob(state.audioChunks, { type: "audio/webm" });
        const reader = new FileReader();
        reader.onloadend = async () => {
          if (typeof reader.result === "string") {
            await pushMessageToRoom({ audioData: reader.result });
          }
        };
        reader.readAsDataURL(blob);
        stream.getTracks().forEach((tr) => tr.stop());
      };
      state.mediaRecorder.start();
      state.isRecording = true;
      btn.classList.add("recording");
      btn.textContent = "⏹";
      showToast("Recording voice... tap again to send");
    } catch {
      showToast("Microphone permission denied");
    }
  } else {
    state.mediaRecorder.stop();
    state.isRecording = false;
    btn.classList.remove("recording");
    btn.textContent = "🎤";
  }
}

function initPeerConnection() {
  if (!state.loggedIn || !state.myUserId || typeof Peer === "undefined") return;
  if (state.peer) {
    try {
      state.peer.destroy();
    } catch {
      // ignore
    }
  }

  state.peerOpen = false;
  const myPeerId = "kotha_peer_" + state.myUserId;
  state.peer = new Peer(myPeerId, {
    config: {
      iceServers: [
        { urls: "stun:stun.l.google.com:19302" },
        { urls: "stun:stun1.l.google.com:19302" }
      ]
    }
  });

  state.peer.on("open", () => {
    state.peerOpen = true;
    console.log("Peer connected as:", myPeerId);
  });

  state.peer.on("disconnected", () => {
    state.peerOpen = false;
    if (state.peer && !state.peer.destroyed) {
      try {
        state.peer.reconnect();
      } catch {
        // ignore
      }
    }
  });

  state.peer.on("error", (err) => {
    console.warn("Peer error:", err);
    if (err && err.type === "peer-unavailable") {
      showToast("অন্য ইউজার এখন কল রিসিভ করার মতো অনলাইনে নেই");
    } else {
      showToast("Call server connection issue—আবার চেষ্টা করুন");
    }
  });

  state.peer.on("call", async (incomingCall) => {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.localStream = stream;
      incomingCall.answer(stream);
      attachCallHandlers(incomingCall, incomingCall.peer.replace("kotha_peer_", ""));
      showToast("Incoming live call connected");
    } catch {
      showToast("Could not access mic for incoming call");
    }
  });
}

function attachCallHandlers(callObj, peerUserId) {
  state.activeCall = callObj;
  setCallButtonsActive(true);
  openCallModalUI(peerUserId, "Connected");

  callObj.on("stream", (remoteStream) => {
    const audioEl = $("remoteAudio");
    if (audioEl) {
      audioEl.srcObject = remoteStream;
      audioEl.play().catch(() => {});
    }
  });

  callObj.on("close", () => finishCallCleanup());
  callObj.on("error", () => finishCallCleanup());
}

async function startLiveCall(peerId, peerName) {
  if (!state.loggedIn) {
    openAuthScreen(false);
    return;
  }
  const cleanPeer = sanitizeId(peerId);
  if (!cleanPeer) return;
  state.activePeerId = cleanPeer;
  state.activePeerName = peerName || cleanPeer;

  if (typeof navigator === "undefined" || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
    showToast("Microphone not supported");
    return;
  }

  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.localStream = stream;
    openCallModalUI(state.activePeerName, "Calling...");
    setCallButtonsActive(true);

    if (!state.peer || state.peer.destroyed) {
      initPeerConnection();
    }

    const placeCall = () => {
      if (!state.peer) return;
      const callObj = state.peer.call("kotha_peer_" + cleanPeer, stream);
      if (callObj) {
        attachCallHandlers(callObj, state.activePeerName);
      } else {
        showToast("Call connect করা যায়নি—আবার চেষ্টা করুন");
      }
    };

    if (state.peerOpen) {
      placeCall();
    } else if (state.peer) {
      state.peer.once("open", placeCall);
      setTimeout(() => {
        if (!state.activeCall && state.localStream) {
          placeCall();
        }
      }, 1500);
    }
  } catch {
    showToast("Microphone permission needed to call");
  }
}

function openCallModalUI(labelName, statusText) {
  $("callModal").classList.remove("hidden");
  $("callPeerName").textContent = labelName;
  $("callPeerAvatar").textContent = (labelName || "U").slice(0, 1).toUpperCase();
  $("callModeLabel").textContent = `Audio Call • ${statusText}`;
  state.callSeconds = 0;
  $("callTimerLabel").textContent = "00:00";
  clearInterval(state.callTimerId);
  state.callTimerId = setInterval(() => {
    state.callSeconds += 1;
    const mm = String(Math.floor(state.callSeconds / 60)).padStart(2, "0");
    const ss = String(state.callSeconds % 60).padStart(2, "0");
    $("callTimerLabel").textContent = `${mm}:${ss}`;
  }, 1000);
}

function setCallButtonsActive(active) {
  if ($("chatHangupCallBtn")) $("chatHangupCallBtn").disabled = !active;
  if ($("hubHangupBtn")) $("hubHangupBtn").disabled = !active;
}

function finishCallCleanup() {
  clearInterval(state.callTimerId);
  if (state.activeCall) {
    try {
      state.activeCall.close();
    } catch {
      // ignore
    }
    state.activeCall = null;
  }
  if (state.localStream) {
    state.localStream.getTracks().forEach((tr) => tr.stop());
    state.localStream = null;
  }
  setCallButtonsActive(false);
  if ($("callModal")) $("callModal").classList.add("hidden");
}

function bindUIEvents() {
  document.querySelectorAll(".top-tab").forEach((tab) => {
    tab.addEventListener("click", () => {
      document.querySelectorAll(".top-tab").forEach((t) => t.classList.remove("active"));
      tab.classList.add("active");
      document.querySelectorAll(".page-view").forEach((p) => p.classList.remove("active"));
      $(tab.dataset.tab).classList.add("active");
      if ($("plusPopover")) $("plusPopover").classList.add("hidden");
    });
  });

  if ($("storyAddBtn")) {
    $("storyAddBtn").addEventListener("click", () => showToast(`Your User ID: @${state.myUserId || "guest"}`));
  }
  document.querySelectorAll(".open-chat-item").forEach((el) => {
    el.addEventListener("click", () => openChatWithUser(el.dataset.user, el.dataset.name));
  });

  if ($("openMeBtn")) $("openMeBtn").addEventListener("click", () => $("meScreen").classList.remove("hidden"));
  if ($("closeMeBtn")) $("closeMeBtn").addEventListener("click", () => $("meScreen").classList.add("hidden"));
  if ($("meThemeBtn")) $("meThemeBtn").addEventListener("click", toggleThemeMode);
  if ($("toggleThemeRowBtn")) $("toggleThemeRowBtn").addEventListener("click", toggleThemeMode);
  if ($("meQrBtn")) $("meQrBtn").addEventListener("click", () => showToast(`My User ID: @${state.myUserId || "guest"}`));
  if ($("openLoginFromMeBtn")) {
    $("openLoginFromMeBtn").addEventListener("click", () => {
      $("meScreen").classList.add("hidden");
      openAuthScreen(false);
    });
  }
  if ($("logoutBtn")) $("logoutBtn").addEventListener("click", handleLogout);
  if ($("cEditMyId")) $("cEditMyId").addEventListener("click", () => openAuthScreen(false));
  document.querySelectorAll("#meScreen [data-toast]").forEach((btn) => {
    btn.addEventListener("click", () => showToast(btn.dataset.toast));
  });

  if ($("plusMenuBtn")) {
    $("plusMenuBtn").addEventListener("click", (e) => {
      e.stopPropagation();
      $("plusPopover").classList.toggle("hidden");
    });
  }
  document.addEventListener("click", () => {
    if ($("plusPopover")) $("plusPopover").classList.add("hidden");
  });
  if ($("popAddFriend")) $("popAddFriend").addEventListener("click", () => $("openSearchBtn").click());
  if ($("popNewGroup")) $("popNewGroup").addEventListener("click", () => openAuthScreen(false));
  if ($("popScanQr")) $("popScanQr").addEventListener("click", () => showToast(`ID: @${state.myUserId || "guest"}`));
  if ($("popMore")) $("popMore").addEventListener("click", () => $("meScreen").classList.remove("hidden"));

  if ($("openSearchBtn")) {
    $("openSearchBtn").addEventListener("click", () => {
      if (!state.loggedIn) return openAuthScreen(false);
      $("searchScreen").classList.remove("hidden");
      $("globalSearchInput").value = "";
      searchUserIdQuery("");
      $("globalSearchInput").focus();
    });
  }
  if ($("closeSearchBtn")) $("closeSearchBtn").addEventListener("click", () => $("searchScreen").classList.add("hidden"));
  if ($("globalSearchInput")) {
    $("globalSearchInput").addEventListener("input", (e) => searchUserIdQuery(e.target.value));
  }

  if ($("backFromChatBtn")) $("backFromChatBtn").addEventListener("click", () => $("chatScreen").classList.add("hidden"));
  if ($("chatTextInput")) {
    $("chatTextInput").addEventListener("input", updateComposerMode);
    $("chatTextInput").addEventListener("keydown", (e) => {
      if (e.key === "Enter") sendTextMessage();
    });
  }
  if ($("sendTextBtn")) $("sendTextBtn").addEventListener("click", sendTextMessage);
  if ($("voiceRecordBtn")) $("voiceRecordBtn").addEventListener("click", toggleVoiceRecording);
  if ($("photoAttachBtn")) {
    $("photoAttachBtn").addEventListener("click", () => pushMessageToRoom({ text: "📷 [Photo attached]" }));
  }
  if ($("moreAttachBtn")) $("moreAttachBtn").addEventListener("click", () => showToast(`Chatting with @${state.activePeerId}`));
  if ($("emojiToggleBtn")) {
    $("emojiToggleBtn").addEventListener("click", () => {
      $("chatTextInput").value += " 😊";
      updateComposerMode();
    });
  }
  document.querySelectorAll(".q-emoji").forEach((btn) => {
    btn.addEventListener("click", () => pushMessageToRoom({ text: btn.dataset.emoji }));
  });

  if ($("chatAudioCallBtn")) {
    $("chatAudioCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  }
  if ($("chatHangupCallBtn")) $("chatHangupCallBtn").addEventListener("click", finishCallCleanup);
  if ($("hubAudioCallBtn")) {
    $("hubAudioCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  }
  if ($("hubHangupBtn")) $("hubHangupBtn").addEventListener("click", finishCallCleanup);
  if ($("endCallBtn")) $("endCallBtn").addEventListener("click", finishCallCleanup);
  if ($("muteMicBtn")) {
    $("muteMicBtn").addEventListener("click", () => {
      state.micMuted = !state.micMuted;
      if (state.localStream) {
        state.localStream.getAudioTracks().forEach((t) => {
          t.enabled = !state.micMuted;
        });
      }
      $("muteMicBtn").textContent = state.micMuted ? "🔇 Muted" : "🎙 Mic On";
    });
  }

  if ($("openChatSettingsBtn")) {
    $("openChatSettingsBtn").addEventListener("click", () => {
      $("settingsAvatar").textContent = state.activePeerName.slice(0, 1).toUpperCase();
      $("settingsPeerName").textContent = state.activePeerName;
      $("settingsPeerPhone").textContent = `User ID: ${state.activePeerId}`;
      $("chatSettingsScreen").classList.remove("hidden");
    });
  }
  if ($("backFromSettingsBtn")) {
    $("backFromSettingsBtn").addEventListener("click", () => $("chatSettingsScreen").classList.add("hidden"));
  }
  if ($("addMemberBtn")) {
    $("addMemberBtn").addEventListener("click", () => {
      $("chatSettingsScreen").classList.add("hidden");
      $("openSearchBtn").click();
    });
  }
  if ($("csSearchBtn")) {
    $("csSearchBtn").addEventListener("click", () => {
      $("chatSettingsScreen").classList.add("hidden");
      $("openSearchBtn").click();
    });
  }
  if ($("csMediaBtn")) $("csMediaBtn").addEventListener("click", () => showToast("Media gallery opened"));
  document.querySelectorAll(".m-short").forEach((b) => {
    b.addEventListener("click", () => showToast(`${b.dataset.type} section opened`));
  });
  if ($("wallpaperBtn")) $("wallpaperBtn").addEventListener("click", () => showToast("Chat wallpaper updated"));
  if ($("viewEncDetails")) {
    $("viewEncDetails").addEventListener("click", (e) => {
      e.stopPropagation();
      showToast("Room synced via Firebase & WebRTC");
    });
  }
  if ($("callPrivacyBtn")) $("callPrivacyBtn").addEventListener("click", () => showToast("Call Privacy settings opened"));
  if ($("clearHistoryBtn")) {
    $("clearHistoryBtn").addEventListener("click", () => {
      const roomId = getRoomId(state.myUserId, state.activePeerId);
      saveLocalMessages(roomId, []);
      renderRoomMessages(roomId, []);
      showToast("Local chat view cleared");
    });
  }

  if ($("sortStatusBtn")) {
    $("sortStatusBtn").addEventListener("click", () => {
      state.sortByOnline = !state.sortByOnline;
      renderContactsList();
      showToast(state.sortByOnline ? "Sorted by online status" : "Default contact order");
    });
  }
  if ($("cNewContact")) $("cNewContact").addEventListener("click", () => $("openSearchBtn").click());
  if ($("cCallHistory")) $("cCallHistory").addEventListener("click", () => $("tabCalls").click());
}

function initApp() {
  if (typeof document === "undefined") return;
  applyThemeMode(state.darkMode);
  loadLocalMessages();
  bindUIEvents();
  setupBackNavigationGuard();
  updateProfileUI();
  openAuthScreen(false);

  if (firebaseReady && auth && db) {
    auth.onAuthStateChanged(async (user) => {
      if (!user) {
        state.loggedIn = false;
        updateProfileUI();
        openAuthScreen(false);
        return;
      }

      const fallbackId = sanitizeId((user.email || "").split("@")[0] || "user_" + user.uid.slice(0, 6));
      let profile = {
        uid: user.uid,
        userId: fallbackId,
        name: fallbackId,
        email: (user.email || "").toLowerCase(),
        peerId: "kotha_peer_" + fallbackId,
        online: true
      };

      try {
        const byUid = await db.collection("users").where("uid", "==", user.uid).limit(1).get();
        if (!byUid.empty) {
          const d = byUid.docs[0].data();
          profile = { ...profile, ...d, userId: sanitizeId(d.userId || byUid.docs[0].id) || fallbackId };
        } else if (user.email) {
          const byEmail = await db.collection("users").where("email", "==", user.email.toLowerCase()).limit(1).get();
          if (!byEmail.empty) {
            const d = byEmail.docs[0].data();
            profile = { ...profile, ...d, userId: sanitizeId(d.userId || byEmail.docs[0].id) || fallbackId };
          }
        }
      } catch {
        // use fallback profile if Firestore read is still propagating
      }

      await applyAuthenticatedSession(profile);
    });
  }
}

if (typeof document !== "undefined") {
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initApp);
  } else {
    initApp();
  }
                         }
