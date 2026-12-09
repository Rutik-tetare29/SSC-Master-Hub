const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validUserAccountPayload(uid, createdAt) {
  const ts = createdAt || new Date(Date.now() - 2000);
  return {
    userId: uid,
    email: `${uid}@example.com`,
    displayName: "Aarav Sharma",
    photoUrl: "https://lh3.googleusercontent.com/a/example",
    schemaVersion: 1,
    profile: {
      name: "Aarav",
      year: "2026–2027",
      hours: 4,
      level: "Beginner",
      exams: ["cgl"],
      active: "cgl",
      onboarded: true,
    },
    ui: { grp: { subjects: true, plan: true, lib: true } },
    bookmarks: ["b0", "b4"],
    ach: { q100: "2026-12-08" },
    genDays: { "2026-12-08": true },
    examEdits: {},
    syl: { ov: {}, add: [] },
    qstat: {},
    createdAt: ts,
    updatedAt: ts,
  };
}

function validArrayBucketPayload(uid, bucketType, items, createdAt) {
  const ts = createdAt || new Date(Date.now() - 2000);
  return {
    userId: uid,
    bucketType,
    items,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validTopicsBucketPayload(uid, entries, createdAt) {
  const ts = createdAt || new Date(Date.now() - 2000);
  return {
    userId: uid,
    bucketType: "topics",
    entries,
    createdAt: ts,
    updatedAt: ts,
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

test("Unauthenticated user cannot read or write users or hub_data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validUserAccountPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("tasks")
      .set(validArrayBucketPayload(ALICE_UID, "tasks", []))
  );
});

// --- 2. FIRST-TIME REGISTRATION & RETURNING LOGIN (OWNER CRUD) ---

test("Authenticated owner can create, read, update, and delete own user account", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // First-time account creation
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validUserAccountPayload(ALICE_UID, created))
  );

  // Read own account on returning login
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Partial update preserving createdAt and userId
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        profile: { name: "Aarav Updated", hours: 6, exams: ["cgl", "chsl"], onboarded: true },
        bookmarks: ["b0", "b1", "b2"],
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Cannot list /users collection (PII isolation)
  await assertFails(aliceDb.collection("users").get());

  // Delete own account
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Authenticated owner can create, list, read, update, and delete hub_data buckets", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Topics map bucket (keys with dots preserved inside entries map)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("topics")
      .set(
        validTopicsBucketPayload(
          ALICE_UID,
          {
            "qa.arithmetic.percentage": {
              status: 3,
              studyDate: "2026-12-08",
              doneDate: "2026-12-08",
              notes: "Practice successive changes",
              diff: null,
              imp: "High",
            },
          },
          created
        )
      )
  );

  // Array buckets (tasks, notes, mocks, etc.)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("tasks")
      .set(
        validArrayBucketPayload(
          ALICE_UID,
          "tasks",
          [
            {
              id: "t1",
              date: "2026-12-08",
              title: "Percentage practice",
              subj: "qa",
              done: false,
            },
          ],
          created
        )
      )
  );

  // Partial update on tasks bucket
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("tasks")
      .update({
        items: [
          {
            id: "t1",
            date: "2026-12-08",
            title: "Percentage practice",
            subj: "qa",
            done: true,
          },
        ],
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // List own hub_data subcollection (mirrors Kotlin & Web snapshot listener)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("hub_data").get()
  );

  // Delete bucket
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("tasks")
      .delete()
  );
});

test("Authenticated owner can atomically commit user profile + topics (byExam) + tasks via WriteBatch", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const now = new Date(Date.now() - 1000);

  // Initial account doc
  const userRef = aliceDb.collection("users").doc(ALICE_UID);
  await assertSucceeds(userRef.set(validUserAccountPayload(ALICE_UID, created)));

  // Atomic batch mimicking Android SscHubRepository & Web _writeWebFirestore
  const topicsRef = userRef.collection("hub_data").doc("topics");
  const tasksRef = userRef.collection("hub_data").doc("tasks");
  const batch = aliceDb.batch();
  batch.update(userRef, {
    schemaVersion: 1,
    profile: { name: "Aarav", hours: 5, exams: ["cgl", "chsl"], active: "cgl", onboarded: true },
    ui: { grp: { subjects: true, plan: true, lib: true } },
    bookmarks: ["b0"],
    ach: { first_topic: "2026-12-09" },
    genDays: { "2026-12-09": true },
    examEdits: {},
    syl: { ov: {}, add: [] },
    qstat: {},
    updatedAt: now,
  });
  batch.set(
    topicsRef,
    validTopicsBucketPayload(
      ALICE_UID,
      {
        "qa.arithmetic.percentage": {
          status: 2,
          studyDate: "2026-12-09",
          doneDate: "2026-12-09",
          notes: "",
          diff: null,
          imp: null,
          byExam: {
            cgl: { diff: "Hard", imp: "High" },
            chsl: { diff: "Easy", imp: "Low" },
          },
        },
      },
      now
    )
  );
  batch.set(
    tasksRef,
    validArrayBucketPayload(
      ALICE_UID,
      "tasks",
      [{ id: "t1", date: "2026-12-09", title: "Quant block", subj: "qa", prio: "High", done: false }],
      now
    )
  );
  await assertSucceeds(batch.commit());

  // Second atomic batch updating existing buckets
  const batch2 = aliceDb.batch();
  batch2.update(topicsRef, {
    entries: {
      "qa.arithmetic.percentage": {
        status: 3,
        studyDate: "2026-12-09",
        doneDate: "2026-12-09",
        notes: "Revised",
        diff: null,
        imp: null,
        byExam: {
          cgl: { diff: "Medium", imp: "High" },
          chsl: { diff: "Easy", imp: "Low" },
        },
      },
    },
    updatedAt: new Date(Date.now() - 500),
  });
  batch2.update(tasksRef, {
    items: [{ id: "t1", date: "2026-12-09", title: "Quant block", subj: "qa", prio: "High", done: true }],
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(batch2.commit());
});

// --- 3. CROSS-USER DATA ISOLATION ---

test("Authenticated user cannot read, list, create, update, or delete another user's data", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(BOB_UID).set(validUserAccountPayload(BOB_UID));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("hub_data")
      .doc("notes")
      .set(
        validArrayBucketPayload(BOB_UID, "notes", [
          { id: "n1", title: "Bob private note", body: "Secret formula" },
        ])
      );
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Cross-user reads denied
  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("hub_data").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("hub_data")
      .doc("notes")
      .get()
  );

  // Cross-user writes & deletes denied
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .update({ displayName: "Hijacked", updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("hub_data")
      .doc("notes")
      .update({ items: [], updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("hub_data")
      .doc("notes")
      .delete()
  );
});

// --- 4. SHADOW UPDATES, IMMUTABILITY, BUCKET ALLOWLIST & VALUE POISONING ---

test("Rules reject shadow fields, immutable field edits, invalid bucket IDs, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Shadow field on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set({
        ...validUserAccountPayload(ALICE_UID, created),
        isAdmin: true,
      })
  );

  // Future timestamp on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validUserAccountPayload(ALICE_UID, new Date(Date.now() + 60000)))
  );

  // Create valid user doc first
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validUserAccountPayload(ALICE_UID, created))
  );

  // Reject mutating createdAt on update
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        createdAt: new Date(Date.now() - 500),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject mutating userId on update
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        userId: BOB_UID,
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject shadow field on update
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        role: "superuser",
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject arbitrary unallowlisted bucket ID
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("arbitrary_junk")
      .set(validArrayBucketPayload(ALICE_UID, "arbitrary_junk", []))
  );

  // Reject mismatched bucketType vs bucketId
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("hub_data")
      .doc("tasks")
      .set(validArrayBucketPayload(ALICE_UID, "notes", []))
  );

  // Reject oversized email value poisoning
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        email: "a".repeat(300) + "@example.com",
        updatedAt: new Date(Date.now() - 500),
      })
  );
});
