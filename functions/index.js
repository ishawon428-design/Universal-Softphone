/**
 * Universal Softphone (UniPhone) — Firebase Cloud Functions
 * Automated Premium Credit & Activation Control Room Backend
 *
 * Security model:
 * - Enforces Firebase Auth + server-verified Admin custom claims / administrators/{uid}
 * - Never hardcodes admin passwords or secrets in source code
 * - Atomic Firestore transactions prevent double-redemption and race conditions
 * - Uses named Firestore database matching firebase_applet_config.xml
 */

const crypto = require("crypto");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");

initializeApp();

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-universa-4053cc9a-ec45-44d1-bc48-fd71a13e89e6";
const OWNER_EMAIL = (process.env.OWNER_ADMIN_EMAIL || "ishawon428@gmail.com").toLowerCase();

const db = getFirestore(DATABASE_ID);

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function sha256Hex(input) {
  return crypto.createHash("sha256").update(input, "utf8").digest("hex");
}

function normalizeCode(raw) {
  return String(raw || "").trim().toUpperCase().replace(/\s+/g, "");
}

function generateRawCode() {
  const bytes = crypto.randomBytes(12);
  let chars = "";
  for (let i = 0; i < 12; i++) {
    chars += CODE_ALPHABET[bytes[i] % CODE_ALPHABET.length];
  }
  return `UNIPHONE-${chars.slice(0, 4)}-${chars.slice(4, 8)}-${chars.slice(8, 12)}`;
}

function maskCode(code) {
  const tail = code.slice(-4);
  return `UNIPHONE-****-****-${tail}`;
}

async function assertAdmin(request) {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = request.auth.uid;
  const email = String(request.auth.token.email || "").toLowerCase();
  const emailVerified = request.auth.token.email_verified === true;
  if (email === OWNER_EMAIL && emailVerified) {
    return { uid, email };
  }
  if (request.auth.token.admin === true) {
    return { uid, email };
  }
  const adminSnap = await db.collection("administrators").doc(uid).get();
  if (adminSnap.exists && adminSnap.data().active === true) {
    return { uid, email };
  }
  throw new HttpsError("permission-denied", "Administrator access denied.");
}

async function writeAuditLog(action, actorUid, actorEmail, targetId, summary) {
  await db.collection("audit_logs").add({
    action,
    actorUid,
    actorEmail: actorEmail || "",
    targetId: targetId || "",
    summary,
    createdAt: FieldValue.serverTimestamp(),
  });
}

/**
 * Grants Firebase Custom Claim `admin: true` to the verified owner or an active administrator.
 */
exports.bootstrapAdminClaim = onCall({ enforceAppCheck: false }, async (request) => {
  const admin = await assertAdmin(request);
  await getAuth().setCustomUserClaims(admin.uid, { admin: true, role: "ADMIN" });
  const ref = db.collection("administrators").doc(admin.uid);
  const existing = await ref.get();
  await ref.set(
    {
      uid: admin.uid,
      email: admin.email,
      displayName: request.auth.token.name || "Administrator",
      role: admin.email === OWNER_EMAIL ? "OWNER" : "ADMIN",
      active: true,
      createdAt: existing.exists ? existing.data().createdAt : FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  await writeAuditLog("ADMIN_CLAIM_SYNCED", admin.uid, admin.email, admin.uid, "Admin custom claim verified.");
  return { ok: true, uid: admin.uid, role: admin.email === OWNER_EMAIL ? "OWNER" : "ADMIN" };
});

/**
 * Generates 1..50 cryptographically random one-time activation codes in Firestore.
 */
exports.generateCreditCodes = onCall({ enforceAppCheck: false }, async (request) => {
  const admin = await assertAdmin(request);
  const {
    planId = "monthly",
    quantity = 1,
    validityHours = 168,
    customDurationDays = null,
    customLifetime = null,
    orderId = "",
    customerName = "",
    customerPhone = "",
  } = request.data || {};

  const count = Math.max(1, Math.min(50, Number(quantity) || 1));
  const planSnap = await db.collection("premium_plans").doc(String(planId)).get();
  const plan = planSnap.exists
    ? planSnap.data()
    : { name: "Monthly Premium", durationDays: 30, lifetime: false };

  const lifetime = typeof customLifetime === "boolean" ? customLifetime : Boolean(plan.lifetime);
  const durationDays = lifetime
    ? 0
    : Math.max(1, Number(customDurationDays || plan.durationDays || 30));
  const hours = Math.max(0, Number(validityHours) || 0);
  const expiresAtMillis = hours > 0 ? Date.now() + hours * 3600 * 1000 : 0;
  const batchId = `BATCH-${Date.now()}`;

  const generated = [];
  const batch = db.batch();

  for (let i = 0; i < count; i++) {
    const rawCode = generateRawCode();
    const codeHash = sha256Hex(rawCode);
    const masked = maskCode(rawCode);

    batch.set(db.collection("credit_codes").doc(codeHash), {
      codeMasked: masked,
      planId: String(planId),
      planName: String(plan.name),
      durationDays,
      lifetime,
      validityHours: hours,
      status: "ACTIVE",
      expiresAtMillis,
      batchId,
      orderId: String(orderId || ""),
      customerName: String(customerName || ""),
      customerPhone: String(customerPhone || ""),
      createdByUid: admin.uid,
      usedByUid: "",
      usedByEmail: "",
      usedByDeviceId: "",
      createdAt: FieldValue.serverTimestamp(),
      usedAt: null,
      updatedAt: FieldValue.serverTimestamp(),
    });

    batch.set(db.collection("admin_code_vault").doc(codeHash), {
      codePlaintext: rawCode,
      codeMasked: masked,
      planId: String(planId),
      planName: String(plan.name),
      batchId,
      createdByUid: admin.uid,
      createdAt: FieldValue.serverTimestamp(),
    });

    generated.push({ code: rawCode, codeHash, codeMasked: masked, planName: plan.name });
  }

  await batch.commit();
  await writeAuditLog(
    "CODE_GENERATED",
    admin.uid,
    admin.email,
    batchId,
    `Generated ${count} activation code(s) for ${plan.name}.`
  );

  return { batchId, codes: generated };
});

/**
 * Atomically validates and redeems a one-time activation code for the authenticated user.
 */
exports.redeemActivationCode = onCall({ enforceAppCheck: false }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Please sign in before activating Premium.");
  }
  const uid = request.auth.uid;
  const email = String(request.auth.token.email || "");
  const normalized = normalizeCode(request.data?.activationCode);
  if (normalized.length < 8) {
    throw new HttpsError("invalid-argument", "Invalid activation code format.");
  }

  const codeHash = sha256Hex(normalized);
  const codeRef = db.collection("credit_codes").doc(codeHash);
  const subRef = db.collection("subscriptions").doc(uid);

  const result = await db.runTransaction(async (tx) => {
    const codeSnap = await tx.get(codeRef);
    if (!codeSnap.exists) {
      throw new HttpsError("not-found", "Activation code is invalid or does not exist.");
    }
    const code = codeSnap.data();
    if (code.status === "USED" || code.usedByUid) {
      throw new HttpsError("failed-precondition", "This activation code has already been used.");
    }
    if (code.status === "REVOKED") {
      throw new HttpsError("failed-precondition", "This activation code has been revoked.");
    }
    const now = Date.now();
    if (code.expiresAtMillis > 0 && code.expiresAtMillis <= now) {
      throw new HttpsError("failed-precondition", "This activation code has expired.");
    }

    const subSnap = await tx.get(subRef);
    const existingExpiry =
      subSnap.exists && subSnap.data().expiresAtMillis > now ? subSnap.data().expiresAtMillis : now;
    const newExpiresAtMillis = code.lifetime
      ? 0
      : existingExpiry + Number(code.durationDays || 30) * 86400 * 1000;

    const deviceId = String(request.data?.deviceId || "");
    const customerName = String(request.data?.customerName || request.auth.token.name || "");
    const customerPhone = String(request.data?.customerPhone || "");

    tx.update(codeRef, {
      status: "USED",
      usedByUid: uid,
      usedByEmail: email,
      usedByDeviceId: deviceId,
      usedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    tx.set(subRef, {
      uid,
      email,
      customerName,
      customerPhone,
      deviceId,
      planId: code.planId,
      planName: code.planName,
      lifetime: Boolean(code.lifetime),
      status: "ACTIVE",
      revoked: false,
      revokeReason: "",
      lastCodeHash: codeHash,
      lastCodeMasked: code.codeMasked,
      orderId: code.orderId || "",
      expiresAtMillis: newExpiresAtMillis,
      activatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    tx.set(db.collection("activation_records").doc(codeHash), {
      uid,
      email,
      customerName,
      customerPhone,
      deviceId,
      planId: code.planId,
      planName: code.planName,
      lifetime: Boolean(code.lifetime),
      durationDays: Number(code.durationDays || 0),
      codeHash,
      codeMasked: code.codeMasked,
      orderId: code.orderId || "",
      status: "ACTIVATED",
      expiresAtMillis: newExpiresAtMillis,
      activatedAt: FieldValue.serverTimestamp(),
    });

    tx.set(db.collection("redemption_history").doc(codeHash), {
      uid,
      email,
      codeHash,
      codeMasked: code.codeMasked,
      planId: code.planId,
      planName: code.planName,
      lifetime: Boolean(code.lifetime),
      durationDays: Number(code.durationDays || 0),
      deviceId,
      expiresAtMillis: newExpiresAtMillis,
      source: "CODE_REDEMPTION",
      redeemedAt: FieldValue.serverTimestamp(),
    });

    return {
      activated: true,
      planName: code.planName,
      lifetime: Boolean(code.lifetime),
      expiresAtMillis: newExpiresAtMillis,
    };
  });

  await writeAuditLog(
    "CODE_REDEEMED",
    uid,
    email,
    codeHash,
    `User redeemed activation code for ${result.planName}.`
  );
  return result;
});

/**
 * Revokes an unused activation code.
 */
exports.revokeCreditCode = onCall({ enforceAppCheck: false }, async (request) => {
  const admin = await assertAdmin(request);
  const codeHash = String(request.data?.codeHash || "");
  if (!/^[a-f0-9]{64}$/.test(codeHash)) {
    throw new HttpsError("invalid-argument", "Invalid codeHash.");
  }
  const ref = db.collection("credit_codes").doc(codeHash);
  await ref.update({
    status: "REVOKED",
    updatedAt: FieldValue.serverTimestamp(),
  });
  await writeAuditLog("CODE_REVOKED", admin.uid, admin.email, codeHash, "Revoked activation code.");
  return { ok: true };
});

/**
 * Extends, upgrades to Lifetime, or revokes a user's Premium subscription.
 */
exports.manageUserSubscription = onCall({ enforceAppCheck: false }, async (request) => {
  const admin = await assertAdmin(request);
  const { targetUid, action, extraDays = 30, reason = "Updated by administrator" } = request.data || {};
  if (!targetUid) {
    throw new HttpsError("invalid-argument", "targetUid is required.");
  }
  const subRef = db.collection("subscriptions").doc(String(targetUid));
  const snap = await subRef.get();
  if (!snap.exists) {
    throw new HttpsError("not-found", "Subscription not found.");
  }
  const current = snap.data();
  const now = Date.now();

  if (action === "REVOKE") {
    await subRef.update({
      status: "REVOKED",
      revoked: true,
      revokeReason: String(reason),
      updatedAt: FieldValue.serverTimestamp(),
    });
    await writeAuditLog("SUBSCRIPTION_REVOKED", admin.uid, admin.email, targetUid, `Revoked subscription: ${reason}`);
    return { ok: true, status: "REVOKED" };
  }

  if (action === "LIFETIME") {
    await subRef.update({
      planId: "lifetime",
      planName: "Lifetime Premium",
      lifetime: true,
      status: "ACTIVE",
      revoked: false,
      revokeReason: "",
      expiresAtMillis: 0,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await writeAuditLog("SUBSCRIPTION_LIFETIME", admin.uid, admin.email, targetUid, "Upgraded user to Lifetime Premium.");
    return { ok: true, status: "ACTIVE", lifetime: true };
  }

  const days = Math.max(1, Number(extraDays) || 30);
  const base = current.expiresAtMillis > now ? current.expiresAtMillis : now;
  const nextExpiry = base + days * 86400 * 1000;
  await subRef.update({
    status: "ACTIVE",
    revoked: false,
    revokeReason: "",
    lifetime: false,
    expiresAtMillis: nextExpiry,
    updatedAt: FieldValue.serverTimestamp(),
  });
  await writeAuditLog("SUBSCRIPTION_EXTENDED", admin.uid, admin.email, targetUid, `Extended subscription by ${days} days.`);
  return { ok: true, status: "ACTIVE", expiresAtMillis: nextExpiry };
});
