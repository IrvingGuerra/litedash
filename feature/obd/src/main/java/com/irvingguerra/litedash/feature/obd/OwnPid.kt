package com.irvingguerra.litedash.feature.obd

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Un dato propio del escáner: lo que el usuario sabe que su auto contesta y LiteDash no trae. [command] es la
 * pregunta en hex ("22F40D") y [formula] cómo se calcula con los bytes de la respuesta ("A-40").
 */
data class OwnPid(val name: String, val command: String, val formula: String, val unit: String)

/** Por qué un dato propio no se puede guardar ni preguntar. */
enum class OwnProblem { NAME, COMMAND, FORMULA }

/** Cuántos se guardan y lo más largo de cada campo. */
const val OWN_PIDS_MAX = 20
const val OWN_NAME_MAX = 40
const val OWN_UNIT_MAX = 12
const val OWN_FORMULA_MAX = 200

/**
 * Los servicios que solo LEEN (datos en vivo, datos del auto y los de fabricante) con su largo exacto en letras hex.
 * Nada más se manda nunca: los demás borran códigos, mueven actuadores o escriben en el auto.
 */
private val READ_SERVICES = mapOf("01" to 4, "09" to 4, "21" to 4, "22" to 6)

/** [text] como pregunta lista para mandar (mayúsculas, sin espacios); null si no es una de [READ_SERVICES]. */
fun ownCommand(text: String): String? {
    val hex = text.replace(" ", "").uppercase()
    if (hex.length < 2 || hex.any { it !in "0123456789ABCDEF" }) return null
    return hex.takeIf { READ_SERVICES[it.substring(0, 2)] == it.length }
}

/** Lo que le falta a [p] para poder guardarse; null = está bien. Se revisa al guardar, al leer lo guardado y antes de mandar. */
fun ownProblem(p: OwnPid): OwnProblem? = when {
    p.name.isBlank() || p.name.length > OWN_NAME_MAX || p.unit.length > OWN_UNIT_MAX || SEPARATORS.any { it in p.name + p.unit } -> OwnProblem.NAME
    ownCommand(p.command) == null -> OwnProblem.COMMAND
    !ownFormulaOk(p.formula) -> OwnProblem.FORMULA
    else -> null
}

/** La pregunta de [p] lista para mandar; null = no pasa la revisión y no se manda nada. Todo lo que sale al auto pasa por aquí. */
internal fun ownReady(p: OwnPid): String? = if (ownProblem(p) == null) ownCommand(p.command) else null

private const val OWN_SIGNAL = "own:"

/**
 * La señal del dato propio [name] en el bus y en el acomodo. El nombre va codificado (solo letras sin acento, números y
 * `%+-_.*`): un «;» o un «=» tal cual partirían lo que guarda el medidor.
 */
fun ownSignal(name: String): String = OWN_SIGNAL + URLEncoder.encode(name, "UTF-8")

/** El nombre del dato propio de [signal]; null si es una señal de las de siempre. */
fun ownSignalName(signal: String): String? {
    if (!signal.startsWith(OWN_SIGNAL)) return null
    val name = signal.removePrefix(OWN_SIGNAL)
    return runCatching { URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
}

/** [name], o con un número al final («Turbo 2») si ya está en [taken]; nunca pasa de [OWN_NAME_MAX]. */
internal fun freeOwnName(name: String, taken: Set<String>): String {
    if (name !in taken) return name
    return generateSequence(2) { it + 1 }.map { n -> " $n".let { name.take(OWN_NAME_MAX - it.length).trimEnd() + it } }.first { it !in taken }
}

/** [saved] más los [chosen] que quepan; uno con el nombre de otro ya guardado entra con número, no lo pisa. */
fun addOwnPids(saved: List<OwnPid>, chosen: List<OwnPid>): List<OwnPid> {
    val all = saved.toMutableList()
    for (p in chosen) if (p !in all && all.size < OWN_PIDS_MAX) all += p.copy(name = freeOwnName(p.name, all.mapTo(HashSet()) { it.name }))
    return all
}

/** ¿Se entiende la fórmula [text] y se puede guardar? (sin los separadores del guardado: partirían el dato). */
fun ownFormulaOk(text: String): Boolean = SEPARATORS.none { it in text } && Formula.parse(text) != null

private const val FIELD = '\u001F'
private const val RECORD = '\n'
private val SEPARATORS = charArrayOf(FIELD, RECORD)

/** Los datos propios como texto para guardarlos, y de regreso (lo que no pase [ownProblem] se descarta). */
fun encodeOwnPids(list: List<OwnPid>): String =
    list.joinToString(RECORD.toString()) { listOf(it.name, it.command, it.formula, it.unit).joinToString(FIELD.toString()) }

fun decodeOwnPids(text: String?): List<OwnPid> = text.orEmpty().split(RECORD).mapNotNull { line ->
    val f = line.split(FIELD)
    if (f.size != 4) null else OwnPid(f[0], f[1], f[2], f[3]).takeIf { ownProblem(it) == null }
}.take(OWN_PIDS_MAX)

/** Lo que salió de probar un dato propio. [raw] = lo que contestó el adaptador, tal cual. */
sealed class OwnResult {
    /** Contestó y la fórmula dio [value]; [bytes] son A, B, C… */
    class Value(val value: Float, val bytes: IntArray) : OwnResult()

    /** Contestó, pero con menos bytes de los que pide la fórmula, o el resultado no es un número. */
    class NoValue(val bytes: IntArray) : OwnResult()

    /** El auto dijo que no a esa pregunta. */
    class Rejected(val raw: String) : OwnResult()

    /** Nadie contestó. */
    class Silent(val raw: String) : OwnResult()

    /** No hay escáner conectado o el dato no pasa [ownProblem]. */
    object Unavailable : OwnResult()
}

/** Qué significa lo que contestó el adaptador ([lines]) a [p]. */
internal fun ownResult(p: OwnPid, lines: List<String>): OwnResult {
    val command = ownCommand(p.command) ?: return OwnResult.Unavailable
    val formula = Formula.parse(p.formula) ?: return OwnResult.Unavailable
    val raw = lines.joinToString(" ").take(120)
    val bytes = parseModuleReply(command, lines)
    if (bytes == null) return if ("7F" + command.substring(0, 2) in joinedReply(lines)) OwnResult.Rejected(raw) else OwnResult.Silent(raw)
    val value = formula.value(bytes) ?: return OwnResult.NoValue(bytes)
    return OwnResult.Value(value, bytes)
}

/**
 * Una fórmula con los bytes de la respuesta: A es el primero, B el segundo… y después de Z siguen AA, AB…
 * Entiende números (con punto o coma), `+ - * /`, paréntesis, `& | << >>`, `{A:3}` (el bit 3 de A, 0 o 1),
 * `SIGNED(A)` (un byte con signo) y `ABS(x)`.
 */
class Formula private constructor(private val run: (IntArray) -> Double) {
    /** El resultado con [bytes]; null si faltan bytes o no sale un número (p. ej. entre cero). */
    fun value(bytes: IntArray): Float? = try {
        run(bytes).takeIf { it.isFinite() }?.toFloat()?.takeIf { it.isFinite() }
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    companion object {
        /** null = no se entiende. */
        fun parse(text: String): Formula? {
            if (text.isBlank() || text.length > OWN_FORMULA_MAX) return null
            val p = Parser(text.uppercase().replace(',', '.').filterNot { it.isWhitespace() })
            return try {
                val run = p.expression(0)
                if (p.done) Formula(run) else null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

private typealias Node = (IntArray) -> Double

private const val DEPTH_MAX = 20

private class Parser(private val s: String) {
    private var i = 0
    val done get() = i == s.length

    private fun eat(token: String): Boolean = s.startsWith(token, i).also { if (it) i += token.length }
    private fun fail(): Nothing = throw IllegalArgumentException()

    /** De menor a mayor prioridad: `|`, `&`, `<< >>`, `+ -`, `* /`. */
    fun expression(depth: Int, level: Int = 0): Node {
        if (depth > DEPTH_MAX) fail()
        if (level == LEVELS.size) return unary(depth)
        var left = expression(depth, level + 1)
        while (true) {
            val op = LEVELS[level].firstOrNull { eat(it) } ?: return left
            val a = left
            val b = expression(depth, level + 1)
            left = when (op) {
                "|" -> { d -> bits(a(d), b(d)) { x, y -> x or y } }
                "&" -> { d -> bits(a(d), b(d)) { x, y -> x and y } }
                "<<" -> { d -> bits(a(d), b(d)) { x, y -> x shl y.coerceIn(0, 32).toInt() } }
                ">>" -> { d -> bits(a(d), b(d)) { x, y -> x shr y.coerceIn(0, 32).toInt() } }
                "+" -> { d -> a(d) + b(d) }
                "-" -> { d -> a(d) - b(d) }
                "*" -> { d -> a(d) * b(d) }
                else -> { d -> a(d) / b(d) }
            }
        }
    }

    private fun unary(depth: Int): Node {
        if (eat("-")) {
            val x = unary(depth + 1)
            return { d -> -x(d) }
        }
        return primary(depth)
    }

    private fun primary(depth: Int): Node {
        if (eat("(")) return expression(depth + 1).also { if (!eat(")")) fail() }
        if (eat("{")) {
            val at = byteIndex(letters())
            if (!eat(":")) fail()
            val bit = s.getOrNull(i)?.digitToIntOrNull()?.takeIf { it < 8 } ?: fail()
            i++
            if (!eat("}")) fail()
            return { d -> ((d[at] shr bit) and 1).toDouble() }
        }
        val c = s.getOrNull(i) ?: fail()
        if (c.isDigit() || c == '.') {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            val n = s.substring(start, i).toDoubleOrNull() ?: fail()
            return { n }
        }
        val name = letters()
        if (eat("(")) {
            val x = expression(depth + 1)
            if (!eat(")")) fail()
            return when (name) {
                "SIGNED" -> { d -> bits(x(d), 0.0) { v, _ -> v.toByte().toLong() } }
                "ABS" -> { d -> kotlin.math.abs(x(d)) }
                else -> fail()
            }
        }
        val at = byteIndex(name)
        return { d -> d[at].toDouble() }
    }

    private fun letters(): String {
        val start = i
        while (i < s.length && s[i] in 'A'..'Z') i++
        return s.substring(start, i).ifEmpty { fail() }
    }

    /** A–Z = 0–25; AA, AB… = 26 en adelante. */
    private fun byteIndex(name: String): Int = when (name.length) {
        1 -> name[0] - 'A'
        2 -> 26 + (name[0] - 'A') * 26 + (name[1] - 'A')
        else -> fail()
    }.also { if (it >= BYTES_MAX) fail() }
}

/** Una operación de bits; NaN si algún lado no es un número (p. ej. entre cero): al pasarlo a entero parecería uno. */
private inline fun bits(a: Double, b: Double, op: (Long, Long) -> Long): Double =
    if (a.isFinite() && b.isFinite()) op(a.toLong(), b.toLong()).toDouble() else Double.NaN

private val LEVELS = listOf(listOf("|"), listOf("&"), listOf("<<", ">>"), listOf("+", "-"), listOf("*", "/"))

/** Hasta dónde llegan las letras (A…BZ). */
private const val BYTES_MAX = 78

/** Las letras de los bytes, para enseñarlos: «A=7B B=01». */
fun ownBytesText(bytes: IntArray): String = bytes.take(12).withIndex().joinToString(" ") { (i, b) ->
    "${'A' + i}=" + "%02X".format(b)
}
