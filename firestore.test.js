const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";
const CHARLIE_UID = "charlie_uid_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated access is denied across all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("pulses").where("discoverable", "==", true).get());
  await assertFails(unauth.collection("hi_requests").where("participants", "array-contains", ALICE_UID).get());
  await assertFails(unauth.collection("conversations").where("participants", "array-contains", ALICE_UID).get());
  await assertFails(
    unauth.collection("pulses").doc(ALICE_UID).set({
      userId: ALICE_UID,
      nickname: "Alice",
      avatarPreset: "nebula",
      discoverable: true,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Pulse profile: owner CRUD works, cross-user writes and unfiltered list fail", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    alice.collection("pulses").doc(ALICE_UID).set({
      userId: ALICE_UID,
      nickname: "Alice",
      bio: "Looking for coffee chats",
      age: 26,
      gender: "Woman",
      interests: ["Coffee", "Design"],
      avatarPreset: "nebula",
      vibeZone: "Downtown",
      discoverable: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Filtered discoverable list succeeds
  await assertSucceeds(alice.collection("pulses").where("discoverable", "==", true).get());
  // Unfiltered list fails
  await assertFails(alice.collection("pulses").get());

  // Bob cannot overwrite Alice's pulse or spoof userId
  await assertFails(
    bob.collection("pulses").doc(ALICE_UID).update({
      nickname: "Hacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bob.collection("pulses").doc(BOB_UID).set({
      userId: ALICE_UID,
      nickname: "Spoof",
      avatarPreset: "solaris",
      discoverable: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice cannot mutate createdAt or inject ghost field
  await assertFails(
    alice.collection("pulses").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    alice.collection("pulses").doc(ALICE_UID).update({
      isVerified: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Age 14 succeeds; age 13 fails
  await assertSucceeds(
    alice.collection("pulses").doc(ALICE_UID).update({
      age: 14,
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    alice.collection("pulses").doc(ALICE_UID).update({
      age: 13,
      updatedAt: new Date(Date.now() - 300),
    })
  );
});

test("Private social involvement info is strictly owner-only", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    alice.collection("pulses").doc(ALICE_UID).collection("private").doc("social").set({
      userId: ALICE_UID,
      instagram: "@alice.nima",
      phone: "+1-555-0100",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(alice.collection("pulses").doc(ALICE_UID).collection("private").doc("social").get());
  await assertFails(bob.collection("pulses").doc(ALICE_UID).collection("private").doc("social").get());
  await assertFails(
    bob.collection("pulses").doc(ALICE_UID).collection("private").doc("social").update({
      instagram: "@bob",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Hi request lifecycle: create, accept/decline/missed, delete, and outsider denial", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlie = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Seed Bob's pulse so exists() check passes
  await assertSucceeds(
    bob.collection("pulses").doc(BOB_UID).set({
      userId: BOB_UID,
      nickname: "Bob",
      avatarPreset: "solaris",
      discoverable: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice sends Hi to Bob
  await assertSucceeds(
    alice.collection("hi_requests").doc("req_1").set({
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      pairKey: `${ALICE_UID}_${BOB_UID}`,
      senderNickname: "Alice",
      receiverNickname: "Bob",
      senderAvatarPreset: "nebula",
      receiverAvatarPreset: "solaris",
      status: "pending",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Scoped query succeeds; unfiltered query fails
  await assertSucceeds(
    bob.collection("hi_requests").where("participants", "array-contains", BOB_UID).get()
  );
  await assertFails(bob.collection("hi_requests").get());

  // Charlie cannot read or accept
  await assertFails(charlie.collection("hi_requests").doc("req_1").get());
  await assertFails(
    charlie.collection("hi_requests").doc("req_1").update({
      status: "accepted",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice (sender) cannot self-accept her own request
  await assertFails(
    alice.collection("hi_requests").doc("req_1").update({
      status: "accepted",
      conversationId: "conv_1",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob (receiver) accepts the request
  await assertSucceeds(
    bob.collection("hi_requests").doc("req_1").update({
      status: "accepted",
      conversationId: "conv_1",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Terminal state lock: cannot revert accepted -> pending
  await assertFails(
    bob.collection("hi_requests").doc("req_1").update({
      status: "pending",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Either participant can delete during cleanup
  await assertSucceeds(alice.collection("hi_requests").doc("req_1").delete());
});

test("Merge conversation & messages: batch creation, activity update, request accept, and disconnect cleanup", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlie = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Create conversation + welcome message in batch
  const convRef = bob.collection("conversations").doc("conv_ab");
  const msgRef = convRef.collection("messages").doc("msg_1");
  const batch = bob.batch();
  batch.set(convRef, {
    pairKey: `${ALICE_UID}_${BOB_UID}`,
    participants: [ALICE_UID, BOB_UID],
    participantNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
    participantAvatars: { [ALICE_UID]: "nebula", [BOB_UID]: "solaris" },
    status: "active",
    lastMessageText: "Merge started",
    lastMessageSenderId: BOB_UID,
    lastActivityAt: now,
    unreadBy: { [ALICE_UID]: 1, [BOB_UID]: 0 },
    typingUids: [],
    createdAt: now,
    updatedAt: now,
  });
  batch.set(msgRef, {
    conversationId: "conv_ab",
    participants: [ALICE_UID, BOB_UID],
    senderId: BOB_UID,
    senderNickname: "Bob",
    type: "about_request",
    text: "Requested About Pulse",
    requestStatus: "pending",
    seenBy: [BOB_UID],
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batch.commit());

  // Charlie cannot read conversation, message, or unfiltered messages
  await assertFails(charlie.collection("conversations").doc("conv_ab").get());
  await assertFails(
    charlie.collection("conversations").doc("conv_ab").collection("messages").doc("msg_1").get()
  );
  await assertFails(
    charlie.collection("conversations").doc("conv_ab").collection("messages").get()
  );

  // Alice marks seen & accepts Bob's about_request
  await assertSucceeds(
    alice.collection("conversations").doc("conv_ab").collection("messages").doc("msg_1").update({
      seenBy: [BOB_UID, ALICE_UID],
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    alice.collection("conversations").doc("conv_ab").collection("messages").doc("msg_1").update({
      requestStatus: "accepted",
      updatedAt: new Date(Date.now() - 900),
    })
  );

  // Alice updates activity & unread count
  await assertSucceeds(
    alice.collection("conversations").doc("conv_ab").update({
      lastActivityAt: new Date(Date.now() - 800),
      unreadBy: { [ALICE_UID]: 0, [BOB_UID]: 1 },
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Bob ends the merge, then deletes message & conversation
  await assertSucceeds(
    bob.collection("conversations").doc("conv_ab").update({
      status: "ended",
      endedBy: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  // Cannot revert ended -> active
  await assertFails(
    alice.collection("conversations").doc("conv_ab").update({
      status: "active",
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertSucceeds(bob.collection("conversations").doc("conv_ab").collection("messages").doc("msg_1").delete());
  await assertSucceeds(bob.collection("conversations").doc("conv_ab").delete());
});

test("Pulse hiddenFromUids: owner can toggle visibility from specific contact, cross-user & oversized lists fail", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    alice.collection("pulses").doc(ALICE_UID).set({
      userId: ALICE_UID,
      nickname: "Alice",
      avatarPreset: "photo",
      discoverable: true,
      hiddenFromUids: [],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice hides herself from Bob
  await assertSucceeds(
    alice.collection("pulses").doc(ALICE_UID).update({
      hiddenFromUids: [BOB_UID],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot modify Alice's hiddenFromUids
  await assertFails(
    bob.collection("pulses").doc(ALICE_UID).update({
      hiddenFromUids: [],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Oversized list (>100) fails
  const tooMany = Array.from({ length: 101 }, (_, i) => `uid_${i}`);
  await assertFails(
    alice.collection("pulses").doc(ALICE_UID).update({
      hiddenFromUids: tooMany,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Hi request Ban: receiver can ban pending request and banned sender cannot delete active 10m ban", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    bob.collection("pulses").doc(BOB_UID).set({
      userId: BOB_UID,
      nickname: "Bob",
      avatarPreset: "photo",
      discoverable: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    alice.collection("hi_requests").doc("req_ban_1").set({
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      pairKey: `${ALICE_UID}_${BOB_UID}`,
      senderNickname: "Alice",
      receiverNickname: "Bob",
      senderAvatarPreset: "photo",
      receiverAvatarPreset: "photo",
      status: "pending",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Sender cannot self-ban
  await assertFails(
    alice.collection("hi_requests").doc("req_ban_1").update({
      status: "banned",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Receiver (Bob) bans Alice
  await assertSucceeds(
    bob.collection("hi_requests").doc("req_ban_1").update({
      status: "banned",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Banned sender (Alice) cannot delete active ban before 10m expires
  await assertFails(alice.collection("hi_requests").doc("req_ban_1").delete());

  // Receiver (Bob) can delete/lift if needed
  await assertSucceeds(bob.collection("hi_requests").doc("req_ban_1").delete());
});

