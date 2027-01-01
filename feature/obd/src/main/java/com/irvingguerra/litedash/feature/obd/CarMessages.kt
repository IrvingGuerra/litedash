package com.irvingguerra.litedash.feature.obd

/**
 * Una respuesta en la que alguna computadora del auto contestó en varias tramas, ya separada por computadora: la corta de
 * la caja ("4300") pegada a la larga del motor hacía desaparecer o inventaba códigos de falla.
 */
internal class CarMessages(
    /** Lo que dijo cada computadora, en hexadecimal; de una trama perdida o sin dueño en adelante se corta. */
    val each: List<String>,
    /** false: dos respuestas largas mezcladas sin decir de quién es cada trama (hace falta preguntar con encabezados). */
    val sure: Boolean,
)

/** Una respuesta a medio juntar. */
private class Parts(val bytes: Int?) {
    val text = StringBuilder()
    var next = 0
    var cut = false
    val full get() = bytes != null && text.length >= bytes * 2

    fun add(data: String) {
        text.append(data)
        next = (next + 1) % 16
    }

    /** Sin el relleno de la última trama. */
    fun message() = if (bytes == null) text.toString() else text.take(bytes * 2).toString()
}

/** null si ninguna respuesta viene en varias tramas ni con encabezados CAN: cada renglón es una respuesta. */
internal fun carMessages(lines: List<String>): CarMessages? = framedMessages(lines) ?: headedMessages(lines)

/** Sin encabezados: "00A" (el largo), "0:4304…", "1:…"; las cortas de otras computadoras, en su propio renglón. */
private fun framedMessages(lines: List<String>): CarMessages? {
    if (lines.none { MULTI_INDEX.containsMatchIn(it) }) return null
    val lengths = ArrayDeque(lines.filter { MULTI_LENGTH.matches(it) }.map { it.toInt(16) })
    val open = mutableListOf<Parts>()
    val short = mutableListOf<String>()
    var sure = true
    for (line in lines) {
        if (MULTI_LENGTH.matches(line)) continue
        if (!MULTI_INDEX.containsMatchIn(line)) {
            if (hexBytes(line) != null) short += line
            continue
        }
        val index = line[0].digitToInt(16)
        val data = line.substring(2)
        val waiting = open.filter { !it.cut && !it.full && it.next == index }
        when {
            waiting.size == 1 -> waiting[0].add(data)
            waiting.isNotEmpty() -> {
                // Puede ser de cualquiera: pegarla a la equivocada inventaría datos.
                waiting.forEach { it.cut = true }
                sure = false
            }
            index == 0 -> open += Parts(lengths.removeFirstOrNull()).also { it.add(data) }
        }
    }
    return CarMessages(open.map { it.message() } + short, sure)
}

/** Con encabezados CAN ("7E8 10 0A 43 04…", "7E8 21…", "7E9 02 43 00"), de 11 o 29 bits: por remitente, el motor primero. */
private fun headedMessages(lines: List<String>): CarMessages? {
    // Una computadora puede contestar dos veces: "espera" (7F 03 78) y luego lo suyo.
    val open = mutableListOf<Pair<String, Parts>>()
    for (line in lines) {
        val size = when {
            line.length % 2 == 1 -> 3
            line.startsWith("18DA") -> 8
            else -> continue
        }
        if (line.length < size + 4 || line.any { it !in HEX }) continue
        val sender = line.substring(0, size)
        val data = line.substring(size + 2)
        val low = line[size + 1].digitToInt(16)
        when (line[size]) {
            '0' -> if (low > 0 && data.length >= low * 2) open += sender to Parts(low).also { it.add(data) }
            // La primera trama viene llena (8 bytes): así un renglón normal sin encabezado no se confunde.
            '1' -> if (line.length == size + 16) {
                open += sender to Parts(low * 256 + data.substring(0, 2).toInt(16)).also { it.add(data.substring(2)) }
            }
            '2' -> open.lastOrNull { it.first == sender }?.second?.let { if (!it.cut && !it.full && it.next == low) it.add(data) else it.cut = true }
        }
    }
    return open.takeIf { it.isNotEmpty() }?.let { all -> CarMessages(all.sortedBy { it.first }.map { it.second.message() }, sure = true) }
}

private const val HEX = "0123456789ABCDEF"

/** El renglón con el largo de una respuesta en varias tramas ("00A") y el número de cada trama ("1:"). */
internal val MULTI_LENGTH = Regex("[0-9A-F]{3}")
internal val MULTI_INDEX = Regex("^[0-9A-F]:")
