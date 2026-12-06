const firebaseConfig = {
  apiKey: "AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwC",
  authDomain: "duo-talks.firebaseapp.com",
  projectId: "duo-talks",
  storageBucket: "duo-talks.firebasestorage.app",
  messagingSenderId: "601502509760",
  appId: "1:601502509760:web:94373f04c296b99c0dc",
  measurementId: "G-BRTCT7RTVQ"
};

let db = null;
let firebaseReady = false;

try {
  if (typeof firebase !== "undefined" && firebaseConfig.apiKey && !firebaseConfig.apiKey.startsWith("YOUR_")) {
    if (!firebase.apps || !firebase.apps.length) {
      firebase.initializeApp(firebaseConfig);
    }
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
    // fallback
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
    // fallback
  }
}

function safeRemoveStorage(key) {
  memoryStorage.delete(key);
  try {
    if (typeof localStorage !== "undefined" && localStorage) {
      localStorage.removeItem(key);
    }
  } catch {
    // fallback
  }
}

const STORAGE_KEYS = {
  sessionId: "duotalk_session_id_v1",
  sessionName: "duotalk_session_name_v1",
  localAccounts: "duotalk_local_accounts_v1",
  localMessages: "duotalk_local_msgs_v1"
};

function sanitizeId(raw) {
  return (raw || "")
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_]/g, "_")
    .replace(/^_+|_+$/g, "");
}

function hashPassword(pwd) {
  let h = 2166136261;
  const s = String(pwd || "");
  for (let i = 0; i < s.length; i += 1) {
    h ^= s.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0).toString(16);
}

const state = {
  loggedIn: Boolean(sanitizeId(safeGetStorage(STORAGE_KEYS.sessionId))),
  myUserId: sanitizeId(safeGetStorage(STORAGE_KEYS.sessionId)) || "alamin_01",
  myName: safeGetStorage(STORAGE_KEYS.sessionName) || "Alamin",
  isSignupMode: false,
  activePeerId: "prity_02",
  activePeerName: "Prity",
  sortByOnline: false,
  usersMap: new Map(),
  messagesByRoom: new Map(),
  unsubscribeMessages: null,
  mediaRecorder: null,
  audioChunks: [],
  isRecording: false,
  peer: null,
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
  showToast._t = setTimeout(() => el.classList.add("hidden"), 2200);
}

function nowTimeLabel() {
  return new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

function getRoomId(uidA, uidB) {
  return [sanitizeId(uidA), sanitizeId(uidB)].sort().join("__");
}

function getLocalAccounts() {
  try {
    return JSON.parse(safeGetStorage(STORAGE_KEYS.localAccounts) || "{}");
  } catch {
    return {};
  }
}

function saveLocalAccounts(obj) {
  safeSetStorage(STORAGE_KEYS.localAccounts, JSON.stringify(obj));
}

function loadLocalMessages() {
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.localMessages) || "{}");
    Object.entries(raw).forEach(([roomId, list]) => {
      state.messagesByRoom.set(roomId, list);
    });
  } catch {
    // ignore
  }
}

function saveLocalMessages(roomId, list) {
  state.messagesByRoom.set(roomId, list);
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.localMessages) || "{}");
    raw[roomId] = list.slice(-60);
    safeSetStorage(STORAGE_KEYS.localMessages, JSON.stringify(raw));
  } catch {
    // ignore
  }
}

function setAuthMode(signup) {
  state.isSignupMode = Boolean(signup);
  if ($("authTitle")) {
    $("authTitle").textContent = state.isSignupMode ? "Create Account" : "Login to Duo Talk";
  }
  if ($("signupNameGroup")) {
    $("signupNameGroup").classList.toggle("hidden", !state.isSignupMode);
  }
  if ($("authSubmitBtn")) {
    $("authSubmitBtn").textContent = state.isSignupMode ? "Create Account" : "Login";
  }
  if ($("toggleAuthModeBtn")) {
    $("toggleAuthModeBtn").textContent = state.isSignupMode
      ? "Already have an account? Login"
      : "New here? Create Account (Sign Up)";
  }
}

function openAuthScreen(signup = false) {
  setAuthMode(signup);
  if ($("authUserIdInput")) $("authUserIdInput").value = state.loggedIn ? state.myUserId : "";
  if ($("authPasswordInput")) $("authPasswordInput").value = "";
  if ($("authNameInput")) $("authNameInput").value = state.myName || "";
  if ($("authScreen")) $("authScreen").classList.remove("hidden");
}

function closeAuthScreen() {
  if ($("authScreen")) $("authScreen").classList.add("hidden");
}

async function handleAuthSubmit() {
  const uidInput = $("authUserIdInput");
  const pwdInput = $("authPasswordInput");
  const nameInput = $("authNameInput");

  const uid = sanitizeId(uidInput ? uidInput.value : "");
  const pwd = pwdInput ? pwdInput.value : "";
  const displayName = nameInput ? nameInput.value.trim() : "";

  if (!uid || uid.length < 2) {
    showToast("Valid User ID লিখুন (যেমন: alamin_01)");
    return;
  }
  if (!pwd || pwd.length < 3) {
    showToast("কমপক্ষে ৩ অক্ষরের Password দিন");
    return;
  }

  const passHash = hashPassword(pwd);
  const localAccs = getLocalAccounts();

  if (firebaseReady && db) {
    try {
      const docRef = db.collection("users").doc(uid);
      const snap = await docRef.get();

      if (state.isSignupMode) {
        if (snap.exists) {
          showToast("এই User ID আগে থেকেই আছে, Login করুন");
          return;
        }
        const finalName = displayName || uid;
        const userDoc = {
          userId: uid,
          name: finalName,
          passHash,
          peerId: "kotha_peer_" + uid,
          online: true,
          updatedAt: Date.now()
        };
        await docRef.set(userDoc);
        localAccs[uid] = userDoc;
        saveLocalAccounts(localAccs);
        completeSessionLogin(uid, finalName);
        return;
      }

      if (!snap.exists) {
        showToast("User ID পাওয়া যায়নি—Sign Up করুন");
        return;
      }
      const data = snap.data() || {};
      if (data.passHash && data.passHash !== passHash) {
        showToast("Password ভুল হয়েছে");
        return;
      }
      const finalName = data.name || displayName || uid;
      await docRef.set({ online: true, updatedAt: Date.now() }, { merge: true });
      localAccs[uid] = { ...data, userId: uid, name: finalName, passHash };
      saveLocalAccounts(localAccs);
      completeSessionLogin(uid, finalName);
      return;
    } catch (err) {
      console.warn("Firebase auth error, using local fallback:", err);
    }
  }

  if (state.isSignupMode) {
    const finalName = displayName || uid;
    localAccs[uid] = { userId: uid, name: finalName, passHash, online: true };
    saveLocalAccounts(localAccs);
    completeSessionLogin(uid, finalName);
  } else {
    const existing = localAccs[uid];
    if (existing && existing.passHash && existing.passHash !== passHash) {
      showToast("Password ভুল হয়েছে");
      return;
    }
    completeSessionLogin(uid, (existing && existing.name) || displayName || uid);
  }
}

function completeSessionLogin(uid, name) {
  state.loggedIn = true;
  state.myUserId = uid;
  state.myName = name;
  safeSetStorage(STORAGE_KEYS.sessionId, uid);
  safeSetStorage(STORAGE_KEYS.sessionName, name);

  state.usersMap.set(uid, {
    userId: uid,
    name,
    peerId: "kotha_peer_" + uid,
    online: true,
    updatedAt: Date.now()
  });

  updateProfileUI();
  initPeerConnection();
  renderThreadsList();
  renderContactsList();
  closeAuthScreen();
  showToast(`Logged in as @${uid}`);
}

async function handleLogout() {
  if (firebaseReady && db && state.myUserId) {
    try {
      await db.collection("users").doc(state.myUserId).set({ online: false, updatedAt: Date.now() }, { merge: true });
    } catch {
      // ignore
    }
  }
  state.loggedIn = false;
  safeRemoveStorage(STORAGE_KEYS.sessionId);
  if ($("meScreen")) $("meScreen").classList.add("hidden");
  openAuthScreen(false);
  showToast("Logged out");
}

window.duoHandleAuth = handleAuthSubmit;
window.duoToggleAuthMode = () => setAuthMode(!state.isSignupMode);
window.duoCloseAuth = closeAuthScreen;

async function registerCurrentUser() {
  if (!state.loggedIn) return;
  const profile = {
    userId: state.myUserId,
    name: state.myName,
    peerId: "kotha_peer_" + state.myUserId,
    online: true,
    updatedAt: Date.now()
  };
  state.usersMap.set(state.myUserId, profile);
  if (!state.usersMap.has("prity_02")) {
    state.usersMap.set("prity_02", {
      userId: "prity_02",
      name: "Prity",
      peerId: "kotha_peer_prity_02",
      online: true,
      updatedAt: Date.now()
    });
  }

  if (firebaseReady && db) {
    try {
      await db.collection("users").doc(state.myUserId).set(profile, { merge: true });
    } catch (e) {
      console.warn("User register failed:", e);
    }
  }
}

function listenToUsers() {
  if (!firebaseReady || !db) {
    renderThreadsList();
    renderContactsList();
    return;
  }

  db.collection("users").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const data = doc.data();
      if (data && data.userId) {
        state.usersMap.set(sanitizeId(data.userId), {
          ...data,
          userId: sanitizeId(data.userId)
        });
      }
    });
    renderThreadsList();
    renderContactsList();
  });
}

function updateProfileUI() {
  const label = state.loggedIn ? state.myUserId : `${state.myUserId} (Guest)`;
  if ($("myUserIdLabel")) $("myUserIdLabel").textContent = label;
  if ($("meDisplayName")) $("meDisplayName").textContent = state.myName;
  if ($("meDisplayUserId")) $("meDisplayUserId").textContent = `User ID: ${state.myUserId}`;
  if ($("headerMyAvatar")) $("headerMyAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  if ($("meBigAvatar")) $("meBigAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  if ($("mePeerStatus")) {
    $("mePeerStatus").textContent = state.loggedIn
      ? firebaseReady ? "Signed In • Firestore Live ✔" : "Signed In • Local Mode"
      : "Tap Switch / Login to sign in";
  }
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
    box.innerHTML = `<div class="section-banner"><p>No other User ID online yet. Search a User ID or share yours: <strong>@${state.myUserId}</strong></p></div>`;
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
        state.usersMap.set(q, d);
        matches.unshift(d);
      }
    } catch {
      // ignore
    }
  }

  if (!matches.length && q) {
    const row = document.createElement("div");
    row.className = "list-row";
    row.innerHTML = `
      <div class="row-pic-box"><div class="row-pic">+</div></div>
      <div class="row-info">
        <div class="row-name">Chat with @${q}</div>
        <div class="row-sub">Tap to open room by User ID</div>
      </div>
    `;
    row.addEventListener("click", () => {
      $("searchScreen").classList.add("hidden");
      openChatWithUser(q, q);
    });
    box.appendChild(row);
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
  state.activePeerId = sanitizeId(peerId);
  state.activePeerName = peerName || state.activePeerId;
  const known = state.usersMap.get(state.activePeerId);
  if (known && known.name) state.activePeerName = known.name;

  if ($("activeChatName")) $("activeChatName").textContent = state.activePeerName;
  if ($("activeChatSub")) {
    $("activeChatSub").textContent = `@${state.activePeerId} • ${known && known.online ? "Online" : "Ready"}`;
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
      .orderBy("createdAt", "asc")
      .limit(80)
      .onSnapshot((snap) => {
        const list = [];
        snap.forEach((doc) => list.push(doc.data()));
        saveLocalMessages(roomId, list);
        if (getRoomId(state.myUserId, state.activePeerId) === roomId) {
          renderRoomMessages(roomId, list);
        }
        renderThreadsList();
      });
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
      showToast("Saved locally (check Firestore rules)");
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
  if (typeof Peer === "undefined") return;
  if (state.peer) {
    try {
      state.peer.destroy();
    } catch {
      // ignore
    }
  }

  const myPeerId = "kotha_peer_" + state.myUserId;
  state.peer = new Peer(myPeerId);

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

    if (state.peer) {
      const callObj = state.peer.call("kotha_peer_" + cleanPeer, stream);
      if (callObj) {
        attachCallHandlers(callObj, state.activePeerName);
      }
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

function initApp() {
  if (typeof document === "undefined") return;
  loadLocalMessages();
  updateProfileUI();
  registerCurrentUser();
  listenToUsers();
  initPeerConnection();

  if (!state.loggedIn) {
    openAuthScreen(false);
  }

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
    $("storyAddBtn").addEventListener("click", () => showToast(`Your User ID: @${state.myUserId}`));
  }
  document.querySelectorAll(".open-chat-item").forEach((el) => {
    el.addEventListener("click", () => openChatWithUser(el.dataset.user, el.dataset.name));
  });

  if ($("openMeBtn")) $("openMeBtn").addEventListener("click", () => $("meScreen").classList.remove("hidden"));
  if ($("closeMeBtn")) $("closeMeBtn").addEventListener("click", () => $("meScreen").classList.add("hidden"));
  if ($("meThemeBtn")) $("meThemeBtn").addEventListener("click", () => showToast("White mode active"));
  if ($("meQrBtn")) $("meQrBtn").addEventListener("click", () => showToast(`My User ID: @${state.myUserId}`));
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
  if ($("popScanQr")) $("popScanQr").addEventListener("click", () => showToast(`ID: @${state.myUserId}`));
  if ($("popMore")) $("popMore").addEventListener("click", () => $("meScreen").classList.remove("hidden"));

  if ($("openSearchBtn")) {
    $("openSearchBtn").addEventListener("click", () => {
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

if (typeof document !== "undefined") {
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initApp);
  } else {
    initApp();
  }
    }
