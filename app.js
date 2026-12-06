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
    if (typeof localStorage !== "undefined" && localStorage) return localStorage.getItem(key);
  } catch {}
  return memoryStorage.has(key) ? memoryStorage.get(key) : null;
}

function safeSetStorage(key, value) {
  memoryStorage.set(key, String(value));
  try {
    if (typeof localStorage !== "undefined" && localStorage) localStorage.setItem(key, String(value));
  } catch {}
}

const STORAGE_KEYS = {
  messages: "duotalk_msgs_v4",
  prefs: "duotalk_prefs_v4",
  callLogs: "duotalk_call_logs_v4",
  stories: "duotalk_stories_v4"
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
  bio: "Hello! I'm using Duo Talk",
  gender: "Male",
  dob: "Jan 1, 2000",
  location: "Bangladesh",
  photoData: "",
  showOnline: true,
  allowCalls: true,
  followSystemTheme: true,
  manualDarkMode: false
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
  callLogs: [],
  storiesMap: new Map(),
  unsubscribeUsers: null,
  unsubscribeMessages: null,
  unsubscribeStories: null,
  mediaRecorder: null,
  audioChunks: [],
  isRecordingVoice: false,
  voiceTimerSec: 0,
  voiceTimerId: null,
  pendingAudioDataUrl: "",
  replyingTo: null,
  editingMsg: null,
  selectedMsgForAction: null,
  forwardingMsg: null,
  storyComposeType: "text",
  pendingStoryMediaData: "",
  pendingStoryMediaKind: "text",
  peer: null,
  peerOpen: false,
  pendingIncomingCall: null,
  activeCall: null,
  localStream: null,
  callTimerId: null,
  callSeconds: 0,
  micMuted: false,
  speakerBoosted: false,
  homeBackCount: 0,
  handlingPopstate: false
};

const $ = (id) => document.getElementById(id);

function showToast(msg) {
  const el = $("toastBanner");
  if (!el) return;
  el.textContent = msg;
  el.classList.remove("hidden");
  clearTimeout(showToast._t);
  showToast._t = setTimeout(() => el.classList.add("hidden"), 2600);
}

/* System Theme + Status Bar Sync */
function syncThemeWithSystem() {
  const prefersDark = typeof window !== "undefined" && window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
  const isDark = state.prefs.followSystemTheme ? prefersDark : Boolean(state.prefs.manualDarkMode);

  if (typeof document !== "undefined" && document.body) {
    document.body.classList.toggle("dark-mode", isDark);
    document.documentElement.classList.toggle("force-light", !state.prefs.followSystemTheme && !isDark);
  }
  const metaTheme = $("metaThemeColor");
  if (metaTheme) {
    metaTheme.setAttribute("content", isDark ? "#0e1b33" : "#f5faff");
  }
  if ($("themeSyncStatusLabel")) {
    $("themeSyncStatusLabel").textContent = state.prefs.followSystemTheme
      ? `System sync (${isDark ? "Dark" : "Light"})`
      : isDark ? "Manual Dark Mode" : "Manual Light Mode";
  }
}

function loadPrefs() {
  try {
    state.prefs = { ...defaultPrefs, ...JSON.parse(safeGetStorage(STORAGE_KEYS.prefs) || "{}") };
  } catch {
    state.prefs = { ...defaultPrefs };
  }
}

function savePrefsLocal() {
  safeSetStorage(STORAGE_KEYS.prefs, JSON.stringify(state.prefs));
}

function nowTimeLabel() {
  return new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

function getRoomId(uidA, uidB) {
  return [sanitizeId(uidA), sanitizeId(uidB)].sort().join("__");
}

function loadLocalData() {
  try {
    const rawMsgs = JSON.parse(safeGetStorage(STORAGE_KEYS.messages) || "{}");
    Object.entries(rawMsgs).forEach(([rid, list]) => {
      if (Array.isArray(list)) state.messagesByRoom.set(rid, list);
    });
  } catch {}

  try {
    state.callLogs = JSON.parse(safeGetStorage(STORAGE_KEYS.callLogs) || "[]") || [];
  } catch {
    state.callLogs = [];
  }

  try {
    const rawStories = JSON.parse(safeGetStorage(STORAGE_KEYS.stories) || "{}");
    Object.entries(rawStories).forEach(([uid, st]) => {
      if (st) state.storiesMap.set(sanitizeId(uid), st);
    });
  } catch {}
}

function saveLocalMessages(roomId, list) {
  state.messagesByRoom.set(roomId, list);
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.messages) || "{}");
    raw[roomId] = list.slice(-150);
    safeSetStorage(STORAGE_KEYS.messages, JSON.stringify(raw));
  } catch {}
}

function recordCallEvent(peerId, peerName, direction, durationSec = 0) {
  const cleanPeer = sanitizeId(peerId);
  const mm = String(Math.floor(durationSec / 60)).padStart(2, "0");
  const ss = String(durationSec % 60).padStart(2, "0");
  const entry = {
    id: String(Date.now()) + "_" + Math.random().toString(36).slice(2, 6),
    peerId: cleanPeer,
    peerName: peerName || cleanPeer,
    direction,
    durationText: durationSec > 0 ? `${mm}:${ss}` : "Missed / Unanswered",
    time: nowTimeLabel(),
    createdAt: Date.now()
  };

  state.callLogs.unshift(entry);
  state.callLogs = state.callLogs.slice(0, 60);
  safeSetStorage(STORAGE_KEYS.callLogs, JSON.stringify(state.callLogs));

  // Also log call event in inbox thread if chatted before
  if (state.myUserId && cleanPeer) {
    const roomId = getRoomId(state.myUserId, cleanPeer);
    const label = direction === "incoming"
      ? `Incoming call • ${entry.durationText} (${entry.time})`
      : `Outgoing call • ${entry.durationText} (${entry.time})`;
    const current = state.messagesByRoom.get(roomId) || [];
    if (current.length > 0) {
      const msg = {
        id: "call_" + entry.id,
        roomId,
        senderId: direction === "outgoing" ? state.myUserId : cleanPeer,
        senderName: direction === "outgoing" ? state.myName : entry.peerName,
        receiverId: direction === "outgoing" ? cleanPeer : state.myUserId,
        kind: "call_log",
        text: label,
        time: entry.time,
        createdAt: entry.createdAt
      };
      saveLocalMessages(roomId, [...current, msg]);
      if (state.activePeerId === cleanPeer && !$("chatScreen").classList.contains("hidden")) {
        renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || []);
      }
      renderThreadsList();
    }
  }
  renderCallHistoryList();
}

function renderCallHistoryList() {
  const box = $("callHistoryListBox");
  if (!box) return;
  box.innerHTML = "";
  if (!state.callLogs.length) {
    box.innerHTML = `<div class="toggle-row"><div><strong>No call history yet</strong><small>Incoming and outgoing calls appear here</small></div></div>`;
    return;
  }
  state.callLogs.forEach((c) => {
    const row = document.createElement("div");
    row.className = "toggle-row";
    const dirLabel = c.direction === "incoming" ? "Incoming Call" : "Outgoing Call";
    row.innerHTML = `
      <div>
        <strong>${c.peerName} <small>(@${c.peerId})</small></strong>
        <small>${dirLabel} • ${c.durationText} • ${c.time}</small>
      </div>
      <button type="button" class="call-mini-circle" title="Call back">📞</button>
    `;
    row.querySelector(".call-mini-circle").addEventListener("click", () => startLiveCall(c.peerId, c.peerName));
    box.appendChild(row);
  });
}

/* Back Navigation Guard: Back goes to previous page; on Home requires 2 presses */
function pushNavState(tag) {
  if (typeof window === "undefined" || !window.history || state.handlingPopstate) return;
  try {
    window.history.pushState({ duoApp: true, tag }, "");
  } catch {}
}

function getTopOpenScreenId() {
  const order = [
    "msgActionSheet",
    "forwardPickerSheet",
    "callModal",
    "chatSettingsScreen",
    "chatScreen",
    "storyScreen",
    "subPageScreen",
    "settingsMainScreen",
    "searchScreen"
  ];
  for (const id of order) {
    const el = $(id);
    if (el && !el.classList.contains("hidden")) return id;
  }
  return null;
}

function handleBackButtonAction() {
  const topId = getTopOpenScreenId();
  if (topId) {
    state.homeBackCount = 0;
    if (topId === "callModal") {
      finishCallCleanup();
    } else if (topId === "chatScreen") {
      if (state.unsubscribeMessages) {
        state.unsubscribeMessages();
        state.unsubscribeMessages = null;
      }
      $(topId).classList.add("hidden");
    } else {
      $(topId).classList.add("hidden");
    }
    return;
  }

  const activeTab = document.querySelector(".page-view.active");
  if (activeTab && activeTab.id !== "tabHome") {
    state.homeBackCount = 0;
    switchMainTab("tabHome");
    return;
  }

  // On Home screen: require 2 back presses
  state.homeBackCount += 1;
  if (state.homeBackCount === 1) {
    showToast("Press Back again to exit Duo Talk");
    clearTimeout(handleBackButtonAction._reset);
    handleBackButtonAction._reset = setTimeout(() => {
      state.homeBackCount = 0;
    }, 2200);
  } else {
    state.homeBackCount = 0;
    if (typeof window.history.go === "function") {
      window.history.go(-2);
    }
  }
}

function setupBackGuard() {
  if (typeof window === "undefined" || !window.history) return;
  try {
    window.history.replaceState({ duoApp: true, root: true }, "");
    window.history.pushState({ duoApp: true, guard: true }, "");
  } catch {}

  window.addEventListener("popstate", () => {
    state.handlingPopstate = true;
    try {
      handleBackButtonAction();
      try {
        window.history.pushState({ duoApp: true, guard: true }, "");
      } catch {}
    } finally {
      setTimeout(() => {
        state.handlingPopstate = false;
      }, 60);
    }
  });
}

/* Avatars */
function renderAvatarInto(el, photoData, fallbackName) {
  if (!el) return;
  const letter = (fallbackName || "U").slice(0, 1).toUpperCase();
  if (photoData) {
    el.innerHTML = `<img src="${photoData}" alt="${fallbackName || "Avatar"}" />`;
  } else {
    el.textContent = letter;
  }
}

function updateProfileUI() {
  const name = state.myName || "Alamin Ahmed";
  const handle = state.myUserId ? `@${state.myUserId}` : "@guest";

  if ($("groupsMyAccountLabel")) $("groupsMyAccountLabel").textContent = state.myUserId || "guest";
  if ($("meDisplayName")) $("meDisplayName").textContent = name;
  if ($("meDisplayUserId")) $("meDisplayUserId").textContent = handle;
  if ($("meOnlineStatusText")) $("meOnlineStatusText").textContent = state.prefs.showOnline ? "Online" : "Offline";

  renderAvatarInto($("headerProfileAvatar"), state.prefs.photoData, name);
  renderAvatarInto($("meBigAvatar"), state.prefs.photoData, name);
  renderAvatarInto($("editProfileAvatarPreview"), state.prefs.photoData, name);
}

/* Gallery Photo Selector */
function handleGalleryAvatarFile(file) {
  if (!file) return;
  const reader = new FileReader();
  reader.onload = (ev) => {
    const img = new Image();
    img.onload = () => {
      const maxDim = 360;
      let { width, height } = img;
      if (width > height && width > maxDim) {
        height = Math.round((height * maxDim) / width);
        width = maxDim;
      } else if (height >= width && height > maxDim) {
        width = Math.round((width * maxDim) / height);
        height = maxDim;
      }
      const canvas = document.createElement("canvas");
      canvas.width = width;
      canvas.height = height;
      const ctx = canvas.getContext("2d");
      ctx.drawImage(img, 0, 0, width, height);
      state.prefs.photoData = canvas.toDataURL("image/jpeg", 0.78);
      savePrefsLocal();
      updateProfileUI();
      showToast("Gallery photo selected—tap Save Changes to apply everywhere");
    };
    img.src = ev.target.result;
  };
  reader.readAsDataURL(file);
}

/* Subpages & Unified Save */
const subPageNames = {
  editProfilePage: "Edit Profile",
  privacyPage: "Privacy & Security",
  appearancePage: "Appearance & Theme",
  chatDataPage: "Chat History & Storage",
  aboutPage: "About Duo Talk"
};

function openSubPage(pageId) {
  if (!subPageNames[pageId]) return;
  $("subPageTitle").textContent = subPageNames[pageId];
  document.querySelectorAll(".subpage-panel").forEach((p) => p.classList.add("hidden"));
  const panel = $("page_" + pageId);
  if (panel) panel.classList.remove("hidden");

  if (pageId === "editProfilePage") {
    const nm = state.myName || "Alamin Ahmed";
    const bio = state.prefs.bio || "";
    $("epDisplayName").value = nm;
    $("epUserId").value = `@${state.myUserId || "alamin_7ah"}`;
    $("epBio").value = bio;
    $("epGender").value = state.prefs.gender || "Male";
    $("epDob").value = state.prefs.dob || "Jan 1, 2000";
    $("epLocation").value = state.prefs.location || "Bangladesh";
    $("epNameCount").textContent = `${nm.length}/50`;
    $("epBioCount").textContent = `${bio.length}/150`;
  } else if (pageId === "privacyPage") {
    $("optShowOnline").checked = Boolean(state.prefs.showOnline);
    $("optAllowCalls").checked = Boolean(state.prefs.allowCalls);
  } else if (pageId === "appearancePage") {
    $("optFollowSystemTheme").checked = Boolean(state.prefs.followSystemTheme);
    $("optManualDarkMode").checked = Boolean(state.prefs.manualDarkMode);
  }

  $("subPageScreen").classList.remove("hidden");
  pushNavState(pageId);
}

async function saveAllSettingsTogether() {
  if ($("epDisplayName")) {
    const nextName = $("epDisplayName").value.trim();
    if (nextName.length >= 2) state.myName = nextName;
  }
  if ($("epBio")) state.prefs.bio = $("epBio").value.trim();
  if ($("epGender")) state.prefs.gender = $("epGender").value;
  if ($("epDob")) state.prefs.dob = $("epDob").value.trim();
  if ($("epLocation")) state.prefs.location = $("epLocation").value.trim();

  if ($("optShowOnline")) state.prefs.showOnline = $("optShowOnline").checked;
  if ($("optAllowCalls")) state.prefs.allowCalls = $("optAllowCalls").checked;
  if ($("optFollowSystemTheme")) state.prefs.followSystemTheme = $("optFollowSystemTheme").checked;
  if ($("optManualDarkMode")) state.prefs.manualDarkMode = $("optManualDarkMode").checked;

  savePrefsLocal();
  syncThemeWithSystem();
  updateProfileUI();

  if (state.myUserId) {
    state.usersMap.set(state.myUserId, {
      ...(state.usersMap.get(state.myUserId) || {}),
      userId: state.myUserId,
      name: state.myName,
      photoData: state.prefs.photoData || "",
      bio: state.prefs.bio || "",
      online: Boolean(state.prefs.showOnline),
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
          updatedAt: Date.now()
        },
        { merge: true }
      );
    } catch (e) {
      console.warn("Firestore profile save warning:", e);
    }
  }

  renderThreadsList();
  renderContactsList();
  renderEveryoneList();
  renderStoriesBar();
  $("subPageScreen").classList.add("hidden");
  showToast("All changes saved!");
}

/* Stories (Only chat peers shown in strip; supports Text/Picture/Video from Gallery) */
function setStoryComposeType(kind) {
  state.storyComposeType = kind;
  document.querySelectorAll(".story-type-btn").forEach((b) => b.classList.toggle("active", b.dataset.stype === kind));
  $("pickStoryGalleryBtn").classList.toggle("hidden", kind === "text");
  $("storyMediaFileInput").accept = kind === "video" ? "video/*" : "image/*";
}

function openStoryCreator() {
  $("storyScreenTitle").textContent = "Create Story";
  $("storyComposerBox").classList.remove("hidden");
  $("storyViewerCard").classList.add("hidden");
  state.pendingStoryMediaData = "";
  state.pendingStoryMediaKind = "text";
  $("storyPreviewImg").classList.add("hidden");
  $("storyPreviewVideo").classList.add("hidden");
  $("storyCaptionInput").value = "";
  setStoryComposeType("text");
  $("storyScreen").classList.remove("hidden");
  pushNavState("storyCreator");
}

function openStoryViewerForUser(uid) {
  const st = state.storiesMap.get(sanitizeId(uid));
  if (!st) {
    openStoryCreator();
    return;
  }
  const u = state.usersMap.get(uid) || {};
  $("storyScreenTitle").textContent = `${u.name || uid}'s Story`;
  $("storyComposerBox").classList.add("hidden");
  $("storyViewerCard").classList.remove("hidden");
  $("storyViewerAuthor").textContent = `${u.name || uid} (@${uid})`;
  $("storyViewerTime").textContent = st.time || "Recently";

  let html = "";
  if (st.mediaKind === "image" && st.mediaData) {
    html += `<img src="${st.mediaData}" alt="Story photo" />`;
  } else if (st.mediaKind === "video" && st.mediaData) {
    html += `<video src="${st.mediaData}" controls autoplay playsinline></video>`;
  }
  if (st.text) html += `<p>${st.text}</p>`;
  $("storyViewerContent").innerHTML = html || "<p>Story shared</p>";
  $("storyScreen").classList.remove("hidden");
  pushNavState("storyViewer");
}

function publishCurrentStory() {
  if (!state.myUserId) return showToast("Login first to post a story");
  const text = ($("storyCaptionInput").value || "").trim();
  if (!text && !state.pendingStoryMediaData) {
    return showToast("Add text or select a picture/video first");
  }

  const storyObj = {
    userId: state.myUserId,
    text,
    mediaKind: state.pendingStoryMediaData ? state.pendingStoryMediaKind : "text",
    mediaData: state.pendingStoryMediaData || "",
    time: nowTimeLabel(),
    createdAt: Date.now()
  };

  state.storiesMap.set(state.myUserId, storyObj);
  try {
    const raw = JSON.parse(safeGetStorage(STORAGE_KEYS.stories) || "{}");
    raw[state.myUserId] = storyObj;
    safeSetStorage(STORAGE_KEYS.stories, JSON.stringify(raw));
  } catch {}

  if (firebaseReady && db) {
    db.collection("stories").doc(state.myUserId).set(storyObj).catch(() => {});
  }

  renderStoriesBar();
  $("storyScreen").classList.add("hidden");
  showToast("Story posted!");
}

function getChattedUserIds() {
  const ids = new Set();
  if (!state.myUserId) return ids;
  state.messagesByRoom.forEach((msgs, roomId) => {
    if (!Array.isArray(msgs) || !msgs.length) return;
    const parts = roomId.split("__");
    if (parts.length === 2) {
      if (parts[0] === state.myUserId) ids.add(parts[1]);
      else if (parts[1] === state.myUserId) ids.add(parts[0]);
    }
  });
  return ids;
}

function renderStoriesBar() {
  const row = $("storyUsersRow");
  if (!row) return;
  row.innerHTML = "";

  // Only show users who are in the chat list
  const chattedIds = Array.from(getChattedUserIds());
  chattedIds.forEach((uid) => {
    const u = state.usersMap.get(uid) || { userId: uid, name: uid };
    const st = state.storiesMap.get(uid);
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "story-item";
    const name = u.name || uid;
    const avHtml = u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 1).toUpperCase();
    btn.innerHTML = `
      <div class="story-ring ${st ? "has-story" : ""}">${avHtml}</div>
      <span class="story-label">${name}</span>
    `;
    btn.addEventListener("click", () => {
      if (st) openStoryViewerForUser(uid);
      else openChatWithUser(uid, name);
    });
    row.appendChild(btn);
  });
}

/* Inbox Threads & Everyone (Find Friend) */
function renderThreadsList() {
  const box = $("homeThreadList");
  const emptyBox = $("emptyChatsState");
  if (!box) return;
  box.innerHTML = "";

  const chattedIds = Array.from(getChattedUserIds());
  if (emptyBox) emptyBox.classList.toggle("hidden", chattedIds.length > 0);

  chattedIds.forEach((uid) => {
    const u = state.usersMap.get(uid) || { userId: uid, name: uid };
    const msgs = state.messagesByRoom.get(getRoomId(state.myUserId, uid)) || [];
    const visibleMsgs = msgs.filter((m) => !(m.deletedFor && m.deletedFor.includes(state.myUserId)));
    const last = visibleMsgs[visibleMsgs.length - 1];
    if (!last) return;

    const name = u.name || uid;
    let previewText = last.text || "";
    if (last.deletedForEveryone) previewText = "Message deleted";
    else if (last.kind === "voice") previewText = "Voice message";
    else if (last.kind === "photo") previewText = "Photo";

    const row = document.createElement("div");
    row.className = "thread-row";
    row.innerHTML = `
      <div class="thread-av">${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}</div>
      <div class="thread-meta">
        <div class="thread-name">${name}</div>
        <div class="thread-sub">${previewText}</div>
      </div>
      <small>${last.time || ""}</small>
    `;
    row.addEventListener("click", () => openChatWithUser(uid, name));
    box.appendChild(row);
  });
}

function getAllOtherUsers() {
  const arr = Array.from(state.usersMap.values()).filter((u) => u.userId && u.userId !== state.myUserId);
  if (state.sortByOnline) {
    arr.sort((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));
  }
  return arr;
}

function renderContactsList() {
  const box = $("contactListBox");
  if (!box) return;
  box.innerHTML = "";
  getAllOtherUsers().forEach((u) => {
    const name = u.name || u.userId;
    const isOnline = Boolean(u.online);
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av ${isOnline ? "is-online" : ""}">
        ${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}
      </div>
      <div class="contact-info">
        <div class="contact-name">${name}</div>
        <div class="contact-sub">@${u.userId} • ${isOnline ? "Online" : "Offline"}</div>
      </div>
      <button type="button" class="call-mini-circle">📞</button>
    `;
    row.querySelector(".call-mini-circle").addEventListener("click", (e) => {
      e.stopPropagation();
      startLiveCall(u.userId, name);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, name));
    box.appendChild(row);
  });
}

/* Find Friend: Shows ALL registered accounts with their uploaded profile pictures */
function renderEveryoneList() {
  const box = $("everyoneAccountsListBox");
  if (!box) return;
  const query = ($("findFriendFilterInput") ? $("findFriendFilterInput").value : "").trim().toLowerCase();
  box.innerHTML = "";

  const list = getAllOtherUsers().filter(
    (u) => !query || u.userId.toLowerCase().includes(query) || (u.name || "").toLowerCase().includes(query)
  );

  if (!list.length) {
    box.innerHTML = `<div class="box-menu-card"><div class="toggle-row"><div><strong>No accounts found</strong><small>Registered accounts appear here</small></div></div></div>`;
    return;
  }

  list.forEach((u) => {
    const name = u.name || u.userId;
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av ${u.online ? "is-online" : ""}">
        ${u.photoData ? `<img src="${u.photoData}" alt="${name}" />` : name.slice(0, 2).toUpperCase()}
      </div>
      <div class="contact-info">
        <div class="contact-name">${name}</div>
        <div class="contact-sub">@${u.userId}${u.bio ? " • " + u.bio : ""}</div>
      </div>
    `;
    row.addEventListener("click", () => openChatWithUser(u.userId, name));
    box.appendChild(row);
  });
}

/* Chat Room: Swipe-to-Reply, Messenger Voice Note, Edit (<15m), Delete for Me/Everyone, Forward */
function openChatWithUser(peerId, peerName) {
  if (!state.loggedIn) return showLoginCard();
  state.activePeerId = sanitizeId(peerId);
  const known = state.usersMap.get(state.activePeerId) || {};
  state.activePeerName = known.name || peerName || state.activePeerId;

  $("activeChatName").textContent = state.activePeerName;
  $("activeChatSub").textContent = `@${state.activePeerId} • ${known.online ? "Online" : "Offline"}`;
  renderAvatarInto($("chatPeerAvatar"), known.photoData, state.activePeerName);

  state.replyingTo = null;
  state.editingMsg = null;
  $("replyPreviewBar").classList.add("hidden");
  $("editMsgBar").classList.add("hidden");

  $("chatScreen").classList.remove("hidden");
  pushNavState("chatScreen");

  const roomId = getRoomId(state.myUserId, state.activePeerId);
  renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || []);

  if (state.unsubscribeMessages) state.unsubscribeMessages();
  if (firebaseReady && db) {
    state.unsubscribeMessages = db
      .collection("messages")
      .where("roomId", "==", roomId)
      .limit(120)
      .onSnapshot((snap) => {
        const list = [];
        snap.forEach((doc) => {
          const d = doc.data();
          list.push({ ...d, docId: doc.id });
        });
        list.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
        if (list.length) saveLocalMessages(roomId, list);
        if (getRoomId(state.myUserId, state.activePeerId) === roomId) {
          renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || list);
        }
        renderThreadsList();
        renderStoriesBar();
      });
  }
}

function renderRoomMessages(roomId, list) {
  const area = $("chatMessagesArea");
  if (!area) return;
  area.innerHTML = "";

  const visible = (list || []).filter((m) => !(m.deletedFor && m.deletedFor.includes(state.myUserId)));
  if (!visible.length) {
    area.innerHTML = `<div class="chat-empty-hint"><h4>No messages yet</h4><p>Say hi to ${state.activePeerName}</p></div>`;
    return;
  }

  visible.forEach((m) => {
    if (m.kind === "call_log") {
      const chip = document.createElement("div");
      chip.className = "call-log-chip";
      chip.textContent = m.text;
      area.appendChild(chip);
      return;
    }

    const isMine = m.senderId === state.myUserId;
    const row = document.createElement("div");
    row.className = `msg-row ${isMine ? "out" : "in"}`;

    if (m.replyToText) {
      const q = document.createElement("div");
      q.className = "msg-reply-quote";
      q.textContent = `Reply: ${m.replyToText}`;
      row.appendChild(q);
    }

    const bubble = document.createElement("div");
    bubble.className = "msg-bubble";

    if (m.deletedForEveryone) {
      bubble.innerHTML = `<em>This message was deleted</em><span class="msg-stamp">${m.time || ""}</span>`;
    } else if (m.kind === "voice" && m.audioData) {
      bubble.innerHTML = `
        <div class="msg-voice-box">
          <button type="button" class="msg-voice-play-btn">▶</button>
          <div class="msg-voice-bars"><span></span><span></span><span></span><span></span><span></span><span></span><span></span><span></span></div>
          <span class="msg-stamp">${m.durationLabel || "0:01"} • ${m.time || ""}</span>
        </div>
      `;
      bubble.querySelector(".msg-voice-play-btn").addEventListener("click", (ev) => {
        ev.stopPropagation();
        const audio = new Audio(m.audioData);
        audio.play().catch(() => {});
      });
    } else if (m.kind === "photo" && m.photoData) {
      bubble.innerHTML = `
        <img src="${m.photoData}" class="msg-photo-img" alt="Sent photo" />
        ${m.text ? `<div>${m.text}</div>` : ""}
        <span class="msg-stamp">${m.time || ""}</span>
      `;
    } else {
      const editedTag = m.editedAt ? "Edited • " : "";
      bubble.innerHTML = `${m.text || ""}<span class="msg-stamp">${editedTag}${m.time || ""}</span>`;
    }

    // One-way swipe to reply (swipe right on incoming, swipe left on outgoing)
    let touchStartX = 0;
    let deltaX = 0;
    bubble.addEventListener("touchstart", (e) => {
      touchStartX = e.touches[0].clientX;
      deltaX = 0;
    }, { passive: true });

    bubble.addEventListener("touchmove", (e) => {
      const curX = e.touches[0].clientX;
      const diff = curX - touchStartX;
      // Only allow swipe in single direction per side
      if (!isMine && diff > 0 && diff < 90) {
        deltaX = diff;
        row.style.transform = `translateX(${diff * 0.5}px)`;
      } else if (isMine && diff < 0 && diff > -90) {
        deltaX = diff;
        row.style.transform = `translateX(${diff * 0.5}px)`;
      }
    }, { passive: true });

    bubble.addEventListener("touchend", () => {
      row.style.transform = "";
      if (Math.abs(deltaX) > 42 && !m.deletedForEveryone) {
        setReplyTarget(m);
      }
      deltaX = 0;
    });

    bubble.addEventListener("click", () => {
      if (!m.deletedForEveryone) openMessageActionSheet(m);
    });

    row.appendChild(bubble);
    area.appendChild(row);
  });

  area.scrollTop = area.scrollHeight;
}

function setReplyTarget(msg) {
  state.replyingTo = msg;
  $("replyTargetSender").textContent = msg.senderId === state.myUserId ? "Replying to yourself" : `Replying to ${msg.senderName || msg.senderId}`;
  $("replyTargetText").textContent = msg.text || (msg.kind === "voice" ? "Voice message" : "Photo");
  $("replyPreviewBar").classList.remove("hidden");
}

function openMessageActionSheet(msg) {
  state.selectedMsgForAction = msg;
  const isMine = msg.senderId === state.myUserId;
  const within15Min = isMine && msg.kind !== "voice" && msg.kind !== "photo" && (Date.now() - (msg.createdAt || 0) <= 15 * 60 * 1000);
  $("actEditMsgBtn").classList.toggle("hidden", !within15Min);
  $("actDeleteForEveryoneBtn").classList.toggle("hidden", !isMine);
  $("msgActionSheet").classList.remove("hidden");
  pushNavState("msgActionSheet");
}

async function syncUpdatedMessage(roomId, msgId, updater) {
  const list = [...(state.messagesByRoom.get(roomId) || [])];
  const idx = list.findIndex((item) => item.id === msgId || (item.docId && item.docId === msgId));
  if (idx === -1) return null;
  const updated = { ...list[idx], ...updater(list[idx]) };
  list[idx] = updated;
  saveLocalMessages(roomId, list);
  renderRoomMessages(roomId, list);

  if (firebaseReady && db && updated.docId) {
    try {
      await db.collection("messages").doc(updated.docId).set(updated, { merge: true });
    } catch {}
  }
  return updated;
}

async function sendMessagePayload({ text = "", kind = "text", audioData = "", photoData = "", durationLabel = "" }) {
  if (!state.loggedIn) return showLoginCard();
  const roomId = getRoomId(state.myUserId, state.activePeerId);
  const msgId = "m_" + Date.now() + "_" + Math.random().toString(36).slice(2, 6);

  const payload = {
    id: msgId,
    roomId,
    senderId: state.myUserId,
    senderName: state.myName,
    receiverId: state.activePeerId,
    kind,
    text,
    audioData,
    photoData,
    durationLabel,
    replyToText: state.replyingTo ? (state.replyingTo.text || (state.replyingTo.kind === "voice" ? "Voice message" : "Photo")) : "",
    deletedFor: [],
    deletedForEveryone: false,
    editedAt: 0,
    time: nowTimeLabel(),
    createdAt: Date.now()
  };

  state.replyingTo = null;
  $("replyPreviewBar").classList.add("hidden");

  const next = [...(state.messagesByRoom.get(roomId) || []), payload];
  saveLocalMessages(roomId, next);
  renderRoomMessages(roomId, next);
  renderThreadsList();
  renderStoriesBar();

  if (firebaseReady && db) {
    try {
      const ref = await db.collection("messages").add(payload);
      payload.docId = ref.id;
      saveLocalMessages(roomId, next);
    } catch (e) {
      console.warn("Firestore send warning:", e);
    }
  }
}

/* Messenger-Style Voice Recording Controls */
async function startMessengerVoiceRecorder() {
  if (!state.loggedIn) return showLoginCard();
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.audioChunks = [];
    state.pendingAudioDataUrl = "";
    state.mediaRecorder = new MediaRecorder(stream);
    state.mediaRecorder.ondataavailable = (e) => state.audioChunks.push(e.data);
    state.mediaRecorder.onstop = () => {
      const blob = new Blob(state.audioChunks, { type: "audio/webm" });
      const reader = new FileReader();
      reader.onloadend = () => {
        if (typeof reader.result === "string") state.pendingAudioDataUrl = reader.result;
      };
      reader.readAsDataURL(blob);
      stream.getTracks().forEach((t) => t.stop());
    };
    state.mediaRecorder.start();
    state.isRecordingVoice = true;
    state.voiceTimerSec = 0;
    $("mvTimerLabel").textContent = "0:00";
    $("standardComposerBar").classList.add("hidden");
    $("messengerVoiceBar").classList.remove("hidden");

    clearInterval(state.voiceTimerId);
    state.voiceTimerId = setInterval(() => {
      state.voiceTimerSec += 1;
      const m = Math.floor(state.voiceTimerSec / 60);
      const s = String(state.voiceTimerSec % 60).padStart(2, "0");
      $("mvTimerLabel").textContent = `${m}:${s}`;
    }, 1000);
  } catch {
    showToast("Microphone permission required");
  }
}

function stopVoiceRecorderOnly() {
  clearInterval(state.voiceTimerId);
  if (state.mediaRecorder && state.isRecordingVoice) {
    try { state.mediaRecorder.stop(); } catch {}
    state.isRecordingVoice = false;
  }
}

function discardMessengerVoice() {
  stopVoiceRecorderOnly();
  state.pendingAudioDataUrl = "";
  $("messengerVoiceBar").classList.add("hidden");
  $("standardComposerBar").classList.remove("hidden");
}

function sendMessengerVoiceNow() {
  const dur = $("mvTimerLabel").textContent || "0:01";
  stopVoiceRecorderOnly();
  setTimeout(async () => {
    if (state.pendingAudioDataUrl) {
      await sendMessagePayload({ kind: "voice", audioData: state.pendingAudioDataUrl, durationLabel: dur });
      state.pendingAudioDataUrl = "";
    }
    $("messengerVoiceBar").classList.add("hidden");
    $("standardComposerBar").classList.remove("hidden");
  }, 180);
}

/* PeerJS Calling with Speaker Highlight & Mute/Unmute Icon Switch */
function setMuteUI(muted) {
  state.micMuted = Boolean(muted);
  if (state.localStream) {
    state.localStream.getAudioTracks().forEach((t) => (t.enabled = !state.micMuted));
  }
  $("micOnSvg").classList.toggle("hidden", state.micMuted);
  $("micOffSvg").classList.toggle("hidden", !state.micMuted);
  $("muteIconWrap").classList.toggle("muted-active", state.micMuted);
  $("muteMicLabel").textContent = state.micMuted ? "Unmute" : "Mute";
}

function setSpeakerUI(boosted) {
  state.speakerBoosted = Boolean(boosted);
  $("speakerRoundBtn").classList.toggle("speaker-active", state.speakerBoosted);
  $("speakerStateLabel").textContent = state.speakerBoosted ? "Speaker On" : "Speaker";
  const audioEl = $("remoteAudio");
  if (audioEl) {
    audioEl.volume = state.speakerBoosted ? 1.0 : 0.7;
  }
}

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

  state.peer.on("call", (incomingCall) => {
    const callerId = incomingCall.peer.replace("kotha_peer_", "");
    const known = state.usersMap.get(callerId) || {};
    state.pendingIncomingCall = incomingCall;
    openCallScreenUI(known.name || callerId, callerId, "Incoming Call...", known.photoData || "", true);
  });
}

async function acceptIncomingCall() {
  if (!state.pendingIncomingCall) return;
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.localStream = stream;
    const callObj = state.pendingIncomingCall;
    state.pendingIncomingCall = null;
    $("incomingCallPromptRow").classList.add("hidden");
    $("callStatusBadge").textContent = "Connected";
    callObj.answer(stream);
    attachActiveCall(callObj, callObj.peer.replace("kotha_peer_", ""), "incoming");
  } catch {
    showToast("Microphone permission required");
  }
}

function declineIncomingCall() {
  if (state.pendingIncomingCall) {
    const callerId = state.pendingIncomingCall.peer.replace("kotha_peer_", "");
    try { state.pendingIncomingCall.close(); } catch {}
    state.pendingIncomingCall = null;
    recordCallEvent(callerId, callerId, "incoming", 0);
  }
  finishCallCleanup();
}

function attachActiveCall(callObj, peerId, direction) {
  state.activeCall = callObj;
  state.callDirection = direction;
  callObj.on("stream", (remoteStream) => {
    const audioEl = $("remoteAudio");
    if (audioEl) {
      audioEl.srcObject = remoteStream;
      audioEl.play().catch(() => {});
    }
  });
  callObj.on("close", () => {
    recordCallEvent(peerId, peerId, direction, state.callSeconds);
    finishCallCleanup();
  });
  callObj.on("error", () => finishCallCleanup());
}

async function startLiveCall(peerId, peerName) {
  if (!state.loggedIn) return showLoginCard();
  const cleanPeer = sanitizeId(peerId);
  if (!cleanPeer) return showToast("Select a user to call");
  const known = state.usersMap.get(cleanPeer) || {};
  const label = known.name || peerName || cleanPeer;

  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.localStream = stream;
    openCallScreenUI(label, cleanPeer, "Calling...", known.photoData || "", false);
    if (!state.peer || state.peer.destroyed) initPeerConnection();

    const place = () => {
      if (!state.peer) return;
      const callObj = state.peer.call("kotha_peer_" + cleanPeer, stream);
      if (callObj) {
        $("callStatusBadge").textContent = "Connected";
        attachActiveCall(callObj, cleanPeer, "outgoing");
      }
    };

    if (state.peerOpen) place();
    else if (state.peer) state.peer.once("open", place);
  } catch {
    showToast("Microphone permission needed for call");
  }
}

function openCallScreenUI(labelName, handleId, statusText, photoData, isIncoming) {
  $("callModal").classList.remove("hidden");
  $("callPeerName").textContent = labelName;
  $("callPeerHandle").textContent = `@${handleId}`;
  $("callStatusBadge").textContent = statusText;
  $("incomingCallPromptRow").classList.toggle("hidden", !isIncoming);
  renderAvatarInto($("callPeerAvatar"), photoData, labelName);
  setMuteUI(false);
  setSpeakerUI(false);

  state.callSeconds = 0;
  $("callTimerLabel").textContent = "00:00";
  clearInterval(state.callTimerId);
  state.callTimerId = setInterval(() => {
    state.callSeconds += 1;
    const mm = String(Math.floor(state.callSeconds / 60)).padStart(2, "0");
    const ss = String(state.callSeconds % 60).padStart(2, "0");
    $("callTimerLabel").textContent = `${mm}:${ss}`;
  }, 1000);
  pushNavState("callModal");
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

async function resolveEmail(identifier) {
  const trimmed = String(identifier || "").trim();
  if (isValidEmail(trimmed)) return trimmed.toLowerCase();
  const cleanId = sanitizeId(trimmed);
  if (!cleanId || !db) return "";
  const doc = await db.collection("users").doc(cleanId).get();
  if (!doc.exists) return "";
  return String((doc.data() || {}).email || "").trim().toLowerCase();
}

async function handleLogin() {
  if (state.authBusy || !firebaseReady || !auth || !db) return;
  const idRaw = ($("loginIdentifierInput").value || "").trim();
  const pw = $("loginPasswordInput").value || "";
  if (!idRaw || pw.length < 6) return showToast("Enter User ID/Email and Password");

  state.authBusy = true;
  $("loginSubmitBtn").disabled = true;
  try {
    let email = "";
    try { email = await resolveEmail(idRaw); } catch { email = isValidEmail(idRaw) ? idRaw.toLowerCase() : ""; }
    if (!email) return showToast("Account not found");

    const cred = await auth.signInWithEmailAndPassword(email, pw);
    const uid = cred.user.uid;
    const fallbackId = sanitizeId(idRaw.split("@")[0] || "user_" + uid.slice(0, 6));
    let profile = { uid, userId: fallbackId, name: fallbackId, email, online: true };

    try {
      const snap = await db.collection("users").where("uid", "==", uid).limit(1).get();
      if (!snap.empty) {
        const d = snap.docs[0].data() || {};
        const docId = sanitizeId(d.userId || snap.docs[0].id) || fallbackId;
        profile = { ...d, uid, userId: docId, name: d.name || docId, email, online: true };
        await db.collection("users").doc(docId).set(profile, { merge: true });
      }
    } catch {}

    await applySession(profile);
  } catch (err) {
    showToast((err && err.message) || "Login failed");
  } finally {
    state.authBusy = false;
    $("loginSubmitBtn").disabled = false;
  }
}

async function handleSignup() {
  if (state.authBusy || !firebaseReady || !auth || !db) return;
  const name = ($("signupNameInput").value || "").trim();
  const email = ($("signupEmailInput").value || "").trim().toLowerCase();
  const userId = sanitizeId($("signupUserIdInput").value || "");
  const pw = $("signupPasswordInput").value || "";

  if (name.length < 2) return showToast("Enter Display Name");
  if (!isValidEmail(email)) return showToast("Enter valid Email");
  if (userId.length < 3) return showToast("User ID must be at least 3 chars");
  if (pw.length < 6) return showToast("Password must be at least 6 chars");

  state.authBusy = true;
  $("signupSubmitBtn").disabled = true;
  try {
    const existing = await db.collection("users").doc(userId).get();
    if (existing.exists) return showToast(`@${userId} already exists`);

    const cred = await auth.createUserWithEmailAndPassword(email, pw);
    const profile = {
      uid: cred.user.uid,
      userId,
      name,
      email,
      photoData: state.prefs.photoData || "",
      bio: state.prefs.bio || "",
      online: true,
      createdAt: Date.now(),
      updatedAt: Date.now()
    };
    await db.collection("users").doc(userId).set(profile);
    await applySession(profile);
  } catch (err) {
    showToast((err && err.message) || "Signup failed");
  } finally {
    state.authBusy = false;
    $("signupSubmitBtn").disabled = false;
  }
}

async function restoreChatsForUser(userId) {
  if (!firebaseReady || !db || !userId) return;
  try {
    const [sent, recv] = await Promise.all([
      db.collection("messages").where("senderId", "==", userId).limit(120).get(),
      db.collection("messages").where("receiverId", "==", userId).limit(120).get()
    ]);
    const grouped = new Map();
    const put = (doc) => {
      const m = doc.data();
      if (!m || !m.roomId) return;
      if (!grouped.has(m.roomId)) grouped.set(m.roomId, []);
      grouped.get(m.roomId).push({ ...m, docId: doc.id });
    };
    sent.forEach(put);
    recv.forEach(put);
    grouped.forEach((arr, rid) => {
      arr.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
      saveLocalMessages(rid, arr);
    });
  } catch {}
}

function listenToCollections() {
  if (!firebaseReady || !db) return;
  if (state.unsubscribeUsers) state.unsubscribeUsers();
  state.unsubscribeUsers = db.collection("users").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const d = doc.data() || {};
      const uid = sanitizeId(d.userId || doc.id);
      if (uid) state.usersMap.set(uid, { ...d, userId: uid });
    });
    renderContactsList();
    renderEveryoneList();
    renderStoriesBar();
    renderThreadsList();
  });

  if (state.unsubscribeStories) state.unsubscribeStories();
  state.unsubscribeStories = db.collection("stories").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const st = doc.data();
      const uid = sanitizeId(doc.id);
      if (uid && st) state.storiesMap.set(uid, st);
    });
    renderStoriesBar();
  });
}

async function applySession(profile) {
  state.loggedIn = true;
  state.authUid = profile.uid || "";
  state.myUserId = sanitizeId(profile.userId);
  state.myName = profile.name || state.myUserId;
  state.myEmail = profile.email || "";
  if (profile.photoData) state.prefs.photoData = profile.photoData;
  if (profile.bio) state.prefs.bio = profile.bio;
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
  await restoreChatsForUser(state.myUserId);
  listenToCollections();
  initPeerConnection();
  renderStoriesBar();
  renderThreadsList();
  renderContactsList();
  renderEveryoneList();
  renderCallHistoryList();
}

async function handleLogout() {
  try {
    if (firebaseReady && db && state.myUserId) {
      await db.collection("users").doc(state.myUserId).set({ online: false }, { merge: true });
    }
    if (firebaseReady && auth) await auth.signOut();
  } catch {}
  state.loggedIn = false;
  $("settingsMainScreen").classList.add("hidden");
  showLoginCard();
}

function switchMainTab(tabId) {
  document.querySelectorAll(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.tab === tabId));
  document.querySelectorAll(".page-view").forEach((p) => p.classList.toggle("active", p.id === tabId));
  if (tabId === "tabFindFriend") renderEveryoneList();
  if (tabId === "tabCallHistory") renderCallHistoryList();
}

function bindUIEvents() {
  document.querySelectorAll(".nav-item").forEach((btn) => {
    btn.addEventListener("click", () => switchMainTab(btn.dataset.tab));
  });

  // Top Profile/Me button -> Settings screen
  $("openProfileSettingsBtn").addEventListener("click", () => {
    updateProfileUI();
    $("settingsMainScreen").classList.remove("hidden");
    pushNavState("settingsMainScreen");
  });
  $("closeSettingsMainBtn").addEventListener("click", () => $("settingsMainScreen").classList.add("hidden"));
  $("openEditProfileCard").addEventListener("click", (e) => {
    if (e.target.closest("#meQuickPhotoBtn")) return;
    openSubPage("editProfilePage");
  });

  document.querySelectorAll("[data-open-subpage]").forEach((btn) => {
    btn.addEventListener("click", () => openSubPage(btn.dataset.openSubpage));
  });
  $("closeSubPageBtn").addEventListener("click", () => $("subPageScreen").classList.add("hidden"));
  $("saveAllProfileBtn").addEventListener("click", saveAllSettingsTogether);
  $("savePrivacyBtn").addEventListener("click", saveAllSettingsTogether);
  $("saveAppearanceBtn").addEventListener("click", saveAllSettingsTogether);

  // Gallery photo picker
  const openGallery = () => $("galleryPhotoInput").click();
  $("changePhotoBtn").addEventListener("click", openGallery);
  $("meQuickPhotoBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    openSubPage("editProfilePage");
    setTimeout(openGallery, 100);
  });
  $("galleryPhotoInput").addEventListener("change", (e) => {
    if (e.target.files && e.target.files[0]) handleGalleryAvatarFile(e.target.files[0]);
  });

  $("epDisplayName").addEventListener("input", (e) => ($("epNameCount").textContent = `${e.target.value.length}/50`));
  $("epBio").addEventListener("input", (e) => ($("epBioCount").textContent = `${e.target.value.length}/150`));

  // Delete chat history actions
  $("deleteActiveChatHistoryBtn").addEventListener("click", () => {
    const rid = getRoomId(state.myUserId, state.activePeerId);
    saveLocalMessages(rid, []);
    renderRoomMessages(rid, []);
    renderThreadsList();
    showToast("Active chat history deleted");
  });
  $("deleteAllChatHistoryBtn").addEventListener("click", () => {
    state.messagesByRoom.clear();
    safeSetStorage(STORAGE_KEYS.messages, "{}");
    renderThreadsList();
    showToast("All chat history deleted");
  });

  // Stories
  $("openStoryCreatorBtn").addEventListener("click", openStoryCreator);
  $("closeStoryScreenBtn").addEventListener("click", () => $("storyScreen").classList.add("hidden"));
  document.querySelectorAll(".story-type-btn").forEach((btn) => {
    btn.addEventListener("click", () => setStoryComposeType(btn.dataset.stype));
  });
  $("pickStoryGalleryBtn").addEventListener("click", () => $("storyMediaFileInput").click());
  $("storyMediaFileInput").addEventListener("change", (e) => {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (ev) => {
      state.pendingStoryMediaData = ev.target.result;
      state.pendingStoryMediaKind = file.type.startsWith("video/") ? "video" : "image";
      $("storyMediaPreviewWrap").classList.remove("hidden");
      if (state.pendingStoryMediaKind === "video") {
        $("storyPreviewImg").classList.add("hidden");
        $("storyPreviewVideo").classList.remove("hidden");
        $("storyPreviewVideo").src = state.pendingStoryMediaData;
      } else {
        $("storyPreviewVideo").classList.add("hidden");
        $("storyPreviewImg").classList.remove("hidden");
        $("storyPreviewImg").src = state.pendingStoryMediaData;
      }
    };
    reader.readAsDataURL(file);
  });
  $("publishStoryBtn").addEventListener("click", publishCurrentStory);

  // Search & Find Friend
  $("openSearchBtn").addEventListener("click", () => {
    $("searchScreen").classList.remove("hidden");
    $("globalSearchInput").value = "";
    $("globalSearchInput").focus();
    pushNavState("searchScreen");
  });
  $("fabNewChatBtn").addEventListener("click", () => switchMainTab("tabFindFriend"));
  $("closeSearchBtn").addEventListener("click", () => $("searchScreen").classList.add("hidden"));
  $("globalSearchInput").addEventListener("input", (e) => {
    const q = (e.target.value || "").trim().toLowerCase();
    const box = $("searchResultsBox");
    box.innerHTML = "";
    getAllOtherUsers()
      .filter((u) => !q || u.userId.includes(q) || (u.name || "").toLowerCase().includes(q))
      .forEach((u) => {
        const row = document.createElement("div");
        row.className = "contact-item-card";
        row.innerHTML = `<div class="contact-av">${u.photoData ? `<img src="${u.photoData}" />` : (u.name || u.userId).slice(0, 2).toUpperCase()}</div><div class="contact-info"><div class="contact-name">${u.name || u.userId}</div><div class="contact-sub">@${u.userId}</div></div>`;
        row.addEventListener("click", () => {
          $("searchScreen").classList.add("hidden");
          openChatWithUser(u.userId, u.name || u.userId);
        });
        box.appendChild(row);
      });
  });
  $("findFriendFilterInput").addEventListener("input", renderEveryoneList);

  $("cNewContact").addEventListener("click", () => $("openSearchBtn").click());
  $("cEditMyId").addEventListener("click", () => openSubPage("editProfilePage"));
  $("sortStatusBtn").addEventListener("click", () => {
    state.sortByOnline = !state.sortByOnline;
    renderContactsList();
  });
  $("clearCallHistoryBtn").addEventListener("click", () => {
    state.callLogs = [];
    safeSetStorage(STORAGE_KEYS.callLogs, "[]");
    renderCallHistoryList();
  });

  // Chat composer & voice
  $("backFromChatBtn").addEventListener("click", () => $("chatScreen").classList.add("hidden"));
  $("sendTextBtn").addEventListener("click", async () => {
    const txt = ($("chatTextInput").value || "").trim();
    if (!txt) return;
    $("chatTextInput").value = "";
    await sendMessagePayload({ text: txt, kind: "text" });
  });
  $("chatTextInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") $("sendTextBtn").click();
  });
  $("stickerQuickBtn").addEventListener("click", () => sendMessagePayload({ text: "👍", kind: "text" }));
  $("voiceRecordBtn").addEventListener("click", startMessengerVoiceRecorder);
  $("mvDiscardBtn").addEventListener("click", discardMessengerVoice);
  $("mvStopRecordBtn").addEventListener("click", stopVoiceRecorderOnly);
  $("mvSendBtn").addEventListener("click", sendMessengerVoiceNow);

  $("photoAttachBtn").addEventListener("click", () => $("chatPhotoInput").click());
  $("chatPhotoInput").addEventListener("change", (e) => {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (ev) => {
      if (typeof ev.target.result === "string") {
        sendMessagePayload({ kind: "photo", photoData: ev.target.result });
      }
    };
    reader.readAsDataURL(file);
  });

  $("cancelReplyBtn").addEventListener("click", () => {
    state.replyingTo = null;
    $("replyPreviewBar").classList.add("hidden");
  });

  // Message actions: Edit (<15m), Delete for me, Delete for everyone, Forward
  $("closeMsgActionSheetBtn").addEventListener("click", () => $("msgActionSheet").classList.add("hidden"));
  $("actReplyMsgBtn").addEventListener("click", () => {
    $("msgActionSheet").classList.add("hidden");
    if (state.selectedMsgForAction) setReplyTarget(state.selectedMsgForAction);
  });

  $("actEditMsgBtn").addEventListener("click", () => {
    const m = state.selectedMsgForAction;
    $("msgActionSheet").classList.add("hidden");
    if (!m) return;
    state.editingMsg = m;
    $("editMsgInput").value = m.text || "";
    $("editMsgBar").classList.remove("hidden");
  });

  $("confirmEditMsgBtn").addEventListener("click", async () => {
    if (!state.editingMsg) return;
    const nextTxt = ($("editMsgInput").value || "").trim();
    if (!nextTxt) return;
    const rid = getRoomId(state.myUserId, state.activePeerId);
    await syncUpdatedMessage(rid, state.editingMsg.id, () => ({ text: nextTxt, editedAt: Date.now() }));
    state.editingMsg = null;
    $("editMsgBar").classList.add("hidden");
  });

  $("cancelEditMsgBtn").addEventListener("click", () => {
    state.editingMsg = null;
    $("editMsgBar").classList.add("hidden");
  });

  $("actDeleteForMeBtn").addEventListener("click", async () => {
    const m = state.selectedMsgForAction;
    $("msgActionSheet").classList.add("hidden");
    if (!m) return;
    const rid = getRoomId(state.myUserId, state.activePeerId);
    await syncUpdatedMessage(rid, m.id, (cur) => ({
      deletedFor: Array.from(new Set([...(cur.deletedFor || []), state.myUserId]))
    }));
  });

  $("actDeleteForEveryoneBtn").addEventListener("click", async () => {
    const m = state.selectedMsgForAction;
    $("msgActionSheet").classList.add("hidden");
    if (!m) return;
    const rid = getRoomId(state.myUserId, state.activePeerId);
    await syncUpdatedMessage(rid, m.id, () => ({
      deletedForEveryone: true,
      text: "",
      audioData: "",
      photoData: ""
    }));
  });

  $("actForwardMsgBtn").addEventListener("click", () => {
    state.forwardingMsg = state.selectedMsgForAction;
    $("msgActionSheet").classList.add("hidden");
    const listBox = $("forwardUserList");
    listBox.innerHTML = "";
    getAllOtherUsers().forEach((u) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "sheet-btn";
      b.textContent = `${u.name || u.userId} (@${u.userId})`;
      b.addEventListener("click", async () => {
        $("forwardPickerSheet").classList.add("hidden");
        const targetRoom = getRoomId(state.myUserId, u.userId);
        const fwd = {
          id: "fwd_" + Date.now(),
          roomId: targetRoom,
          senderId: state.myUserId,
          senderName: state.myName,
          receiverId: u.userId,
          kind: state.forwardingMsg.kind || "text",
          text: state.forwardingMsg.text || "",
          audioData: state.forwardingMsg.audioData || "",
          photoData: state.forwardingMsg.photoData || "",
          time: nowTimeLabel(),
          createdAt: Date.now()
        };
        const arr = [...(state.messagesByRoom.get(targetRoom) || []), fwd];
        saveLocalMessages(targetRoom, arr);
        if (firebaseReady && db) await db.collection("messages").add(fwd).catch(() => {});
        showToast(`Forwarded to @${u.userId}`);
      });
      listBox.appendChild(b);
    });
    $("forwardPickerSheet").classList.remove("hidden");
  });

  $("closeForwardSheetBtn").addEventListener("click", () => $("forwardPickerSheet").classList.add("hidden"));

  // Chat Settings
  $("openChatSettingsBtn").addEventListener("click", () => {
    const known = state.usersMap.get(state.activePeerId) || {};
    $("settingsAvatar").textContent = (known.name || state.activePeerName || "U").slice(0, 1).toUpperCase();
    $("settingsPeerName").textContent = known.name || state.activePeerName;
    $("settingsPeerHandle").textContent = `@${state.activePeerId}`;
    $("chatSettingsScreen").classList.remove("hidden");
    pushNavState("chatSettingsScreen");
  });
  $("backFromSettingsBtn").addEventListener("click", () => $("chatSettingsScreen").classList.add("hidden"));
  $("clearHistoryBtn").addEventListener("click", () => $("deleteActiveChatHistoryBtn").click());

  // Calls
  $("chatAudioCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("headerCallBtn").addEventListener("click", () => startLiveCall(state.activePeerId, state.activePeerName));
  $("acceptIncomingCallBtn").addEventListener("click", acceptIncomingCall);
  $("declineIncomingCallBtn").addEventListener("click", declineIncomingCall);
  $("endCallBtn").addEventListener("click", () => {
    if (state.activeCall) {
      recordCallEvent(state.activePeerId, state.activePeerName, state.callDirection || "outgoing", state.callSeconds);
    }
    finishCallCleanup();
  });
  $("muteMicBtn").addEventListener("click", () => setMuteUI(!state.micMuted));
  $("speakerToggleBtn").addEventListener("click", () => setSpeakerUI(!state.speakerBoosted));

  // Auth
  $("switchToSignupBtn").addEventListener("click", showSignupCard);
  $("switchToLoginBtn").addEventListener("click", showLoginCard);
  $("loginSubmitBtn").addEventListener("click", handleLogin);
  $("signupSubmitBtn").addEventListener("click", handleSignup);
  $("logoutBtn").addEventListener("click", handleLogout);
  $("toggleLoginPassBtn").addEventListener("click", () => {
    const el = $("loginPasswordInput");
    el.type = el.type === "password" ? "text" : "password";
  });
  $("toggleSignupPassBtn").addEventListener("click", () => {
    const el = $("signupPasswordInput");
    el.type = el.type === "password" ? "text" : "password";
  });
}

function initApp() {
  if (typeof document === "undefined") return;
  loadPrefs();
  loadLocalData();
  syncThemeWithSystem();

  if (typeof window !== "undefined" && window.matchMedia) {
    window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", syncThemeWithSystem);
  }

  bindUIEvents();
  setupBackGuard();
  updateProfileUI();
  renderStoriesBar();
  renderThreadsList();
  renderContactsList();
  renderEveryoneList();
  renderCallHistoryList();
  showLoginCard();

  if (firebaseReady && auth && db) {
    auth.onAuthStateChanged(async (user) => {
      if (!user) {
        state.loggedIn = false;
        showLoginCard();
        return;
      }
      const fallbackId = sanitizeId((user.email || "").split("@")[0] || "user_" + user.uid.slice(0, 6));
      let profile = { uid: user.uid, userId: fallbackId, name: state.myName || fallbackId, email: (user.email || "").toLowerCase(), online: true };
      try {
        const snap = await db.collection("users").where("uid", "==", user.uid).limit(1).get();
        if (!snap.empty) {
          const d = snap.docs[0].data() || {};
          profile = { ...profile, ...d, userId: sanitizeId(d.userId || snap.docs[0].id) || fallbackId };
        }
      } catch {}
      await applySession(profile);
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
