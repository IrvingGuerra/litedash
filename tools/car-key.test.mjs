// Pruebas del validador de llaves de los autos (functions/car/v2/key.js), sin internet y con llaves de mentiras.
//   node --test tools/car-key.test.mjs
import assert from "node:assert/strict";
import { createHmac, generateKeyPairSync, randomBytes, sign } from "node:crypto";
import { test } from "node:test";
import { onRequestPost } from "../functions/car/v2/key.js";

const newKeys = () => generateKeyPairSync("ec", { namedCurve: "P-256" });
const keys = newKeys();
const signSecret = randomBytes(32).toString("hex");
const serverSecret = randomBytes(32).toString("hex");
const env = {
  CAR_SIGN_SECRET: signSecret,
  CAR_SERVER_SECRET: serverSecret,
  PASS_PUBLIC: keys.publicKey.export({ type: "spki", format: "der" }).toString("base64"),
};
const CAR = "test-car.ldc";
const PAID = "test-car-pro.ldc";
const SCREEN = "0123456789abcdef";

const mac = (hex, data) => createHmac("sha256", Buffer.from(hex, "hex")).update(data).digest("hex");
const halfOf = (file, kid = 1, secret = serverSecret) => mac(secret, Buffer.concat([Buffer.from([kid]), Buffer.from(file)]));

/** Un pase como los de litedash-server/src/pass.ts. */
function passOf({ v = 1, until = Date.now() / 1000 + 3600, key = keys.privateKey } = {}) {
  const body = Buffer.from(JSON.stringify({ v, screen: "fedcba9876543210", until: Math.floor(until) }));
  return `${body.toString("base64url")}.${sign("sha256", body, key).toString("base64url")}`;
}

/** Un pedido firmado como lo hace la app; con pase, el pase entra en lo firmado. */
function ticket(file, pass, { kid = 1, secret = signSecret } = {}) {
  const lines = [file, SCREEN, kid, ...(pass === undefined ? [] : [pass])];
  return { file, screen: SCREEN, kid, sig: mac(secret, lines.join("\n")), ...(pass === undefined ? {} : { pass }) };
}

async function ask(body, environment = env) {
  const request = new Request("https://example.com/car/v2/key", {
    method: "POST", body: typeof body === "string" ? body : JSON.stringify(body),
  });
  const response = await onRequestPost({ request, env: environment });
  return { status: response.status, ...(await response.json()) };
}

test("a normal car needs no pass", async () => {
  assert.deepEqual(await ask(ticket(CAR)), { status: 200, half: halfOf(CAR) });
});

test("a paid file opens with a valid pass", async () => {
  assert.deepEqual(await ask(ticket(PAID, passOf())), { status: 200, half: halfOf(PAID) });
});

test("a paid file without a valid pass answers 402", async () => {
  const [body, signature] = passOf().split(".");
  const longer = Buffer.from(JSON.stringify({ v: 1, screen: SCREEN, until: 9999999999 })).toString("base64url");
  const bad = {
    empty: "",
    expired: passOf({ until: Date.now() / 1000 - 1 }),
    "other key": passOf({ key: newKeys().privateKey }),
    "other version": passOf({ v: 2 }),
    "no signature": body,
    "changed body": `${longer}.${signature}`,
    "broken signature": `${body}.AAAA`,
    "too long": "a".repeat(1025),
    garbage: "%%%.%%%",
  };
  for (const [name, pass] of Object.entries(bad)) {
    assert.deepEqual(await ask(ticket(PAID, pass)), { status: 402, error: "pro" }, name);
  }
});

test("a pass pasted onto another request answers 403", async () => {
  const good = passOf();
  assert.equal((await ask({ ...ticket(PAID, passOf({ until: 1 })), pass: good })).status, 403);
  assert.equal((await ask({ ...ticket(PAID, good), file: "other-car-pro.ldc" })).status, 403);
  assert.equal((await ask({ ...ticket(PAID, good), screen: "fedcba9876543210" })).status, 403);
});

test("the old signature, without the pass, does not open a paid file", async () => {
  assert.equal((await ask({ ...ticket(PAID), pass: passOf() })).status, 403);
  // Sin pase, ni siquiera bien firmado.
  assert.equal((await ask(ticket(PAID))).status, 403);
  assert.equal((await ask(ticket(PAID, ""))).status, 402);
});

test("a request signed with another secret answers 403", async () => {
  const secret = randomBytes(32).toString("hex");
  assert.equal((await ask(ticket(CAR, undefined, { secret }))).status, 403);
  assert.equal((await ask(ticket(PAID, passOf(), { secret }))).status, 403);
});

test("each key version has its own secrets; an unknown one answers 410", async () => {
  assert.equal((await ask(ticket(CAR, undefined, { kid: 2 }))).status, 410);
  const second = { sign: randomBytes(32).toString("hex"), server: randomBytes(32).toString("hex") };
  const both = { ...env, CAR_SIGN_SECRET_2: second.sign, CAR_SERVER_SECRET_2: second.server };
  assert.deepEqual(await ask(ticket(CAR, undefined, { kid: 2, secret: second.sign }), both),
    { status: 200, half: halfOf(CAR, 2, second.server) });
  assert.equal((await ask({ ...ticket(CAR), kid: 2 }, both)).status, 403);
  assert.equal((await ask(ticket(CAR), {})).status, 503);
});

test("malformed requests answer 400", async () => {
  const good = ticket(CAR);
  for (const body of ["", "{", "null", "x".repeat(2049), { ...good, file: "../x.ldc" }, { ...good, file: "x.zip" },
    { ...good, screen: "x" }, { ...good, kid: 0 }, { ...good, kid: "1" }, { ...good, sig: "zz" }]) {
    assert.equal((await ask(body)).status, 400, JSON.stringify(body));
  }
});

test("the DER signature converts whatever the size of its integers", async () => {
  // r y s salen a veces con un cero delante o con menos de 32 bytes.
  for (let i = 0; i < 600; i++) assert.equal((await ask(ticket(PAID, passOf({ until: Date.now() / 1000 + 60 + i })))).status, 200);
});
