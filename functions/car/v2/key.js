// Autos del catálogo 2: entrega la parte de la llave que le toca al servidor, solo a quien firma bien el pedido.
// No guarda nada: ni el pedido ni la dirección de quien lo hizo. Los secretos viven en el proyecto de Pages.

const FILE = /^[a-z0-9][a-z0-9-]{0,79}\.ldc$/;
const SCREEN = /^[A-Za-z0-9_-]{8,64}$/;
const HEX64 = /^[0-9a-f]{64}$/;
const MAX_BODY = 512;
const encoder = new TextEncoder();

function reply(status, body) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", "X-Robots-Tag": "noindex" },
  });
}

function fromHex(hex) {
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
  return out;
}

function toHex(bytes) {
  return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function hmacKey(hex, usage) {
  return crypto.subtle.importKey("raw", fromHex(hex), { name: "HMAC", hash: "SHA-256" }, false, [usage]);
}

/** El secreto del servidor para esa versión de llaves; sin él, esa versión ya no se atiende. */
function serverSecret(env, kid) {
  return kid === 1 ? env.CAR_SERVER_SECRET : env[`CAR_SERVER_SECRET_${kid}`];
}

export async function onRequestPost({ request, env }) {
  if (!HEX64.test(env.CAR_SIGN_SECRET || "")) return reply(503, { error: "unavailable" });
  if (Number(request.headers.get("Content-Length") || 0) > MAX_BODY) return reply(400, { error: "bad_request" });
  const text = await request.text();
  if (text.length > MAX_BODY) return reply(400, { error: "bad_request" });
  let asked;
  try {
    asked = JSON.parse(text);
  } catch (e) {
    return reply(400, { error: "bad_request" });
  }
  const { file, screen, kid, sig } = asked || {};
  if (typeof file !== "string" || !FILE.test(file) || typeof screen !== "string" || !SCREEN.test(screen) ||
      !Number.isInteger(kid) || kid < 1 || kid > 255 || typeof sig !== "string" || !HEX64.test(sig)) {
    return reply(400, { error: "bad_request" });
  }
  const signed = await crypto.subtle.verify("HMAC", await hmacKey(env.CAR_SIGN_SECRET, "verify"), fromHex(sig), encoder.encode(`${file}\n${screen}`));
  if (!signed) return reply(403, { error: "forbidden" });
  const secret = serverSecret(env, kid);
  // Versión de llaves retirada: la app debe actualizarse.
  if (!secret) return reply(410, { error: "gone" });
  if (!HEX64.test(secret)) return reply(503, { error: "unavailable" });
  const name = encoder.encode(file);
  const data = new Uint8Array(1 + name.length);
  data[0] = kid;
  data.set(name, 1);
  const half = await crypto.subtle.sign("HMAC", await hmacKey(secret, "sign"), data);
  return reply(200, { half: toHex(half) });
}
