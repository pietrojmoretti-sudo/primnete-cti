const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_pos_owner";
const BOB_UID = "bob_other_user";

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

function validPrinterPayload(uid, now) {
  return {
    userId: uid,
    deviceName: "CITAQ H10-3 Banco",
    model: "H10-3",
    transportType: "serial",
    serialPort: "/dev/ttyS1",
    baudRate: 115200,
    tcpHost: "192.168.1.50",
    tcpPort: 9100,
    paperWidthMm: 80,
    autoPrintEnabled: true,
    cutPaperDefault: true,
    openDrawerOnReceipt: false,
    headerText: "CITAQ H10-3 POS",
    footerText: "Grazie per la visita!",
    onlineStatus: "online",
    createdAt: now,
    updatedAt: now,
  };
}

function validJobPayload(uid, now) {
  return {
    userId: uid,
    printerId: "citaq_h10_3_primary",
    title: "Ordine Web #1042",
    content: "1x Pizza Margherita 8.00\n1x Acqua 2.00\nTOTALE: 10.00 EUR",
    jobType: "receipt",
    source: "web_portal",
    status: "pending",
    copies: 1,
    cutPaper: true,
    qrPayload: "https://example.com/order/1042",
    createdAt: now,
    updatedAt: now,
  };
}

test("Unauthenticated user cannot read or write printers or print_jobs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("printers").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("print_jobs").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("print_jobs").doc("job_1").set(validJobPayload(ALICE_UID, now))
  );
});

test("Cross-user access is denied for printers and print_jobs", async () => {
  const now = new Date(Date.now() - 2000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(BOB_UID).collection("printers").doc("citaq_1").set(validPrinterPayload(BOB_UID, now));
    await ctx.firestore().collection("users").doc(BOB_UID).collection("print_jobs").doc("job_bob").set(validJobPayload(BOB_UID, now));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("printers").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("print_jobs").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("print_jobs").doc("job_bob").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("print_jobs").doc("job_bob").update({
      status: "printing",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Owner can create and update printer config with valid schema, rejects ghost keys and invalid baudRate", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const printerRef = aliceDb.collection("users").doc(ALICE_UID).collection("printers").doc("citaq_h10_3_primary");

  await assertSucceeds(printerRef.set(validPrinterPayload(ALICE_UID, created)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("printers").get());

  // Partial update allowed
  await assertSucceeds(
    printerRef.update({
      serialPort: "/dev/ttyS3",
      baudRate: 115200,
      autoPrintEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    printerRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject invalid baudRate
  await assertFails(
    printerRef.update({
      baudRate: 12345,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field on create
  const badPayload = validPrinterPayload(ALICE_UID, created);
  badPayload.id = "ghost_id";
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("printers").doc("citaq_bad").set(badPayload)
  );
});

test("Owner print job lifecycle: pending -> printing -> printed (locked), and failed -> pending retry", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const jobRef = aliceDb.collection("users").doc(ALICE_UID).collection("print_jobs").doc("job_100");

  // Create pending job (no @DocumentId id field)
  await assertSucceeds(jobRef.set(validJobPayload(ALICE_UID, created)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("print_jobs").get());

  // Claim job: pending -> printing
  await assertSucceeds(
    jobRef.update({
      status: "printing",
      updatedAt: new Date(Date.now() - 4000),
    })
  );

  // Complete job: printing -> printed
  await assertSucceeds(
    jobRef.update({
      status: "printed",
      printedAt: new Date(Date.now() - 2000),
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Terminal state locking: cannot modify after printed
  await assertFails(
    jobRef.update({
      status: "pending",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Failed -> pending retry lifecycle
  const job2Ref = aliceDb.collection("users").doc(ALICE_UID).collection("print_jobs").doc("job_101");
  await assertSucceeds(job2Ref.set(validJobPayload(ALICE_UID, created)));
  await assertSucceeds(
    job2Ref.update({
      status: "failed",
      errorMessage: "Serial port /dev/ttyS1 not writable",
      updatedAt: new Date(Date.now() - 2000),
    })
  );
  await assertSucceeds(
    job2Ref.update({
      status: "pending",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Future timestamp rejected
  const futureJob = validJobPayload(ALICE_UID, new Date(Date.now() + 60000));
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("print_jobs").doc("job_future").set(futureJob)
  );
});
