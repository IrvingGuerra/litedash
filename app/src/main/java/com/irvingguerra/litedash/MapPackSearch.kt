package com.irvingguerra.litedash

import kotlin.math.abs
import kotlin.math.min

/*
 * El buscador de mapas por estado: encontrar el estado aunque se escriba con su nombre local o con una falta, y saber si
 * lo que alguien pide en «Quiero el mapa de mi país» ya existe (docs internos: MAPAS_PEDIDOS_2026-12-10; reportes 4300DC
 * «Kerala india», 41CCF6 «melaka», 3A5073 «chhattisgarh»).
 */

/**
 * El nombre que trae el id del estado, sin el país: «my-melaka» → «melaka», «in-tamil-nadu» → «tamil nadu». Suele ser el
 * nombre local (sin acentos), que no siempre está entre los nombres de la lista («Malaca»/«Malacca»).
 */
internal fun idName(id: String): String = id.substringAfter('-').replace('-', ' ')

/**
 * Los de [items] que encuentra lo escrito [q] (ya sin acentos ni mayúsculas) en sus llaves ([keysOf]): por pedazo, como
 * siempre, y detrás los que tienen una ciudad que se llama justo así («guadalajara»: la de España y luego Jalisco); si
 * por nombre no sale ninguno, por una de sus ciudades ([citiesOf]; reportes 8AE99A «Villahermosa» y 6693CB
 * «guayaquil», que ya estaban como Tabasco y Guayas); y solo al final con faltas ([typoMatch]), primero el nombre y
 * luego la ciudad. Así «kerala» trae Kerala y no también Karbala.
 */
internal fun <T> packMatches(
    q: String, items: List<T>, citiesOf: (T) -> Collection<String> = { emptyList() }, keysOf: (T) -> Collection<String>,
): List<T> {
    if (q.isEmpty()) return emptyList()
    val named = items.filter { i -> keysOf(i).any { q in it } }
    if (named.isNotEmpty()) return if (q.length < CITY_MIN) named else (named + items.filter { q in citiesOf(it) }).distinct()
    return items.filter { cityMatch(q, citiesOf(it)) }
        .ifEmpty { items.filter { typoMatch(q, keysOf(it)) } }
        .ifEmpty { items.filter { i -> typos(q) > 0 && citiesOf(i).any { close(q, it, typos(q)) } } }
}

/**
 * ¿Lo escrito [q] es el principio de alguna de [cities] o de una de sus palabras («hermosa» no: tiene que empezar la
 * palabra)? Desde [CITY_MIN] letras, para que dos letras no traigan medio mundo.
 */
internal fun cityMatch(q: String, cities: Collection<String>): Boolean =
    q.length >= CITY_MIN && cities.any { c -> c.startsWith(q) || c.split(' ', '-').any { it.startsWith(q) } }

/**
 * ¿Lo escrito [q] está a pocas letras de error de alguna de [keys], completa o una de sus palabras («uttrakhand» →
 * «uttarakhand»)? Desde [FUZZY_MIN] letras: 1 de error hasta 7, 2 desde 8.
 */
internal fun typoMatch(q: String, keys: Collection<String>): Boolean {
    val allowed = typos(q)
    if (allowed == 0) return false
    return keys.any { k -> (k.split(' ', '-') + k).any { w -> close(q, w, allowed) } }
}

/** Cuántas letras de error se perdonan en [q]. */
private fun typos(q: String) = when {
    q.length < FUZZY_MIN -> 0
    q.length < 8 -> 1
    else -> 2
}

/** ¿[a] y [b] difieren en a lo más [max] letras (cambiar, sobrar, faltar o dos juntas al revés)? */
internal fun close(a: String, b: String, max: Int): Boolean {
    if (abs(a.length - b.length) > max) return false
    if (a == b) return true
    // Distancia de Damerau (letras vecinas cambiadas cuentan una), con tres renglones.
    var before = IntArray(b.length + 1)
    var prev = IntArray(b.length + 1) { it }
    var row = IntArray(b.length + 1)
    for (i in 1..a.length) {
        row[0] = i
        var best = row[0]
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var v = min(min(prev[j] + 1, row[j - 1] + 1), prev[j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = min(v, before[j - 2] + 1)
            row[j] = v
            if (v < best) best = v
        }
        // Ya nada de este renglón queda dentro: no va a bajar.
        if (best > max) return false
        val spare = before
        before = prev
        prev = row
        row = spare
    }
    return prev[b.length] <= max
}

/**
 * Los estados que nombra el texto libre [note] de un pedido de mapa («Kerala india», «Country - India, State- Jaipur,
 * Maharashtra»): los que tienen alguna de sus llaves ([ownKeys], solo las del estado, no las del país) como palabras del
 * texto y, solo si ninguno sale así, los que están a pocas letras de error de un pedazo (1 a 3 palabras seguidas). No
 * cuentan las llaves de menos de [KEY_MIN] letras («goa» en «goal») ni las que son palabras comunes ([COMMON_WORDS]:
 * «para» no es Pará en «el mapa para Cuba»), ni los pedazos de [skip] con faltas (nombres de países: «Kenya» no es Konya).
 * A lo más [limit], los de nombre más largo primero (el más específico). [check] se llama por estado,
 * también al armar sus llaves (para cancelar).
 * Con [typos] = false, solo tal cual.
 */
internal fun <T> namedIn(
    note: String, regions: List<T>, ownKeys: (T) -> Set<String>, skip: Set<String> = emptySet(),
    limit: Int = REQUEST_HITS_MAX, typos: Boolean = true, check: () -> Unit = {},
): List<T> {
    val words = words(note)
    if (words.isEmpty()) return emptyList()
    val text = " " + words.joinToString(" ") + " "
    val pieces = (1..3).flatMap { n -> words.windowed(n) { it.joinToString(" ") } }.toSet().filter { it !in skip }
    val keys = regions.map { r -> check(); r to ownKeys(r).map { words(it).joinToString(" ") }.filter { it.length >= KEY_MIN && it !in COMMON_WORDS } }
    // Tal cual primero (el nombre más largo, el más específico); con faltas solo si nada salió tal cual.
    val exact = keys.mapNotNull { (r, ks) -> check(); ks.filter { " $it " in text }.maxByOrNull { it.length }?.let { r to it.length } }
    if (exact.isNotEmpty()) return exact.sortedByDescending { it.second }.take(limit).map { it.first }
    if (!typos) return emptyList()
    return keys.filter { (_, ks) -> check(); ks.any { k -> pieces.any { p -> typos(p) > 0 && close(p, k, typos(p)) } } }
        .take(limit).map { it.first }
}

/** Las palabras de un texto (sin acentos ni mayúsculas ya), en cualquier alfabeto. */
internal fun words(text: String): List<String> = text.split(NON_LETTERS).filter { it.isNotEmpty() }

/**
 * Palabras comunes (español, inglés, portugués) que también son nombre de un estado del catálogo: solas no nombran nada
 * (Pará, South en Camerún e Israel, Central, Capital…), o de una ciudad (Mobile, Nice, Reading, Salé, Split…).
 */
private val COMMON_WORDS = setOf(
    "para", "south", "north", "east", "west", "central", "capital", "norte", "sur", "este", "oeste", "centro", "centre",
    "center", "sul", "leste", "city", "ciudad", "cidade", "state", "estado", "region", "mapa", "maps",
    "mobile", "nice", "reading", "sale", "split", "young", "metro", "honda",
)

/** Letras de un texto libre (cualquier alfabeto); lo demás separa palabras. */
private val NON_LETTERS = Regex("[^\\p{L}\\p{N}]+")

/** Desde cuántas letras se busca un estado por una de sus ciudades. */
private const val CITY_MIN = 3

/** Desde cuántas letras se perdona una falta al buscar. */
private const val FUZZY_MIN = 5

/** Llave más corta que cuenta en un pedido de mapa. */
private const val KEY_MIN = 4

/** Cuántos estados se ofrecen, a lo más, bajo un pedido de mapa. */
internal const val REQUEST_HITS_MAX = 4
