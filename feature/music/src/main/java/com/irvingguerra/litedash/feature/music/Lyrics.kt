package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * La letra de una canción con la hora de cada renglón, leída de un archivo `.lrc` que el usuario puso junto a la canción.
 * Nada se baja ni se manda a nadie. [times] va en orden y en milisegundos.
 */
@Immutable
class Lyrics(val times: LongArray, val lines: List<String>) {
    /** El renglón que se canta a los [ms]; -1 = todavía no empieza. */
    fun indexAt(ms: Long): Int {
        var low = 0
        var high = times.size - 1
        var at = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (times[mid] <= ms) { at = mid; low = mid + 1 } else high = mid - 1
        }
        return at
    }
}

/** Un `.lrc` no pesa más que esto; lo que pase no es una letra. */
const val LRC_MAX_BYTES = 256 * 1024
private const val LRC_MAX_LINES = 2000
private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val OFFSET = Regex("""\[offset:\s*([+-]?\d{1,7})\s*]""", RegexOption.IGNORE_CASE)
private val WORD_STAMP = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

/**
 * El texto de un `.lrc` en UTF-8 (con o sin marca), UTF-16 con marca o, si no es ninguno (los archivos viejos), en la
 * codificación de [locale], el idioma de la app ([oldCharset]), y si no, Latin-1.
 */
fun lrcText(bytes: ByteArray, locale: Locale): String {
    fun b(i: Int) = bytes[i].toInt() and 0xFF
    if (bytes.size >= 2 && (b(0) == 0xFF && b(1) == 0xFE || b(0) == 0xFE && b(1) == 0xFF)) return String(bytes, Charsets.UTF_16)
    return decoded(bytes, Charsets.UTF_8)?.removePrefix("\uFEFF")
        ?: oldCharset(locale)?.let { decoded(bytes, it) }
        ?: String(bytes, Charsets.ISO_8859_1)
}

/** [bytes] en [charset]; null si algo no es de esa codificación. */
private fun decoded(bytes: ByteArray, charset: Charset): String? = runCatching {
    charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
}.getOrNull()

/** Con qué se escribían los archivos viejos en [locale]; null = Latin-1, o esta pantalla no trae esa codificación. */
internal fun oldCharset(locale: Locale): Charset? {
    val name = when (locale.language) {
        "zh" -> if (locale.script == "Hant" || locale.script != "Hans" && locale.country in setOf("TW", "HK", "MO")) "Big5" else "GBK"
        "ja" -> "Shift_JIS"
        "ko" -> "EUC-KR"
        "ru", "uk", "bg" -> "windows-1251"
        "el" -> "windows-1253"
        "tr" -> "windows-1254"
        // Java le dice "iw" al hebreo en versiones viejas.
        "he", "iw" -> "windows-1255"
        "ar" -> "windows-1256"
        "th" -> "windows-874"
        else -> return null
    }
    return runCatching { if (Charset.isSupported(name)) Charset.forName(name) else null }.getOrNull()
}

/**
 * La letra de [text]: renglones `[mm:ss.xx]texto` (uno puede llevar varias horas), `[offset:±ms]` y, sin contar, las
 * etiquetas (`[ar:…]`) y las horas por palabra. null = no trae ningún renglón con hora.
 */
fun parseLrc(text: String): Lyrics? {
    // Positivo = la letra sale antes.
    val offset = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val out = ArrayList<Pair<Long, String>>()
    for (raw in text.lineSequence()) {
        if (out.size >= LRC_MAX_LINES) break
        val row = raw.trim()
        var i = 0
        val stamps = ArrayList<Long>()
        while (true) {
            val m = STAMP.matchAt(row, i) ?: break
            val (min, sec, frac) = m.destructured
            // «.5» son 500 ms, «.50» también y «.500» también.
            val ms = if (frac.isEmpty()) 0 else frac.padEnd(3, '0').toLong()
            // Las que pasen del tope se leen (para saltarlas) y no cuentan.
            if (out.size + stamps.size < LRC_MAX_LINES) stamps += min.toLong() * 60_000 + sec.toLong() * 1000 + ms
            i = m.range.last + 1
            while (i < row.length && row[i].isWhitespace()) i++
        }
        if (stamps.isEmpty()) continue
        val line = row.substring(i).replace(WORD_STAMP, "").trim()
        for (t in stamps) out += (t - offset).coerceAtLeast(0) to line
    }
    if (out.isEmpty()) return null
    out.sortBy { it.first }
    return Lyrics(LongArray(out.size) { out[it].first }, out.map { it.second })
}

/** Qué renglones se enseñan alrededor del que va ([at], -1 = aún no empieza): [around] antes y [around] después. */
internal fun lyricsWindow(count: Int, at: Int, around: Int): IntRange {
    val first = (at - around).coerceAtLeast(0)
    return first..(at.coerceAtLeast(0) + around).coerceAtMost(count - 1)
}

/** Renglones que se enseñan antes y después del que se canta, si caben. */
private const val LYRICS_AROUND = 2

/**
 * Cuántos renglones caben alrededor del que va ([at], como en [lyricsWindow]) en [room] de alto, con [gap] entre ellos y
 * [height] = lo que mide cada uno. De [LYRICS_AROUND] a 0: el que se canta siempre tiene lugar.
 */
internal fun lyricsAround(count: Int, at: Int, room: Int, gap: Int, height: (Int) -> Int): Int =
    (LYRICS_AROUND downTo 1).firstOrNull { around ->
        val rows = lyricsWindow(count, at, around)
        rows.sumOf(height) + gap * (rows.count() - 1) <= room
    } ?: 0

/**
 * La letra en el lugar de la carátula: el renglón que va, resaltado, entre los de antes y los que siguen (en una carátula
 * chica, los que quepan). Sin animación.
 */
@Composable
internal fun LyricsPanel(lyrics: Lyrics, song: Song, modifier: Modifier, radius: Dp) {
    val c = LocalColors.current
    val position by rememberPosition(song)
    val at = lyrics.indexAt(position)
    val count = lyrics.lines.size
    val window = lyricsWindow(count, at, LYRICS_AROUND)
    Layout({
        for (i in window) {
            val now = i == at
            val style = if (now) Typography.title.copy(fontSize = 26.sp, lineHeight = 32.sp, textAlign = TextAlign.Center)
            else Typography.subtitle.copy(fontSize = 18.sp, textAlign = TextAlign.Center)
            // Un renglón vacío es una pausa de la canción.
            Label(lyrics.lines[i].ifEmpty { "♪" }, style, if (now) c.accent else c.textMuted, maxLines = 2)
        }
    }, modifier.clip(RoundedCornerShape(radius)).background(c.surfaceHigh).padding(horizontal = 20.dp, vertical = 12.dp)) { rows, constraints ->
        val gap = 10.dp.roundToPx()
        val room = constraints.maxHeight
        val measured = rows.map { it.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = room)) }
        val shown = lyricsWindow(count, at, lyricsAround(count, at, room, gap) { measured[it - window.first].height })
            .map { measured[it - window.first] }
        val total = shown.sumOf { it.height } + gap * (shown.size - 1)
        val width = constraints.constrainWidth(shown.maxOf { it.width })
        val height = constraints.constrainHeight(total)
        layout(width, height) {
            var y = Alignment.CenterVertically.align(total, height)
            for (row in shown) {
                row.place(Alignment.CenterHorizontally.align(row.width, width, layoutDirection), y)
                y += row.height + gap
            }
        }
    }
}
