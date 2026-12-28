package com.irvingguerra.litedash

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.irvingguerra.litedash.feature.link.AccountPass
import com.irvingguerra.litedash.feature.link.PhoneLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Cómo terminó un intento de activar un código. */
enum class ProResult { ACTIVE, INVALID, TAKEN, OFFLINE }

/**
 * LiteDash Pro, por dos caminos: el pase de la cuenta que trae LiteDash Connect ([accept]; firmado, para esta pantalla y
 * con vencimiento: se comprueba sin internet) o un código de prueba, que el dueño guarda en Firestore como
 * `pro_codes/{sha256}` (el código nunca sale de la pantalla, solo su huella). Un código se liga
 * a una sola pantalla (un id al azar propio, aparte del de estadísticas, que se puede apagar).
 * Se revisa a lo más cada 12 h; sin internet sigue hasta 30 días desde la última revisión.
 * Perezoso: si nunca se activó un código no hace red.
 */
class ProAccess(private val context: Context) {
    private val store by lazy { context.getSharedPreferences("pro", Context.MODE_PRIVATE) }
    private val lock = Mutex()

    /** Último intento de revisar por red en este arranque (reloj desde el encendido); 0 = ninguno. */
    private var lastAttempt = 0L

    /** Pro activo en esta pantalla: lo leen las funciones Pro. Empieza en false hasta [refresh]. */
    val isPro get() = byAccount || byCode

    /** Por el pase de la cuenta del celular. */
    var byAccount by mutableStateOf(false)
        private set

    /** Por un código de prueba. */
    var byCode by mutableStateOf(false)
        private set

    /** Hay un pase, pero venció sin que el celular trajera otro (lo dice la tarjeta de Ajustes). */
    var accountExpired by mutableStateOf(false)
        private set

    /** Hasta cuándo vale el pase guardado (hora de pared, ms); null = no hay. */
    private var accountUntil: Long? = null

    /** El último pase que llegó en esta sesión no era bueno (firma, o de otra pantalla). */
    private var passRejected = false

    /** Para el reporte: de dónde viene el Pro. Nunca lleva el pase ni el código. */
    fun describe(): String = ProPass.describe(accountUntil, byAccount, passRejected, byCode)

    /** Pro se quitó solo por pasar 30 días sin poder revisarlo (lo dice la tarjeta de Ajustes). */
    var expired by mutableStateOf(false)
        private set

    /** Al arrancar y al volver al inicio: lee lo guardado y, si toca, revisa el código en la nube. */
    suspend fun refresh() {
        // Aparte del código: el pase no usa red ni espera a nadie.
        readPass()
        refreshCode()
    }

    private suspend fun refreshCode() = lock.withLock {
        val now = SystemClock.elapsedRealtime()
        val canAttempt = lastAttempt == 0L || now - lastAttempt >= ProCheck.RECHECK_MS
        val state = withContext(Dispatchers.IO) { revalidate(canAttempt) }
        if (state.attempted) lastAttempt = now
        byCode = state.pro
        if (state.expired) expired = true
    }

    /** Activa [code] en esta pantalla (lo liga si está libre). */
    suspend fun activate(code: String): ProResult = lock.withLock {
        val result = withContext(Dispatchers.IO) { bind(code) }
        if (result == ProResult.ACTIVE) {
            byCode = true
            expired = false
        }
        result
    }

    /** "Quitar de esta pantalla": solo borra lo local; el código sigue ligado a esta pantalla en la nube. */
    suspend fun remove() = lock.withLock {
        withContext(Dispatchers.IO) { clear() }
        byCode = false
    }

    /**
     * Llegó el pase de la cuenta [account] ([PhoneLink.onAccountPass]): se guarda si es bueno. Vacío = esa cuenta ya no da Pro
     * aquí, y solo quita el pase que ella misma trajo: el celular de otra cuenta no apaga un Pro vigente.
     */
    suspend fun accept(pass: String, account: String) {
        passRejected = withContext(Dispatchers.IO) {
            val good = pass.isNotEmpty() && until(pass) != null
            val saved = store.getString(KEY_PASS, null)
            val from = store.getString(KEY_PASS_FROM, null)
            val valid = ProPass.valid(saved?.let(::until), System.currentTimeMillis())
            val kept = ProPass.kept(saved, from, valid, pass, account, good)
            if (kept.first != saved || kept.second != from) store.edit {
                putString(KEY_PASS, kept.first)
                putString(KEY_PASS_FROM, kept.second)
            }
            pass.isNotEmpty() && !good
        }
        readPass()
    }

    private suspend fun readPass() {
        val until = withContext(Dispatchers.IO) { store.getString(KEY_PASS, null)?.let(::until) }
        accountUntil = until
        byAccount = ProPass.valid(until, System.currentTimeMillis())
        accountExpired = until != null && !byAccount
    }

    /** El pase de la cuenta, si sigue vigente (lo pide la descarga de lo de paga); null si no hay. Solo en IO. */
    fun pass(): String? = store.getString(KEY_PASS, null)?.takeIf { ProPass.valid(until(it), System.currentTimeMillis()) }

    private fun until(pass: String): Long? =
        PhoneLink.screenId(context)?.let { AccountPass.until(pass, it, BuildConfig.PASS_KEY) }

    private class Refreshed(val pro: Boolean, val attempted: Boolean = false, val expired: Boolean = false)

    private fun revalidate(canAttempt: Boolean): Refreshed {
        val hash = store.getString(KEY_HASH, null) ?: return Refreshed(pro = false)
        val lastCheck = store.getLong(KEY_LAST_CHECK, 0L)
        val now = System.currentTimeMillis()
        val due = ProCheck.due(now, lastCheck)
        if (due && canAttempt) {
            // Sin red (o una respuesta rara) no cambia nada; solo cuenta el límite de 30 días.
            val answered = try {
                val doc = Firestore.get(context, "$COLLECTION/$hash")
                doc?.let { isActive(it) && boundTo(it) == screenId() } == true
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
            if (answered != null) {
                if (answered) store.edit { putLong(KEY_LAST_CHECK, now) } else clear()
                return Refreshed(pro = answered, attempted = true)
            }
        }
        if (ProCheck.expired(now, lastCheck)) {
            clear()
            return Refreshed(pro = false, attempted = due && canAttempt, expired = true)
        }
        return Refreshed(pro = true, attempted = due && canAttempt)
    }

    private fun bind(code: String): ProResult {
        val hash = ProCode.hash(code) ?: return ProResult.INVALID
        val me = screenId()
        return try {
            val doc = Firestore.get(context, "$COLLECTION/$hash")
            val result = when {
                doc == null || !isActive(doc) -> ProResult.INVALID
                boundTo(doc) == me -> ProResult.ACTIVE
                boundTo(doc) != null -> ProResult.TAKEN
                Firestore.commit(context, bindWrite(hash, me)) -> ProResult.ACTIVE
                // Otra pantalla lo ligó al mismo tiempo (o la nube no aceptó): se vuelve a leer.
                else -> when (Firestore.get(context, "$COLLECTION/$hash")?.let { boundTo(it) }) {
                    me -> ProResult.ACTIVE
                    null -> ProResult.OFFLINE
                    else -> ProResult.TAKEN
                }
            }
            if (result == ProResult.ACTIVE) store.edit {
                putString(KEY_HASH, hash)
                putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            }
            result
        } catch (_: IOException) {
            ProResult.OFFLINE
        } catch (_: JSONException) {
            ProResult.OFFLINE
        }
    }

    /** Liga el código a [screen]: solo `screen` y `bound` (hora del servidor), y solo si el documento existe. */
    private fun bindWrite(hash: String, screen: String) = JSONObject()
        .put("update", JSONObject()
            .put("name", Firestore.document("$COLLECTION/$hash"))
            .put("fields", JSONObject().put("screen", Firestore.text(screen))))
        .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("screen")))
        .put("updateTransforms", Firestore.serverTime("bound"))
        .put("currentDocument", JSONObject().put("exists", true))

    private fun clear() = store.edit { remove(KEY_HASH); remove(KEY_LAST_CHECK) }

    /** El id de esta pantalla para Pro; se crea la primera vez. */
    private fun screenId(): String =
        store.getString(KEY_SCREEN, null) ?: Firestore.newId().also { store.edit { putString(KEY_SCREEN, it) } }

    private companion object {
        const val COLLECTION = "pro_codes"
        const val KEY_HASH = "code_hash"
        const val KEY_LAST_CHECK = "last_check"
        const val KEY_SCREEN = "screen_id"
        const val KEY_PASS = "account_pass"
        const val KEY_PASS_FROM = "account_pass_from"

        fun field(doc: JSONObject, name: String) = doc.optJSONObject("fields")?.optJSONObject(name)
        fun isActive(doc: JSONObject) = field(doc, "active")?.optBoolean("booleanValue") == true
        fun boundTo(doc: JSONObject) = field(doc, "screen")?.optString("stringValue")?.takeIf { it.isNotEmpty() }
    }
}

/** Qué se hace con el pase de la cuenta. JVM pura para probarla. */
internal object ProPass {
    /**
     * El pase que queda guardado, y de qué cuenta es, al llegar [arrived] de la cuenta [account] ("" = un Connect que aún no
     * la dice). Uno bueno entra; uno que no es bueno no pisa a [saved]. Vacío lo quita, salvo que [saved] siga vigente y lo
     * haya traído otra cuenta ([from]): el celular de alguien sin Pro no le apaga el Pro a quien lo compró.
     */
    fun kept(saved: String?, from: String?, valid: Boolean, arrived: String, account: String, good: Boolean): Pair<String?, String?> = when {
        good -> arrived to account.ifEmpty { null }
        arrived.isEmpty() && !(valid && from != null && from != account) -> null to null
        else -> saved to from
    }

    fun valid(until: Long?, now: Long) = until != null && now < until

    /** El renglón del reporte: la cuenta (con su fecha, vigente o vencida) y el código. */
    fun describe(until: Long?, valid: Boolean, rejected: Boolean, code: Boolean): String {
        val date = until?.let { SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(it)) }
        val account = if (date == null) "no" else if (valid) "sí (hasta $date)" else "vencido ($date)"
        return "Pro: cuenta=$account${if (rejected) ", el último pase que llegó no era bueno" else ""}; código=${if (code) "sí" else "no"}"
    }
}

/** Cuándo se revisa Pro en la nube y cuándo vence sin red (horas de pared). JVM pura para probarla. */
internal object ProCheck {
    const val RECHECK_MS = 12 * 60 * 60 * 1000L
    const val OFFLINE_LIMIT_MS = 30 * 24 * 60 * 60 * 1000L

    /** Toca revisar: pasaron 12 h o el reloj se fue hacia atrás (pantallas sin pila de reloj). */
    fun due(now: Long, lastCheck: Long) = now - lastCheck >= RECHECK_MS || now < lastCheck

    /** Pasaron más de 30 días sin poder revisarlo. */
    fun expired(now: Long, lastCheck: Long) = now - lastCheck > OFFLINE_LIMIT_MS
}

/** El código como se escribe → su huella (el id del documento). JVM pura para probarla. */
internal object ProCode {
    /** Sin espacios ni guiones y en mayúsculas: "abcd-1234" = "ABCD 1234". */
    fun normalize(code: String) = code.filterNot { it.isWhitespace() || it == '-' }.uppercase()

    /** SHA-256 en hex (minúsculas) del código normalizado; null si queda vacío. */
    fun hash(code: String): String? {
        val normalized = normalize(code).ifEmpty { return null }
        return hex(MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray()))
    }
}
