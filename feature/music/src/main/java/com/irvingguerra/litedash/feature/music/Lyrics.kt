package com.irvingguerra.litedash.feature.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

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

/** El texto de un `.lrc` en UTF-8 (con o sin marca), UTF-16 con marca o, si no es ninguno, Latin-1 (los archivos viejos). */
fun lrcText(bytes: ByteArray): String {
    fun b(i: Int) = bytes[i].toInt() and 0xFF
    if (bytes.size >= 2 && (b(0) == 0xFF && b(1) == 0xFE || b(0) == 0xFE && b(1) == 0xFF)) return String(bytes, Charsets.UTF_16)
    return runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    }.getOrElse { String(bytes, Charsets.ISO_8859_1) }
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

/** La letra en el lugar de la carátula: el renglón que va, resaltado, entre los de antes y los que siguen. Sin animación. */
@Composable
internal fun LyricsPanel(lyrics: Lyrics, song: Song, modifier: Modifier, radius: Dp) {
    val c = LocalColors.current
    val position by rememberPosition(song)
    val at = lyrics.indexAt(position)
    Column(
        modifier.clip(RoundedCornerShape(radius)).background(c.surfaceHigh).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (i in lyricsWindow(lyrics.lines.size, at, 2)) {
            val now = i == at
            val style = if (now) Typography.title.copy(fontSize = 26.sp, lineHeight = 32.sp, textAlign = TextAlign.Center)
            else Typography.subtitle.copy(fontSize = 18.sp, textAlign = TextAlign.Center)
            // Un renglón vacío es una pausa de la canción.
            Label(lyrics.lines[i].ifEmpty { "♪" }, style, if (now) c.accent else c.textMuted, maxLines = 2)
        }
    }
}
