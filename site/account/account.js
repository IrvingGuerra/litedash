// Tu cuenta en la web: plan, compra de Pro, autos vinculados y códigos promocionales. Lo usan /account/ (es) y /en/account/ (en).
import { onAuthStateChanged, sendEmailVerification, signOut } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import { $, attempt, auth, hold, lang, say, show } from "/js/account.js";

const SERVER = "https://litedash-server.fly.dev";
// El servidor se suspende si nadie lo usa: despierta en menos de un segundo, pero un arranque en frío toma varios.
const TIMEOUT_MS = 20000;

const TEXT = {
  es: {
    free: "LiteDash gratis",
    pro: (count, date) => `LiteDash Pro${count > 1 ? ` · ${count} autos` : ""} · desde el ${date}`,
    offer: (count, price) => `${count ? "Pro para otro auto" : "LiteDash Pro"} · ${price}`,
    buy: (count) => (count ? "Comprar otro con Mercado Pago" : "Comprar con Mercado Pago"),
    noLights: (cars) => `Ninguno de tus autos tiene todavía luces Pro. Hoy las tienen: ${cars}. Puedes comprar de todos modos.`,
    lights: (cars) => `Hoy las luces Pro están en: ${cars}.`,
    noScreens: "Todavía no has vinculado ningún auto. Hazlo desde LiteDash Connect.",
    noCar: "Tu auto",
    screen: (model) => `Pantalla ${model}`,
    linked: (date) => `Vinculada desde el ${date}`,
    failed: "No pudimos leer tu cuenta. Revisa tu internet e inténtalo de nuevo.",
    relogin: "Tu sesión terminó. Vuelve a entrar.",
    noCode: "Escribe tu código.",
    ok: "¡Listo! Ya tienes LiteDash Pro.",
    invalid: "Ese código no existe. Revisa que esté bien escrito.",
    ended: "Ese código ya venció o se acabaron sus usos.",
    used: "Esta cuenta ya había usado ese código.",
    discount: (off, price) => `Código aplicado: ${off} % menos. Pagas ${price}.`,
    codeGone: "Ese código ya no se puede usar. Puedes comprar sin él.",
    codeOff: "No pudimos volver a aplicar tu código: el precio que ves es sin descuento. Para usarlo, escríbelo otra vez más tarde.",
    tooMany: "Demasiados intentos. Prueba otra vez en una hora.",
    verifySent: (email) => `Te mandamos un enlace a ${email}. Ábrelo y luego toca Canjear otra vez. Si no lo ves, revisa el correo no deseado.`,
    notSent: "No pudimos canjearlo. Revisa tu internet e inténtalo de nuevo.",
    bought: "¡Gracias! Ya tienes LiteDash Pro.",
    alreadyPro: "Esta cuenta ya tiene LiteDash Pro.",
    pending: "Tu pago está en proceso. Pro se activa solo en cuanto se acredite.",
    unpaid: "El pago no se completó.",
    noPayment: "No encontramos ese pago en esta cuenta. Si ya pagaste, entra con la cuenta con la que lo hiciste.",
    notConfirmed: "No pudimos confirmar tu pago todavía. Si ya pagaste, Pro se activa solo; vuelve a entrar en unos minutos.",
    noCheckout: "No pudimos abrir Mercado Pago. Inténtalo de nuevo en un momento.",
  },
  en: {
    free: "LiteDash free",
    pro: (count, date) => `LiteDash Pro${count > 1 ? ` · ${count} cars` : ""} · since ${date}`,
    offer: (count, price) => `${count ? "Pro for another car" : "LiteDash Pro"} · ${price}`,
    buy: (count) => (count ? "Buy another with Mercado Pago" : "Buy with Mercado Pago"),
    noLights: (cars) => `None of your cars has Pro lights yet. Available today for: ${cars}. You can still buy.`,
    lights: (cars) => `Pro lights are available today for: ${cars}.`,
    noScreens: "You haven't linked a car yet. Do it from LiteDash Connect.",
    noCar: "Your car",
    screen: (model) => `Screen ${model}`,
    linked: (date) => `Linked since ${date}`,
    failed: "We couldn't read your account. Check your internet and try again.",
    relogin: "Your session ended. Please sign in again.",
    noCode: "Enter your code.",
    ok: "Done! You now have LiteDash Pro.",
    invalid: "That code doesn't exist. Check that it's spelled correctly.",
    ended: "That code has expired or has no uses left.",
    used: "This account already used that code.",
    discount: (off, price) => `Code applied: ${off}% off. You pay ${price}.`,
    codeGone: "That code can no longer be used. You can buy without it.",
    codeOff: "We couldn't apply your code again: the price you see is without the discount. To use it, enter it again later.",
    tooMany: "Too many attempts. Try again in an hour.",
    verifySent: (email) => `We sent a link to ${email}. Open it, then tap Redeem again. If you don't see it, check your spam folder.`,
    notSent: "We couldn't redeem it. Check your internet and try again.",
    bought: "Thank you! You now have LiteDash Pro.",
    alreadyPro: "This account already has LiteDash Pro.",
    pending: "Your payment is being processed. Pro turns on by itself once it clears.",
    unpaid: "The payment wasn't completed.",
    noPayment: "We couldn't find that payment on this account. If you already paid, sign in with the account you used.",
    notConfirmed: "We couldn't confirm your payment yet. If you already paid, Pro turns on by itself; check back in a few minutes.",
    noCheckout: "We couldn't open Mercado Pago. Try again in a moment.",
  },
};
const t = TEXT[lang];

const codeForm = $("code-form");

/** Lo que trajo Mercado Pago al regresar ({ state, order }); se atiende una sola vez. */
let returned = readReturn();

/** Cuántos Pro tiene la cuenta que se ve: uno por auto. */
let owned = 0;

/** Lo que se le ofrece ({ amount, currency }) y, si escribió un código de descuento, cuál y en cuánto queda ({ uid, code, amount }). */
let offered = null;
let cut = null;

/** El código aplicado se recuerda mientras dure la pestaña: ir a Mercado Pago, cancelar y volver no lo pierde. */
const KEPT = "litedash-code";
function keep(value) {
  try {
    if (value) sessionStorage.setItem(KEPT, JSON.stringify(value));
    else sessionStorage.removeItem(KEPT);
  } catch { /* sin almacenamiento (modo privado): solo no se recuerda */ }
}
function kept(user) {
  try {
    const value = JSON.parse(sessionStorage.getItem(KEPT));
    return value?.uid === user.uid && typeof value.code === "string" ? value.code : null;
  } catch {
    return null;
  }
}
/** Cuántas veces se ha revisado el código recordado: solo la última suelta el botón de comprar. */
let checks = 0;

/**
 * Al cargar: el código recordado se vuelve a preguntar al servidor; si ya no baja nada, se olvida sin avisar. Mientras
 * contesta no se puede comprar (se pagaría completo); si no se pudo preguntar, se avisa.
 */
async function restore(user) {
  const check = ++checks;
  const code = kept(user);
  if (!code || cut || !offered) return hold($("buy"), false);
  hold($("buy"), true);
  try {
    const response = await post(user, "/v1/redeem", { code });
    if (!response) return;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const answer = await response.json();
    if (gone(user) || cut || !offered) return;
    if (answer.result !== "discount") return keep(null);
    cut = { uid: user.uid, code, amount: answer.amount };
    showOffer();
  } catch (error) {
    console.error(error);
    // Junto a lo que ya se decía (cómo quedó el pago), sin taparlo.
    if (check === checks && !gone(user) && !cut && offered) say([$("message").textContent, t.codeOff].filter(Boolean).join(" "), true);
  } finally {
    if (check === checks) hold($("buy"), false);
  }
}

const price = (amount) => `$${amount} ${offered.currency}`;
function showOffer() {
  $("offer-title").textContent = t.offer(owned, price(cut?.amount ?? offered.amount));
}

/** Pide algo al servidor con la sesión de [user]. Si la sesión ya no sirve, sale y avisa (regresa null). */
async function call(user, path, options = {}) {
  const response = await fetch(`${SERVER}${path}`, {
    ...options,
    headers: { ...options.headers, Authorization: `Bearer ${await user.getIdToken()}` },
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (response.status !== 401) return response;
  if (!gone(user)) {
    await signOut(auth);
    say(t.relogin, true);
  }
  return null;
}

/** Salió (o entró otra cuenta) mientras el servidor contestaba. */
const gone = (user) => auth.currentUser?.uid !== user.uid;

/** Lee la cuenta y la enseña con el mensaje [done]; true = se pudo (si no, ya se dijo qué falló). */
async function load(user, done = "", isError = false) {
  show("loading");
  try {
    const response = await call(user, "/v1/me");
    if (!response || gone(user)) return;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const account = await response.json();
    if (gone(user)) return;
    fill(user, account);
    say(done, isError);
    show("signed-in");
    restore(user);
    return true;
  } catch (error) {
    if (gone(user)) return;
    console.error(error);
    say(t.failed, true);
    show("failed");
  }
}

const post = (user, path, body) => call(user, path, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify(body),
});

function readReturn() {
  const query = new URLSearchParams(location.search);
  const state = query.get("payment");
  if (!state) return null;
  // Fuera de la dirección: al recargar no se repite.
  history.replaceState(null, "", location.pathname);
  // Nuestro número de orden, que Mercado Pago regresa tal cual.
  const order = query.get("external_reference") ?? "";
  return { state, order: /^[A-Za-z0-9]{1,64}$/.test(order) ? order : null };
}

/** Al volver de pagar no se espera el aviso de Mercado Pago: se le pregunta por esa orden al servidor. */
async function confirm(user, { state, order }) {
  if (!order) return load(user, state === "failure" ? t.unpaid : t.notConfirmed, true);
  show("loading");
  let result;
  try {
    const response = await post(user, "/v1/checkout/confirm", { order });
    if (!response || gone(user)) return;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    ({ result } = await response.json());
  } catch (error) {
    console.error(error);
  }
  if (gone(user)) return;
  // El código se gastó con esa compra: ya no hay nada que volver a aplicar.
  if (result === "ok") keep(null);
  // Nadie ha pagado esa orden: se arrepintió, o Mercado Pago todavía no la pone al día.
  if (result === "open" && state === "failure") result = "unpaid";
  const text = { ok: t.bought, pending: t.pending, unpaid: t.unpaid, unknown: t.noPayment }[result] ?? t.notConfirmed;
  await load(user, text, result !== "ok" && result !== "pending");
}

async function buy(user) {
  let answer;
  try {
    const response = await post(user, "/v1/checkout", { lang, another: owned > 0, code: cut?.code });
    if (!response || gone(user)) return;
    if (response.status === 429) return say(t.tooMany, true);
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    answer = await response.json();
  } catch (error) {
    console.error(error);
    if (!gone(user)) say(t.noCheckout, true);
    return;
  }
  if (gone(user)) return;
  // Ya lo compró en otra pestaña: que no pague dos veces.
  if (answer.result === "already_pro") return load(user, t.alreadyPro);
  // El código se acabó o venció entre que lo escribió y pagó: no se cobra nada; que decida si compra sin él.
  if (!answer.url) {
    cut = null;
    keep(null);
    // Ya se había pagado con él (en otra pestaña, o el aviso del pago apenas llegó): primero se ve si ya tiene ese Pro.
    if (answer.result === "used") {
      const before = owned;
      if (!await load(user)) return;
      if (owned > before) return say(t.bought);
      return say(owned ? t.used : t.codeGone, true);
    }
    showOffer();
    return say(t.codeGone, true);
  }
  location.assign(answer.url);
}

/** El correo ya está verificado: la sesión lo sabe hasta que se renueva (pudo confirmarlo hace un momento, aquí o en el celular). */
async function nowVerified(user) {
  await user.reload();
  if (!user.emailVerified) return false;
  await user.getIdToken(true);
  return true;
}

async function redeem(user, code) {
  let answer;
  $("verify").hidden = true;
  try {
    let response = await post(user, "/v1/redeem", { code });
    if (response?.status === 403 && !gone(user) && await nowVerified(user)) response = await post(user, "/v1/redeem", { code });
    if (!response || gone(user)) return;
    // 403 = falta confirmar el correo.
    if (response.status === 403) {
      $("verify").hidden = false;
      return;
    }
    if (response.status === 429) return say(t.tooMany, true);
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    answer = await response.json();
  } catch (error) {
    console.error(error);
    if (!gone(user)) say(t.notSent, true);
    return;
  }
  if (gone(user)) return;
  const { result } = answer;
  // De descuento: no da Pro, baja lo que se paga al comprar.
  if (result === "discount") {
    // La tienda abrió con la página ya cargada: se vuelve a leer la cuenta para tener la oferta.
    if (!offered) await load(user);
    if (gone(user) || !offered) return; // sin oferta, `load` ya dijo qué falló
    cut = { uid: user.uid, code, amount: answer.amount };
    keep({ uid: user.uid, code });
    codeForm.reset();
    showOffer();
    return say(t.discount(answer.off, price(answer.amount)));
  }
  // Ya tenía Pro (lo activó en otra pestaña): basta con volver a leer la cuenta.
  if (result !== "ok" && result !== "already_pro") return say(t[result], true);
  codeForm.reset();
  await load(user, result === "ok" ? t.ok : t.alreadyPro);
}

const formatDate = (date) => date.toLocaleDateString(lang === "en" ? "en-US" : "es-MX", { dateStyle: "long" });

/** Qué autos tienen luces Pro, si ninguno de los suyos las tiene: que lo sepa antes de pagar. */
function lightsNotice(screens, lights) {
  // Vacío si el servidor no pudo leer la lista.
  if (!lights?.length || screens.some((screen) => screen.lights)) return "";
  return (screens.length ? t.noLights : t.lights)(lights.join(", "));
}

function fill(user, { email, pro, offer, screens, lights }) {
  $("email").textContent = email || user.displayName || user.uid;
  owned = pro.count;
  $("plan").textContent = owned ? t.pro(owned, formatDate(new Date(pro.since))) : t.free;
  offered = offer;
  if (cut?.uid !== user.uid || !offer) cut = null;
  // Con Pro el código solo sirve si puede comprar otro: uno de descuento.
  codeForm.hidden = owned > 0 && !offer;
  $("verify").hidden = true;
  $("offer").hidden = !offer;
  if (offer) showOffer();
  const notice = lightsNotice(screens, lights);
  $("offer-lights").textContent = notice;
  $("offer-lights").hidden = !notice;
  $("buy").textContent = t.buy(owned);
  $("screens").replaceChildren(...(screens.length ? screens.map(carCard) : [element("p", t.noScreens)]));
}

function element(tag, text) {
  const el = document.createElement(tag);
  el.textContent = text;
  return el;
}

/** Un auto vinculado: su foto del catálogo (si es de ahí) y los datos de la pantalla. */
function carCard({ model, launcher, since, car }) {
  const card = document.createElement("article");
  if (car) {
    const image = new Image();
    image.alt = "";
    image.src = car.image;
    // Sin foto se ve igual de completo, solo sin ella.
    image.addEventListener("error", () => image.remove());
    card.append(image);
  }
  const details = document.createElement("div");
  // La fecha llega como día (2026-11-10): a mediodía para que ninguna zona horaria la recorra.
  const lines = [model && t.screen(model), launcher && `LiteDash ${launcher}`, since && t.linked(formatDate(new Date(`${since}T12:00`)))];
  details.append(element("h2", car?.name || t.noCar), ...lines.filter(Boolean).map((line) => element("p", line)));
  card.append(details);
  return card;
}

onAuthStateChanged(auth, (user) => {
  if (!user) return show("signed-out");
  const payment = returned;
  returned = null;
  if (payment) confirm(user, payment);
  else load(user);
});

$("retry").addEventListener("click", () => attempt(() => load(auth.currentUser)));

$("buy").addEventListener("click", () => attempt(() => buy(auth.currentUser)));

$("send-verification").addEventListener("click", () => attempt(async () => {
  const user = auth.currentUser;
  await sendEmailVerification(user);
  if (!gone(user)) say(t.verifySent(user.email));
}));

codeForm.addEventListener("submit", (event) => {
  event.preventDefault();
  const code = codeForm.code.value.trim();
  if (!code) return say(t.noCode, true);
  attempt(() => redeem(auth.currentUser, code));
});
