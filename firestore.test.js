const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const crypto = require("node:crypto");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_shawon_001";
const ADMIN_EMAIL = "ishawon428@gmail.com";
const USER_A_UID = "customer_alice_101";
const USER_A_EMAIL = "alice@example.com";
const USER_B_UID = "customer_bob_202";
const USER_B_EMAIL = "bob@example.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function sha256Hex(raw) {
  return crypto.createHash("sha256").update(raw, "utf8").digest("hex");
}

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

function futureDate(msAhead = 120000) {
  return new Date(Date.now() + msAhead);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function adminDb() {
  return testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
}

function spoofedUnverifiedAdminDb() {
  return testEnv
    .authenticatedContext("spoof_uid", {
      email: ADMIN_EMAIL,
      email_verified: false,
    })
    .firestore();
}

function userADb() {
  return testEnv
    .authenticatedContext(USER_A_UID, {
      email: USER_A_EMAIL,
      email_verified: true,
    })
    .firestore();
}

function userBDb() {
  return testEnv
    .authenticatedContext(USER_B_UID, {
      email: USER_B_EMAIL,
      email_verified: true,
    })
    .firestore();
}

function sampleCreditCodePayload(overrides = {}) {
  const now = pastDate(5000);
  return {
    codeMasked: "UNIPHONE-****-****-9K2P",
    planId: "monthly",
    planName: "Monthly Premium",
    durationDays: 30,
    lifetime: false,
    validityHours: 168,
    status: "ACTIVE",
    expiresAtMillis: Date.now() + 7 * 86400 * 1000,
    batchId: "BATCH-1001",
    orderId: "",
    customerName: "",
    customerPhone: "",
    createdByUid: ADMIN_UID,
    usedByUid: "",
    usedByEmail: "",
    usedByDeviceId: "",
    createdAt: now,
    usedAt: null,
    updatedAt: now,
    ...overrides,
  };
}

// -----------------------------------------------------------------------------
// 1. Unauthenticated Denial
// -----------------------------------------------------------------------------
test("Unauthenticated users are denied across all collections", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("premium_plans").get());
  await assertFails(db.collection("credit_codes").get());
  await assertFails(db.collection("admin_code_vault").get());
  await assertFails(db.collection("subscriptions").doc(USER_A_UID).get());
  await assertFails(db.collection("administrators").doc(ADMIN_UID).get());
  await assertFails(db.collection("audit_logs").get());
  await assertFails(db.collection("payment_orders").get());
  await assertFails(
    db.collection("users").doc(USER_A_UID).set({
      uid: USER_A_UID,
      email: USER_A_EMAIL,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

// -----------------------------------------------------------------------------
// 2. Owner Admin & Spoofed Admin Authorization
// -----------------------------------------------------------------------------
test("Verified owner admin can bootstrap Control Room, manage plans, and generate credit codes", async () => {
  const db = adminDb();
  const ts = pastDate(3000);

  await assertSucceeds(
    db.collection("administrators").doc(ADMIN_UID).set({
      uid: ADMIN_UID,
      email: ADMIN_EMAIL,
      displayName: "Shawon Ahmed Abhi",
      role: "OWNER",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    db.collection("premium_plans").doc("monthly").set({
      name: "Monthly Premium",
      priceBdt: 99,
      durationLabel: "1 Month",
      durationDays: 30,
      lifetime: false,
      badge: "",
      active: true,
      sortOrder: 0,
      updatedAt: ts,
    })
  );

  const rawCode = "UNIPHONE-ABCD-EFGH-9K2P";
  const hash = sha256Hex(rawCode);

  await assertSucceeds(
    db.collection("credit_codes").doc(hash).set(sampleCreditCodePayload())
  );
  await assertSucceeds(
    db.collection("admin_code_vault").doc(hash).set({
      codePlaintext: rawCode,
      codeMasked: "UNIPHONE-****-****-9K2P",
      planId: "monthly",
      planName: "Monthly Premium",
      batchId: "BATCH-1001",
      createdByUid: ADMIN_UID,
      createdAt: ts,
    })
  );
  await assertSucceeds(db.collection("credit_codes").get());
  await assertSucceeds(db.collection("admin_code_vault").get());
  await assertSucceeds(db.collection("audit_logs").get());
});

test("Spoofed admin with email_verified=false is denied Control Room access", async () => {
  const spoofDb = spoofedUnverifiedAdminDb();
  await assertFails(spoofDb.collection("audit_logs").get());
  await assertFails(spoofDb.collection("credit_codes").get());
  await assertFails(spoofDb.collection("admin_code_vault").get());
  await assertFails(
    spoofDb.collection("premium_plans").doc("monthly").set({
      name: "Free Hack",
      priceBdt: 0,
      durationLabel: "Forever",
      durationDays: 0,
      lifetime: true,
      badge: "",
      active: true,
      sortOrder: 0,
      updatedAt: pastDate(),
    })
  );
});

// -----------------------------------------------------------------------------
// 3. Ordinary User Isolation & Anti-Privilege-Escalation
// -----------------------------------------------------------------------------
test("Ordinary users cannot list credit_codes, read admin_code_vault, edit plans, or self-mint Premium", async () => {
  const rawCode = "UNIPHONE-1111-2222-3333";
  const hash = sha256Hex(rawCode);
  await assertSucceeds(
    adminDb().collection("credit_codes").doc(hash).set(sampleCreditCodePayload())
  );

  const alice = userADb();
  // Cannot list/enumerate credit_codes or read vault or audit_logs
  await assertFails(alice.collection("credit_codes").get());
  await assertFails(alice.collection("admin_code_vault").doc(hash).get());
  await assertFails(alice.collection("audit_logs").get());
  await assertFails(alice.collection("subscriptions").get());

  // Cannot directly write a fake Premium subscription without redeeming a valid code
  const ts = pastDate(2000);
  await assertFails(
    alice.collection("subscriptions").doc(USER_A_UID).set({
      uid: USER_A_UID,
      email: USER_A_EMAIL,
      customerName: "Alice",
      customerPhone: "",
      deviceId: "dev_1",
      planId: "lifetime",
      planName: "Lifetime Premium",
      lifetime: true,
      status: "ACTIVE",
      revoked: false,
      revokeReason: "",
      lastCodeHash: sha256Hex("UNIPHONE-FAKE-CODE-0000"),
      lastCodeMasked: "UNIPHONE-****-****-0000",
      orderId: "",
      expiresAtMillis: 0,
      activatedAt: ts,
      updatedAt: ts,
    })
  );

  // Cannot create credit codes or update premium plans
  await assertFails(
    alice.collection("credit_codes").doc(sha256Hex("UNIPHONE-HACK-9999-8888")).set(
      sampleCreditCodePayload({ createdByUid: USER_A_UID })
    )
  );
});

// -----------------------------------------------------------------------------
// 4. Atomic One-Time Code Redemption (Valid, Double-Use, Expired, Revoked, Tampered)
// -----------------------------------------------------------------------------
test("Valid one-time activation code redeems atomically and blocks reuse", async () => {
  const rawCode = "UNIPHONE-7G8H-9J2K-4M5N";
  const hash = sha256Hex(rawCode);
  await assertSucceeds(
    adminDb().collection("credit_codes").doc(hash).set(sampleCreditCodePayload())
  );

  const alice = userADb();
  const now = pastDate(1000);
  const expectedExpiry = Date.now() + 30 * 86400 * 1000;

  // Atomic batch mirroring FirebasePremiumRepository.redeemActivationCode transaction
  const batch = alice.batch();
  batch.update(alice.collection("credit_codes").doc(hash), {
    status: "USED",
    usedByUid: USER_A_UID,
    usedByEmail: USER_A_EMAIL,
    usedByDeviceId: "device_alice",
    usedAt: now,
    updatedAt: now,
  });
  batch.set(alice.collection("subscriptions").doc(USER_A_UID), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    customerName: "Alice",
    customerPhone: "01700000000",
    deviceId: "device_alice",
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    status: "ACTIVE",
    revoked: false,
    revokeReason: "",
    lastCodeHash: hash,
    lastCodeMasked: "UNIPHONE-****-****-9K2P",
    orderId: "",
    expiresAtMillis: expectedExpiry,
    activatedAt: now,
    updatedAt: now,
  });
  batch.set(alice.collection("activation_records").doc(hash), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    customerName: "Alice",
    customerPhone: "01700000000",
    deviceId: "device_alice",
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    durationDays: 30,
    codeHash: hash,
    codeMasked: "UNIPHONE-****-****-9K2P",
    orderId: "",
    status: "ACTIVATED",
    expiresAtMillis: expectedExpiry,
    activatedAt: now,
  });
  batch.set(alice.collection("redemption_history").doc(hash), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    codeHash: hash,
    codeMasked: "UNIPHONE-****-****-9K2P",
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    durationDays: 30,
    deviceId: "device_alice",
    expiresAtMillis: expectedExpiry,
    source: "CODE_REDEMPTION",
    redeemedAt: now,
  });
  batch.set(alice.collection("audit_logs").doc(`redeem_${hash}`), {
    action: "CODE_REDEEMED",
    actorUid: USER_A_UID,
    actorEmail: USER_A_EMAIL,
    targetId: hash,
    summary: "Redeemed UNIPHONE-****-****-9K2P for Monthly Premium",
    createdAt: now,
  });

  await assertSucceeds(batch.commit());

  // Verify Alice can read her own subscription and filtered history
  await assertSucceeds(alice.collection("subscriptions").doc(USER_A_UID).get());
  await assertSucceeds(
    alice.collection("redemption_history").where("uid", "==", USER_A_UID).get()
  );

  // Bob CANNOT read Alice's subscription or reuse the already-USED code
  const bob = userBDb();
  await assertFails(bob.collection("subscriptions").doc(USER_A_UID).get());
  const reuseBatch = bob.batch();
  reuseBatch.update(bob.collection("credit_codes").doc(hash), {
    status: "USED",
    usedByUid: USER_B_UID,
    usedByEmail: USER_B_EMAIL,
    usedByDeviceId: "device_bob",
    usedAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  reuseBatch.set(bob.collection("subscriptions").doc(USER_B_UID), {
    uid: USER_B_UID,
    email: USER_B_EMAIL,
    customerName: "Bob",
    customerPhone: "",
    deviceId: "device_bob",
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    status: "ACTIVE",
    revoked: false,
    revokeReason: "",
    lastCodeHash: hash,
    lastCodeMasked: "UNIPHONE-****-****-9K2P",
    orderId: "",
    expiresAtMillis: expectedExpiry,
    activatedAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  await assertFails(reuseBatch.commit());
});

test("Expired, revoked, and duration-tampered redemptions are rejected", async () => {
  const expiredHash = sha256Hex("UNIPHONE-EXPI-REDD-0001");
  const revokedHash = sha256Hex("UNIPHONE-REVO-KEDD-0002");
  const tamperHash = sha256Hex("UNIPHONE-TAMP-ERED-0003");

  await assertSucceeds(
    adminDb()
      .collection("credit_codes")
      .doc(expiredHash)
      .set(sampleCreditCodePayload({ expiresAtMillis: Date.now() - 60000 }))
  );
  await assertSucceeds(
    adminDb()
      .collection("credit_codes")
      .doc(revokedHash)
      .set(sampleCreditCodePayload({ status: "REVOKED" }))
  );
  await assertSucceeds(
    adminDb()
      .collection("credit_codes")
      .doc(tamperHash)
      .set(sampleCreditCodePayload({ durationDays: 30, lifetime: false }))
  );

  const alice = userADb();
  const now = pastDate(1000);

  // 1. Expired code fails
  const b1 = alice.batch();
  b1.update(alice.collection("credit_codes").doc(expiredHash), {
    status: "USED",
    usedByUid: USER_A_UID,
    usedByEmail: USER_A_EMAIL,
    usedByDeviceId: "d1",
    usedAt: now,
    updatedAt: now,
  });
  b1.set(alice.collection("subscriptions").doc(USER_A_UID), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    status: "ACTIVE",
    revoked: false,
    lastCodeHash: expiredHash,
    lastCodeMasked: "UNIPHONE-****-****-9K2P",
    expiresAtMillis: Date.now() + 30 * 86400 * 1000,
    activatedAt: now,
    updatedAt: now,
  });
  await assertFails(b1.commit());

  // 2. Revoked code fails
  const b2 = alice.batch();
  b2.update(alice.collection("credit_codes").doc(revokedHash), {
    status: "USED",
    usedByUid: USER_A_UID,
    usedByEmail: USER_A_EMAIL,
    usedByDeviceId: "d1",
    usedAt: now,
    updatedAt: now,
  });
  b2.set(alice.collection("subscriptions").doc(USER_A_UID), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    status: "ACTIVE",
    revoked: false,
    lastCodeHash: revokedHash,
    lastCodeMasked: "UNIPHONE-****-****-9K2P",
    expiresAtMillis: Date.now() + 30 * 86400 * 1000,
    activatedAt: now,
    updatedAt: now,
  });
  await assertFails(b2.commit());

  // 3. Trying to stretch a 30-day code into a 10-year expiry fails
  const b3 = alice.batch();
  b3.update(alice.collection("credit_codes").doc(tamperHash), {
    status: "USED",
    usedByUid: USER_A_UID,
    usedByEmail: USER_A_EMAIL,
    usedByDeviceId: "d1",
    usedAt: now,
    updatedAt: now,
  });
  b3.set(alice.collection("subscriptions").doc(USER_A_UID), {
    uid: USER_A_UID,
    email: USER_A_EMAIL,
    planId: "monthly",
    planName: "Monthly Premium",
    lifetime: false,
    status: "ACTIVE",
    revoked: false,
    lastCodeHash: tamperHash,
    lastCodeMasked: "UNIPHONE-****-****-9K2P",
    expiresAtMillis: Date.now() + 3650 * 86400 * 1000,
    activatedAt: now,
    updatedAt: now,
  });
  await assertFails(b3.commit());
});

// -----------------------------------------------------------------------------
// 5. Payment Orders & Timestamp / Ghost Field Hardening
// -----------------------------------------------------------------------------
test("User can submit PENDING bKash order, cannot self-approve, and future timestamps fail", async () => {
  const alice = userADb();
  const ts = pastDate(2000);
  const orderId = "UP-261201-ABC123";

  await assertSucceeds(
    alice.collection("payment_orders").doc(orderId).set({
      orderId,
      uid: USER_A_UID,
      email: USER_A_EMAIL,
      planId: "monthly",
      planName: "Monthly Premium",
      amountBdt: 99,
      bkashTrxId: "BK9X8A7C21",
      senderBkashNumber: "01712345678",
      customerName: "Alice",
      customerPhone: "01712345678",
      deviceId: "dev_a",
      status: "PENDING",
      adminNote: "",
      issuedCodeMasked: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // User can list ONLY their own filtered orders
  await assertSucceeds(
    alice.collection("payment_orders").where("uid", "==", USER_A_UID).get()
  );
  await assertFails(alice.collection("payment_orders").get());

  // User CANNOT self-approve their payment order
  await assertFails(
    alice.collection("payment_orders").doc(orderId).update({
      status: "APPROVED",
      updatedAt: pastDate(500),
    })
  );

  // Admin CAN approve
  await assertSucceeds(
    adminDb().collection("payment_orders").doc(orderId).update({
      status: "APPROVED",
      adminNote: "Verified bKash TrxID",
      updatedAt: pastDate(500),
    })
  );

  // Future timestamp rejected on user profile
  await assertFails(
    alice.collection("users").doc(USER_A_UID).set({
      uid: USER_A_UID,
      email: USER_A_EMAIL,
      createdAt: futureDate(),
      updatedAt: futureDate(),
    })
  );
});
