// Autos del catálogo 2: entrega la parte de la llave que le toca al servidor, solo a quien firma bien el pedido.
// Las capas de paga (archivos `…-pro.ldc`) piden además el pase de Pro de la cuenta, firmado por litedash-server.
// No guarda nada: ni el pedido, ni el pase, ni la dirección de quien lo hizo. Los secretos viven en el proyecto de Pages.

const FILE = /^[a-z0-9][a-z0-9-]{0,79}\.ldc$/;
const SCREEN = /^[A-Za-z0-9_-]{8,64}$/;
const HEX64 = /^[0-9a-f]{64}$/;
/** Lo de paga: sin un pase de Pro vigente no se entrega su llave. */
const PRO_FILE = /-pro\.ldc$/;
const MAX_PASS = 1024;
const MAX_BODY = 2048;
// Llave pública (X.509 en base64) del pase de Pro: la misma de litedash/app/build.gradle.kts. No es secreta.
const PASS_PUBLIC = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEFf6PSAK9OFhbF2OZxYlr4PQsOO8p9K3EXLErrHzGZUmDk6MD8AlDdRT3GqztmOUCYSpfnM9RmAUAYAI5LF5CHA==";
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

function fromBase64(text) {
  return Uint8Array.from(atob(text.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
}

/** Un entero de una firma DER, a 32 bytes fijos (como los pide WebCrypto); null si no cabe. */
function fixed32(bytes) {
  let start = 0;
  while (start < bytes.length - 1 && bytes[start] === 0) start++;
  const value = bytes.subarray(start);
  if (value.length > 32) return null;
  const out = new Uint8Array(32);
  out.set(value, 32 - value.length);
  return out;
}

/** Firma ECDSA en DER (SEQUENCE de dos INTEGER) → r‖s de 64 bytes; null si no tiene esa forma. */
function derToRaw(der) {
  if (der.length < 8 || der[0] !== 0x30 || der[1] !== der.length - 2 || der[2] !== 0x02) return null;
  const rLen = der[3];
  const sAt = 4 + rLen;
  if (sAt + 2 > der.length || der[sAt] !== 0x02 || sAt + 2 + der[sAt + 1] !== der.length) return null;
  const r = fixed32(der.subarray(4, sAt));
  const s = fixed32(der.subarray(sAt + 2));
  if (!r || !s) return null;
  const raw = new Uint8Array(64);
  raw.set(r, 0);
  raw.set(s, 32);
  return raw;
}

/** ¿[pass] es un pase de Pro bien firmado y sin vencer? Formato en litedash-server/src/pass.ts. */
async function passIsGood(pass, publicKey, now) {
  if (typeof pass !== "string" || pass.length > MAX_PASS) return false;
  const parts = pass.split(".");
  if (parts.length !== 2) return false;
  try {
    const body = fromBase64(parts[0]);
    const signature = derToRaw(fromBase64(parts[1]));
    if (!signature) return false;
    const key = await crypto.subtle.importKey("spki", fromBase64(publicKey), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
    if (!(await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, signature, body))) return false;
    const { v, until } = JSON.parse(new TextDecoder().decode(body));
    return v === 1 && Number.isFinite(until) && until * 1000 > now;
  } catch (e) {
    return false;
  }
}

/** Un secreto para esa versión de llaves (cada versión tiene los suyos); sin él, esa versión ya no se atiende. */
function secretOf(env, name, kid) {
  return kid === 1 ? env[name] : env[`${name}_${kid}`];
}

export async function onRequestPost({ request, env }) {
  if (Number(request.headers.get("Content-Length") || 0) > MAX_BODY) return reply(400, { error: "bad_request" });
  const text = await request.text();
  if (text.length > MAX_BODY) return reply(400, { error: "bad_request" });
  let asked;
  try {
    asked = JSON.parse(text);
  } catch (e) {
    return reply(400, { error: "bad_request" });
  }
  const { file, screen, kid, sig, pass } = asked || {};
  const paid = typeof file === "string" && PRO_FILE.test(file);
  if (typeof file !== "string" || !FILE.test(file) || typeof screen !== "string" || !SCREEN.test(screen) ||
      !Number.isInteger(kid) || kid < 1 || kid > 255 || typeof sig !== "string" || !HEX64.test(sig)) {
    return reply(400, { error: "bad_request" });
  }
  const signer = secretOf(env, "CAR_SIGN_SECRET", kid);
  const secret = secretOf(env, "CAR_SERVER_SECRET", kid);
  if (!signer || !secret) {
    // Sin secretos de ninguna versión, el despliegue está mal armado: es pasajero, no culpa de la app.
    const any = Object.keys(env).some((k) => k.startsWith("CAR_SIGN_SECRET") && env[k]);
    if (!any) return reply(503, { error: "unavailable" });
    // Versión de llaves retirada (o que no existe): la app debe actualizarse.
    return reply(410, { error: "gone" });
  }
  if (!HEX64.test(signer) || !HEX64.test(secret)) return reply(503, { error: "unavailable" });
  // La versión va dentro de lo firmado: un pedido de una versión no sirve para otra.
  // En lo de paga el pase también va dentro de lo firmado: a un pedido ya firmado no se le puede cambiar. No se revisa que sea de
  // esta pantalla: el pase trae la del enlace con el celular y aquí llega otro id al azar.
  const message = paid ? `${file}\n${screen}\n${kid}\n${typeof pass === "string" ? pass : ""}` : `${file}\n${screen}\n${kid}`;
  const signed = await crypto.subtle.verify("HMAC", await hmacKey(signer, "verify"), fromHex(sig), encoder.encode(message));
  if (!signed) return reply(403, { error: "forbidden" });
  // Sin Pro (pase ausente, vencido o mal firmado): no es que la app sea vieja, es que no hay derecho.
  if (paid && !(await passIsGood(pass, env.PASS_PUBLIC || PASS_PUBLIC, Date.now()))) return reply(402, { error: "pro" });
  const name = encoder.encode(file);
  const data = new Uint8Array(1 + name.length);
  data[0] = kid;
  data.set(name, 1);
  const half = await crypto.subtle.sign("HMAC", await hmacKey(secret, "sign"), data);
  return reply(200, { half: toHex(half) });
}
