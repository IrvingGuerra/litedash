package com.irvingguerra.litedash.feature.obd

/*
 * Reportes 47E1AC y 4C6E15: la app pide mandar un reporte «para agregar tu modelo», así que el reporte dice qué
 * contestó cada receta de llantas. Solo en memoria y sin cambiar lo que hace la búsqueda.
 */

/** Lo que pasó en la última búsqueda de la presión de fábrica: una entrada por receta de [TireProfiles]. */
internal class TireSearchLog {
    private val outcomes = LinkedHashMap<String, String>()
    private var round = 0
    private var maker: String? = null
    private var allSkipped: String? = null

    /** Empieza la búsqueda [round]; lo que contestó la receta ya conocida ([keep]) se probó justo antes y se queda. */
    @Synchronized fun begin(round: Int, vin: String?, keep: String?) {
        outcomes.keys.retainAll { it == keep }
        allSkipped = null
        this.round = round
        maker = makerOf(vin)
    }

    @Synchronized fun note(recipe: String, outcome: String) {
        allSkipped = null
        outcomes[recipe] = outcome
    }

    /** No se probó ninguna, por [reason]. */
    @Synchronized fun skipAll(reason: String) {
        clear()
        allSkipped = reason
    }

    @Synchronized fun clear() {
        outcomes.clear()
        round = 0
        maker = null
        allSkipped = null
    }

    /** Para el reporte. [vin] = el de ahora, por si la búsqueda empezó sin saberlo; [nextMs] = lo que falta para la siguiente. */
    @Synchronized fun describe(vin: String?, nextMs: Long?): String {
        val recipes = allSkipped?.let { "skipped ($it)" }
            ?: outcomes.entries.joinToString("; ") { "${it.key}: ${it.value}" }.ifEmpty { "-" }
        return "marca del VIN=${maker ?: makerOf(vin) ?: "-"}, búsqueda=$round/${ObdTiming.TIRE_SEARCHES}, " +
            "siguiente en=${nextMs?.let { "${it / 1000} s" } ?: "-"}, recetas=[$recipes]"
    }
}

/** El fabricante: los 3 primeros del VIN. Nunca más: lo demás identifica el auto de la persona. */
internal fun makerOf(vin: String?): String? = vin?.take(3)?.ifEmpty { null }

/** Lo que falta para volver a buscar; null si ya no toca (contestó una receta, no se ha buscado o ya fueron todas). */
internal fun nextTireSearchMs(searches: Int, sinceLastMs: Long, answered: Boolean): Long? =
    if (answered || searches !in 1 until ObdTiming.TIRE_SEARCHES) null else (ObdTiming.TIRE_SEARCH_GAP_MS - sinceLastMs).coerceAtLeast(0)

/** Por qué no se prueba [this] en este auto (null = sí se prueba); las mismas condiciones que [ordered]. */
internal fun TireProfile.skipReason(vin: String?, bodyNetwork: Boolean, wide: Boolean): String? = when {
    wide && !otherBus -> "skipped (29-bit)"
    !allowedFor(vin, bodyNetwork) -> "skipped (other network)"
    else -> null
}

/** Pregunta la receta [p] con [Elm327.module] y anota en [log] qué contestó. */
internal fun askRecipe(elm: Elm327, p: TireProfile, engineDpn: String?, log: TireSearchLog): List<IntArray?> {
    val trace = RecipeTrace(p)
    return try {
        elm.module(p.setup, p.requests, restoreFor(p, engineDpn), strict = p.otherBus, onReply = trace::reply)
    } catch (x: ObdException) {
        trace.failure = if (x.kind == ObdError.ADAPTER_SILENT) "timeout" else x.kind.name.lowercase()
        throw x
    } finally {
        log.note(p.id, trace.outcome())
    }
}

/** Las respuestas de una receta, resumidas a un resultado corto. */
private class RecipeTrace(private val p: TireProfile) {
    private val commands = p.setup + p.requests
    private var asked = 0
    /** Órdenes de preparación que el adaptador no conoce ("?"). */
    private val rejected = mutableListOf<String>()
    private var firstRaw: String? = null
    private var last: String? = null
    var failure: String? = null

    fun reply(command: String, lines: List<String>) {
        asked++
        if (asked <= p.setup.size) {
            if (lines.any { it == "?" }) rejected += command
            return
        }
        last = replyOutcome(command, lines)
        if (firstRaw == null) firstRaw = rawReply(command, lines)
    }

    fun outcome(): String {
        val result = failure ?: last ?: "?"
        // Con un fallo, la orden que no contestó; si no, la última que se preguntó.
        val at = if (failure != null) commands.getOrNull(asked) else commands.getOrNull(asked - 1)
        val where = if (result == "ok" || at == p.requests.first() || last == null && failure == null) "" else " en $at"
        return result + where +
            (if (rejected.isEmpty()) "" else ", adaptador ? ${rejected.joinToString(" ")}") +
            (firstRaw?.let { ", $it" } ?: "")
    }
}

/** Errores del ELM que se escriben tal cual (sin espacios, como llegan). */
private val ELM_ERRORS = listOf("UNABLETOCONNECT", "CANERROR", "DATAERROR", "BUFFERFULL", "BUSBUSY", "BUSERROR", "BUSINIT", "STOPPED")

/** Qué dijo el módulo a [request]: "ok", "7F 31" (no, y su código), "NO DATA", "?", un error del ELM, "empty" u "other". */
internal fun replyOutcome(request: String, lines: List<String>): String {
    if (parseModuleReply(request, lines) != null) return "ok"
    val text = joinedReply(lines)
    // El último "no": antes puede venir un "7F xx 78" (espera).
    Regex("7F${request.take(2)}([0-9A-F]{2})").findAll(text).lastOrNull()?.let { return "7F ${it.groupValues[1]}" }
    return when {
        lines.isEmpty() -> "empty"
        lines.any { it == "?" } -> "?"
        "NODATA" in text -> "NO DATA"
        else -> ELM_ERRORS.firstOrNull { it in text } ?: "other"
    }
}

/**
 * El principio de la respuesta en hexadecimal, desde donde contesta a [request]. Si no es suya (pudo llegar tarde la de
 * otra orden, y la del VIN trae la serie del auto) solo se escriben 3 bytes; null si no hay nada hexadecimal.
 */
internal fun rawReply(request: String, lines: List<String>): String? {
    val text = joinedReply(lines)
    val service = request.take(2)
    val positive = "%02X".format(service.toInt(16) + 0x40) + request.drop(2)
    val at = listOf(text.indexOf(positive), text.indexOf("7F$service")).filter { it >= 0 }.minOrNull()
    if (at != null) return text.substring(at).take(RAW_MAX)
    return text.take(RAW_FOREIGN_MAX).takeIf { it.isNotEmpty() && text.all { c -> c in '0'..'9' || c in 'A'..'F' } }
}

private const val RAW_MAX = 24
private const val RAW_FOREIGN_MAX = 6
