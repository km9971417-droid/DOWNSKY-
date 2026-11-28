const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated user cannot read or write chats or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/chats`).get());
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/chats`).doc("chat_1").set({
      userId: ALICE_UID,
      title: "Unauthorized Chat",
      lastMessagePreview: "Hello",
      messageCount: 1,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    unauthDb
      .collection(`users/${ALICE_UID}/chats/chat_1/messages`)
      .doc("msg_1")
      .set({
        userId: ALICE_UID,
        role: "user",
        messageType: "text",
        content: "Hi",
        createdAt: new Date(Date.now() - 1000),
      })
  );
});

test("Owner can create, list, update, and delete chats and messages matching Kotlin payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Create chat (matches ChatRepository.createChat map - no id field)
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_1").set({
      userId: ALICE_UID,
      title: "Quantum Computing Basics",
      lastMessagePreview: "Explain qubits step by step",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // List chats (empty or populated)
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/chats`)
      .orderBy("updatedAt", "desc")
      .get()
  );

  // Create text message (no optional fields)
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/chat_1/messages`)
      .doc("msg_1")
      .set({
        userId: ALICE_UID,
        role: "user",
        messageType: "text",
        content: "Explain qubits step by step",
        createdAt: new Date(Date.now() - 5000),
      })
  );

  // Create image message (optional imagePrompt + localImageFileName included, no nulls)
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/chat_1/messages`)
      .doc("msg_2")
      .set({
        userId: ALICE_UID,
        role: "model",
        messageType: "image",
        content: "Generated artwork for: neon quantum computer",
        imagePrompt: "neon quantum computer",
        localImageFileName: "img_msg_2.png",
        createdAt: new Date(Date.now() - 2000),
      })
  );

  // List messages
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/chat_1/messages`)
      .orderBy("createdAt", "asc")
      .get()
  );

  // Partial update chat metadata
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_1").update({
      title: "Quantum Computing",
      lastMessagePreview: "Generated artwork for: neon quantum computer",
      messageCount: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Delete message and chat
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/chat_1/messages`)
      .doc("msg_1")
      .delete()
  );
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_1").delete()
  );
});

test("Cross-user access is strictly denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection(`users/${BOB_UID}/chats`).doc("bob_chat").set({
      userId: BOB_UID,
      title: "Bob Private",
      lastMessagePreview: "Secret",
      messageCount: 1,
      createdAt: new Date(Date.now() - 10000),
      updatedAt: new Date(Date.now() - 10000),
    });
    await db
      .collection(`users/${BOB_UID}/chats/bob_chat/messages`)
      .doc("bob_msg")
      .set({
        userId: BOB_UID,
        role: "user",
        messageType: "text",
        content: "Secret note",
        createdAt: new Date(Date.now() - 9000),
      });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection(`users/${BOB_UID}/chats`).get());
  await assertFails(
    aliceDb.collection(`users/${BOB_UID}/chats`).doc("bob_chat").get()
  );
  await assertFails(
    aliceDb.collection(`users/${BOB_UID}/chats`).doc("bob_chat").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb
      .collection(`users/${BOB_UID}/chats/bob_chat/messages`)
      .doc("bob_msg")
      .get()
  );
});

test("Validation rejects ghost fields, id field, immutable mutations, invalid enums, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Reject @DocumentId 'id' in payload
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_bad_id").set({
      id: "chat_bad_id",
      userId: ALICE_UID,
      title: "Bad",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_ghost").set({
      userId: ALICE_UID,
      title: "Ghost",
      lastMessagePreview: "",
      messageCount: 0,
      isAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_future").set({
      userId: ALICE_UID,
      title: "Future",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: now,
    })
  );

  // Create valid chat to test update & message validation
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_valid").set({
      userId: ALICE_UID,
      title: "Valid",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject modifying createdAt
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/chats`).doc("chat_valid").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid role enum
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/chat_valid/messages`)
      .doc("msg_bad_role")
      .set({
        userId: ALICE_UID,
        role: "system",
        messageType: "text",
        content: "Invalid role",
        createdAt: new Date(Date.now() - 1000),
      })
  );

  // Reject message on non-existent chat
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/chats/missing_chat/messages`)
      .doc("msg_orphan")
      .set({
        userId: ALICE_UID,
        role: "user",
        messageType: "text",
        content: "Orphan",
        createdAt: new Date(Date.now() - 1000),
      })
  );
});
