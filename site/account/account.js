// Tu cuenta en la web: plan, autos vinculados y códigos promocionales. Lo usan /account/ (es) y /en/account/ (en).
import { onAuthStateChanged, signOut } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import { $, attempt, auth, lang, say, show } from "/js/account.js";

const SERVER = "https://litedash-server.fly.dev";
// El servidor duerme si nadie lo usa: despertar le toma unos segundos.
const TIMEOUT_MS = 20000;

const TEXT = {
  es: {
    free: "LiteDash gratis",
    pro: (date) => `LiteDash Pro · desde el ${date}`,
    noScreens: "Todavía no has vinculado ninguna pantalla. Hazlo desde LiteDash Connect.",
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
    tooMany: "Demasiados intentos. Prueba otra vez en una hora.",
    notSent: "No pudimos canjearlo. Revisa tu internet e inténtalo de nuevo.",
  },
  en: {
    free: "LiteDash free",
    pro: (date) => `LiteDash Pro · since ${date}`,
    noScreens: "You haven't linked a screen yet. Do it from LiteDash Connect.",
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
    tooMany: "Too many attempts. Try again in an hour.",
    notSent: "We couldn't redeem it. Check your internet and try again.",
  },
};
const t = TEXT[lang];

const codeForm = $("code-form");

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

async function load(user, done = "") {
  show("loading");
  try {
    const response = await call(user, "/v1/me");
    if (!response || gone(user)) return;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const account = await response.json();
    if (gone(user)) return;
    fill(user, account);
    say(done);
    show("signed-in");
  } catch (error) {
    if (gone(user)) return;
    console.error(error);
    say(t.failed, true);
    show("failed");
  }
}

async function redeem(user, code) {
  let result;
  try {
    const response = await call(user, "/v1/redeem", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ code }),
    });
    if (!response || gone(user)) return;
    if (response.status === 429) return say(t.tooMany, true);
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    ({ result } = await response.json());
  } catch (error) {
    console.error(error);
    if (!gone(user)) say(t.notSent, true);
    return;
  }
  if (gone(user)) return;
  // Ya tenía Pro (lo activó en otra pestaña): basta con volver a leer la cuenta.
  if (result !== "ok" && result !== "already_pro") return say(t[result], true);
  codeForm.reset();
  await load(user, t.ok);
}

const formatDate = (date) => date.toLocaleDateString(lang === "en" ? "en-US" : "es-MX", { dateStyle: "long" });

function fill(user, { email, pro, screens }) {
  $("email").textContent = email || user.displayName || user.uid;
  $("plan").textContent = pro.active ? t.pro(formatDate(new Date(pro.since))) : t.free;
  codeForm.hidden = pro.active;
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
  if (user) load(user);
  else show("signed-out");
});

$("retry").addEventListener("click", () => attempt(() => load(auth.currentUser)));

codeForm.addEventListener("submit", (event) => {
  event.preventDefault();
  const code = codeForm.code.value.trim();
  if (!code) return say(t.noCode, true);
  attempt(() => redeem(auth.currentUser, code));
});
