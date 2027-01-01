package com.irvingguerra.litedash.feature.obd

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Lo más grande que se lee de una lista de Torque. */
const val TORQUE_BYTES_MAX = 256 * 1024
const val TORQUE_ROWS_MAX = 2000

/** Lo que salió de leer una lista de sensores de Torque (CSV). */
sealed class TorqueList {
    /** [usable] = los que LiteDash puede preguntar (con nombres distintos); [skipped] = cuántos no. */
    class Ready(val usable: List<OwnPid>, val skipped: Int) : TorqueList()

    /** No trae el encabezado de Torque. */
    object NotAList : TorqueList()

    /** Pasa de [TORQUE_BYTES_MAX] o [TORQUE_ROWS_MAX]. */
    object TooBig : TorqueList()
}

/** Los que contesta el motor con la dirección general, la única que usa LiteDash para los datos propios. */
private val ENGINE_HEADERS = setOf("", "7DF", "7E0")

/** Lee una lista de Torque: la primera línea con algo es el encabezado, con las columnas en cualquier orden. */
fun parseTorqueList(bytes: ByteArray): TorqueList {
    if (bytes.size > TORQUE_BYTES_MAX) return TorqueList.TooBig
    val lines = text(bytes).removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
    val columns = csvFields(lines.firstOrNull() ?: return TorqueList.NotAList).map { c -> c.lowercase().filter { it.isLetterOrDigit() } }
    val name = columns.indexOf("name")
    val shortName = columns.indexOf("shortname")
    val command = columns.indexOf("modeandpid")
    val equation = columns.indexOf("equation")
    val unit = columns.indexOf("units")
    val header = columns.indexOf("header")
    if (command < 0 || equation < 0 || name < 0 && shortName < 0) return TorqueList.NotAList
    if (lines.size - 1 > TORQUE_ROWS_MAX) return TorqueList.TooBig
    val usable = mutableListOf<OwnPid>()
    val seen = HashSet<OwnPid>()
    val names = HashSet<String>()
    var skipped = 0
    for (line in lines.drop(1)) {
        val f = csvFields(line)
        fun at(column: Int) = clean(f.getOrNull(column).orEmpty())
        val p = OwnPid(
            at(name).ifEmpty { at(shortName) }.take(OWN_NAME_MAX).trim(),
            at(command).uppercase().removePrefix("0X"),
            at(equation),
            at(unit).take(OWN_UNIT_MAX).trim(),
        )
        when {
            // Un renglón cortado antes de su dirección no dice a qué módulo va: no se adivina.
            header >= f.size || at(header).uppercase() !in ENGINE_HEADERS || ownProblem(p) != null -> skipped++
            !seen.add(p) -> Unit
            else -> p.copy(name = freeOwnName(p.name, names)).let {
                usable += it
                names += it.name
            }
        }
    }
    return TorqueList.Ready(usable, skipped)
}

/** UTF-8 o, si no lo es (listas guardadas en Windows), Latin-1: así «°C» se lee bien en las dos. */
private fun text(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    String(bytes, Charsets.ISO_8859_1)
}

/** Sin caracteres de control (los hay que separan lo guardado) ni espacios a los lados. */
private fun clean(s: String) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()

/** Los campos de un renglón; entre comillas puede haber comas y comillas dobles (`""`). Unas sin cerrar acaban con el renglón. */
private fun csvFields(line: String): List<String> {
    val fields = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i++]
        when {
            c == '"' && quoted && line.getOrNull(i) == '"' -> {
                field.append('"')
                i++
            }
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> {
                fields += field.toString()
                field.clear()
            }
            else -> field.append(c)
        }
    }
    return fields + field.toString()
}
