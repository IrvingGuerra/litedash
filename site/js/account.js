// Entrar en la web con la cuenta de LiteDash Connect (Google o correo).
// Lo usan /account/ y /connect/delete-account/, en español y en inglés: las páginas traen los mismos ids.
import { initializeApp } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import {
  initializeAuth, browserSessionPersistence, browserPopupRedirectResolver, signInWithPopup,
  GoogleAuthProvider, signInWithEmailAndPassword, sendPasswordResetEmail, signOut,
} from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";

const CONFIG = {
  apiKey: "AIzaSyDX_EdZbfgSlt1jQRSpskfofEfu9W9C-u4",
  authDomain: "litedash.firebaseapp.com",
  projectId: "litedash",
  appId: "1:657731215906:web:a96e78bb191cafe66e607b",
};

const TEXT = {
  es: {
    wrongPassword: "Correo o contraseña incorrectos.",
    badEmail: "Escribe un correo válido.",
    missing: "Escribe tu correo y tu contraseña.",
    popupClosed: "Cerraste la ventana de Google antes de terminar.",
    popupBlocked: "Tu navegador bloqueó la ventana de Google. Permítela e inténtalo de nuevo.",
    network: "Sin conexión. Revisa tu internet e inténtalo de nuevo.",
    tooMany: "Demasiados intentos. Espera unos minutos e inténtalo de nuevo.",
    disabled: "Esta cuenta está desactivada.",
    unavailable: "Este método de entrada aún no está disponible.",
    resetSent: "Si hay una cuenta con ese correo, te mandamos un enlace para cambiar la contraseña.",
    generic: "Algo salió mal. Inténtalo de nuevo.",
  },
  en: {
    wrongPassword: "Wrong email or password.",
    badEmail: "Enter a valid email.",
    missing: "Enter your email and password.",
    popupClosed: "You closed the Google window before finishing.",
    popupBlocked: "Your browser blocked the Google window. Allow it and try again.",
    network: "No connection. Check your internet and try again.",
    tooMany: "Too many attempts. Wait a few minutes and try again.",
    disabled: "This account is disabled.",
    unavailable: "This sign-in method isn't available yet.",
    resetSent: "If there's an account with that email, we sent you a link to change the password.",
    generic: "Something went wrong. Please try again.",
  },
};
export const lang = document.documentElement.lang.startsWith("en") ? "en" : "es";
const t = TEXT[lang];

const ERRORS = {
  "auth/invalid-credential": "wrongPassword",
  "auth/wrong-password": "wrongPassword",
  "auth/user-not-found": "wrongPassword",
  "auth/invalid-login-credentials": "wrongPassword",
  "auth/invalid-email": "badEmail",
  "auth/missing-password": "missing",
  "auth/missing-email": "badEmail",
  "auth/popup-closed-by-user": "popupClosed",
  "auth/cancelled-popup-request": "popupClosed",
  "auth/user-cancelled": "popupClosed",
  "auth/popup-blocked": "popupBlocked",
  "auth/network-request-failed": "network",
  "auth/too-many-requests": "tooMany",
  "auth/user-disabled": "disabled",
  "auth/operation-not-allowed": "unavailable",
  "auth/configuration-not-found": "unavailable",
};

export const $ = (id) => document.getElementById(id);
const views = document.querySelectorAll("[data-view]");
const message = $("message");
const form = $("email-form");

export function show(view) {
  views.forEach((el) => { el.hidden = el.dataset.view !== view; });
}

export function say(text, isError = false) {
  message.textContent = text || "";
  message.classList.toggle("error", isError);
}

function sayError(error) {
  console.error(error);
  say(t[ERRORS[error?.code]] || (navigator.onLine === false ? t.network : t.generic), true);
}

let acting = false;
/** Un botón que sigue deshabilitado aunque termine lo demás ([hold]); null = ninguno. */
let held = null;

function busy(on) {
  acting = on;
  document.querySelectorAll("#account button, #account input").forEach((el) => { el.disabled = on || el === held; });
}

/** Deshabilita [button] mientras se espera algo aparte de lo que se tocó ([attempt]); con [on] = false lo suelta. */
export function hold(button, on) {
  held = on ? button : null;
  button.disabled = on || acting;
}

export async function attempt(action) {
  say("");
  busy(true);
  try {
    await action();
  } catch (error) {
    sayError(error);
  } finally {
    busy(false);
  }
}

// Sesión solo en esta pestaña: al cerrarla no queda nadie adentro.
export const auth = initializeAuth(initializeApp(CONFIG), {
  persistence: browserSessionPersistence,
  popupRedirectResolver: browserPopupRedirectResolver,
});
auth.languageCode = lang;

$("google").addEventListener("click", () => attempt(() => {
  const provider = new GoogleAuthProvider();
  provider.setCustomParameters({ prompt: "select_account" });
  return signInWithPopup(auth, provider);
}));

form.addEventListener("submit", (event) => {
  event.preventDefault();
  const email = form.email.value.trim();
  const password = form.password.value;
  if (!email || !password) return say(t.missing, true);
  attempt(async () => {
    await signInWithEmailAndPassword(auth, email, password);
    form.reset();
  });
});

$("forgot").addEventListener("click", () => {
  const email = form.email.value.trim();
  if (!email) return say(t.badEmail, true);
  attempt(async () => {
    await sendPasswordResetEmail(auth, email);
    say(t.resetSent);
  });
});

document.querySelectorAll("[data-sign-out]").forEach((button) => {
  button.addEventListener("click", () => attempt(() => signOut(auth)));
});
