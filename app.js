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
    firebase.initializeApp(firebaseConfig);
    db = firebase.firestore();
    firebaseReady = true;
  }
} catch (err) {
  console.warn("Firebase init error:", err);
}

const STORAGE_KEYS = {
  myId: "kotha_my_user_id_v1",
  myName: "kotha_my_name_v1",
  localMessages: "kotha_local_msgs_v1"
};

function sanitizeId(raw) {
  return (raw || "")
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_]/g, "_")
    .replace(/^_+|_+$/g, "");
}

function defaultUserId() {
  const saved = sanitizeId(localStorage.getItem(STORAGE_KEYS.myId));
  if (saved) return saved;
  const generated = "user_" + Math.floor(1000 + Math.random() * 9000);
  localStorage.setItem(STORAGE_KEYS.myId, generated);
  return generated;
}

const state = {
  myUserId: defaultUserId(),
  myName: localStorage.getItem(STORAGE_KEYS.myName) || "Alamin",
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

function loadLocalMessages() {
  try {
    const raw = JSON.parse(localStorage.getItem(STORAGE_KEYS.localMessages) || "{}");
    Object.entries(raw).forEach(([roomId, list]) => {
      state.messagesByRoom.set(roomId, list);
    });
  } catch {
    // ignore storage parse error
  }
}

function saveLocalMessages(roomId, list) {
  state.messagesByRoom.set(roomId, list);
  try {
    const raw = JSON.parse(localStorage.getItem(STORAGE_KEYS.localMessages) || "{}");
    raw[roomId] = list.slice(-60);
    localStorage.setItem(STORAGE_KEYS.localMessages, JSON.stringify(raw));
  } catch {
    // ignore quota error
  }
}

/* Register & Listen Users in Firestore */
async function registerCurrentUser() {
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
  $("myUserIdLabel").textContent = state.myUserId;
  $("meDisplayName").textContent = state.myName;
  $("meDisplayUserId").textContent = `User ID: ${state.myUserId}`;
  $("headerMyAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  $("meBigAvatar").textContent = state.myName.slice(0, 1).toUpperCase() || "U";
  $("mePeerStatus").textContent = firebaseReady
    ? "Firebase Live Sync: Connected ✔"
    : "Local Mode (Check firebaseConfig)";
}

async function promptProfileUpdate() {
  const nextName = prompt("আপনার নাম লিখুন:", state.myName);
  if (nextName && nextName.trim()) {
    state.myName = nextName.trim();
    localStorage.setItem(STORAGE_KEYS.myName, state.myName);
  }

  const nextIdRaw = prompt("আপনার User ID লিখুন (যেমন: alamin_01):", state.myUserId);
  const nextId = sanitizeId(nextIdRaw);
  if (nextId) {
    state.myUserId = nextId;
    localStorage.setItem(STORAGE_KEYS.myId, state.myUserId);
    initPeerConnection();
  }

  updateProfileUI();
  await registerCurrentUser();
  renderThreadsList();
  renderContactsList();
  showToast(`Profile updated: @${state.myUserId}`);
}

/* Render Threads & Contacts */
function getOtherUsers() {
  const arr = Array.from(state.usersMap.values()).filter((u) => u.userId !== state.myUserId);
  if (state.sortByOnline) {
    arr.sort((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));
  }
  return arr;
}

function renderThreadsList() {
  const box = $("homeThreadList");
  const users = getOtherUsers();
  $("chatsBadge").textContent = String(users.length);
  box.innerHTML = "";

  if (!users.length) {
    box.innerHTML = `<div class="section-banner"><p>No other User ID online yet. Search a User ID or share your ID: <strong>${state.myUserId}</strong></p></div>`;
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
        <button class="row-call-ico" title="Call">📞</button>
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
      <button class="row-call-ico" title="Call">📞</button>
    `;
    row.querySelector(".row-call-ico").addEventListener("click", (e) => {
      e.stopPropagation();
      startLiveCall(u.userId, u.name || u.userId);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, u.name || u.userId));
    box.appendChild(row);
  });
}

/* Search by User ID */
async function searchUserIdQuery(rawQuery) {
  const q = sanitizeId(rawQuery);
  const box = $("searchResultsBox");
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
      // ignore lookup error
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

/* Live Chat & Voice Notes */
function openChatWithUser(peerId, peerName) {
  state.activePeerId = sanitizeId(peerId);
  state.activePeerName = peerName || state.activePeerId;
  const known = state.usersMap.get(state.activePeerId);
  if (known && known.name) state.activePeerName = known.name;

  $("activeChatName").textContent = state.activePeerName;
  $("activeChatSub").textContent = `@${state.activePeerId} • ${known && known.online ? "Online" : "Ready"}`;
  $("callHubTargetLabel").textContent = `${state.activePeerName} (@${state.activePeerId})`;
  $("chatScreen").classList.remove("hidden");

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
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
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

/* Live PeerJS Voice Calling */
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
    audioEl.srcObject = remoteStream;
    audioEl.play().catch(() => {});
  });

  callObj.on("close", () => finishCallCleanup());
  callObj.on("error", () => finishCallCleanup());
}

async function startLiveCall(peerId, peerName) {
  const cleanPeer = sanitizeId(peerId);
  if (!cleanPeer) return;
  state.activePeerId = cleanPeer;
  state.activePeerName = peerName || cleanPeer;

  if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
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
