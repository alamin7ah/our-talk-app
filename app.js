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
  theme: "duotalk_theme_mode_v3",
  localMessages: "duotalk_auth_msgs_v3",
  prefs: "duotalk_user_prefs_v1"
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

const defaultPrefs = {
  bio: "Hello! I'm using Duo Talk 😊",
  gender: "Male",
  dob: "Jan 1, 2000",
  location: "Bangladesh",
  photoData: "",
  showOnline: true,
  allowCalls: true,
  readReceipts: true,
  msgAlerts: true,
  callAlerts: true,
  soundEffects: true,
  darkMode: false,
  accentTheme: "sky-blue",
  postsCount: 12,
  friendsCount: 48,
  followersCount: 156
};

const state = {
  loggedIn: false,
  authUid: "",
  myUserId: "",
  myName: "Alamin Ahmed",
  myEmail: "",
  prefs: { ...defaultPrefs },
  authBusy: false,
  activePeerId: "prity_02",
  activePeerName: "Prity",
  sortByOnline: false,
  usersMap: new Map(),
  messagesByRoom: new Map(),
  notifications: [
    { id: "n1", title: "Welcome to Duo Talk", sub: "Share your User ID so friends can chat & call you.", time: "Now", read: false }
  ],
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

function loadPrefs() {
  try {
    const saved = JSON.parse(safeGetStorage(STORAGE_KEYS.prefs) || "{}");
    state.prefs = { ...defaultPrefs, ...saved };
  } catch {
    state.prefs = { ...defaultPrefs };
  }
  if (safeGetStorage(STORAGE_KEYS.theme) === "dark") {
    state.prefs.darkMode = true;
  }
}

function savePrefsLocal() {
  safeSetStorage(STORAGE_KEYS.prefs, JSON.stringify(state.prefs));
  safeSetStorage(STORAGE_KEYS.theme, state.prefs.darkMode ? "dark" : "light");
}

function applyThemeMode(isDark) {
  state.prefs.darkMode = Boolean(isDark);
  savePrefsLocal();
  if (typeof document !== "undefined" && document.body) {
    document.body.classList.toggle("dark-mode", state.prefs.darkMode);
  }
  if ($("optDarkMode")) $("optDarkMode").checked = state.prefs.darkMode;
  if ($("appearanceSubLabel")) {
    $("appearanceSubLabel").textContent = state.prefs.darkMode ? "Dark Mode active" : "Change app theme";
  }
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

function pushNotification(title, sub) {
  state.notifications.unshift({
    id: String(Date.now()),
    title,
    sub,
    time: nowTimeLabel(),
    read: false
  });
  renderNotificationsList();
}

function renderNotificationsList() {
  const box = $("notificationsListBox");
  if (!box) return;
  box.innerHTML = "";
  if (!state.notifications.length) {
    box.innerHTML = `<div class="toggle-row"><div><strong>No notifications</strong><small>All caught up</small></div></div>`;
    return;
  }
  state.notifications.forEach((n) => {
    const row = document.createElement("div");
    row.className = "toggle-row";
    row.innerHTML = `
      <div>
        <strong>${n.title} ${n.read ? "" : "•"}</strong>
        <small>${n.sub} • ${n.time}</small>
      </div>
    `;
    box.appendChild(row);
  });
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

/* Gallery Image Compressor (Data URL for fast Firestore & offline save) */
function handleGalleryFileSelect(file) {
  if (!file) return;
  const reader = new FileReader();
  reader.onload = (ev) => {
    const img = new Image();
    img.onload = () => {
      const maxSize = 360;
      let { width, height } = img;
      if (width > height && width > maxSize) {
        height = Math.round((height * maxSize) / width);
        width = maxSize;
      } else if (height >= width && height > maxSize) {
        width = Math.round((width * maxSize) / height);
        height = maxSize;
      }
      const canvas = document.createElement("canvas");
      canvas.width = width;
      canvas.height = height;
      const ctx = canvas.getContext("2d");
      ctx.drawImage(img, 0, 0, width, height);
      const dataUrl = canvas.toDataURL("image/jpeg", 0.78);
      state.prefs.photoData = dataUrl;
      savePrefsLocal();
      renderAvatarInto( $("editProfileAvatarPreview"), dataUrl, state.myName );
      renderAvatarInto( $("meBigAvatar"), dataUrl, state.myName );
      showToast("Photo selected from gallery—tap Save Changes to save everywhere");
    };
    img.src = ev.target.result;
  };
  reader.readAsDataURL(file);
}

function renderAvatarInto(el, photoData, fallbackName) {
  if (!el) return;
  const letter = (fallbackName || "U").slice(0, 1).toUpperCase();
  if (photoData) {
    el.innerHTML = `<img src="${photoData}" alt="${fallbackName || "Avatar"}" />`;
  } else {
    el.textContent = letter;
  }
}

/* Sub-page Navigation & Save All Together */
const subPageTitles = {
  editProfilePage: "Edit Profile",
  privacyPage: "Privacy & Security",
  notificationsPage: "Notifications",
  appearancePage: "Appearance",
  helpPage: "Help & Support",
  aboutPage: "About Duo Talk",
  premiumPage: "Upgrade to Premium"
};

function openSubPage(pageId) {
  if (!subPageTitles[pageId]) return;
  $("subPageTitle").textContent = subPageTitles[pageId];
  document.querySelectorAll(".subpage-panel").forEach((p) => p.classList.add("hidden"));
  const target = $("page_" + pageId);
  if (target) target.classList.remove("hidden");

  if (pageId === "editProfilePage") {
    syncEditProfileInputs();
  } else if (pageId === "privacyPage") {
    $("optShowOnline").checked = Boolean(state.prefs.showOnline);
    $("optAllowCalls").checked = Boolean(state.prefs.allowCalls);
    $("optReadReceipts").checked = Boolean(state.prefs.readReceipts);
  } else if (pageId === "notificationsPage") {
    $("optMsgAlerts").checked = Boolean(state.prefs.msgAlerts);
    $("optCallAlerts").checked = Boolean(state.prefs.callAlerts);
    $("optSoundEffects").checked = Boolean(state.prefs.soundEffects);
  } else if (pageId === "appearancePage") {
    $("optDarkMode").checked = Boolean(state.prefs.darkMode);
    $("optAccentTheme").value = state.prefs.accentTheme || "sky-blue";
  } else if (pageId === "helpPage") {
    $("helpMyUserId").textContent = `@${state.myUserId || "guest"}`;
  }

  $("subPageScreen").classList.remove("hidden");
}

function syncEditProfileInputs() {
  const nameVal = state.myName || "Alamin Ahmed";
  const bioVal = state.prefs.bio || "";
  if ($("epDisplayName")) $("epDisplayName").value = nameVal;
  if ($("epUserId")) $("epUserId").value = `@${state.myUserId || "alamin_7ah"}`;
  if ($("epBio")) $("epBio").value = bioVal;
  if ($("epGender")) $("epGender").value = state.prefs.gender || "Male";
  if ($("epDob")) $("epDob").value = state.prefs.dob || "Jan 1, 2000";
  if ($("epLocation")) $("epLocation").value = state.prefs.location || "Bangladesh";
  if ($("epNameCount")) $("epNameCount").textContent = `${nameVal.length}/50`;
  if ($("epBioCount")) $("epBioCount").textContent = `${bioVal.length}/150`;
  renderAvatarInto($("editProfileAvatarPreview"), state.prefs.photoData, nameVal);
}

async function saveAllChangesUnified() {
  if ($("epDisplayName")) {
    const nextName = $("epDisplayName").value.trim();
    if (nextName.length >= 2) {
      state.myName = nextName;
    }
  }
  if ($("epBio")) state.prefs.bio = $("epBio").value.trim();
  if ($("epGender")) state.prefs.gender = $("epGender").value;
  if ($("epDob")) state.prefs.dob = $("epDob").value.trim();
  if ($("epLocation")) state.prefs.location = $("epLocation").value.trim();

  if ($("optShowOnline")) state.prefs.showOnline = $("optShowOnline").checked;
  if ($("optAllowCalls")) state.prefs.allowCalls = $("optAllowCalls").checked;
  if ($("optReadReceipts")) state.prefs.readReceipts = $("optReadReceipts").checked;
  if ($("optMsgAlerts")) state.prefs.msgAlerts = $("optMsgAlerts").checked;
  if ($("optCallAlerts")) state.prefs.callAlerts = $("optCallAlerts").checked;
  if ($("optSoundEffects")) state.prefs.soundEffects = $("optSoundEffects").checked;
  if ($("optDarkMode")) state.prefs.darkMode = $("optDarkMode").checked;
  if ($("optAccentTheme")) state.prefs.accentTheme = $("optAccentTheme").value;

  applyThemeMode(state.prefs.darkMode);
  savePrefsLocal();

  if (state.myUserId) {
    state.usersMap.set(state.myUserId, {
      ...(state.usersMap.get(state.myUserId) || {}),
      userId: state.myUserId,
      name: state.myName,
      photoData: state.prefs.photoData || "",
      bio: state.prefs.bio || "",
      gender: state.prefs.gender || "Male",
      dob: state.prefs.dob || "",
      location: state.prefs.location || "",
      online: Boolean(state.prefs.showOnline),
      prefs: { ...state.prefs },
      updatedAt: Date.now()
    });
  }

  if (firebaseReady && db && state.myUserId) {
    try {
      await db.collection("users").doc(state.myUserId).set(
        {
          name: state.myName,
          photoData: state.prefs.photoData || "",
          bio: state.prefs.bio || "",
          gender: state.prefs.gender || "Male",
          dob: state.prefs.dob || "",
          location: state.prefs.location || "",
          online: Boolean(state.prefs.showOnline),
          prefs: { ...state.prefs },
          updatedAt: Date.now()
        },
        { merge: true }
      );
    } catch (err) {
      console.warn("Firestore saveAll warning:", err);
    }
  }

  updateProfileUI();
  renderThreadsList();
  renderContactsList();
  renderStoriesRow();
  $("subPageScreen").classList.add("hidden");
  showToast("All profile & setting changes saved!");
}

/* Auth */
function showLoginCard() {
  $("loginCard").classList.remove("hidden");
  $("switchToSignupBtn").classList.remove("hidden");
  $("signupCard").classList.add("hidden");
  $("authScreen").classList.remove("hidden");
}

function showSignupCard() {
  $("loginCard").classList.add("hidden");
  $("switchToSignupBtn").classList.add("hidden");
  $("signupCard").classList.remove("hidden");
  $("authScreen").classList.remove("hidden");
}

async function resolveEmailFromIdentifier(identifier) {
  const trimmed = String(identifier || "").trim();
  if (isValidEmail(trimmed)) return trimmed.toLowerCase();
  const cleanId = sanitizeId(trimmed);
  if (!cleanId || !db) return "";
  const doc = await db.collection("users").doc(cleanId).get();
  if (!doc.exists) return "";
  const data = doc.data() || {};
  return String(data.email || "").trim().toLowerCase();
}

async function handleLoginSubmit() {
  if (state.authBusy || !firebaseReady || !auth || !db) return;
  const identifierRaw = ($("loginIdentifierInput").value || "").trim();
  const password = $("loginPasswordInput").value || "";
  if (!identifierRaw || password.length < 6) {
    showToast("Enter User ID/Email and Password (min 6 chars)");
    return;
  }

  state.authBusy = true;
  $("loginSubmitBtn").disabled = true;
  $("loginSubmitBtn").textContent = "Please wait...";

  try {
    let resolvedEmail = "";
    try {
      resolvedEmail = await resolveEmailFromIdentifier(identifierRaw);
    } catch {
      resolvedEmail = isValidEmail(identifierRaw) ? identifierRaw.toLowerCase() : "";
    }
    if (!resolvedEmail) {
      showToast("No account found for this User ID or Email");
      return;
    }

    const cred = await auth.signInWithEmailAndPassword(resolvedEmail, password);
    const uid = cred.user.uid;
    const fallbackId = sanitizeId(identifierRaw.split("@")[0] || "user_" + uid.slice(0, 6));

    let profile = {
      uid,
      userId: fallbackId,
      name: fallbackId,
      email: resolvedEmail,
      online: true
    };

    try {
      const byUid = await db.collection("users").where("uid", "==", uid).limit(1).get();
      if (!byUid.empty) {
        const d = byUid.docs[0].data() || {};
        const uidDoc = sanitizeId(d.userId || byUid.docs[0].id) || fallbackId;
        profile = { ...d, uid, userId: uidDoc, name: d.name || uidDoc, email: resolvedEmail, online: true };
        await db.collection("users").doc(uidDoc).set(profile, { merge: true });
      } else {
        await db.collection("users").doc(fallbackId).set(profile, { merge: true });
      }
    } catch {
      // ignore
    }

    await applyAuthenticatedSession(profile);
    showToast(`Welcome back, ${profile.name}`);
  } catch (err) {
    showToast((err && err.message) || "Login failed");
  } finally {
    state.authBusy = false;
    $("loginSubmitBtn").disabled = false;
    $("loginSubmitBtn").textContent = "Login";
  }
}

async function handleSignupSubmit() {
  if (state.authBusy || !firebaseReady || !auth || !db) return;
  const displayName = ($("signupNameInput").value || "").trim();
  const email = ($("signupEmailInput").value || "").trim().toLowerCase();
  const userId = sanitizeId($("signupUserIdInput").value || "");
  const password = $("signupPasswordInput").value || "";

  if (displayName.length < 2) return showToast("Enter your Display Name");
  if (!isValidEmail(email)) return showToast("Enter a valid Email Address");
  if (userId.length < 3) return showToast("User ID must be at least 3 chars");
  if (password.length < 6) return showToast("Password must be at least 6 chars");

  state.authBusy = true;
  $("signupSubmitBtn").disabled = true;

  try {
    const existing = await db.collection("users").doc(userId).get();
    if (existing.exists) {
      showToast(`@${userId} is already taken`);
      return;
    }

    const cred = await auth.createUserWithEmailAndPassword(email, password);
    const profile = {
      uid: cred.user.uid,
      userId,
      name: displayName,
      email,
      peerId: "kotha_peer_" + userId,
      photoData: state.prefs.photoData || "",
      bio: state.prefs.bio || "",
      online: true,
      createdAt: Date.now(),
      updatedAt: Date.now()
    };

    await db.collection("users").doc(userId).set(profile);
    await applyAuthenticatedSession(profile);
    showToast(`Account created as @${userId}`);
  } catch (err) {
    showToast((err && err.message) || "Signup failed");
  } finally {
    state.authBusy = false;
    $("signupSubmitBtn").disabled = false;
  }
}

async function applyAuthenticatedSession(profile) {
  state.loggedIn = true;
  state.authUid = profile.uid || "";
  state.myUserId = sanitizeId(profile.userId);
  state.myName = profile.name || state.myUserId;
  state.myEmail = profile.email || "";

  if (profile.photoData) {
    state.prefs.photoData = profile.photoData;
  }
  if (typeof profile.bio === "string" && profile.bio) {
    state.prefs.bio = profile.bio;
  }
  if (profile.prefs && typeof profile.prefs === "object") {
    state.prefs = { ...state.prefs, ...profile.prefs };
    applyThemeMode(state.prefs.darkMode);
  }
  savePrefsLocal();

  state.usersMap.set(state.myUserId, {
    ...profile,
    userId: state.myUserId,
    name: state.myName,
    photoData: state.prefs.photoData || "",
    online: true
  });

  $("authScreen").classList.add("hidden");
  updateProfileUI();
  await restoreUserChatsFromFirestore(state.myUserId);
  listenToUsers();
  initPeerConnection();
  renderStoriesRow();
  renderThreadsList();
  renderContactsList();
  renderNotificationsList();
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
  if (state.unsubscribeUsers) state.unsubscribeUsers();
  if (state.unsubscribeMessages) state.unsubscribeMessages();
  if (state.peer) {
    try { state.peer.destroy(); } catch {}
    state.peer = null;
    state.peerOpen = false;
  }
  state.loggedIn = false;
  $("loginIdentifierInput").value = "";
  $("loginPasswordInput").value = "";
  showLoginCard();
  showToast("Logged out");
}

function updateProfileUI() {
  const idLabel = state.myUserId ? `@${state.myUserId}` : "@guest";
  if ($("myUserIdLabel")) $("myUserIdLabel").textContent = idLabel;
  if ($("groupsMyAccountLabel")) $("groupsMyAccountLabel").textContent = state.myUserId || "guest";
  if ($("meDisplayName")) $("meDisplayName").textContent = state.myName || "Alamin Ahmed";
  if ($("meDisplayUserId")) $("meDisplayUserId").textContent = idLabel;
  if ($("meOnlineStatusText")) $("meOnlineStatusText").textContent = state.prefs.showOnline ? "Online" : "Offline";
  if ($("statPostsCount")) $("statPostsCount").textContent = String(state.prefs.postsCount ?? 12);
  if ($("statFriendsCount")) $("statFriendsCount").textContent = String(state.prefs.friendsCount ?? 48);
  if ($("statFollowersCount")) $("statFollowersCount").textContent = String(state.prefs.followersCount ?? 156);

  renderAvatarInto($("meBigAvatar"), state.prefs.photoData, state.myName);
  renderAvatarInto($("editProfileAvatarPreview"), state.prefs.photoData, state.myName);
}

function listenToUsers() {
  if (!state.loggedIn || !firebaseReady || !db) return;
  if (state.unsubscribeUsers) state.unsubscribeUsers();

  state.unsubscribeUsers = db.collection("users").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const data = doc.data();
      const uid = sanitizeId((data && data.userId) || doc.id);
      if (uid) {
        state.usersMap.set(uid, { ...data, userId: uid });
      }
    });
    renderStoriesRow();
    renderThreadsList();
    renderContactsList();
  });
}

function getOtherUsers() {
  const arr = Array.from(state.usersMap.values()).filter((u) => u.userId !== state.myUserId);
  if (state.sortByOnline) {
    arr.sort((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));
  }
  return arr;
}

function renderStoriesRow() {
  const row = $("storyUsersRow");
  if (!row) return;
  row.innerHTML = "";
  const users = getOtherUsers().slice(0, 5);
  users.forEach((u, idx) => {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "story-item";
    const name = u.name || u.userId;
    const avHtml = u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 1).toUpperCase();
    btn.innerHTML = `
      <div class="story-ring">
        ${avHtml}
        ${idx === 0 ? '<span class="story-badge-num">1</span>' : ""}
      </div>
      <span class="story-label">${name.split(" ")[0]}</span>
    `;
    btn.addEventListener("click", () => openChatWithUser(u.userId, name));
    row.appendChild(btn);
  });
}

function renderThreadsList() {
  const box = $("homeThreadList");
  const emptyBox = $("emptyChatsState");
  if (!box) return;
  const users = getOtherUsers();
  box.innerHTML = "";

  const activeThreads = users.filter((u) => {
    const msgs = state.messagesByRoom.get(getRoomId(state.myUserId, u.userId)) || [];
    return msgs.length > 0;
  });

  if (emptyBox) {
    emptyBox.classList.toggle("hidden", activeThreads.length > 0);
  }

  activeThreads.forEach((u) => {
    const roomId = getRoomId(state.myUserId, u.userId);
    const msgs = state.messagesByRoom.get(roomId) || [];
    const last = msgs[msgs.length - 1];
    const name = u.name || u.userId;
    const row = document.createElement("div");
    row.className = "thread-row";
    row.innerHTML = `
      <div class="thread-av">${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}</div>
      <div class="thread-meta">
        <div class="thread-name">${name}</div>
        <div class="thread-sub">${last.audioData ? "🎤 Voice Note" : last.text || ""}</div>
      </div>
      <small>${last.time || ""}</small>
    `;
    row.addEventListener("click", () => openChatWithUser(u.userId, name));
    box.appendChild(row);
  });
}

function renderContactsList() {
  const box = $("contactListBox");
  if (!box) return;
  const users = getOtherUsers();
  box.innerHTML = "";

  users.forEach((u) => {
    const name = u.name || u.userId;
    const isOnline = Boolean(u.online);
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av-wrap">
        <div class="contact-av ${isOnline ? "is-online" : ""}">
          ${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}
        </div>
        ${isOnline ? '<span class="online-dot-corner"></span>' : ""}
      </div>
      <div class="contact-info">
        <div class="contact-name">${name}</div>
        <div class="contact-sub">@${u.userId} • ${isOnline ? '<span class="live-txt">Online</span>' : "Offline"}</div>
      </div>
      <button type="button" class="call-mini-circle" title="Call">📞</button>
    `;
    row.querySelector(".call-mini-circle").addEventListener("click", (e) => {
      e.stopPropagation();
      startLiveCall(u.userId, name);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, name));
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
    box.innerHTML = `<div class="info-banner-card"><span class="info-badge">i</span><p>${q ? `No user found for @${q}` : "Type a User ID or Name to search"}</p></div>`;
    return;
  }

  matches.forEach((u) => {
    const name = u.name || u.userId;
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av-wrap">
        <div class="contact-av">${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}</div>
      </div>
      <div class="contact-info">
        <div class="contact-name">${name}</div>
        <div class="contact-sub">@${u.userId} • Tap to message</div>
      </div>
    `;
    row.addEventListener("click", () => {
      $("searchScreen").classList.add("hidden");
      openChatWithUser(u.userId, name);
    });
    box.appendChild(row);
  });
}

function openChatWithUser(peerId, peerName) {
  if (!state.loggedIn) return showLoginCard();
  state.activePeerId = sanitizeId(peerId);
  const known = state.usersMap.get(state.activePeerId) || {};
  state.activePeerName = known.name || peerName || state.activePeerId;

  if ($("activeChatName")) $("activeChatName").textContent = state.activePeerName;
  if ($("activeChatSub")) {
    $("activeChatSub").textContent = `@${state.activePeerId} • ${known.online ? "Online" : "Offline"}`;
  }
  renderAvatarInto($("chatPeerAvatar"), known.photoData, state.activePeerName);
  $("chatScreen").classList.remove("hidden");

  const roomId = getRoomId(state.myUserId, state.activePeerId);
  renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || []);

  if (state.unsubscribeMessages) state.unsubscribeMessages();
  if (firebaseReady && db) {
    state.unsubscribeMessages = db
      .collection("messages")
      .where("roomId", "==", roomId)
      .limit(100)
      .onSnapshot((snap) => {
        const list = [];
        snap.forEach((doc) => list.push(doc.data()));
        list.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
        if (list.length) saveLocalMessages(roomId, list);
        if (getRoomId(state.myUserId, state.activePeerId) === roomId) {
          renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || list);
        }
        renderThreadsList();
      });
  }
}

function renderRoomMessages(roomId, list) {
  const area = $("chatMessagesArea");
  if (!area) return;
  area.innerHTML = "";

  const chip = document.createElement("div");
  chip.className = "room-chip";
  chip.textContent = `Room: @${state.myUserId} • @${state.activePeerId}`;
  area.appendChild(chip);

  if (!list.length) {
    area.innerHTML += `
      <div class="chat-empty-hint">
        <div style="font-size:44px;">💬</div>
        <h4>No messages yet</h4>
        <p>Start a conversation with ${state.activePeerName}</p>
      </div>
    `;
    return;
  }

  list.forEach((m) => {
    const dir = m.senderId === state.myUserId ? "out" : "in";
    const row = document.createElement("div");
    row.className = `msg-row ${dir}`;
    const bubble = document.createElement("div");
    bubble.className = "msg-bubble";
    if (m.audioData) {
      bubble.innerHTML = `<div>🎤 Voice Note</div><audio controls src="${m.audioData}" style="max-width:190px;height:30px;margin-top:4px;"></audio><span class="msg-stamp">${m.time || ""}</span>`;
    } else {
      bubble.innerHTML = `${m.text || ""}<span class="msg-stamp">${m.time || ""}</span>`;
    }
    row.appendChild(bubble);
    area.appendChild(row);
  });
  area.scrollTop = area.scrollHeight;
}

async function pushMessageToRoom({ text = "", audioData = "" }) {
  if (!state.loggedIn) return showLoginCard();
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
      console.warn("Firestore message send error:", e);
    }
  }
}

async function sendTextMessage() {
  const input = $("chatTextInput");
  const text = (input.value || "").trim();
  if (!text) return;
  input.value = "";
  await pushMessageToRoom({ text });
}

async function toggleVoiceRecording() {
  if (!state.loggedIn) return showLoginCard();
  const btn = $("voiceRecordBtn");
  if (!state.isRecording) {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.audioChunks = [];
      state.mediaRecorder = new MediaRecorder(stream);
      state.mediaRecorder.ondataavailable = (e) => state.audioChunks.push(e.data);
      state.mediaRecorder.onstop = () => {
        const blob = new Blob(state.audioChunks, { type: "audio/webm" });
        const reader = new FileReader();
        reader.onloadend = async () => {
          if (typeof reader.result === "string") await pushMessageToRoom({ audioData: reader.result });
        };
        reader.readAsDataURL(blob);
        stream.getTracks().forEach((tr) => tr.stop());
      };
      state.mediaRecorder.start();
      state.isRecording = true;
      btn.classList.add("recording");
      btn.textContent = "⏹";
      showToast("Recording voice...");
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

/* PeerJS Audio Calling */
function initPeerConnection() {
  if (!state.loggedIn || !state.myUserId || typeof Peer === "undefined") return;
  if (state.peer) {
    try { state.peer.destroy(); } catch {}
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
  });

  state.peer.on("error", (err) => {
    if (err && err.type === "peer-unavailable") {
      showToast("User is not online to receive calls right now");
    } else {
      showToast("Call connection notice—try again");
    }
  });

  state.peer.on("call", async (incomingCall) => {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.localStream = stream;
      incomingCall.answer(stream);
      const callerId = incomingCall.peer.replace("kotha_peer_", "");
      attachCallHandlers(incomingCall, callerId);
      pushNotification("Incoming Call", `Connected with @${callerId}`);
    } catch {
      showToast("Could not access microphone");
    }
  });
}

function attachCallHandlers(callObj, peerLabel) {
  state.activeCall = callObj;
  openCallModalUI(peerLabel);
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
  if (!state.loggedIn) return showLoginCard();
  const cleanPeer = sanitizeId(peerId);
  if (!cleanPeer) return showToast("Select a user first");
  const known = state.usersMap.get(cleanPeer) || {};
  const label = known.name || peerName || cleanPeer;

  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.localStream = stream;
    openCallModalUI(label, cleanPeer, known.photoData);
    if (!state.peer || state.peer.destroyed) initPeerConnection();

    const placeCall = () => {
      if (!state.peer) return;
      const callObj = state.peer.call("kotha_peer_" + cleanPeer, stream);
      if (callObj) attachCallHandlers(callObj, label);
    };

    if (state.peerOpen) placeCall();
    else if (state.peer) state.peer.once("open", placeCall);
  } catch {
    showToast("Microphone permission required for call");
  }
}

function openCallModalUI(labelName, handleId = "", photoData = "") {
  $("callModal").classList.remove("hidden");
  $("callPeerName").textContent = labelName;
  $("callPeerHandle").textContent = `@${handleId || state.activePeerId}`;
  renderAvatarInto($("callPeerAvatar"), photoData, labelName);
  state.callSeconds = 0;
  $("callTimerLabel").textContent = "00:00:00";
  clearInterval(state.callTimerId);
  state.callTimerId = setInterval(() => {
    state.callSeconds += 1;
    const hh = String(Math.floor(state.callSeconds / 3600)).padStart(2, "0");
    const mm = String(Math.floor((state.callSeconds % 3600) / 60)).padStart(2, "0");
    const ss = String(state.callSeconds % 60).padStart(2, "0");
    $("callTimerLabel").textContent = `${hh}:${mm}:${ss}`;
  }, 1000);
}

function finishCallCleanup() {
  clearInterval(state.callTimerId);
  if (state.activeCall) {
    try { state.activeCall.close(); } catch {}
    state.activeCall = null;
  }
  if (state.localStream) {
    state.localStream.getTracks().forEach((t) => t.stop());
    state.localStream = null;
  }
  $("callModal").classList.add("hidden");
}

function switchMainTab(tabId) {
  document.querySelectorAll(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.tab === tabId));
  document.querySelectorAll(".page-view").forEach((p) => p.classList.toggle("active", p.id === tabId));

  $("mainHeaderActions").classList.toggle("hidden", tabId !== "tabHome");
  $("groupsHeaderActions").classList.toggle("hidden", tabId !== "tabGroups");
  $("settingsHeaderActions").classList.toggle("hidden", tabId !== "tabSettings");
}

function bindEvents() {
  document.querySelectorAll(".nav-item").forEach((btn) => {
    btn.addEventListener("click", () => switchMainTab(btn.dataset.tab));
  });

  $("switchToSignupBtn").addEventListener("click", showSignupCard);
  $("switchToLoginBtn").addEventListener("click", showLoginCard);
  $("loginSubmitBtn").addEventListener("click", handleLoginSubmit);
  $("signupSubmitBtn").addEventListener("click", handleSignupSubmit);
  $("logoutBtn").addEventListener("click", handleLogout);

  $("toggleLoginPassBtn").addEventListener("click", () => {
    const inp = $("loginPasswordInput");
    inp.type = inp.type === "password" ? "text" : "password";
  });
  $("toggleSignupPassBtn").addEventListener("click", () => {
    const inp = $("signupPasswordInput");
    inp.type = inp.type === "password" ? "text" : "password";
  });

  // Sub-page triggers
  document.querySelectorAll("[data-open-page]").forEach((el) => {
    el.addEventListener("click", () => openSubPage(el.dataset.openPage));
  });
  $("openEditProfileFromCard").addEventListener("click", (e) => {
    if (e.target.closest("#meQuickPhotoBtn")) return;
    openSubPage("editProfilePage");
  });
  $("closeSubPageBtn").addEventListener("click", () => $("subPageScreen").classList.add("hidden"));
  $("saveAllProfileBtn").addEventListener("click", saveAllChangesUnified);
  document.querySelectorAll("[data-save-subpage]").forEach((btn) => {
    btn.addEventListener("click", saveAllChangesUnified);
  });

  // Gallery photo selection
  const triggerGallery = () => $("galleryPhotoInput").click();
  $("changePhotoBtn").addEventListener("click", triggerGallery);
  $("editAvatarCamBtn").addEventListener("click", triggerGallery);
  $("meQuickPhotoBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    openSubPage("editProfilePage");
    setTimeout(triggerGallery, 120);
  });
  $("galleryPhotoInput").addEventListener("change", (e) => {
    if (e.target.files && e.target.files[0]) {
      handleGalleryFileSelect(e.target.files[0]);
    }
  });

  $("epDisplayName").addEventListener("input", (e) => {
    $("epNameCount").textContent = `${e.target.value.length}/50`;
  });
  $("epBio").addEventListener("input", (e) => {
    $("epBioCount").textContent = `${e.target.value.length}/150`;
  });

  // Home & Search & Chat
  $("storyAddBtn").addEventListener("click", () => showToast(`Your User ID: @${state.myUserId || "guest"}`));
  $("openSearchBtn").addEventListener("click", () => {
    $("searchScreen").classList.remove("hidden");
    $("globalSearchInput").value = "";
    searchUserIdQuery("");
    $("globalSearchInput").focus();
  });
  $("fabNewChatBtn").addEventListener("click", () => $("openSearchBtn").click());
  $("groupsPlusBtn").addEventListener("click", () => $("openSearchBtn").click());
  $("groupsSearchBtn").addEventListener("click", () => $("openSearchBtn").click());
  $("closeSearchBtn").addEventListener("click", () => $("searchScreen").classList.add("hidden"));
  $("globalSearchInput").addEventListener("input", (e) => searchUserIdQuery(e.target.value));

  $("cNewContact").addEventListener("click", () => $("openSearchBtn").click());
  $("cEditMyId").addEventListener("click", () => openSubPage("editProfilePage"));
  $("cCallHistory").addEventListener("click", () => switchMainTab("tabNotifications"));
  $("sortStatusBtn").addEventListener("click", () => {
    state.sortByOnline = !state.sortByOnline;
    renderContactsList();
    showToast(state.sortByOnline ? "Sorted by Online status" : "Default order");
  });

  $("backFromChatBtn").addEventListener("click", () => $("chatScreen").classList.add("hidden"));
  $("sendTextBtn").addEventListener("click", sendTextMessage);
  $("chatTextInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") sendTextMessage();
  });
  $("voiceRecordBtn").addEventListener("click", toggleVoiceRecording);
  $("photoAttachBtn").addEventListener("click", () => pushMessageToRoom({ text: "📷 [Photo attached]" }));
  $("emojiToggleBtn").addEventListener("click", () => {
    $("chatTextInput").value += " 😊";
    $("chatTextInput").focus();
  });

  // Chat Settings
  $("openChatSettingsBtn").addEventListener("click", () => {
    const known = state.usersMap.get(state.activePeerId) || {};
    $("settingsAvatar").textContent = (known.name || state.activePeerName || "U").slice(0, 1).toUpperCase();
    $("settingsPeerName").textContent = known.name || state.activePeerName;
    $("settingsPeerPhone").textContent = `User ID: ${state.activePeerId}`;
    $("chatSettingsScreen").classList.remove("hidden");
  });
  $("backFromSettingsBtn").addEventListener("click", () => $("chatSettingsScreen").classList.add("hidden"));
  $("addMemberBtn").addEventListener("click", () => {
    $("chatSettingsScreen").classList.add("hidden");
    $("openSearchBtn").click();
  });
  $("csSearchBtn").addEventListener("click", () => {
    $("chatSettingsScreen").classList.add("hidden");
    $("openSearchBtn").click();
  });
  $("clearHistoryBtn").addEventListener("click", () => {
    const roomId = getRoomId(state.myUserId, state.activePeerId);
    saveLocalMessages(roomId, []);
    renderRoomMessages(roomId, []);
    $("chatSettingsScreen").classList.add("hidden");
    showToast("Chat history cleared");
  });

  // Calls
  $("chatAudioCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("chatVideoCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("headerCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("groupsAudioBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("endCallBtn").addEventListener("click", finishCallCleanup);
  $("muteMicBtn").addEventListener("click", () => {
    state.micMuted = !state.micMuted;
    if (state.localStream) {
      state.localStream.getAudioTracks().forEach((t) => (t.enabled = !state.micMuted));
    }
    $("muteMicLabel").textContent = state.micMuted ? "Unmute" : "Mute";
  });

  $("markAllReadBtn").addEventListener("click", () => {
    state.notifications.forEach((n) => (n.read = true));
    renderNotificationsList();
  });
}

function initApp() {
  if (typeof document === "undefined") return;
  loadPrefs();
  loadLocalMessages();
  applyThemeMode(state.prefs.darkMode);
  bindEvents();
  updateProfileUI();
  renderNotificationsList();
  showLoginCard();

  if (firebaseReady && auth && db) {
    auth.onAuthStateChanged(async (user) => {
      if (!user) {
        state.loggedIn = false;
        showLoginCard();
        return;
      }
      const fallbackId = sanitizeId((user.email || "").split("@")[0] || "user_" + user.uid.slice(0, 6));
      let profile = {
        uid: user.uid,
        userId: fallbackId,
        name: state.myName || fallbackId,
        email: (user.email || "").toLowerCase(),
        online: true
      };
      try {
        const byUid = await db.collection("users").where("uid", "==", user.uid).limit(1).get();
        if (!byUid.empty) {
          const d = byUid.docs[0].data() || {};
          profile = { ...profile, ...d, userId: sanitizeId(d.userId || byUid.docs[0].id) || fallbackId };
        }
      } catch {
        // ignore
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
