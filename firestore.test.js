const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_creator_123";
const BOB_UID = "bob_viewer_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(offsetMs = 2000) {
  return new Date(Date.now() - offsetMs);
}

function futureDate(offsetMs = 60000) {
  return new Date(Date.now() + offsetMs);
}

function validUserProfile(uid) {
  const now = pastDate();
  return {
    userId: uid,
    displayName: "Alice Creator",
    email: "alice@example.com",
    defaultResolution: "FHD_1080P",
    defaultFps: 30,
    defaultBitrateMbps: 12,
    defaultAudioMode: "STUDIO_MIC",
    defaultFacecamEnabled: true,
    defaultFacecamSize: "MEDIUM",
    defaultCountdownSec: 3,
    defaultDestination: "CLOUD",
    createdAt: now,
    updatedAt: now,
  };
}

function validRecording(uid) {
  const now = pastDate();
  return {
    userId: uid,
    title: "Onboarding Walkthrough",
    durationMs: 42500,
    fileSizeBytes: 3800000,
    width: 1080,
    height: 1920,
    fps: 30,
    audioMode: "STUDIO_MIC",
    facecamEnabled: true,
    storageMode: "CLOUD",
    cloudSynced: true,
    cloudVideoStored: false,
    chunkCount: 0,
    localUri: "content://media/external/video/media/42",
    thumbnailBase64: "AAAA",
    shareEnabled: false,
    createdAt: now,
    updatedAt: now,
  };
}

function validSharedRecording(ownerUid, recordingId) {
  const now = pastDate();
  return {
    ownerId: ownerUid,
    ownerName: "Alice Creator",
    recordingId,
    title: "Onboarding Walkthrough",
    durationMs: 42500,
    width: 1080,
    height: 1920,
    fps: 30,
    audioMode: "STUDIO_MIC",
    facecamEnabled: true,
    cloudVideoStored: true,
    chunkCount: 1,
    thumbnailBase64: "AAAA",
    viewCount: 0,
    active: true,
    createdAt: now,
    updatedAt: now,
  };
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

// --- 1. UNAUTHENTICATED DENIAL ---
test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validUserProfile(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("recordings").get()
  );
  await assertFails(unauthDb.collection("shared_recordings").doc("hc-abc123").get());
  await assertFails(unauthDb.collection("shared_recordings").get());
});

// --- 2. USER PROFILE SECURITY & VALIDATION ---
test("User profile: owner create/update succeeds; cross-user PII read & shadow fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserProfile(ALICE_UID))
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Cross-user read of PII (email) must fail
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  // Listing /users must fail
  await assertFails(aliceDb.collection("users").get());

  // Valid partial preference update mirroring HaloCastRepository.updatePreferences
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      defaultResolution: "HD_720P",
      defaultFps: 60,
      defaultBitrateMbps: 20,
      defaultAudioMode: "VOICE_ISOLATION",
      defaultFacecamEnabled: false,
      defaultFacecamSize: "LARGE",
      defaultCountdownSec: 5,
      defaultDestination: "LOCAL",
      updatedAt: pastDate(500),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );

  // Reject ghost/shadow field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(100),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      defaultFps: 30,
      updatedAt: futureDate(),
    })
  );
});

// --- 3. USER RECORDINGS & CHUNKS ---
test("User recordings: Kotlin create, partial updates, list query, and chunk writes succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const recRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("recordings")
    .doc("rec_001");

  // Mirror HaloCastRepository.createRecording (NO @DocumentId `id` field)
  await assertSucceeds(recRef.set(validRecording(ALICE_UID)));

  // Reject document containing redundant `id` key
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("recordings")
      .doc("rec_bad_id")
      .set({
        id: "rec_bad_id",
        ...validRecording(ALICE_UID),
      })
  );

  // Mirror HaloCastRepository.observeRecordings (user-scoped subcollection list)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("recordings").get()
  );

  // Cross-user isolation
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("recordings").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("recordings")
      .doc("rec_001")
      .get()
  );

  // Mirror uploadRecordingToCloud: write chunk + update cloud sync metadata
  await assertSucceeds(
    recRef.collection("chunks").doc("chunk_0").set({
      userId: ALICE_UID,
      chunkIndex: 0,
      dataBase64: "SGVsbG8gVmlkZW8=",
      createdAt: pastDate(1000),
    })
  );

  // Orphaned chunk (non-existent parent recording) must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("recordings")
      .doc("does_not_exist")
      .collection("chunks")
      .doc("chunk_0")
      .set({
        userId: ALICE_UID,
        chunkIndex: 0,
        dataBase64: "SGVsbG8=",
        createdAt: pastDate(1000),
      })
  );

  await assertSucceeds(
    recRef.update({
      storageMode: "CLOUD",
      cloudSynced: true,
      cloudVideoStored: true,
      chunkCount: 1,
      updatedAt: pastDate(500),
    })
  );

  // Mirror updateRecordingDetails (including empty notes)
  await assertSucceeds(
    recRef.update({
      title: "Product Demo v2",
      notes: "",
      updatedAt: pastDate(400),
    })
  );

  // Mirror toggleShareLink update on recording
  await assertSucceeds(
    recRef.update({
      shareEnabled: true,
      shareId: "hc-demo123",
      updatedAt: pastDate(300),
    })
  );

  // Reject value poisoning (empty title)
  await assertFails(
    recRef.update({
      title: "",
      notes: "bad",
      updatedAt: pastDate(200),
    })
  );

  // Reject cross-user delete
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("recordings")
      .doc("rec_001")
      .delete()
  );
});

// --- 4. SHARED RECORDINGS & VIEWER ACCESS ---
test("Shared recordings: link sharing, viewer increment, parent revocation, and list scoping", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const shareRef = aliceDb.collection("shared_recordings").doc("hc-share01");

  // Owner creates active share
  await assertSucceeds(shareRef.set(validSharedRecording(ALICE_UID, "rec_001")));

  // Owner writes shared chunk
  await assertSucceeds(
    shareRef.collection("chunks").doc("chunk_0").set({
      ownerId: ALICE_UID,
      chunkIndex: 0,
      dataBase64: "VmlkZW9DaHVuaw==",
      createdAt: pastDate(1000),
    })
  );

  // Signed-in viewer (Bob) can get active shared recording & chunk by ID
  const bobShareRef = bobDb.collection("shared_recordings").doc("hc-share01");
  await assertSucceeds(bobShareRef.get());
  await assertSucceeds(bobShareRef.collection("chunks").doc("chunk_0").get());

  // Signed-in viewer can increment viewCount by +1 only
  await assertSucceeds(
    bobShareRef.update({
      viewCount: 1,
      updatedAt: pastDate(500),
    })
  );

  // Viewer cannot jump viewCount by +10 or tamper with title
  await assertFails(
    bobShareRef.update({
      viewCount: 11,
      updatedAt: pastDate(400),
    })
  );
  await assertFails(
    bobShareRef.update({
      title: "Hijacked Title",
      updatedAt: pastDate(400),
    })
  );

  // Unfiltered list on shared_recordings must fail (prevents scraping)
  await assertFails(bobDb.collection("shared_recordings").get());
  // Owner-filtered list succeeds
  await assertSucceeds(
    aliceDb.collection("shared_recordings").where("ownerId", "==", ALICE_UID).get()
  );

  // Owner revokes share link (active = false) -> instant parent-gate revocation for Bob
  await assertSucceeds(
    shareRef.update({
      active: false,
      updatedAt: pastDate(200),
    })
  );
  await assertFails(bobShareRef.get());
  await assertFails(bobShareRef.collection("chunks").doc("chunk_0").get());
  // Owner still retains access
  await assertSucceeds(shareRef.get());
  await assertSucceeds(shareRef.delete());
});
