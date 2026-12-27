// Eliminar la cuenta de LiteDash Connect desde la web (lo pide Google Play).
// Lo usan /connect/delete-account/ (es) y /en/connect/delete-account/ (en).
import { onAuthStateChanged, deleteUser, signOut } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import { $, attempt, auth, lang, say, show } from "/js/account.js";

const DOCS = "projects/litedash/databases/(default)/documents";
const COMMIT_URL = `https://firestore.googleapis.com/v1/${DOCS}:commit`;
// Firebase pide una entrada reciente para borrar; mejor pedirla antes de tocar Firestore.
const RECENT_LOGIN_MS = 4 * 60 * 1000;

const TEXT = {
  es: {
    deleting: "Eliminando tu cuenta…",
    relogin: "Por seguridad, vuelve a entrar y elimínala otra vez.",
  },
  en: {
    deleting: "Deleting your account…",
    relogin: "For your security, sign in again and delete it again.",
  },
};
const t = TEXT[lang];

let done = false;

function askConfirm(open) {
  $("ask").hidden = open;
  $("confirm").hidden = !open;
}

onAuthStateChanged(auth, (user) => {
  if (done) return;
  if (user) {
    $("email").textContent = user.email || user.displayName || user.uid;
    askConfirm(false);
    show("signed-in");
  } else {
    show("signed-out");
  }
});

$("delete").addEventListener("click", () => { say(""); askConfirm(true); });
$("confirm-no").addEventListener("click", () => askConfirm(false));
$("confirm-yes").addEventListener("click", () => attempt(deleteAccount));

// Deja en Firestore solo {provider, since, deleted} y luego borra la cuenta de Auth.
async function tombstone(user) {
  const idToken = await user.getIdToken();
  const provider = user.providerData.some((p) => p.providerId === "google.com") ? "google" : "password";
  const since = new Date(user.metadata.creationTime).toISOString().slice(0, 10);
  const body = {
    writes: [{
      update: {
        name: `${DOCS}/accounts/${user.uid}`,
        fields: { provider: { stringValue: provider }, since: { stringValue: since } },
      },
      updateTransforms: [{ fieldPath: "deleted", setToServerValue: "REQUEST_TIME" }],
    }],
  };
  try {
    const response = await fetch(COMMIT_URL, {
      method: "POST",
      headers: { Authorization: `Bearer ${idToken}`, "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    // Puede fallar si el documento ya estaba eliminado: se sigue igual.
    if (!response.ok) console.warn("Firestore commit", response.status, await response.text());
  } catch (error) {
    console.warn("Firestore commit", error);
  }
}

async function deleteAccount() {
  const user = auth.currentUser;
  if (!user) return show("signed-out");
  const lastSignIn = Date.parse(user.metadata.lastSignInTime);
  if (lastSignIn && Date.now() - lastSignIn > RECENT_LOGIN_MS) {
    await signOut(auth);
    return say(t.relogin, true);
  }
  say(t.deleting);
  await tombstone(user);
  try {
    await deleteUser(user);
  } catch (error) {
    if (error?.code === "auth/requires-recent-login") {
      await signOut(auth);
      return say(t.relogin, true);
    }
    throw error;
  }
  done = true;
  say("");
  show("done");
  await signOut(auth).catch(() => {});
}
