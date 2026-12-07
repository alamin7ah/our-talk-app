are const firebaseConfig = {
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

function safeGet(key) {
  try {
    if (typeof localStorage !== "undefined" && localStorage) return localStorage.getItem(key);
  } catch {}
  return memoryStorage.has(key) ? memoryStorage.get(key) : null;
}

function safeSet(key, val) {
  memoryStorage.set(key, String(val));
  try {
    if (typeof localStorage !== "undefined" && localStorage) localStorage.setItem(key, String(val));
  } catch {}
}

const STORAGE_KEYS = {
  messages: "duotalk_msgs_v5",
  prefs: "duotalk_prefs_v5",
  callLogs: "duotalk_calls_v5",
  stories: "duotalk_stories_v5",
  groups: "duotalk_groups_v5"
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
  phone: "",
  location: "Bangladesh",
  photoData: "",
  showOnline: true,
  soundAlerts: true,
  darkTheme: false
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
  activeGroupId: "",
  sortByOnline: false,
  usersMap: new Map(),
  messagesByRoom: new Map(),
  callLogs: [],
  storiesMap: new Map(),
  groupsList: [],
  unsubscribeUsers: null,
  unsubscribeMessages: null,
  unsubscribeStories: null,
  mediaRecorder: null,
  audioChunks: [],
  isRecordingVoice: false,
  voicePaused: false,
  voiceSec: 0,
  voiceTimerId: null,
  pendingAudioUrl: "",
  replyingTo: null,
  selectedMsg: null,
  forwardingMsg: null,
  storyTool: "text",
  storyMediaData: "",
  storyMediaKind: "text",
  storyMusicTitle: "",
  peer: null,
  peerOpen: false,
  pendingCall: null,
  activeCall: null,
  callDirection: "outgoing",
  localStream: null,
  callTimerId: null,
  callSec: 0,
  micMuted: false,
  speakerOn: false,
  ringtoneInterval: null,
  audioCtx: null,
  alertContext: null,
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
  showToast._t = setTimeout(() => el.classList.add("hidden"), 2500);
}

/* Central Navigation Stack & Back Guard */
const navStack = [];

function pushScreenToStack(closeFn) {
  if (typeof closeFn !== "function") return;
  navStack.push(closeFn);
  if (typeof window !== "undefined" && window.history && !state.handlingPopstate) {
    try {
      window.history.pushState({ duoPageStep: navStack.length, t: Date.now() }, "");
    } catch {}
  }
}

function openOverlayScreen(elId, onCloseExtra) {
  const el = $(elId);
  if (!el) return;
  el.classList.remove("hidden");
  pushScreenToStack(() => {
    if (typeof onCloseExtra === "function") {
      try { onCloseExtra(); } catch {}
    }
    el.classList.add("hidden");
  });
}

function closeOverlayScreen(elId) {
  const el = $(elId);
  if (el) el.classList.add("hidden");
}

function closeTopScreenFromStack() {
  while (navStack.length > 0) {
    const closeFn = navStack.pop();
    if (typeof closeFn === "function") {
      closeFn();
      return true;
    }
  }

  const activeTab = document.querySelector(".page-view.active");
  if (activeTab && activeTab.id !== "tabHome") {
    switchTab("tabHome");
    return true;
  }

  return false;
}

function setupBackGuard() {
  if (typeof window === "undefined" || !window.history) return;
  try {
    window.history.replaceState({ duoRoot: true }, "");
    window.history.pushState({ duoGuard: true }, "");
  } catch {}

  window.addEventListener("popstate", () => {
    state.handlingPopstate = true;
    try {
      const movedBack = closeTopScreenFromStack();
      try {
        window.history.pushState({ duoGuard: true, t: Date.now() }, "");
      } catch {}

      if (!movedBack) {
        state.homeBackCount += 1;
        if (state.homeBackCount === 1) {
          showToast("Press Back again to exit");
          clearTimeout(setupBackGuard._t);
          setupBackGuard._t = setTimeout(() => {
            state.homeBackCount = 0;
          }, 2200);
        } else {
          state.homeBackCount = 0;
          if (typeof window.history.go === "function") {
            window.history.go(-2);
          }
        }
      } else {
        state.homeBackCount = 0;
      }
    } finally {
      setTimeout(() => {
        state.handlingPopstate = false;
      }, 60);
    }
  });
}

/* Ringtone & Unique Message Sound */
function ensureAudioContext() {
  if (typeof window === "undefined") return null;
  const Ctx = window.AudioContext || window.webkitAudioContext;
  if (!Ctx) return null;
  if (!state.audioCtx) state.audioCtx = new Ctx();
  if (state.audioCtx.state === "suspended") state.audioCtx.resume().catch(() => {});
  return state.audioCtx;
}

function playUniqueMessageSound() {
  if (!state.prefs.soundAlerts) return;
  const ctx = ensureAudioContext();
  if (!ctx) return;
  const now = ctx.currentTime;
  [660, 880].forEach((freq, i) => {
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = "sine";
    osc.frequency.setValueAtTime(freq, now + i * 0.09);
    gain.gain.setValueAtTime(0.08, now + i * 0.09);
    gain.gain.exponentialRampToValueAtTime(0.001, now + i * 0.09 + 0.16);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now + i * 0.09);
    osc.stop(now + i * 0.09 + 0.17);
  });
}

function startCallRingtoneLoop() {
  stopCallRingtoneLoop();
  if (!state.prefs.soundAlerts) return;
  const playChime = () => {
    const ctx = ensureAudioContext();
    if (!ctx) return;
    const now = ctx.currentTime;
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = "triangle";
    osc.frequency.setValueAtTime(587.33, now);
    osc.frequency.setValueAtTime(783.99, now + 0.18);
    gain.gain.setValueAtTime(0.1, now);
    gain.gain.exponentialRampToValueAtTime(0.001, now + 0.45);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now);
    osc.stop(now + 0.46);
  };
  playChime();
  state.ringtoneInterval = setInterval(playChime, 1800);
}

function stopCallRingtoneLoop() {
  clearInterval(state.ringtoneInterval);
  state.ringtoneInterval = null;
}

function triggerRichAlert({ title, body, peerId, peerName, kind }) {
  state.alertContext = { peerId, peerName, kind };
  if ($("alertBannerTitle")) $("alertBannerTitle").textContent = title || "Duo Talk Alert";
  if ($("alertBannerBody")) $("alertBannerBody").textContent = body || "";
  if ($("alertBanner")) $("alertBanner").classList.remove("hidden");

  if (typeof Notification !== "undefined" && Notification.permission === "granted") {
    try {
      new Notification(title || "Duo Talk", { body: body || "" });
    } catch {}
  }
}

/* Theme */
function applyTheme() {
  const isDark = Boolean(state.prefs.darkTheme);
  if (typeof document !== "undefined" && document.body) {
    document.body.classList.toggle("dark-mode", isDark);
  }
  if ($("darkThemeSwitch")) $("darkThemeSwitch").checked = isDark;
  if ($("themeModeHint")) $("themeModeHint").textContent = isDark ? "Dark theme active" : "Light theme by default";
  if ($("metaThemeColor")) $("metaThemeColor").setAttribute("content", isDark ? "#0e1b33" : "#f3f9ff");
}

function loadPrefs() {
  try {
    state.prefs = { ...defaultPrefs, ...JSON.parse(safeGet(STORAGE_KEYS.prefs) || "{}") };
  } catch {
    state.prefs = { ...defaultPrefs };
  }
}

function savePrefs() {
  safeSet(STORAGE_KEYS.prefs, JSON.stringify(state.prefs));
}

function nowTimeLabel() {
  return new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

function getRoomId(uidA, uidB) {
  return [sanitizeId(uidA), sanitizeId(uidB)].sort().join("__");
}

function loadLocalData() {
  try {
    const m = JSON.parse(safeGet(STORAGE_KEYS.messages) || "{}");
    Object.entries(m).forEach(([rid, arr]) => {
      if (Array.isArray(arr)) state.messagesByRoom.set(rid, arr);
    });
  } catch {}
  try { state.callLogs = JSON.parse(safeGet(STORAGE_KEYS.callLogs) || "[]") || []; } catch { state.callLogs = []; }
  try {
    const s = JSON.parse(safeGet(STORAGE_KEYS.stories) || "{}");
    Object.entries(s).forEach(([uid, obj]) => { if (obj) state.storiesMap.set(sanitizeId(uid), obj); });
  } catch {}
  try { state.groupsList = JSON.parse(safeGet(STORAGE_KEYS.groups) || "[]") || []; } catch { state.groupsList = []; }
}

function saveLocalMessages(roomId, list) {
  state.messagesByRoom.set(roomId, list);
  try {
    const raw = JSON.parse(safeGet(STORAGE_KEYS.messages) || "{}");
    raw[roomId] = list.slice(-150);
    safeSet(STORAGE_KEYS.messages, JSON.stringify(raw));
  } catch {}
}

/* Avatars & Profile */
function renderAvatarInto(el, photoData, fallbackName) {
  if (!el) return;
  const letter = (fallbackName || "U").slice(0, 1).toUpperCase();
  if (photoData) el.innerHTML = `<img src="${photoData}" alt="${fallbackName || "Avatar"}" />`;
  else el.textContent = letter;
}

function updateProfileUI() {
  const name = state.myName || "Alamin Ahmed";
  const handle = state.myUserId ? `@${state.myUserId}` : "@guest";
  if ($("meDisplayName")) $("meDisplayName").textContent = name;
  if ($("meDisplayUserId")) $("meDisplayUserId").textContent = handle;
  if ($("meOnlineStatusText")) $("meOnlineStatusText").textContent = state.prefs.showOnline ? "Online" : "Offline";
  renderAvatarInto($("meBigAvatar"), state.prefs.photoData, name);
  renderAvatarInto($("editProfileAvatarPreview"), state.prefs.photoData, name);
}

function handleGalleryAvatar(file) {
  if (!file) return;
  const reader = new FileReader();
  reader.onload = (ev) => {
    const img = new Image();
    img.onload = () => {
      const maxDim = 360;
      let { width, height } = img;
      if (width > height && width > maxDim) { height = Math.round((height * maxDim) / width); width = maxDim; }
      else if (height >= width && height > maxDim) { width = Math.round((width * maxDim) / height); height = maxDim; }
      const canvas = document.createElement("canvas");
      canvas.width = width;
      canvas.height = height;
      canvas.getContext("2d").drawImage(img, 0, 0, width, height);
      state.prefs.photoData = canvas.toDataURL("image/jpeg", 0.78);
      savePrefs();
      updateProfileUI();
      showToast("Photo selected");
    };
    img.src = ev.target.result;
  };
  reader.readAsDataURL(file);
}

async function saveAllSettings() {
  if ($("epDisplayName")) {
    const nextName = $("epDisplayName").value.trim();
    if (nextName.length >= 2) state.myName = nextName;
  }
  if ($("epPhone")) state.prefs.phone = $("epPhone").value.trim();
  if ($("epBio")) state.prefs.bio = $("epBio").value.trim();
  if ($("epLocation")) state.prefs.location = $("epLocation").value.trim();
  if ($("optShowOnline")) state.prefs.showOnline = $("optShowOnline").checked;
  if ($("optSoundAlerts")) state.prefs.soundAlerts = $("optSoundAlerts").checked;
  if ($("darkThemeSwitch")) state.prefs.darkTheme = $("darkThemeSwitch").checked;

  savePrefs();
  applyTheme();
  updateProfileUI();

  if (state.myUserId) {
    state.usersMap.set(state.myUserId, {
      ...(state.usersMap.get(state.myUserId) || {}),
      userId: state.myUserId,
      name: state.myName,
      phone: state.prefs.phone || "",
      photoData: state.prefs.photoData || "",
      bio: state.prefs.bio || "",
      online: Boolean(state.prefs.showOnline),
      updatedAt: Date.now()
    });
  }

  if (firebaseReady && db && state.myUserId) {
    try {
      await db.collection("users").doc(state.myUserId).set({
        name: state.myName,
        phone: state.prefs.phone || "",
        photoData: state.prefs.photoData || "",
        bio: state.prefs.bio || "",
        location: state.prefs.location || "",
        online: Boolean(state.prefs.showOnline),
        updatedAt: Date.now()
      }, { merge: true });
    } catch {}
  }

  renderThreadsList();
  renderGroupsAndContacts();
  renderFindPeopleList();
  renderStoriesRow();
  closeOverlayScreen("subPageScreen");
  showToast("Saved");
}

function openSubPage(pageId) {
  const titles = {
    editProfilePage: "Edit Profile",
    privacyPage: "Privacy & Security",
    aboutPage: "About Duo Talk"
  };
  if (!titles[pageId]) return;
  $("subPageTitle").textContent = titles[pageId];
  document.querySelectorAll(".subpage-panel").forEach((p) => p.classList.add("hidden"));
  $(`page_${pageId}`).classList.remove("hidden");

  if (pageId === "editProfilePage") {
    const nm = state.myName || "Alamin Ahmed";
    const bio = state.prefs.bio || "";
    $("epDisplayName").value = nm;
    $("epUserId").value = `@${state.myUserId || "alamin_7ah"}`;
    $("epPhone").value = state.prefs.phone || "";
    $("epBio").value = bio;
    $("epLocation").value = state.prefs.location || "Bangladesh";
    $("epNameCount").textContent = `${nm.length}/50`;
    $("epBioCount").textContent = `${bio.length}/150`;
  } else if (pageId === "privacyPage") {
    $("optShowOnline").checked = Boolean(state.prefs.showOnline);
    $("optSoundAlerts").checked = Boolean(state.prefs.soundAlerts);
  }

  openOverlayScreen("subPageScreen");
}

/* Story Studio */
function renderStoryToolOptions(tool) {
  state.storyTool = tool;
  document.querySelectorAll(".story-tool-card").forEach((b) => b.classList.toggle("active", b.dataset.stool === tool));
  const box = $("storyActiveOptionsBox");
  if (!box) return;

  if (tool === "text") {
    box.innerHTML = `<input type="text" id="storyTextInput" class="story-opt-input" placeholder="Type story text..." value="${$("storyTextOverlay").textContent}" />`;
    $("storyTextInput").addEventListener("input", (e) => {
      $("storyTextOverlay").textContent = e.target.value || "Your story text";
    });
  } else if (tool === "music") {
    box.innerHTML = `
      <div style="font-size:13px;font-weight:700;margin-bottom:6px;">Select Music Track</div>
      <div class="story-presets-row">
        <button type="button" class="preset-chip-btn" data-track="♪ Calm Breeze">Calm Breeze</button>
        <button type="button" class="preset-chip-btn" data-track="♪ Night Vibe">Night Vibe</button>
        <button type="button" class="preset-chip-btn" data-track="♪ Acoustic Beat">Acoustic Beat</button>
      </div>
    `;
    box.querySelectorAll("[data-track]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.storyMusicTitle = btn.dataset.track;
        $("storyMusicBadge").textContent = state.storyMusicTitle;
        $("storyMusicBadge").classList.remove("hidden");
      });
    });
  } else if (tool === "collage") {
    box.innerHTML = `
      <div style="font-size:13px;font-weight:700;margin-bottom:6px;">Collage Frame Style</div>
      <div class="story-presets-row">
        <button type="button" class="preset-chip-btn" data-bg="linear-gradient(135deg,#dbeafe,#eff6ff)">Sky Classic</button>
        <button type="button" class="preset-chip-btn" data-bg="linear-gradient(135deg,#bfdbfe,#60a5fa)">Ocean Mist</button>
        <button type="button" class="preset-chip-btn" data-bg="linear-gradient(135deg,#e0f2fe,#bae6fd)">Soft Cyan</button>
      </div>
    `;
    box.querySelectorAll("[data-bg]").forEach((btn) => {
      btn.addEventListener("click", () => {
        $("storyCanvasPreview").style.background = btn.dataset.bg;
      });
    });
  } else {
    box.innerHTML = `
      <div style="font-size:13px;font-weight:700;margin-bottom:6px;">Story Templates</div>
      <div class="story-presets-row">
        <button type="button" class="preset-chip-btn" data-tpl="Good vibes today">Good vibes today</button>
        <button type="button" class="preset-chip-btn" data-tpl="Online & ready to chat">Online &amp; ready to chat</button>
        <button type="button" class="preset-chip-btn" data-tpl="Catch me on Duo Talk">Catch me on Duo Talk</button>
      </div>
    `;
    box.querySelectorAll("[data-tpl]").forEach((btn) => {
      btn.addEventListener("click", () => {
        $("storyTextOverlay").textContent = btn.dataset.tpl;
      });
    });
  }
}

function openStoryStudio() {
  state.storyMediaData = "";
  state.storyMediaKind = "text";
  state.storyMusicTitle = "";
  $("storyPreviewImage").classList.add("hidden");
  $("storyPreviewVideo").classList.add("hidden");
  $("storyMusicBadge").classList.add("hidden");
  $("storyTextOverlay").textContent = "Your story text";
  renderStoryToolOptions("text");
  openOverlayScreen("storyStudioScreen");
}

function applyStoryToFeed() {
  if (!state.myUserId) return showToast("Login first");
  const obj = {
    userId: state.myUserId,
    text: $("storyTextOverlay").textContent || "",
    music: state.storyMusicTitle || "",
    mediaKind: state.storyMediaKind,
    mediaData: state.storyMediaData || "",
    time: nowTimeLabel(),
    createdAt: Date.now()
  };
  state.storiesMap.set(state.myUserId, obj);
  try {
    const raw = JSON.parse(safeGet(STORAGE_KEYS.stories) || "{}");
    raw[state.myUserId] = obj;
    safeSet(STORAGE_KEYS.stories, JSON.stringify(raw));
  } catch {}
  if (firebaseReady && db) db.collection("stories").doc(state.myUserId).set(obj).catch(() => {});
  renderStoriesRow();
  closeOverlayScreen("storyStudioScreen");
  showToast("Story shared");
}

function openStoryViewer(uid) {
  const st = state.storiesMap.get(sanitizeId(uid));
  if (!st) return;
  const u = state.usersMap.get(uid) || {};
  $("storyViewHeaderTitle").textContent = `${u.name || uid}'s Story`;
  let html = `<div class="story-options-card"><strong>@${uid}</strong> • <small>${st.time || ""}</small>`;
  if (st.mediaKind === "video" && st.mediaData) {
    html += `<video src="${st.mediaData}" controls autoplay playsinline style="width:100%;max-height:320px;border-radius:14px;margin-top:10px;"></video>`;
  } else if (st.mediaKind === "image" && st.mediaData) {
    html += `<img src="${st.mediaData}" style="width:100%;max-height:320px;border-radius:14px;margin-top:10px;object-fit:cover;" />`;
  }
  if (st.text) html += `<p style="margin-top:10px;font-size:16px;font-weight:700;">${st.text}</p>`;
  if (st.music) html += `<div style="margin-top:8px;font-size:12.5px;color:#0b74ff;font-weight:700;">${st.music}</div>`;
  html += `</div>`;
  $("storyViewBody").innerHTML = html;
  openOverlayScreen("storyViewScreen");
}

/* Home Stories & Chat Threads */
function getChattedPeers() {
  const setIds = new Set();
  if (!state.myUserId) return [];
  state.messagesByRoom.forEach((msgs, roomId) => {
    if (!Array.isArray(msgs) || !msgs.length) return;
    const parts = roomId.split("__");
    if (parts.length === 2) {
      if (parts[0] === state.myUserId) setIds.add(parts[1]);
      else if (parts[1] === state.myUserId) setIds.add(parts[0]);
    }
  });
  return Array.from(setIds);
}

function renderStoriesRow() {
  const row = $("storyUsersRow");
  if (!row) return;
  row.innerHTML = "";
  getChattedPeers().forEach((uid) => {
    const u = state.usersMap.get(uid) || { userId: uid, name: uid };
    const st = state.storiesMap.get(uid);
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "story-item";
    const nm = u.name || uid;
    btn.innerHTML = `
      <div class="story-ring">${u.photoData ? `<img src="${u.photoData}" />` : nm.slice(0, 1).toUpperCase()}</div>
      <span class="story-label">${nm}</span>
    `;
    btn.addEventListener("click", () => {
      if (st) openStoryViewer(uid);
      else openChatWithUser(uid, nm);
    });
    row.appendChild(btn);
  });
}

function renderThreadsList() {
  const box = $("homeThreadList");
  const emptyBox = $("emptyChatsState");
  if (!box) return;
  box.innerHTML = "";
  const peers = getChattedPeers();
  if (emptyBox) emptyBox.classList.toggle("hidden", peers.length > 0);

  peers.forEach((uid) => {
    const u = state.usersMap.get(uid) || { userId: uid, name: uid };
    const msgs = state.messagesByRoom.get(getRoomId(state.myUserId, uid)) || [];
    const visible = msgs.filter((m) => !(m.deletedFor && m.deletedFor.includes(state.myUserId)));
    const last = visible[visible.length - 1];
    if (!last) return;
    const nm = u.name || uid;
    let sub = last.text || "";
    if (last.deletedForEveryone) sub = "Message deleted";
    else if (last.kind === "voice") sub = "Voice message";
    else if (last.kind === "photo") sub = "Photo";

    const row = document.createElement("div");
    row.className = "thread-row";
    row.innerHTML = `
      <div class="thread-av">${u.photoData ? `<img src="${u.photoData}" />` : nm.slice(0, 2).toUpperCase()}</div>
      <div class="thread-meta"><div class="thread-name">${nm}</div><div class="thread-sub">${sub}</div></div>
      <small>${last.time || ""}</small>
    `;
    row.addEventListener("click", () => openChatWithUser(uid, nm));
    box.appendChild(row);
  });
}

/* Groups & Contacts */
function saveGroups() {
  safeSet(STORAGE_KEYS.groups, JSON.stringify(state.groupsList));
}

function renderGroupsAndContacts() {
  const gBox = $("groupsListBox");
  if (gBox) {
    gBox.innerHTML = "";
    state.groupsList.forEach((g) => {
      const card = document.createElement("div");
      card.className = "contact-item-card";
      card.innerHTML = `
        <div class="contact-av">👥</div>
        <div class="contact-info">
          <div class="contact-name">${g.name}</div>
          <div class="contact-sub">Members: ${(g.members || []).map((x) => "@" + x).join(", ")}</div>
        </div>
      `;
      card.addEventListener("click", () => openGroupChat(g));
      gBox.appendChild(card);
    });
  }

  const cBox = $("contactListBox");
  if (!cBox) return;
  cBox.innerHTML = "";
  const others = Array.from(state.usersMap.values()).filter((u) => u.userId && u.userId !== state.myUserId);
  if (state.sortByOnline) others.sort((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));

  others.forEach((u) => {
    const nm = u.name || u.userId;
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av">${u.photoData ? `<img src="${u.photoData}" />` : nm.slice(0, 2).toUpperCase()}</div>
      <div class="contact-info"><div class="contact-name">${nm}</div><div class="contact-sub">@${u.userId} • ${u.online ? "Online" : "Offline"}</div></div>
      <button type="button" class="call-mini-circle">📞</button>
    `;
    row.querySelector(".call-mini-circle").addEventListener("click", (e) => {
      e.stopPropagation();
      startOutgoingCall(u.userId, nm);
    });
    row.addEventListener("click", () => openChatWithUser(u.userId, nm));
    cBox.appendChild(row);
  });
}

function openGroupChat(groupObj) {
  state.activeGroupId = groupObj.id;
  state.activePeerId = groupObj.id;
  state.activePeerName = groupObj.name;
  $("activeChatName").textContent = groupObj.name;
  $("activeChatSub").textContent = `Group • ${(groupObj.members || []).length} members`;
  $("chatPeerAvatar").textContent = "👥";
  openOverlayScreen("chatScreen", () => {
    if (state.unsubscribeMessages) {
      state.unsubscribeMessages();
      state.unsubscribeMessages = null;
    }
  });
  renderRoomMessages(groupObj.id, state.messagesByRoom.get(groupObj.id) || []);
}

/* Find People by User ID or Phone Number */
function renderFindPeopleList() {
  const box = $("findPeopleListBox");
  if (!box) return;
  const q = ($("findPeopleInput") ? $("findPeopleInput").value : "").trim().toLowerCase();
  box.innerHTML = "";

  const matches = Array.from(state.usersMap.values()).filter((u) => {
    if (!u.userId || u.userId === state.myUserId) return false;
    if (!q) return true;
    const idMatch = u.userId.toLowerCase().includes(q);
    const nameMatch = (u.name || "").toLowerCase().includes(q);
    const phoneMatch = String(u.phone || "").toLowerCase().includes(q);
    return idMatch || nameMatch || phoneMatch;
  });

  if (!matches.length) {
    box.innerHTML = `<div class="premium-menu-card"><div class="toggle-row"><div><strong>No matching people</strong><small>Search by User ID or phone number</small></div></div></div>`;
    return;
  }

  matches.forEach((u) => {
    const nm = u.name || u.userId;
    const row = document.createElement("div");
    row.className = "contact-item-card";
    row.innerHTML = `
      <div class="contact-av">${u.photoData ? `<img src="${u.photoData}" />` : nm.slice(0, 2).toUpperCase()}</div>
      <div class="contact-info">
        <div class="contact-name">${nm}</div>
        <div class="contact-sub">@${u.userId}${u.phone ? " • " + u.phone : ""}</div>
      </div>
    `;
    row.addEventListener("click", () => openChatWithUser(u.userId, nm));
    box.appendChild(row);
  });
}

/* Call History */
function logCallRecord(peerId, peerName, direction, durationSec = 0) {
  const mm = String(Math.floor(durationSec / 60)).padStart(2, "0");
  const ss = String(durationSec % 60).padStart(2, "0");
  state.callLogs.unshift({
    id: String(Date.now()),
    peerId: sanitizeId(peerId),
    peerName: peerName || peerId,
    direction,
    duration: durationSec > 0 ? `${mm}:${ss}` : "Missed",
    time: nowTimeLabel()
  });
  state.callLogs = state.callLogs.slice(0, 60);
  safeSet(STORAGE_KEYS.callLogs, JSON.stringify(state.callLogs));
  renderCallHistory();
}

function renderCallHistory() {
  const box = $("callHistoryListBox");
  if (!box) return;
  box.innerHTML = "";
  if (!state.callLogs.length) {
    box.innerHTML = `<div class="toggle-row"><div><strong>No calls yet</strong><small>Call logs will show here</small></div></div>`;
    return;
  }
  state.callLogs.forEach((c) => {
    const row = document.createElement("div");
    row.className = "toggle-row";
    row.innerHTML = `
      <div>
        <strong>${c.peerName} <small>(@${c.peerId})</small></strong>
        <small>${c.direction === "incoming" ? "Incoming" : "Outgoing"} • ${c.duration} • ${c.time}</small>
      </div>
      <button type="button" class="call-mini-circle">📞</button>
    `;
    row.querySelector(".call-mini-circle").addEventListener("click", () => startOutgoingCall(c.peerId, c.peerName));
    box.appendChild(row);
  });
}

/* Chat Room */
function openChatWithUser(peerId, peerName) {
  if (!state.loggedIn) return showLoginCard();
  state.activeGroupId = "";
  state.activePeerId = sanitizeId(peerId);
  const known = state.usersMap.get(state.activePeerId) || {};
  state.activePeerName = known.name || peerName || state.activePeerId;

  $("activeChatName").textContent = state.activePeerName;
  $("activeChatSub").textContent = `@${state.activePeerId} • ${known.online ? "Online" : "Offline"}`;
  renderAvatarInto($("chatPeerAvatar"), known.photoData, state.activePeerName);

  state.replyingTo = null;
  $("replyBar").classList.add("hidden");

  openOverlayScreen("chatScreen", () => {
    if (state.unsubscribeMessages) {
      state.unsubscribeMessages();
      state.unsubscribeMessages = null;
    }
  });

  const roomId = getRoomId(state.myUserId, state.activePeerId);
  renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || []);

  if (state.unsubscribeMessages) state.unsubscribeMessages();
  if (firebaseReady && db) {
    state.unsubscribeMessages = db.collection("messages").where("roomId", "==", roomId).limit(120).onSnapshot((snap) => {
      const prevLen = (state.messagesByRoom.get(roomId) || []).length;
      const list = [];
      snap.forEach((doc) => list.push({ ...doc.data(), docId: doc.id }));
      list.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
      if (list.length) {
        saveLocalMessages(roomId, list);
        const newest = list[list.length - 1];
        if (list.length > prevLen && newest && newest.senderId !== state.myUserId) {
          playUniqueMessageSound();
          triggerRichAlert({
            title: newest.senderName || newest.senderId,
            body: newest.text || (newest.kind === "voice" ? "Sent a voice message" : "Sent a photo"),
            peerId: newest.senderId,
            peerName: newest.senderName || newest.senderId,
            kind: "message"
          });
        }
      }
      if (getRoomId(state.myUserId, state.activePeerId) === roomId) {
        renderRoomMessages(roomId, state.messagesByRoom.get(roomId) || list);
      }
      renderThreadsList();
      renderStoriesRow();
    });
  }
}

function renderRoomMessages(roomId, list) {
  const area = $("chatMessagesArea");
  if (!area) return;
  area.innerHTML = "";
  const visible = (list || []).filter((m) => !(m.deletedFor && m.deletedFor.includes(state.myUserId)));

  visible.forEach((m) => {
    const isMine = m.senderId === state.myUserId;
    const row = document.createElement("div");
    row.className = `msg-row ${isMine ? "out" : "in"}`;

    if (m.replyText) {
      const q = document.createElement("div");
      q.className = "msg-quote-tag";
      q.textContent = `Reply: ${m.replyText}`;
      row.appendChild(q);
    }

    const bubble = document.createElement("div");
    bubble.className = "msg-bubble";

    if (m.deletedForEveryone) {
      bubble.innerHTML = `<em>Message deleted</em><span class="msg-stamp">${m.time || ""}</span>`;
    } else if (m.kind === "voice" && m.audioData) {
      bubble.innerHTML = `
        <div class="msg-voice-row">
          <button type="button" class="msg-voice-play">▶</button>
          <div class="msg-voice-wave"><span></span><span></span><span></span><span></span><span></span><span></span><span></span><span></span></div>
          <span class="msg-stamp">${m.duration || "0:01"} • ${m.time || ""}</span>
        </div>
      `;
      bubble.querySelector(".msg-voice-play").addEventListener("click", (e) => {
        e.stopPropagation();
        new Audio(m.audioData).play().catch(() => {});
      });
    } else if (m.kind === "photo" && m.photoData) {
      bubble.innerHTML = `<img src="${m.photoData}" class="msg-photo-img" />${m.text ? `<div>${m.text}</div>` : ""}<span class="msg-stamp">${m.time || ""}</span>`;
    } else {
      bubble.innerHTML = `${m.text || ""}<span class="msg-stamp">${m.time || ""}</span>`;
    }

    let startX = 0;
    let dx = 0;
    let holdTimer = null;
    let openedSheet = false;

    bubble.addEventListener("touchstart", (e) => {
      startX = e.touches[0].clientX;
      dx = 0;
      openedSheet = false;
      clearTimeout(holdTimer);
      holdTimer = setTimeout(() => {
        if (!m.deletedForEveryone) {
          openedSheet = true;
          state.selectedMsg = m;
          openOverlayScreen("msgLongPressSheet");
        }
      }, 1000);
    }, { passive: true });

    bubble.addEventListener("touchmove", (e) => {
      dx = e.touches[0].clientX - startX;
      if (Math.abs(dx) > 10) clearTimeout(holdTimer);
      if (Math.abs(dx) < 85) {
        row.style.transform = `translateX(${dx * 0.45}px)`;
      }
    }, { passive: true });

    bubble.addEventListener("touchend", () => {
      clearTimeout(holdTimer);
      row.style.transform = "";
      if (!openedSheet && Math.abs(dx) > 40 && !m.deletedForEveryone) {
        state.replyingTo = m;
        $("replySenderLabel").textContent = `Replying to ${m.senderName || m.senderId}`;
        $("replyTextLabel").textContent = m.text || (m.kind === "voice" ? "Voice message" : "Photo");
        $("replyBar").classList.remove("hidden");
      }
      dx = 0;
    });

    bubble.addEventListener("contextmenu", (e) => {
      e.preventDefault();
      if (!m.deletedForEveryone) {
        state.selectedMsg = m;
        openOverlayScreen("msgLongPressSheet");
      }
    });

    row.appendChild(bubble);
    area.appendChild(row);
  });
  area.scrollTop = area.scrollHeight;
}

async function sendChatMsg({ text = "", kind = "text", audioData = "", photoData = "", duration = "" }) {
  if (!state.loggedIn) return showLoginCard();
  const roomId = state.activeGroupId || getRoomId(state.myUserId, state.activePeerId);
  const payload = {
    id: "msg_" + Date.now() + "_" + Math.random().toString(36).slice(2, 6),
    roomId,
    senderId: state.myUserId,
    senderName: state.myName,
    receiverId: state.activeGroupId ? "" : state.activePeerId,
    kind,
    text,
    audioData,
    photoData,
    duration,
    replyText: state.replyingTo ? (state.replyingTo.text || (state.replyingTo.kind === "voice" ? "Voice message" : "Photo")) : "",
    deletedFor: [],
    deletedForEveryone: false,
    time: nowTimeLabel(),
    createdAt: Date.now()
  };

  state.replyingTo = null;
  $("replyBar").classList.add("hidden");

  const next = [...(state.messagesByRoom.get(roomId) || []), payload];
  saveLocalMessages(roomId, next);
  renderRoomMessages(roomId, next);
  renderThreadsList();
  renderStoriesRow();

  if (firebaseReady && db) {
    try {
      const ref = await db.collection("messages").add(payload);
      payload.docId = ref.id;
      saveLocalMessages(roomId, next);
    } catch {}
  }
}

/* Messenger Voice Recording */
async function startMessengerVoice() {
  if (!state.loggedIn) return showLoginCard();
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.audioChunks = [];
    state.pendingAudioUrl = "";
    state.mediaRecorder = new MediaRecorder(stream);
    state.mediaRecorder.ondataavailable = (e) => state.audioChunks.push(e.data);
    state.mediaRecorder.onstop = () => {
      const blob = new Blob(state.audioChunks, { type: "audio/webm" });
      const reader = new FileReader();
      reader.onloadend = () => { if (typeof reader.result === "string") state.pendingAudioUrl = reader.result; };
      reader.readAsDataURL(blob);
      stream.getTracks().forEach((t) => t.stop());
    };
    state.mediaRecorder.start();
    state.isRecordingVoice = true;
    state.voicePaused = false;
    state.voiceSec = 0;
    $("mvTimerLabel").textContent = "0:00";
    $("standardComposerBar").classList.add("hidden");
    $("messengerVoiceBar").classList.remove("hidden");

    clearInterval(state.voiceTimerId);
    state.voiceTimerId = setInterval(() => {
      if (state.voicePaused) return;
      state.voiceSec += 1;
      $("mvTimerLabel").textContent = `${Math.floor(state.voiceSec / 60)}:${String(state.voiceSec % 60).padStart(2, "0")}`;
    }, 1000);
  } catch {
    showToast("Microphone permission required");
  }
}

/* Calling */
function setMuteState(muted) {
  state.micMuted = Boolean(muted);
  if (state.localStream) state.localStream.getAudioTracks().forEach((t) => (t.enabled = !state.micMuted));
  $("svgMicActive").classList.toggle("hidden", state.micMuted);
  $("svgMicMuted").classList.toggle("hidden", !state.micMuted);
  $("muteBtnCircle").classList.toggle("muted-on", state.micMuted);
  $("muteLabel").textContent = state.micMuted ? "Unmute" : "Mute";
}

function setSpeakerState(on) {
  state.speakerOn = Boolean(on);
  $("speakerBtnCircle").classList.toggle("speaker-on", state.speakerOn);
  $("speakerLabel").textContent = state.speakerOn ? "Speaker On" : "Speaker";
  const audio = $("remoteAudio");
  if (audio) audio.volume = state.speakerOn ? 1.0 : 0.7;
}

function startCallClock() {
  $("callTimerWrap").classList.remove("hidden");
  state.callSec = 0;
  $("callTimerLabel").textContent = "00:00";
  clearInterval(state.callTimerId);
  state.callTimerId = setInterval(() => {
    state.callSec += 1;
    $("callTimerLabel").textContent = `${String(Math.floor(state.callSec / 60)).padStart(2, "0")}:${String(state.callSec % 60).padStart(2, "0")}`;
  }, 1000);
}

function initPeer() {
  if (!state.loggedIn || !state.myUserId || typeof Peer === "undefined") return;
  if (state.peer) { try { state.peer.destroy(); } catch {} }
  state.peerOpen = false;
  state.peer = new Peer("kotha_peer_" + state.myUserId, {
    config: { iceServers: [{ urls: "stun:stun.l.google.com:19302" }, { urls: "stun:stun1.l.google.com:19302" }] }
  });

  state.peer.on("open", () => { state.peerOpen = true; });

  state.peer.on("call", (incoming) => {
    const callerId = incoming.peer.replace("kotha_peer_", "");
    const known = state.usersMap.get(callerId) || {};
    state.pendingCall = incoming;
    state.callDirection = "incoming";
    startCallRingtoneLoop();
    triggerRichAlert({
      title: "Incoming Call",
      body: `${known.name || callerId} (@${callerId}) is calling...`,
      peerId: callerId,
      peerName: known.name || callerId,
      kind: "call"
    });
    $("callPhaseBadge").textContent = "Incoming Call...";
    $("callPeerName").textContent = known.name || callerId;
    $("callPeerHandle").textContent = `@${callerId}`;
    $("callTimerWrap").classList.add("hidden");
    $("incomingCallControls").classList.remove("hidden");
    renderAvatarInto($("callPeerAvatar"), known.photoData, known.name || callerId);
    openOverlayScreen("callModal", finishCall);
  });
}

async function startOutgoingCall(peerId, peerName) {
  if (!state.loggedIn) return showLoginCard();
  const cleanPeer = sanitizeId(peerId);
  if (!cleanPeer) return showToast("Select someone to call");
  const known = state.usersMap.get(cleanPeer) || {};
  const label = known.name || peerName || cleanPeer;
  const isOnline = Boolean(known.online);

  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.localStream = stream;
    state.callDirection = "outgoing";
    setMuteState(false);
    setSpeakerState(false);
    startCallRingtoneLoop();

    $("callPhaseBadge").textContent = isOnline ? "Ringing..." : "Calling...";
    $("callPeerName").textContent = label;
    $("callPeerHandle").textContent = `@${cleanPeer}`;
    $("callTimerWrap").classList.add("hidden");
    $("incomingCallControls").classList.add("hidden");
    renderAvatarInto($("callPeerAvatar"), known.photoData, label);
    openOverlayScreen("callModal", finishCall);

    if (!state.peer || state.peer.destroyed) initPeer();
    const place = () => {
      if (!state.peer) return;
      const callObj = state.peer.call("kotha_peer_" + cleanPeer, stream);
      if (callObj) {
        state.activeCall = callObj;
        callObj.on("stream", (remoteStream) => {
          stopCallRingtoneLoop();
          $("callPhaseBadge").textContent = "Connected";
          startCallClock();
          const audio = $("remoteAudio");
          if (audio) { audio.srcObject = remoteStream; audio.play().catch(() => {}); }
        });
        callObj.on("close", () => closeOverlayScreen("callModal"));
      }
    };
    if (state.peerOpen) place();
    else if (state.peer) state.peer.once("open", place);
  } catch {
    showToast("Microphone permission required");
  }
}

function finishCall() {
  stopCallRingtoneLoop();
  clearInterval(state.callTimerId);
  if (state.activeCall) { try { state.activeCall.close(); } catch {} state.activeCall = null; }
  if (state.pendingCall) { try { state.pendingCall.close(); } catch {} state.pendingCall = null; }
  if (state.localStream) { state.localStream.getTracks().forEach((t) => t.stop()); state.localStream = null; }
  if ($("callModal")) $("callModal").classList.add("hidden");
}

/* Auth & Session */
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

async function restoreChats(userId) {
  if (!firebaseReady || !db || !userId) return;
  try {
    const [sent, recv] = await Promise.all([
      db.collection("messages").where("senderId", "==", userId).limit(120).get(),
      db.collection("messages").where("receiverId", "==", userId).limit(120).get()
    ]);
    const grouped = new Map();
    const ingest = (doc) => {
      const m = doc.data();
      if (!m || !m.roomId) return;
      if (!grouped.has(m.roomId)) grouped.set(m.roomId, []);
      grouped.get(m.roomId).push({ ...m, docId: doc.id });
    };
    sent.forEach(ingest);
    recv.forEach(ingest);
    grouped.forEach((arr, rid) => {
      arr.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
      saveLocalMessages(rid, arr);
    });
  } catch {}
}

function listenListeners() {
  if (!firebaseReady || !db) return;
  if (state.unsubscribeUsers) state.unsubscribeUsers();
  state.unsubscribeUsers = db.collection("users").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const d = doc.data() || {};
      const uid = sanitizeId(d.userId || doc.id);
      if (uid) state.usersMap.set(uid, { ...d, userId: uid });
    });
    renderGroupsAndContacts();
    renderFindPeopleList();
    renderStoriesRow();
    renderThreadsList();
  });

  if (state.unsubscribeStories) state.unsubscribeStories();
  state.unsubscribeStories = db.collection("stories").onSnapshot((snap) => {
    snap.forEach((doc) => {
      const st = doc.data();
      const uid = sanitizeId(doc.id);
      if (uid && st) state.storiesMap.set(uid, st);
    });
    renderStoriesRow();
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
  savePrefs();

  state.usersMap.set(state.myUserId, {
    ...profile,
    userId: state.myUserId,
    name: state.myName,
    photoData: state.prefs.photoData || "",
    online: true
  });

  $("authScreen").classList.add("hidden");
  updateProfileUI();
  await restoreChats(state.myUserId);
  listenListeners();
  initPeer();
  renderStoriesRow();
  renderThreadsList();
  renderGroupsAndContacts();
  renderFindPeopleList();
  renderCallHistory();
}

async function handleLogout() {
  try {
    if (firebaseReady && db && state.myUserId) {
      await db.collection("users").doc(state.myUserId).set({ online: false }, { merge: true });
    }
    if (firebaseReady && auth) await auth.signOut();
  } catch {}
  state.loggedIn = false;
  closeOverlayScreen("settingsScreen");
  showLoginCard();
}

function switchTab(tabId) {
  document.querySelectorAll(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.tab === tabId));
  document.querySelectorAll(".page-view").forEach((p) => p.classList.toggle("active", p.id === tabId));
  if (tabId === "tabFindPeople") renderFindPeopleList();
  if (tabId === "tabCallHistory") renderCallHistory();
  if (tabId === "tabGroups") renderGroupsAndContacts();
}

function bindEvents() {
  document.querySelectorAll(".nav-item").forEach((btn) => {
    btn.addEventListener("click", () => switchTab(btn.dataset.tab));
  });

  $("brandHomeBtn").addEventListener("click", () => switchTab("tabHome"));
  $("openSettingsModalBtn").addEventListener("click", () => {
    updateProfileUI();
    openOverlayScreen("settingsScreen");
  });
  $("closeSettingsScreenBtn").addEventListener("click", () => closeOverlayScreen("settingsScreen"));

  $("darkThemeSwitch").addEventListener("change", (e) => {
    state.prefs.darkTheme = e.target.checked;
    savePrefs();
    applyTheme();
  });

  $("openEditProfileCard").addEventListener("click", (e) => {
    if (e.target.closest("#meQuickPhotoBtn")) return;
    openSubPage("editProfilePage");
  });

  document.querySelectorAll("[data-open-subpage]").forEach((btn) => {
    btn.addEventListener("click", () => openSubPage(btn.dataset.openSubpage));
  });
  $("closeSubPageBtn").addEventListener("click", () => closeOverlayScreen("subPageScreen"));
  $("saveAllProfileBtn").addEventListener("click", saveAllSettings);
  $("savePrivacyBtn").addEventListener("click", saveAllSettings);

  const openPhotoPicker = () => $("galleryPhotoInput").click();
  $("changePhotoBtn").addEventListener("click", openPhotoPicker);
  $("meQuickPhotoBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    openSubPage("editProfilePage");
    setTimeout(openPhotoPicker, 100);
  });
  $("galleryPhotoInput").addEventListener("change", (e) => {
    if (e.target.files && e.target.files[0]) handleGalleryAvatar(e.target.files[0]);
  });

  $("epDisplayName").addEventListener("input", (e) => ($("epNameCount").textContent = `${e.target.value.length}/50`));
  $("epBio").addEventListener("input", (e) => ($("epBioCount").textContent = `${e.target.value.length}/150`));

  // Story Studio
  $("openStoryStudioBtn").addEventListener("click", openStoryStudio);
  $("closeStoryStudioBtn").addEventListener("click", () => closeOverlayScreen("storyStudioScreen"));
  $("closeStoryViewBtn").addEventListener("click", () => closeOverlayScreen("storyViewScreen"));
  document.querySelectorAll(".story-tool-card").forEach((b) => b.addEventListener("click", () => renderStoryToolOptions(b.dataset.stool)));
  $("openStoryGalleryBtn").addEventListener("click", () => $("storyGalleryInput").click());
  $("toggleMultiSelectStoryBtn").addEventListener("click", () => {
    $("storyGalleryInput").multiple = !$("storyGalleryInput").multiple;
    $("storyGalleryInput").click();
  });
  $("storyGalleryInput").addEventListener("change", (e) => {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (ev) => {
      state.storyMediaData = ev.target.result;
      state.storyMediaKind = file.type.startsWith("video/") ? "video" : "image";
      if (state.storyMediaKind === "video") {
        $("storyPreviewImage").classList.add("hidden");
        $("storyPreviewVideo").classList.remove("hidden");
        $("storyPreviewVideo").src = state.storyMediaData;
      } else {
        $("storyPreviewVideo").classList.add("hidden");
        $("storyPreviewImage").classList.remove("hidden");
        $("storyPreviewImage").src = state.storyMediaData;
      }
    };
    reader.readAsDataURL(file);
  });
  $("storyApplyBtn").addEventListener("click", applyStoryToFeed);
  $("applyAndShareStoryBtn").addEventListener("click", applyStoryToFeed);

  // Groups
  $("openCreateGroupModalBtn").addEventListener("click", () => {
    $("newGroupNameInput").value = "";
    $("newGroupMembersInput").value = "";
    openOverlayScreen("createGroupModal");
  });
  $("cancelCreateGroupBtn").addEventListener("click", () => closeOverlayScreen("createGroupModal"));
  $("confirmCreateGroupBtn").addEventListener("click", () => {
    const gName = ($("newGroupNameInput").value || "").trim();
    const rawMembers = ($("newGroupMembersInput").value || "").split(",").map(sanitizeId).filter(Boolean);
    if (!gName) return showToast("Enter group name");
    const members = Array.from(new Set([state.myUserId, ...rawMembers].filter(Boolean)));
    const grp = { id: "grp_" + Date.now(), name: gName, members };
    state.groupsList.unshift(grp);
    saveGroups();
    renderGroupsAndContacts();
    closeOverlayScreen("createGroupModal");
    openGroupChat(grp);
  });

  // Search & Find People
  $("openSearchBtn").addEventListener("click", () => {
    $("globalSearchInput").value = "";
    openOverlayScreen("searchScreen");
    $("globalSearchInput").focus();
  });
  $("fabNewChatBtn").addEventListener("click", () => switchTab("tabFindPeople"));
  $("closeSearchBtn").addEventListener("click", () => closeOverlayScreen("searchScreen"));
  $("globalSearchInput").addEventListener("input", (e) => {
    const q = (e.target.value || "").trim().toLowerCase();
    const box = $("searchResultsBox");
    box.innerHTML = "";
    Array.from(state.usersMap.values())
      .filter((u) => u.userId && u.userId !== state.myUserId && (!q || u.userId.includes(q) || (u.name || "").toLowerCase().includes(q) || String(u.phone || "").includes(q)))
      .forEach((u) => {
        const row = document.createElement("div");
        row.className = "contact-item-card";
        row.innerHTML = `<div class="contact-av">${u.photoData ? `<img src="${u.photoData}" />` : (u.name || u.userId).slice(0, 2).toUpperCase()}</div><div class="contact-info"><div class="contact-name">${u.name || u.userId}</div><div class="contact-sub">@${u.userId}${u.phone ? " • " + u.phone : ""}</div></div>`;
        row.addEventListener("click", () => {
          closeOverlayScreen("searchScreen");
          openChatWithUser(u.userId, u.name || u.userId);
        });
        box.appendChild(row);
      });
  });

  $("findPeopleInput").addEventListener("input", renderFindPeopleList);
  $("sortStatusBtn").addEventListener("click", () => {
    state.sortByOnline = !state.sortByOnline;
    renderGroupsAndContacts();
  });
  $("clearCallHistoryBtn").addEventListener("click", () => {
    state.callLogs = [];
    safeSet(STORAGE_KEYS.callLogs, "[]");
    renderCallHistory();
  });

  // Chat Room & Chat Settings
  const openChatSettings = () => {
    $("csAvatar").textContent = (state.activePeerName || "U").slice(0, 1).toUpperCase();
    $("csPeerName").textContent = state.activePeerName;
    $("csPeerHandle").textContent = `@${state.activePeerId}`;
    openOverlayScreen("chatSettingsScreen");
  };
  $("chatPeerHeaderClickable").addEventListener("click", openChatSettings);
  $("openChatSettingsBtn").addEventListener("click", openChatSettings);
  $("backFromChatSettingsBtn").addEventListener("click", () => closeOverlayScreen("chatSettingsScreen"));
  $("csClearHistoryBtn").addEventListener("click", () => {
    const rid = state.activeGroupId || getRoomId(state.myUserId, state.activePeerId);
    saveLocalMessages(rid, []);
    renderRoomMessages(rid, []);
    renderThreadsList();
    closeOverlayScreen("chatSettingsScreen");
    showToast("Chat history cleared");
  });

  $("backFromChatBtn").addEventListener("click", () => closeOverlayScreen("chatScreen"));
  $("sendTextBtn").addEventListener("click", async () => {
    const txt = ($("chatTextInput").value || "").trim();
    if (!txt) return;
    $("chatTextInput").value = "";
    await sendChatMsg({ text: txt, kind: "text" });
  });
  $("chatTextInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") $("sendTextBtn").click();
  });

  $("stickerBtn").addEventListener("click", () => sendChatMsg({ text: "👍", kind: "text" }));
  $("voiceRecordBtn").addEventListener("click", startMessengerVoice);
  $("mvDiscardBtn").addEventListener("click", () => {
    clearInterval(state.voiceTimerId);
    if (state.mediaRecorder && state.isRecordingVoice) { try { state.mediaRecorder.stop(); } catch {} state.isRecordingVoice = false; }
    state.pendingAudioUrl = "";
    $("messengerVoiceBar").classList.add("hidden");
    $("standardComposerBar").classList.remove("hidden");
  });
  $("mvPauseBtn").addEventListener("click", () => {
    state.voicePaused = !state.voicePaused;
    $("mvPauseBtn").textContent = state.voicePaused ? "▶" : "❚❚";
  });
  $("mvSendBtn").addEventListener("click", () => {
    const dur = $("mvTimerLabel").textContent || "0:01";
    clearInterval(state.voiceTimerId);
    if (state.mediaRecorder && state.isRecordingVoice) { try { state.mediaRecorder.stop(); } catch {} state.isRecordingVoice = false; }
    setTimeout(async () => {
      if (state.pendingAudioUrl) {
        await sendChatMsg({ kind: "voice", audioData: state.pendingAudioUrl, duration: dur });
        state.pendingAudioUrl = "";
      }
      $("messengerVoiceBar").classList.add("hidden");
      $("standardComposerBar").classList.remove("hidden");
    }, 180);
  });

  $("photoAttachBtn").addEventListener("click", () => $("chatPhotoInput").click());
  $("chatPhotoInput").addEventListener("change", (e) => {
    const file = e.target.files && e.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (ev) => {
      if (typeof ev.target.result === "string") sendChatMsg({ kind: "photo", photoData: ev.target.result });
    };
    reader.readAsDataURL(file);
  });

  $("cancelReplyBtn").addEventListener("click", () => {
    state.replyingTo = null;
    $("replyBar").classList.add("hidden");
  });

  // Long press actions
  $("lpCancelBtn").addEventListener("click", () => closeOverlayScreen("msgLongPressSheet"));
  $("lpDeleteForMeBtn").addEventListener("click", () => {
    const m = state.selectedMsg;
    closeOverlayScreen("msgLongPressSheet");
    if (!m) return;
    const rid = m.roomId;
    const list = (state.messagesByRoom.get(rid) || []).map((item) =>
      item.id === m.id ? { ...item, deletedFor: Array.from(new Set([...(item.deletedFor || []), state.myUserId])) } : item
    );
    saveLocalMessages(rid, list);
    renderRoomMessages(rid, list);
  });

  $("lpDeleteForEveryoneBtn").addEventListener("click", async () => {
    const m = state.selectedMsg;
    closeOverlayScreen("msgLongPressSheet");
    if (!m) return;
    const rid = m.roomId;
    const list = (state.messagesByRoom.get(rid) || []).map((item) =>
      item.id === m.id ? { ...item, deletedForEveryone: true, text: "", audioData: "", photoData: "" } : item
    );
    saveLocalMessages(rid, list);
    renderRoomMessages(rid, list);
    if (firebaseReady && db && m.docId) {
      await db.collection("messages").doc(m.docId).set({ deletedForEveryone: true, text: "", audioData: "", photoData: "" }, { merge: true }).catch(() => {});
    }
  });

  $("lpForwardBtn").addEventListener("click", () => {
    state.forwardingMsg = state.selectedMsg;
    closeOverlayScreen("msgLongPressSheet");
    const box = $("forwardTargetsBox");
    box.innerHTML = "";
    Array.from(state.usersMap.values())
      .filter((u) => u.userId && u.userId !== state.myUserId)
      .forEach((u) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "sheet-btn";
        b.textContent = `${u.name || u.userId} (@${u.userId})`;
        b.addEventListener("click", async () => {
          closeOverlayScreen("forwardModal");
          const targetRid = getRoomId(state.myUserId, u.userId);
          const fwd = {
            id: "fwd_" + Date.now(),
            roomId: targetRid,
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
          saveLocalMessages(targetRid, [...(state.messagesByRoom.get(targetRid) || []), fwd]);
          if (firebaseReady && db) await db.collection("messages").add(fwd).catch(() => {});
          showToast(`Forwarded to @${u.userId}`);
        });
        box.appendChild(b);
      });
    openOverlayScreen("forwardModal");
  });
  $("closeForwardModalBtn").addEventListener("click", () => closeOverlayScreen("forwardModal"));

  // Alert Banner Actions
  $("alertDismissBtn").addEventListener("click", () => $("alertBanner").classList.add("hidden"));
  $("alertViewBtn").addEventListener("click", () => {
    $("alertBanner").classList.add("hidden");
    if (state.alertContext && state.alertContext.peerId) {
      openChatWithUser(state.alertContext.peerId, state.alertContext.peerName);
    }
  });
  $("alertReplyBtn").addEventListener("click", () => {
    $("alertBanner").classList.add("hidden");
    if (state.alertContext && state.alertContext.peerId) {
      openChatWithUser(state.alertContext.peerId, state.alertContext.peerName);
      setTimeout(() => $("chatTextInput").focus(), 120);
    }
  });
  $("alertCallBtn").addEventListener("click", () => {
    $("alertBanner").classList.add("hidden");
    if (state.alertContext && state.alertContext.peerId) {
      startOutgoingCall(state.alertContext.peerId, state.alertContext.peerName);
    }
  });

  // Calls
  $("chatAudioCallBtn").addEventListener("click", () => startOutgoingCall(state.activePeerId, state.activePeerName));
  $("headerCallBtn").addEventListener("click", () => startOutgoingCall(state.activePeerId, state.activePeerName));
  $("acceptCallBtn").addEventListener("click", async () => {
    if (!state.pendingCall) return;
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.localStream = stream;
      const c = state.pendingCall;
      state.pendingCall = null;
      stopCallRingtoneLoop();
      $("incomingCallControls").classList.add("hidden");
      $("callPhaseBadge").textContent = "Connected";
      startCallClock();
      c.answer(stream);
      state.activeCall = c;
      c.on("stream", (rs) => {
        const audio = $("remoteAudio");
        if (audio) { audio.srcObject = rs; audio.play().catch(() => {}); }
      });
      c.on("close", () => closeOverlayScreen("callModal"));
    } catch {
      showToast("Microphone permission required");
    }
  });
  $("declineCallBtn").addEventListener("click", () => {
    if (state.pendingCall) {
      const caller = state.pendingCall.peer.replace("kotha_peer_", "");
      logCallRecord(caller, caller, "incoming", 0);
    }
    closeOverlayScreen("callModal");
  });
  $("endCallBtn").addEventListener("click", () => {
    if (state.activeCall || state.callSec > 0) {
      logCallRecord(state.activePeerId, state.activePeerName, state.callDirection, state.callSec);
    }
    closeOverlayScreen("callModal");
  });
  $("muteMicBtn").addEventListener("click", () => setMuteState(!state.micMuted));
  $("speakerBtn").addEventListener("click", () => setSpeakerState(!state.speakerOn));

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
  applyTheme();
  bindEvents();
  setupBackGuard();
  updateProfileUI();
  renderStoriesRow();
  renderThreadsList();
  renderGroupsAndContacts();
  renderFindPeopleList();
  renderCallHistory();
  showLoginCard();

  if (typeof Notification !== "undefined" && Notification.permission === "default") {
    Notification.requestPermission().catch(() => {});
  }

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
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", initApp);
  else initApp();
  }
