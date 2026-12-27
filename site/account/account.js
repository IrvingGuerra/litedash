// Tu cuenta en la web: plan y pantallas vinculadas. Lo usan /account/ (es) y /en/account/ (en).
import { onAuthStateChanged, signOut } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import { $, attempt, auth, lang, say, show } from "/js/account.js";

const SERVER = "https://litedash-server.fly.dev";
// El servidor duerme si nadie lo usa: despertar le toma unos segundos.
const TIMEOUT_MS = 20000;

const TEXT = {
  es: {
    free: "LiteDash gratis",
    pro: (date) => `LiteDash Pro · desde el ${date}`,
    noScreens: "Ninguna todavía. Vincula la tuya desde LiteDash Connect.",
    screen: "Pantalla sin nombre",
    failed: "No pudimos leer tu cuenta. Revisa tu internet e inténtalo de nuevo.",
    relogin: "Tu sesión terminó. Vuelve a entrar.",
  },
  en: {
    free: "LiteDash free",
    pro: (date) => `LiteDash Pro · since ${date}`,
    noScreens: "None yet. Link yours from LiteDash Connect.",
    screen: "Unnamed screen",
    failed: "We couldn't read your account. Check your internet and try again.",
    relogin: "Your session ended. Please sign in again.",
  },
};
const t = TEXT[lang];

async function load(user) {
  show("loading");
  // Salió (o entró otra cuenta) mientras contestaba.
  const gone = () => auth.currentUser?.uid !== user.uid;
  try {
    const response = await fetch(`${SERVER}/v1/me`, {
      headers: { Authorization: `Bearer ${await user.getIdToken()}` },
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    if (gone()) return;
    if (response.status === 401) {
      await signOut(auth);
      return say(t.relogin, true);
    }
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const account = await response.json();
    if (gone()) return;
    fill(user, account);
    say("");
    show("signed-in");
  } catch (error) {
    if (gone()) return;
    console.error(error);
    say(t.failed, true);
    show("failed");
  }
}

function fill(user, { email, pro, screens }) {
  $("email").textContent = email || user.displayName || user.uid;
  const locale = lang === "en" ? "en-US" : "es-MX";
  $("plan").textContent = pro.active
    ? t.pro(new Date(pro.since).toLocaleDateString(locale, { dateStyle: "long" }))
    : t.free;
  $("screens").textContent = screens.map(({ model }) => model || t.screen).join(", ") || t.noScreens;
}

onAuthStateChanged(auth, (user) => {
  if (user) load(user);
  else show("signed-out");
});

$("retry").addEventListener("click", () => attempt(() => load(auth.currentUser)));
