const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_operator";
const BOB_UID = "bob_operator";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated user cannot read or write device registrations", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("devices").doc("rp-device01").set({
      userId: ALICE_UID,
      deviceId: "rp-device01",
      deviceName: "Pixel 9",
      pairingCode: "492-817",
      pairingStatus: "awaiting_pair",
      online: true,
      batteryLevel: 90,
      networkType: "wifi",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Authenticated owner can create, list, and partially update DeviceRegistration matching Kotlin payload", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const deviceRef = aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("rp-device01");

  await assertSucceeds(
    deviceRef.set({
      userId: ALICE_UID,
      deviceId: "rp-device01",
      deviceName: "Pixel 9 Pro",
      pairingCode: "492-817",
      pairingStatus: "awaiting_pair",
      rtdbUrl: "https://gen-lang-client-0236707884-default-rtdb.firebaseio.com",
      online: true,
      batteryLevel: 88,
      networkType: "wifi",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").get()
  );

  await assertSucceeds(
    deviceRef.update({
      deviceName: "Pixel 9 Pro Lab",
      pairingCode: "492-817",
      pairingStatus: "paired",
      online: true,
      batteryLevel: 84,
      networkType: "mobile_data",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Rejects immutable createdAt mutation, ghost fields, invalid battery, and @DocumentId id injection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const deviceRef = aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("rp-device02");

  await assertSucceeds(
    deviceRef.set({
      userId: ALICE_UID,
      deviceId: "rp-device02",
      deviceName: "Galaxy S25",
      pairingCode: "112-233",
      pairingStatus: "awaiting_pair",
      online: true,
      batteryLevel: 70,
      networkType: "wifi",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Immutable createdAt mutation must fail
  await assertFails(
    deviceRef.update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Out-of-bounds batteryLevel must fail
  await assertFails(
    deviceRef.update({
      batteryLevel: 150,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Extra @DocumentId 'id' field on create must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("rp-device03").set({
      id: "rp-device03",
      userId: ALICE_UID,
      deviceId: "rp-device03",
      deviceName: "Bad Payload",
      pairingCode: "999-888",
      pairingStatus: "awaiting_pair",
      online: true,
      batteryLevel: 50,
      networkType: "wifi",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Cross-user access to another user's device collection is denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("users").doc(BOB_UID).collection("devices").doc("rp-bob01").set({
      userId: BOB_UID,
      deviceId: "rp-bob01",
      deviceName: "Bob Phone",
      pairingCode: "777-666",
      pairingStatus: "paired",
      online: true,
      batteryLevel: 65,
      networkType: "wifi",
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 5000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("devices").doc("rp-bob01").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("devices").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("devices").doc("rp-bob01").update({
      online: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
