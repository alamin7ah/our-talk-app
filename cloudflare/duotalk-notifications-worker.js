const PROJECT_ID = "duo-talks";
const FIREBASE_API_KEY = "AIzaSyAQEKQRnBsBWdaQ72dy0o325mMGdfwO8t4";

export default {
  async scheduled(controller, env, ctx) {
    ctx.waitUntil((async () => {
      if (!env.FIREBASE_SERVICE_ACCOUNT) throw new Error("Missing Firebase service account for story expiry");
      const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
      if (sa.project_id !== PROJECT_ID) throw new Error("Firebase project mismatch");
      const token = await getGoogleAccessToken(sa);
      const cutoff = Date.now() - 86400000;
      const query = await fetch(`https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents:runQuery`, {
        method: "POST",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({
          structuredQuery: {
            from: [{ collectionId: "myStories", allDescendants: true }],
            where: { fieldFilter: { field: { fieldPath: "createdAt" }, op: "LESS_THAN_OR_EQUAL", value: { integerValue: String(cutoff) } } },
            limit: 500
          }
        })
      });
      if (!query.ok) throw new Error("Expired story query failed: " + query.status);
      const rows = await query.json();
      let archived = 0;
      for (const row of rows || []) {
        const doc = row.document;
        if (!doc || !doc.name) continue;
        const match = doc.name.match(/\/documents\/users\/([^/]+)\/myStories\/active$/);
        if (!match) continue;
        const userId = decodeURIComponent(match[1]);
        const fields = doc.fields || {};
        const storyId = readString(fields.storyId) || ("story_" + readString(fields.createdAt));
        const archivePath = `users/${encodeURIComponent(userId)}/storyArchive/${encodeURIComponent(storyId)}`;
        const archiveUrl = `https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents/${archivePath}`;
        const archiveFields = {
          ...fields,
          storyId: { stringValue: storyId },
          archivedAt: { integerValue: String(cutoff + 86400000) },
          archiveReason: { stringValue: "expired" }
        };
        const saved = await fetch(archiveUrl, {
          method: "PATCH",
          headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
          body: JSON.stringify({ fields: archiveFields })
        });
        if (!saved.ok) throw new Error("Could not archive expired story: " + saved.status);
        const removed = await fetch(`https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents/users/${encodeURIComponent(userId)}/myStories/active`, {
          method: "DELETE", headers: { Authorization: `Bearer ${token}` }
        });
        if (!removed.ok && removed.status !== 404) throw new Error("Could not remove expired active story: " + removed.status);
        archived++;
      }
      console.log("Expired stories archived:", archived);
    })());
  },
  async fetch(request, env) {
    const cors = {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "POST, OPTIONS, GET",
      "Access-Control-Allow-Headers": "Authorization, Content-Type",
      "Content-Type": "application/json"
    };
    if (request.method === "OPTIONS") return new Response(null, { headers: cors });
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/avatar") {
      try {
        if (!env.FIREBASE_SERVICE_ACCOUNT) {
          return new Response("Notification service unavailable", { status: 500 });
        }
        const uid = String(url.searchParams.get("uid") || "").trim();
        if (!/^[A-Za-z0-9_.-]{1,80}$/.test(uid)) {
          return new Response("Invalid profile", { status: 400 });
        }
        const serviceAccount = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
        if (serviceAccount.project_id !== PROJECT_ID) {
          return new Response("Notification service unavailable", { status: 500 });
        }
        const accessToken = await getGoogleAccessToken(serviceAccount);
        const profile = await firestoreGet(accessToken, `users/${encodeURIComponent(uid)}`);
        const photo = readString(profile && profile.fields && profile.fields.photoURL);
        const match = photo.match(/^data:(image\/[A-Za-z0-9.+-]+);base64,([A-Za-z0-9+/=]+)$/);
        if (!match) return new Response("Profile photo not found", { status: 404 });
        const binary = atob(match[2]);
        const bytes = new Uint8Array(binary.length);
        for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
        return new Response(bytes, {
          headers: {
            "Content-Type": match[1],
            "Cache-Control": "public, max-age=900",
            "Access-Control-Allow-Origin": "*"
          }
        });
      } catch {
        return new Response("Profile photo unavailable", { status: 404 });
      }
    }
    if (request.method === "GET" && url.pathname === "/") {
      return Response.json({ service: "Duo Talk notification gateway", status: "ready" }, { headers: cors });
    }

    if (request.method === "POST" && url.pathname.startsWith("/auth/")) {
      try {
        if (!env.FIREBASE_SERVICE_ACCOUNT) {
          return Response.json({ error: "Authentication service unavailable" }, { status: 503, headers: cors });
        }
        const serviceAccount = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
        if (serviceAccount.project_id !== PROJECT_ID) {
          return Response.json({ error: "Authentication service unavailable" }, { status: 500, headers: cors });
        }
        const accessToken = await getGoogleAccessToken(serviceAccount);
        const body = await request.json();

        if (url.pathname === "/auth/availability") {
          const userId = String(body.userId || "").trim();
          const phone = normalizePhone(body.phone || "");
          if (!/^[A-Za-z0-9._-]{3,40}$/.test(userId)) {
            return Response.json({ error: "Invalid username" }, { status: 400, headers: cors });
          }
          const existingUser = await firestoreGet(accessToken, `users/${encodeURIComponent(userId)}`);
          let phoneTaken = false;
          if (phone) phoneTaken = Boolean(await firestoreQueryOne(accessToken, "users", "phone", phone));
          return Response.json({ usernameAvailable: !existingUser, phoneAvailable: !phoneTaken }, { headers: cors });
        }

        if (url.pathname === "/auth/login") {
          const identifier = String(body.identifier || "").trim();
          const password = String(body.password || "");
          if (!identifier || password.length < 6 || password.length > 256) {
            return Response.json({ error: "Invalid login details" }, { status: 400, headers: cors });
          }
          let profile = null;
          if (identifier.includes("@")) {
            profile = await firestoreQueryOne(accessToken, "users", "email", identifier.toLowerCase());
          } else if (/^[+0-9() .-]{7,24}$/.test(identifier)) {
            profile = await firestoreQueryOne(accessToken, "users", "phone", normalizePhone(identifier));
          } else if (/^[A-Za-z0-9._-]{3,40}$/.test(identifier)) {
            profile = await firestoreGet(accessToken, `users/${encodeURIComponent(identifier)}`);
          }
          const fields = profile && profile.fields || {};
          const email = readString(fields.email).toLowerCase();
          const uid = readString(fields.uid);
          const userId = readString(fields.userId);
          if (!email || !uid || !userId) {
            return Response.json({ error: "Invalid login details" }, { status: 401, headers: cors });
          }
          const verify = await fetch(`https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${FIREBASE_API_KEY}`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ email, password, returnSecureToken: true })
          });
          if (!verify.ok) {
            return Response.json({ error: "Invalid login details" }, { status: 401, headers: cors });
          }
          const verified = await verify.json();
          if (verified.localId !== uid) {
            return Response.json({ error: "Account identity mismatch" }, { status: 403, headers: cors });
          }
          const customToken = await createFirebaseCustomToken(serviceAccount, uid, { userId });
          return Response.json({ customToken }, { headers: cors });
        }

        if (url.pathname === "/auth/claim") {
          const authHeader = request.headers.get("Authorization") || "";
          const idToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7) : "";
          const userId = String(body.userId || "").trim();
          if (!idToken || !/^[A-Za-z0-9._-]{3,40}$/.test(userId)) {
            return Response.json({ error: "Invalid account setup request" }, { status: 400, headers: cors });
          }
          const lookup = await fetch(`https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${FIREBASE_API_KEY}`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ idToken })
          });
          if (!lookup.ok) return Response.json({ error: "Invalid Firebase session" }, { status: 401, headers: cors });
          const identity = await lookup.json();
          const uid = identity.users && identity.users[0] && identity.users[0].localId;
          const profile = await firestoreGet(accessToken, `users/${encodeURIComponent(userId)}`);
          if (!uid || !profile || readString(profile.fields && profile.fields.uid) !== uid) {
            return Response.json({ error: "Account profile does not match" }, { status: 403, headers: cors });
          }
          const customToken = await createFirebaseCustomToken(serviceAccount, uid, { userId });
          return Response.json({ customToken }, { headers: cors });
        }

        return Response.json({ error: "Not found" }, { status: 404, headers: cors });
      } catch (error) {
        return Response.json({ error: "Authentication service error", detail: String(error && error.message || error) }, { status: 500, headers: cors });
      }
    }

    if (request.method !== "POST" || url.pathname !== "/notify") {
      return Response.json({ error: "Not found" }, { status: 404, headers: cors });
    }

    try {
      if (!env.FIREBASE_SERVICE_ACCOUNT) {
        return Response.json({ error: "Missing FIREBASE_SERVICE_ACCOUNT secret" }, { status: 500, headers: cors });
      }
      const authHeader = request.headers.get("Authorization") || "";
      const idToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7) : "";
      if (!idToken) return Response.json({ error: "Authentication required" }, { status: 401, headers: cors });

      const identity = await fetch(
        `https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${FIREBASE_API_KEY}`,
        { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ idToken }) }
      );
      if (!identity.ok) return Response.json({ error: "Invalid Firebase session" }, { status: 401, headers: cors });
      const identityData = await identity.json();
      const callerUid = identityData.users && identityData.users[0] && identityData.users[0].localId;
      if (!callerUid) return Response.json({ error: "Invalid Firebase user" }, { status: 401, headers: cors });

      const body = await request.json();
      const kind = body.kind === "call" ? "call" : body.kind === "call_cancel" ? "call_cancel" : body.kind === "call_end" ? "call_end" : body.kind === "message" ? "message" : "";
      const documentId = String(body.documentId || "").trim();
      if (!kind || !/^[A-Za-z0-9_-]{1,160}$/.test(documentId)) {
        return Response.json({ error: "Invalid notification request" }, { status: 400, headers: cors });
      }

      const serviceAccount = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
      if (serviceAccount.project_id !== PROJECT_ID) {
        return Response.json({ error: "Service account project mismatch" }, { status: 500, headers: cors });
      }
      const accessToken = await getGoogleAccessToken(serviceAccount);
      const collection = kind === "message" ? "messages" : "callSessions";
      const eventDoc = await firestoreGet(accessToken, `${collection}/${encodeURIComponent(documentId)}`);
      if (!eventDoc) return Response.json({ error: "Event not found" }, { status: 404, headers: cors });
      const fields = eventDoc.fields || {};
      const authenticatedProfile = await firestoreQueryOne(accessToken, "users", "uid", callerUid);
      const authenticatedUserId = readString(authenticatedProfile && authenticatedProfile.fields && authenticatedProfile.fields.userId);
      const eventCallerId = readString(fields.callerId);
      const eventReceiverId = readString(fields.receiverId);
      const isGroupMessage = kind === "message" && fields.isGroup && fields.isGroup.booleanValue === true;
      const groupId = readString(fields.groupId);
      const senderUserId = kind === "message" ? readString(fields.senderId) : authenticatedUserId;
      const receiverUid = kind === "message"
        ? readString(fields.receiverId)
        : (authenticatedUserId === eventCallerId ? eventReceiverId : eventCallerId);
      if (!authenticatedUserId || !senderUserId ||
          (!isGroupMessage && (!receiverUid || receiverUid === senderUserId)) ||
          (isGroupMessage && !groupId)) {
        return Response.json({ error: "Not authorized for this notification" }, { status: 403, headers: cors });
      }
      const sender = await firestoreGet(accessToken, `users/${encodeURIComponent(senderUserId)}`);
      if (!sender || readString(sender.fields && sender.fields.uid) !== callerUid) {
        return Response.json({ error: "Authenticated user does not own this event" }, { status: 403, headers: cors });
      }
      if (isGroupMessage) {
        const group = await firestoreGet(accessToken, `groups/${encodeURIComponent(groupId)}`);
        const memberIds = readStringArray(group && group.fields && group.fields.memberIds);
        if (!memberIds.includes(senderUserId)) return Response.json({ error: "Sender is not a group member" }, { status: 403, headers: cors });
        const senderName = readString(fields.senderName) || "New Message";
        const avatar = readString(sender && sender.fields && sender.fields.photoURL);
        const avatarUrl = avatar.startsWith("https://") ? avatar : avatar.startsWith("data:image/") ? "https://duotalk-notifications.alamin-7ah.workers.dev/avatar?uid=" + encodeURIComponent(senderUserId) : "";
        const preview = messagePreview(fields);
        let sent = 0, skipped = 0;
        for (const memberId of memberIds.filter(id => id !== senderUserId)) {
          const recipient = await firestoreGet(accessToken, `users/${encodeURIComponent(memberId)}`);
          if (!recipient) { skipped++; continue; }
          const muted = readStringArray(recipient.fields && recipient.fields.mutedUsers);
          const blocked = readStringArray(recipient.fields && recipient.fields.blockedUsers);
          if (muted.includes(senderUserId) || blocked.includes(senderUserId)) { skipped++; continue; }
          const privatePush = await firestoreGet(accessToken, `users/${encodeURIComponent(memberId)}/private/push`);
          const tokens = readStringArray(privatePush && privatePush.fields && privatePush.fields.fcmTokens);
          for (const token of tokens) {
            const result = await fetch(`https://fcm.googleapis.com/v1/projects/${PROJECT_ID}/messages:send`, {
              method: "POST",
              headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
              body: JSON.stringify({ message: { token, data: { type: "message", senderId: senderUserId, senderName: (readString(group.fields && group.fields.name) || "Group") + " · " + senderName, avatarUrl, preview, messageId: documentId, groupId }, android: { priority: "HIGH", ttl: "60s" } } })
            });
            if (result.ok) sent++;
          }
        }
        return Response.json({ sent, skipped }, { headers: cors });
      }

      if (kind === "call" && (readString(fields.status) !== "ringing" || authenticatedUserId !== eventCallerId)) {
        return Response.json({ sent: 0, reason: "Call is no longer ringing or caller identity is invalid" }, { headers: cors });
      }
      if (kind === "call_cancel") {
        const callerCancelled = ["ended", "missed"].includes(readString(fields.status)) &&
          authenticatedUserId === eventCallerId && !fields.answeredAt;
        const receiverDeclined = readString(fields.status) === "declined" &&
          authenticatedUserId === eventReceiverId && !fields.answeredAt;
        if (!callerCancelled && !receiverDeclined) {
          return Response.json({ sent: 0, reason: "Call cancellation is not authorized or call is still active" }, { status: 403, headers: cors });
        }
      }

      if (kind === "call_end" && (readString(fields.status) !== "ended" || !fields.answeredAt || ![eventCallerId, eventReceiverId].includes(authenticatedUserId))) {
        return Response.json({ sent: 0, reason: "Call end notification is not authorized or call was not answered" }, { status: 403, headers: cors });
      }

      const recipient = await firestoreGet(accessToken, `users/${encodeURIComponent(receiverUid)}`);
      const muted = readStringArray(recipient && recipient.fields && recipient.fields.mutedUsers);
      const blocked = readStringArray(recipient && recipient.fields && recipient.fields.blockedUsers);
      if (muted.includes(senderUserId)) return Response.json({ sent: 0, reason: "Recipient muted this sender" }, { headers: cors });
      if (blocked.includes(senderUserId)) return Response.json({ sent: 0, reason: "Recipient blocked this sender" }, { headers: cors });
      const privatePush = await firestoreGet(accessToken, `users/${encodeURIComponent(receiverUid)}/private/push`);
      const tokens = readStringArray(privatePush && privatePush.fields && privatePush.fields.fcmTokens);
      if (!tokens.length) return Response.json({ sent: 0, reason: "Recipient has no registered devices" }, { headers: cors });

      const senderName = kind === "message"
        ? readString(fields.senderName) || "New Message"
        : kind === "call_end" || (kind === "call_cancel" && authenticatedUserId === eventReceiverId)
          ? readString(sender.fields && sender.fields.name) || "Contact"
          : readString(fields.callerName) || "Incoming Call";
      const avatar = readString(sender && sender.fields && sender.fields.photoURL);
      const avatarUrl = avatar.startsWith("https://")
        ? avatar
        : avatar.startsWith("data:image/")
          ? "https://duotalk-notifications.alamin-7ah.workers.dev/avatar?uid=" + encodeURIComponent(senderUserId)
          : "";
      const preview = kind === "call"
        ? "Incoming " + (readString(fields.mode) || "Audio Call")
        : kind === "call_cancel"
          ? (authenticatedUserId === eventReceiverId ? "Call declined" : "Missed " + (readString(fields.mode) || "Audio Call"))
          : kind === "call_end"
            ? "Call ended"
            : messagePreview(fields);
      let sent = 0;
      const stale = [];
      for (const token of tokens) {
        const result = await fetch(`https://fcm.googleapis.com/v1/projects/${PROJECT_ID}/messages:send`, {
          method: "POST",
          headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
          body: JSON.stringify({
            message: {
              token,
              data: {
                type: kind,
                senderId: senderUserId,
                senderName,
                avatarUrl,
                preview,
                messageId: kind === "message" ? documentId : "",
                callId: kind === "call" || kind === "call_cancel" || kind === "call_end" ? documentId : ""
              },
              android: { priority: "HIGH", ttl: kind === "call" || kind === "call_end" ? "90s" : "60s" }
            }
          })
        });
        if (result.ok) sent++;
        else {
          const err = await result.json().catch(() => ({}));
          const errorText = JSON.stringify(err);
          if (errorText.includes("UNREGISTERED") || errorText.includes("registration-token-not-registered")) stale.push(token);
        }
      }
      return Response.json({ sent, staleTokens: stale.length }, { headers: cors });
    } catch (error) {
      return Response.json({ error: "Notification gateway error", detail: String(error && error.message || error) }, { status: 500, headers: cors });
    }
  }
};


async function firestoreQueryOne(accessToken, collection, field, value) {
  const response = await fetch(`https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents:runQuery`, {
    method: "POST",
    headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: collection }],
        where: { fieldFilter: { field: { fieldPath: field }, op: "EQUAL", value: { stringValue: String(value) } } },
        limit: 1
      }
    })
  });
  if (!response.ok) throw new Error("Firestore lookup failed: " + response.status);
  const rows = await response.json();
  const row = Array.isArray(rows) && rows.find(item => item.document);
  return row ? row.document : null;
}
function normalizePhone(value) {
  let phone = String(value || "").trim().replace(/[() .-]/g, "");
  if (phone.startsWith("00")) phone = "+" + phone.slice(2);
  if (phone.startsWith("01") && phone.length === 11) phone = "+88" + phone;
  if (phone.startsWith("8801") && phone.length === 13) phone = "+" + phone;
  return phone;
}
async function createFirebaseCustomToken(serviceAccount, uid, claims) {
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const payload = base64url(JSON.stringify({
    iss: serviceAccount.client_email,
    sub: serviceAccount.client_email,
    aud: "https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit",
    iat: now,
    exp: now + 3600,
    uid,
    claims
  }));
  const unsigned = header + "." + payload;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  return unsigned + "." + base64urlBytes(new Uint8Array(signature));
}

function readString(value) {
  if (!value) return "";
  return value.stringValue || value.integerValue || value.doubleValue || "";
}
function readStringArray(value) {
  const values = value && value.arrayValue && value.arrayValue.values || [];
  return values.map(v => v.stringValue).filter(Boolean);
}
function messagePreview(fields) {
  const kind = readString(fields.kind);
  const text = readString(fields.text);
  if (text) return text.slice(0, 180);
  if (kind === "voice") return "🎤 Voice message";
  if (kind === "image" || readString(fields.photoData)) return "📷 Photo";
  if (kind === "video" || readString(fields.videoData)) return "🎬 Video";
  return "Sent a message";
}
async function firestoreGet(accessToken, path) {
  const response = await fetch(`https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents/${path}`, {
    headers: { Authorization: `Bearer ${accessToken}` }
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error("Firestore read failed: " + response.status);
  return response.json();
}
async function getGoogleAccessToken(sa) {
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/datastore https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  }));
  const unsigned = header + "." + claim;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const assertion = unsigned + "." + base64urlBytes(new Uint8Array(signature));
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion })
  });
  const data = await response.json();
  if (!response.ok || !data.access_token) throw new Error("Google OAuth token exchange failed");
  return data.access_token;
}
function pemToArrayBuffer(pem) {
  const b64 = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}
function base64url(value) {
  return btoa(unescape(encodeURIComponent(value))).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function base64urlBytes(bytes) {
  let binary = "";
  bytes.forEach(b => binary += String.fromCharCode(b));
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
