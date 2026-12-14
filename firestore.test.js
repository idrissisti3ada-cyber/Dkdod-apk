const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_idriss";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const ADMIN_EMAIL = "idrissisti3ada@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function adminContext(uid = ADMIN_UID) {
  return testEnv.authenticatedContext(uid, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("devices").get());
  await assertFails(unauthDb.collection("access_keys").get());
  await assertFails(unauthDb.collection("blocked_devices").doc("dev_1").get());
  await assertFails(
    unauthDb.collection("devices").doc("alice_dev").set({
      deviceId: "dev_1",
      deviceName: "Pixel",
      ownerUid: ALICE_UID,
      blocked: false,
      activeKeyId: "",
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Email spoofing test: unverified admin email or fake admin key proof is rejected", async () => {
  const spoofEmailDb = testEnv.authenticatedContext(BOB_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(spoofEmailDb.collection("access_keys").get());
  await assertFails(
    spoofEmailDb.collection("admins").doc(BOB_UID).set({
      userId: BOB_UID,
      grantedByKey: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("admins").doc(BOB_UID).set({
      userId: BOB_UID,
      grantedByKey: true,
      keyProof: "wrong-key",
      createdAt: now,
      updatedAt: now,
    })
  );
  // Valid admin key proof allows secondary admin registration
  await assertSucceeds(
    bobDb.collection("admins").doc(BOB_UID).set({
      userId: BOB_UID,
      grantedByKey: true,
      keyProof: "Idriss.2008",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Device registration, ownership isolation, shadow fields, and cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);
  const aliceRecordId = `${ALICE_UID}_dev123`;

  // Missing document get allowed so app can check initial state
  await assertSucceeds(aliceDb.collection("devices").doc(aliceRecordId).get());

  // Shadow field injection rejected
  await assertFails(
    aliceDb.collection("devices").doc(aliceRecordId).set({
      deviceId: "dev123",
      deviceName: "Samsung Galaxy",
      ownerUid: ALICE_UID,
      blocked: false,
      activeKeyId: "",
      isAdmin: true,
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Regular user cannot self-mark blocked=true
  await assertFails(
    aliceDb.collection("devices").doc(aliceRecordId).set({
      deviceId: "dev123",
      deviceName: "Samsung Galaxy",
      ownerUid: ALICE_UID,
      blocked: true,
      activeKeyId: "",
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid create payload succeeds (matches CloudLicenseRepository payload)
  await assertSucceeds(
    aliceDb.collection("devices").doc(aliceRecordId).set({
      deviceId: "dev123",
      deviceName: "Samsung Galaxy",
      ownerUid: ALICE_UID,
      ownerEmail: "alice@example.com",
      blocked: false,
      activeKeyId: "",
      appVersion: "2.0",
      androidVersion: "Android 15 (SDK 35)",
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Filtered owner query & single doc get succeed; unfiltered query fails for non-admin
  await assertSucceeds(
    aliceDb.collection("devices").where("ownerUid", "==", ALICE_UID).get()
  );
  await assertFails(aliceDb.collection("devices").get());

  // Bob cannot read, update, or delete Alice's device
  await assertFails(bobDb.collection("devices").doc(aliceRecordId).get());
  await assertFails(
    bobDb.collection("devices").doc(aliceRecordId).update({
      deviceName: "Hacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(bobDb.collection("devices").doc(aliceRecordId).delete());

  // Alice can update her own heartbeat & activeKeyId and clear activeKeyId on revocation
  await assertSucceeds(
    aliceDb.collection("devices").doc(aliceRecordId).update({
      activeKeyId: "KEY001",
      lastSeenAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("devices").doc(aliceRecordId).update({
      activeKeyId: "",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("devices").doc(aliceRecordId).update({
      blocked: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Admin generates key, user claims once, second claim fails, admin revokes key and blocks device", async () => {
  const adminDb = adminContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const recordId = `${ALICE_UID}_dev_alice`;

  // Alice cannot generate an access key
  await assertFails(
    aliceDb.collection("access_keys").doc("KEY_ABCD").set({
      keyCode: "MCH-ABCD-1234",
      label: "Fake",
      durationSeconds: 3600,
      unlimited: false,
      revoked: false,
      createdByUid: ALICE_UID,
      usedByUid: "",
      usedByDeviceId: "",
      expiresAtMillis: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Admin creates access key & Alice registers device
  await assertSucceeds(
    adminDb.collection("access_keys").doc("KEY_ABCD").set({
      keyCode: "MCH-ABCD-1234",
      label: "Client 1",
      durationSeconds: 3600,
      unlimited: false,
      revoked: false,
      createdByUid: ADMIN_UID,
      usedByUid: "",
      usedByDeviceId: "",
      expiresAtMillis: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("devices").doc(recordId).set({
      deviceId: "dev_alice",
      deviceName: "Pixel 8",
      ownerUid: ALICE_UID,
      blocked: false,
      activeKeyId: "",
      lastSeenAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Alice reads & claims single-use key
  await assertSucceeds(aliceDb.collection("access_keys").doc("KEY_ABCD").get());
  await assertFails(aliceDb.collection("access_keys").get()); // No list for non-admin

  const futureExpiry = Date.now() + 3600 * 1000;
  await assertSucceeds(
    aliceDb.collection("access_keys").doc("KEY_ABCD").update({
      usedByUid: ALICE_UID,
      usedByDeviceId: "dev_alice",
      expiresAtMillis: futureExpiry,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Second attempt by Bob to reuse same key MUST FAIL at rules layer
  await assertFails(
    bobDb.collection("access_keys").doc("KEY_ABCD").update({
      usedByUid: BOB_UID,
      usedByDeviceId: "dev_bob",
      expiresAtMillis: futureExpiry,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Admin remotely destroys key and blocks device across reinstalls
  await assertSucceeds(
    adminDb.collection("access_keys").doc("KEY_ABCD").update({
      revoked: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    adminDb.collection("blocked_devices").doc("dev_alice").set({
      blocked: true,
      createdAt: created,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    adminDb.collection("devices").doc(recordId).update({
      blocked: true,
      activeKeyId: "",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Any signed-in user checking blocked_devices/dev_alice gets blocked=true (no list allowed)
  await assertSucceeds(bobDb.collection("blocked_devices").doc("dev_alice").get());
  await assertFails(bobDb.collection("blocked_devices").get());

  // Blocked device cannot re-register under another UID (reinstall evasion blocked)
  await assertFails(
    bobDb.collection("devices").doc(`${BOB_UID}_dev_alice`).set({
      deviceId: "dev_alice",
      deviceName: "Pixel 8",
      ownerUid: BOB_UID,
      blocked: false,
      activeKeyId: "",
      lastSeenAt: new Date(Date.now() - 200),
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Admin can list devices and remove device
  await assertSucceeds(adminDb.collection("devices").get());
  await assertSucceeds(adminDb.collection("devices").doc(recordId).delete());
});
