package com.irvingguerra.litedash.feature.obd

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** El canal con el adaptador: Bluetooth, Wi-Fi o USB, para el protocolo da igual. */
interface ElmLink : Closeable {
    val input: InputStream
    val output: OutputStream

    /** Abre la conexión (bloqueante, en un hilo de fondo). [close] desde otro hilo la suelta. */
    fun open() {}

    /**
     * El siguiente byte si llega en [waitMs]: null si no llegó, −1 si se cerró. De fábrica mira cada
     * 5 ms (el Bluetooth clásico no tiene plazo de lectura); los demás esperan bloqueados con plazo.
     */
    fun next(waitMs: Long): Int? {
        if (input.available() > 0) return input.read()
        Thread.sleep(waitMs.coerceIn(0, 5))
        return null
    }
}

/** Reloj que no salta (las pantallas sin pila ajustan la hora al arrancar). */
internal fun monotonicMs(): Long = System.nanoTime() / 1_000_000

/**
 * Habla con un ELM327 (y sus clones): manda un comando, lee hasta el ">" y deja la
 * respuesta limpia (sin eco, espacios ni "SEARCHING..."). Bloqueante: se llama
 * desde un hilo de fondo y de uno en uno. [log] anota lo que falla sin cortar (para el reporte).
 */
class Elm327(
    private val link: ElmLink,
    private val log: (String) -> Unit = {},
    private val now: () -> Long = ::monotonicMs,
) {

    /**
     * Respuesta del adaptador ya en mayúsculas y sin espacios, renglón por renglón. Si el adaptador avisa que busca
     * el protocolo o inicia el bus ("SEARCHING...", "BUS INIT"), el plazo crece a [BUSY_TIMEOUT_MS]: un auto K-line
     * tarda varios segundos y cortarlo con otra orden lo interrumpe. Si pasado [timeoutMs] sigue buscando, avisa una vez
     * con [onSearching] (en este hilo) y sigue esperando.
     */
    fun command(cmd: String, timeoutMs: Long = 3_000, onSearching: (() -> Unit)? = null): List<String> {
        // Lo que haya quedado de un comando que expiró (su ">" tardío) se tira: si no, el
        // siguiente leería esa respuesta y todas quedarían desfasadas.
        while (link.input.available() > 0) link.input.read()
        link.output.write("$cmd\r".toByteArray())
        link.output.flush()
        val text = StringBuilder()
        val start = now()
        var deadline = start + timeoutMs
        var notice = onSearching
        while (true) {
            val t = now()
            val left = deadline - t
            if (left <= 0) throw ObdException(ObdError.ADAPTER_SILENT, "sin respuesta a $cmd")
            // Plazo crecido y el normal ya pasó: sigue buscando al auto.
            val untilNotice = start + timeoutMs - t
            if (notice != null && untilNotice <= 0) {
                notice()
                notice = null
            }
            val b = link.next(if (notice != null) minOf(left, untilNotice) else left) ?: continue
            if (b < 0) throw ObdException(ObdError.CONNECTION_LOST, "se cerró en $cmd")
            val c = b.toChar()
            if (c == '>') break
            text.append(c)
            if ((c == '.' || c == '\r') && deadline < start + BUSY_TIMEOUT_MS && busy(text)) deadline = start + BUSY_TIMEOUT_MS
        }
        return text.split('\r', '\n')
            .map { it.replace(" ", "").uppercase() }
            .filter { it.isNotEmpty() && it != cmd.replace(" ", "").uppercase() && !it.startsWith("SEARCHING") && it != "OK" }
    }

    /**
     * Prepara el adaptador: reinicia, sin eco ni espacios, protocolo automático, y
     * despierta la computadora del auto. Devuelve la versión del adaptador. Sin [reset] no se reinicia: pide la versión
     * ("ATI") y regresa todo a lo de fábrica ("ATD"); es para los que cortan la conexión al reiniciarse ([ResetCuts]).
     */
    fun init(reset: Boolean = true): String {
        // La respuesta llega sin espacios ("ELM327V1.5"): se le regresa el suyo para mostrarla.
        // Hay clones que no contestan al reinicio y sí a lo demás: sin versión, se sigue.
        val hello = if (reset) "ATZ" else "ATI"
        val version = try {
            command(hello, 4_000).lastOrNull()?.replace("ELM327V", "ELM327 v") ?: ""
        } catch (x: IOException) {
            if (x !is ObdException || x.kind != ObdError.ADAPTER_SILENT) {
                cutAtHello = true
                throw x
            }
            log("$hello sin respuesta")
            // Hay clones lentos que mandan su versión (y su ">") después: se espera un poco más a que se callen y
            // se resincroniza; si no, ese ">" tardío cerraría ATE0 y cada orden leería la respuesta de la anterior.
            settle(ATZ_GRACE_MS, ATZ_GRACE_MS + SETTLE_MAX_MS)
            resync()
            ""
        }
        if (!reset) command("ATD")
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) command(c)
        // La primera consulta busca el protocolo del auto (puede tardar unos segundos).
        var probe = command("0100", 10_000)
        // Ni respuesta ni un error del auto (vacío, un "OK" o la versión que llegó tarde): la entrada iba
        // desfasada. Una vez más antes de decir que el auto no contesta.
        if (probe.none { it.contains("4100") } && probe.none(::carError)) {
            log("0100 desfasado: ${probe.joinToString("|").ifEmpty { "vacío" }}")
            resync()
            probe = command("0100", 10_000)
        }
        firstReply = probe
        // El ELM contesta pero el auto no: "UNABLETOCONNECT", "NODATA", "CANERROR"… (contacto apagado).
        if (probe.none { it.contains("4100") }) throw ObdException(ObdError.CAR_SILENT, probe.firstOrNull() ?: "sin respuesta")
        return version
    }

    /** La conexión se cerró en la primera orden de [init]. */
    var cutAtHello = false
        private set

    /** Lo que contestó el auto al primer "0100" (para los reportes). */
    var firstReply: List<String> = emptyList()
        private set

    /**
     * Datos del modo 01 para [pid] (sin el "41 PID"); null si el auto no lo da ("NO DATA", "?", "STOPPED"…).
     * Si llegó la respuesta de OTRO PID, la entrada quedó desfasada (un ">" tardío): se descarta y se resincroniza.
     * [onSearching]: el adaptador lleva rato buscando al auto (ver [command]).
     */
    fun pid(pid: Int, onSearching: (() -> Unit)? = null): IntArray? {
        retryRestore()
        val head = "41%02X".format(pid)
        val lines = command("01%02X".format(pid), onSearching = onSearching)
        afterHead(head, lines)?.let { return hexBytes(it) }
        // Con o sin encabezados que el clon no quitó ("7E8 06 41 0C…").
        if (afterHead("41", lines) != null) resync()
        return null
    }

    /**
     * Una página de PIDs soportados ([base] = 00, 20, 40…). La contesta cada computadora del auto por su lado
     * (motor, caja…), cada una con lo suyo: se suman todas. Con solo la primera, un auto cuya caja contesta antes
     * que el motor se quedaba sin presión de admisión, carga, acelerador y demás (reporte E48743).
     */
    private fun supportPage(base: Int): IntArray? {
        retryRestore()
        val lines = command("01%02X".format(base))
        supportBits("41%02X".format(base), lines)?.let { return it }
        if (afterHead("41", lines) != null) resync()
        return null
    }

    /**
     * La luz de falla y los monitores (PID 01), de todas las computadoras que lo contesten ([readinessOf]): con solo la
     * primera, si la caja contesta antes que el motor se leía «apagada» con la luz prendida.
     */
    fun readiness(): Readiness? {
        retryRestore()
        val lines = command("0101")
        readinessOf(lines)?.let { return it }
        if (afterHead("4101", lines) == null && afterHead("41", lines) != null) resync()
        return null
    }

    /**
     * La pregunta de un dato propio ([OwnPid]), ya revisada ([command] = [ownCommand]). Si nadie contesta en [timeoutMs] se
     * resincroniza: con el adaptador vivo, el que calló es el auto; si tampoco él contesta, no se pudo preguntar.
     * [onSearching]: el adaptador lleva rato buscando al auto (ver [command]).
     */
    fun own(p: OwnPid, command: String, timeoutMs: Long, onSearching: (() -> Unit)? = null): OwnResult {
        retryRestore()
        val lines = try {
            command(command, timeoutMs, onSearching)
        } catch (x: ObdException) {
            if (x.kind != ObdError.ADAPTER_SILENT) throw x
            log("dato propio $command: ${x.message}")
            return if (resync()) OwnResult.Silent("") else OwnResult.Unavailable
        }
        return ownResult(p, lines)
    }

    /** Resincronizaciones de esta conexión (para el reporte). */
    @Volatile var resyncs = 0
        private set

    /**
     * Tras un comando sin ">" a tiempo (hay clones que a veces no lo mandan o lo mandan tarde) o una respuesta
     * desfasada: tira lo que siga llegando hasta que el adaptador se calle y le pide "ATI" (inocuo; un retorno
     * solo repetiría el último comando), para que el siguiente no lea la respuesta del anterior. true si
     * contestó; si el enlace se cerró, lanza.
     */
    fun resync(): Boolean {
        if (++resyncs == 1) log("resincronizó")
        settle()
        return try {
            command("ATI", RESYNC_TIMEOUT_MS)
            // Si el ">" tardío del anterior cerró el ATI antes de tiempo, su respuesta llega ahora: también se tira.
            settle()
            true
        } catch (x: ObdException) {
            if (x.kind != ObdError.ADAPTER_SILENT) throw x
            false
        }
    }

    /**
     * Lee y tira hasta que pasen [QUIET_MS] sin llegar nada (a lo más [maxMs]); la primera vez se espera
     * [firstQuietMs] (para algo que se sabe que viene tarde).
     */
    private fun settle(firstQuietMs: Long = QUIET_MS, maxMs: Long = SETTLE_MAX_MS) {
        val end = now() + maxMs
        var quietUntil = now() + firstQuietMs
        while (true) {
            val t = now()
            if (t >= quietUntil || t >= end) return
            val b = link.next(minOf(quietUntil, end) - t) ?: continue
            if (b < 0) throw ObdException(ObdError.CONNECTION_LOST, "se cerró al resincronizar")
            quietUntil = now() + QUIET_MS
        }
    }

    /**
     * Consultas a otro módulo del auto (no al motor): antes [setup] (su dirección, p. ej.
     * "ATSH750", y lo que pida), luego cada una de [requests] ("22C00B"). Por cada una, los datos
     * tras el inicio de la respuesta positiva; null si no contestó o dijo que no (y ya no se
     * pregunta lo demás: no es este módulo). Siempre deja el adaptador como lo espera el motor
     * ([restore]): si no, los medidores dejarían de leer. [onReply] recibe cada orden de [setup] y [requests] con lo que
     * se contestó (para el reporte).
     */
    fun module(
        setup: List<String>,
        requests: List<String>,
        restore: List<String>,
        strict: Boolean = false,
        onReply: (String, List<String>) -> Unit = { _, _ -> },
    ): List<IntArray?> = try {
        // [strict] (receta de otra red): si el adaptador no toma una orden de preparación ("?"), no se pregunta nada: con
        // el encabezado puesto pero sin cambiar de red, la pregunta saldría por la red del motor.
        if (strict) {
            for (c in setup) if (command(c).also { onReply(c, it) }.any { it == "?" }) return emptyList<IntArray?>().also { log("preparar $c: ?") }
        } else {
            for (c in setup) onReply(c, command(c))
        }
        val out = ArrayList<IntArray?>(requests.size)
        for (r in requests) {
            val reply = parseModuleReply(r, command(r, MODULE_TIMEOUT_MS).also { onReply(r, it) })
            out += reply
            if (reply == null) break
        }
        out
    } catch (x: ObdException) {
        // El ELM puede seguir esperando al otro módulo: lo que se mande ahora lo interrumpe y la restauración
        // llegaría como "?". Primero que se calle.
        if (x.kind == ObdError.ADAPTER_SILENT) resync()
        throw x
    } finally {
        val failed = restore.filterNot(::restoreOne)
        // Solo las recetas de otra red: ahí una orden que no quedó deja al motor en una red que no es la suya.
        if (strict) pendingRestore = failed.takeIf { it.isNotEmpty() }
    }

    /** Órdenes de [module] (receta de otra red) que no quedaron al regresar al motor: la siguiente pregunta al motor las repite una vez. */
    private var pendingRestore: List<String>? = null

    /**
     * Un intento más de lo que faltó (sin esto solo la siguiente lectura de llantas lo arreglaba, y si Llantas se
     * detenía los medidores se quedaban en "NO DATA"). Una sola vez: un adaptador que nunca toma esa orden no se
     * castiga en cada consulta.
     */
    private fun retryRestore() {
        val pending = pendingRestore ?: return
        pendingRestore = null
        val left = pending.filterNot(::restoreOne)
        if (left.isNotEmpty()) log("sin restaurar: ${left.joinToString(" ")}")
    }

    /**
     * Una orden de [module] para dejar el motor como estaba; si no la tomó ("?") o no contestó, se resincroniza y
     * se repite una vez: un encabezado de otro módulo que se queda puesto deja todos los medidores en "NO DATA".
     * true si quedó.
     */
    private fun restoreOne(c: String): Boolean {
        repeat(2) { attempt ->
            try {
                if (command(c).none { it == "?" }) return true
                log("restaurar $c: ?")
            } catch (x: ObdException) {
                // Si el adaptador se perdió, el siguiente comando del motor lo dirá.
                log("restaurar $c: ${x.message}")
                if (x.kind != ObdError.ADAPTER_SILENT) return false
            }
            if (attempt == 0) try { resync() } catch (_: ObdException) { return false }
        }
        return false
    }

    /** Qué PIDs del modo 01 contesta el auto (consultando 00, 20, 40… mientras haya más). */
    fun supportedPids(): Set<Int> {
        val supported = mutableSetOf<Int>()
        var base = 0x00
        while (base <= 0xA0) {
            // Hay adaptadores que tardan o no contestan las páginas altas: se queda con lo que haya.
            val bits = try {
                supportPage(base)
            } catch (x: ObdException) {
                if (x.kind != ObdError.ADAPTER_SILENT) throw x
                log("página ${"%02X".format(base)} de PIDs: ${x.message}")
                null
            } ?: break
            for (i in 0 until 32) {
                val byte = bits.getOrNull(i / 8) ?: 0
                if (byte and (0x80 shr (i % 8)) != 0) supported += base + i + 1
            }
            if (base + 0x20 !in supported) break
            base += 0x20
        }
        return supported
    }

    /** Códigos de falla: "03" guardados, "07" pendientes, "0A" permanentes. */
    fun troubleCodes(mode: String): List<String> = codesReply(mode).orEmpty()

    /** Los guardados; null si nadie contestó (con «NO DATA» no se sabe si hay). */
    fun storedCodes(): List<String>? = codesReply("03")

    private fun codesReply(mode: String): List<String>? {
        val lines = command(mode, 5_000)
        val codes = parseTroubleCodes(mode, lines)
        // Lo seguro de la primera respuesta se suma: la segunda pudo perder a alguna computadora.
        val all = askedApart(mode, lines)?.let { (parseTroubleCodes(mode, it) + codes).distinct() } ?: codes
        return all.takeIf { it.isNotEmpty() || answeredCodes(mode, lines) }
    }

    /**
     * Si en [lines] se mezclaron las respuestas largas de dos computadoras, [cmd] otra vez con encabezados (dicen de
     * quién es cada trama). null si no hizo falta o no se pudo. Solo entonces: los demás autos siguen como siempre.
     */
    private fun askedApart(cmd: String, lines: List<String>): List<String>? {
        if (carMessages(lines)?.sure != false) return null
        log("$cmd: respuestas mezcladas")
        return try {
            if (command("ATH1").any { it == "?" }) null else command(cmd, 5_000)
        } catch (x: ObdException) {
            if (x.kind != ObdError.ADAPTER_SILENT) throw x
            resync()
            null
        } finally {
            restoreOne("ATH0")
        }
    }

    /** Borra códigos y apaga la luz de falla (también reinicia los monitores). */
    fun clearCodes(): Boolean = afterHead("44", command("04", 5_000)) != null

    /** El número de serie del auto (17 caracteres), si lo da. */
    fun vin(): String? {
        val lines = command("0902", 5_000)
        return parseVin(lines) ?: askedApart("0902", lines)?.let(::parseVin)
    }

    /** Voltaje en el conector OBD (la batería), medido por el adaptador. */
    fun voltage(): Float? = command("ATRV").firstOrNull()?.removeSuffix("V")?.toFloatOrNull()
}

/**
 * La respuesta de un módulo a [request] (en hex, sin espacios): une los renglones de una
 * respuesta larga ("00A", "0:62C00B…", "1:…" sin encabezados) y regresa lo que sigue de la
 * respuesta positiva ([request] con el primer byte + 0x40); null si no está o si dijo que no (7F).
 */
internal fun parseModuleReply(request: String, lines: List<String>): IntArray? {
    val req = request.replace(" ", "").uppercase()
    if (req.length < 2) return null
    val positive = "%02X".format(req.substring(0, 2).toInt(16) + 0x40) + req.substring(2)
    val joined = joinedReply(lines)
    val at = joined.indexOf(positive)
    if (at < 0) return null
    return hexBytes(joined.substring(at + positive.length))
}

/** Los renglones de una respuesta en uno solo, sin el largo ni el número de cada trama. */
internal fun joinedReply(lines: List<String>): String = lines
    .filterNot { MULTI_LENGTH.matches(it) }
    .joinToString("") { it.replace(MULTI_INDEX, "") }

/**
 * Los escáneres que cortan la conexión al recibir "ATZ" (Wi-Fi baratos): LiteDash repetía lo mismo en cada intento y no
 * conectaba nunca. Tras [LIMIT] cortes seguidos ahí, a ese ([saved]) ya no se le reinicia. Si tampoco aguanta sin
 * reiniciar, se olvida y se vuelve a lo de siempre.
 */
internal class ResetCuts(private val saved: () -> String?, private val save: (String?) -> Unit) {
    private var last: String? = null
    private var cuts = 0

    /** ¿Se reinicia a [scanner] al conectar? */
    fun reset(scanner: String) = saved() != scanner

    /** Terminó un intento con [scanner]: [cut] = se cerró en la primera orden. Devuelve true si justo ahora se aprendió. */
    fun tried(scanner: String, cut: Boolean): Boolean {
        if (!cut || scanner != last) cuts = 0
        last = scanner
        if (!cut) return false
        if (!reset(scanner)) {
            save(null)
            return false
        }
        if (++cuts < LIMIT) return false
        cuts = 0
        save(scanner)
        return true
    }

    private companion object {
        const val LIMIT = 2
    }
}

/** Resincronizar: silencio que basta para dar la entrada por limpia, lo más que se espera ese silencio y el plazo del "ATI". */
private const val QUIET_MS = 150L
private const val SETTLE_MAX_MS = 1_500L
private const val RESYNC_TIMEOUT_MS = 1_000L

/** Lo que se espera a otro módulo del auto: uno que no existe no contesta nada. */
private const val MODULE_TIMEOUT_MS = 1_500L

/** Lo más que se espera una orden mientras el adaptador busca el protocolo o inicia el bus (como el primer "0100"). */
private const val BUSY_TIMEOUT_MS = 10_000L

/** Lo que se espera, tras un "ATZ" sin respuesta, a que un clon lento termine de mandar su versión. */
private const val ATZ_GRACE_MS = 3_000L

/** El adaptador avisa que busca el protocolo o inicia el bus (antes de quitar espacios). */
private fun busy(text: CharSequence) = text.contains("SEARCHING") || text.contains("BUS INIT") || text.contains("BUSINIT")

/** Lo que dice el ELM cuando el auto no contesta (contacto apagado, protocolo que no sirve). */
private fun carError(line: String) = CAR_ERRORS.any { it in line }
private val CAR_ERRORS = listOf("NODATA", "UNABLE", "ERROR", "STOPPED", "BUSINIT", "BUSBUSY")

/**
 * Los datos que siguen de [head] ("410C") en la respuesta. Lo normal: el renglón empieza con [head].
 * Solo si ninguno, el respaldo para clones que dejan el encabezado aunque se pidió ATH0: CAN de
 * 11 bits ("7E8" + largo), de 29 bits ("18DAF110" + largo) o los viejos (3 bytes + suma al final).
 */
internal fun afterHead(head: String, lines: List<String>): String? {
    lines.firstOrNull { it.startsWith(head) }?.let { return it.substring(head.length) }
    for (line in lines) {
        for (size in CAN_HEADERS) {
            if (line.length < size + 2 + head.length) continue
            val length = line.substring(size, size + 2).toIntOrNull(16) ?: continue
            val data = line.substring(size + 2)
            if (length * 2 >= head.length && length * 2 <= data.length && data.startsWith(head)) {
                return data.substring(head.length, length * 2)
            }
        }
        if (line.length >= 6 + head.length + 2 && line.substring(6).startsWith(head)) {
            return line.substring(6 + head.length, line.length - 2)
        }
    }
    return null
}

/** Los cuatro bytes de una página de PIDs soportados, sumando lo que contestó cada computadora; null si ninguna. */
internal fun supportBits(head: String, lines: List<String>): IntArray? {
    val replies = lines.mapNotNull { line -> afterHead(head, listOf(line))?.let(::hexBytes) }
    if (replies.isEmpty()) return null
    return IntArray(4) { i -> replies.fold(0) { all, bytes -> all or (bytes.getOrNull(i) ?: 0) } }
}

/**
 * Lo que dicen del PID 01 todas las computadoras: la luz, prendida si cualquiera la tiene; los monitores, los de la que
 * más trae (el motor). null si ninguna contestó.
 */
internal fun readinessOf(lines: List<String>): Readiness? {
    val replies = lines.mapNotNull { line -> afterHead("4101", listOf(line))?.let(::hexBytes)?.let(::parseReadiness) }
    val fullest = replies.maxByOrNull { it.monitors.size } ?: return null
    return fullest.copy(mil = replies.any { it.mil }, codeCount = replies.sumOf { it.codeCount })
}

/** Largo (en hex) del encabezado CAN que algunos clones no quitan: 11 y 29 bits. */
private val CAN_HEADERS = intArrayOf(3, 8)

internal fun hexBytes(hex: String): IntArray? {
    if (hex.length % 2 != 0 || hex.any { it !in "0123456789ABCDEF" }) return null
    return IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
}

/**
 * Respuesta de los modos 03/07/0A a códigos "P0301". En CAN viene primero cuántos códigos son
 * (con tres o más, en varias tramas: [carMessages]); en los protocolos viejos no: se
 * nota en que los bytes son nones. Un clon que deja encabezados también se entiende.
 */
internal fun parseTroubleCodes(mode: String, lines: List<String>): List<String> {
    val head = "%02X".format(mode.toInt(16) + 0x40)
    carMessages(lines)?.let { all ->
        // CAN: el primer byte dice cuántos pares valen (lo demás es relleno).
        return all.each.filter { it.startsWith(head) }.flatMap { message ->
            val bytes = hexBytes(message.substring(head.length).let { it.dropLast(it.length % 2) }) ?: return@flatMap emptyList()
            codesOf(bytes.drop(1).take((bytes.firstOrNull() ?: 0) * 2))
        }.distinct()
    }
    return lines.flatMap { line ->
        val data = if (line.startsWith(head)) line.substring(head.length) else afterHead(head, listOf(line))
        val bytes = data?.let(::hexBytes) ?: return@flatMap emptyList()
        codesOf(if (bytes.size % 2 == 1) bytes.drop(1) else bytes.toList())
    }.distinct()
}

/** ¿Alguna computadora contestó al modo [mode], aunque sea sin códigos ("4300")? */
internal fun answeredCodes(mode: String, lines: List<String>): Boolean {
    val head = "%02X".format(mode.toInt(16) + 0x40)
    return (carMessages(lines)?.each ?: lines).any { afterHead(head, listOf(it)) != null }
}

/** Pares de bytes a códigos ("P0301"); los pares en cero son relleno y uno a medias (trama perdida) no cuenta. */
private fun codesOf(bytes: List<Int>): List<String> = bytes.chunked(2).filter { it.size == 2 }.mapNotNull { (a, b) ->
    if (a == 0 && b == 0) null else "%c%d%X%02X".format("PCBU"[a shr 6], (a shr 4) and 0x3, a and 0xF, b)
}.distinct()

private val VIN_CHARS = ('0'..'9') + ('A'..'Z') - setOf('I', 'O', 'Q')

/** VIN del modo 09 PID 02: viene en varias tramas o, en los protocolos viejos, en varios renglones "4902…". */
internal fun parseVin(lines: List<String>): String? {
    // Dos computadoras suelen dar el mismo: los renglones repetidos son uno.
    val all = carMessages(lines.distinct()) ?: return vinOf(lines.filter { it.startsWith("49") }.joinToString(""))
    return all.each.firstNotNullOfOrNull(::vinOf)
}

private fun vinOf(joined: String): String? {
    val start = joined.indexOf("4902")
    if (start < 0) return null
    // Después de "4902" viene un byte con el número de mensaje y luego los caracteres.
    val bytes = hexBytes(joined.substring(start + 4).let { if (it.length % 2 == 0) it else it.dropLast(1) }) ?: return null
    // Un VIN no lleva I, O ni Q; lo demás (relleno, símbolos) se salta.
    val text = bytes.drop(1).map { it.toChar() }.filter { it in VIN_CHARS }.joinToString("")
    return text.takeLast(17).takeIf { it.length == 17 }
}
