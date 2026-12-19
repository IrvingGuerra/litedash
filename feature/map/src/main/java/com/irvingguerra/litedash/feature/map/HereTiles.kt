package com.irvingguerra.litedash.feature.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.Calendar

/**
 * El mapa de HERE (Raster Tile API v3): teselas ya dibujadas, con sus calles, letreros y lugares, en el estilo de día o de
 * noche, o de satélite. Solo con internet: de HERE no se bajan zonas para usarlas sin conexión. Lo ya visto sale de la caché
 * mientras siga vigente según lo que diga HERE en cada respuesta, y tus mapas bajados no se usan con este mapa.
 */
class HereTiles(
    private val apiKey: String,
    private val night: Boolean,
    private val satellite: Boolean,
    private val sizePx: Int,
    private val language: String? = null,
) : TileSource {
    override val folder = when {
        satellite -> "map_here_sat_plain"
        night -> "map_here_night_plain"
        else -> "map_here_day_plain"
    }
    override val attribution = hereAttribution(Calendar.getInstance().get(Calendar.YEAR).coerceAtLeast(MIN_YEAR))
    override val attributionUrl = HereMaps.TERMS_URL
    // Las imágenes ya vienen comprimidas.
    override val gzip = false
    override val maxZoom = HERE_DRIVE_ZOOM

    /** Las imágenes se piden sin letreros (girarían con el mapa): los nombres salen aparte y LiteDash los escribe derechos. */
    override val labels: TileSource = HereLabelTiles(apiKey)

    // Imágenes ya hechas: la misma de cerca que de lejos; el servidor de HERE aguanta varias descargas a la vez, y una
    // vencida se muestra mientras se pone al día.
    override val plain = true
    override val downloads = HERE_DOWNLOADS
    override val staleFirst = true

    // Los nombres, del color que se lee sobre cada estilo, con su halo.
    override val label = if (satellite || night) LABEL_ON_DARK else LABEL_ON_LIGHT
    override val halo = if (satellite) HALO_ON_PHOTO else if (night) HALO_ON_DARK else HALO_ON_LIGHT

    /** De 512 px cuando la tesela mide en pantalla bastante más que 256. */
    private val large = sizePx > LARGE_FROM_PX

    override fun origin(key: Long): Long = hereOrigin(key)

    override fun url(origin: Long): String = hereTileUrl(origin, apiKey, night, satellite, large, language)

    override fun decode(data: ByteArray, key: Long, origin: Long, roads: RoadGraph?): ImageBitmap? {
        if (data.isEmpty()) return null
        // Sin transparencia: la mitad de memoria por tesela, como las del minimalista.
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val whole = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        val sub = 1 shl (keyZ(key) - keyZ(origin)).coerceAtLeast(0)
        val side = whole.width / sub
        if (side <= 0) return null
        // Del 19 en adelante, el pedazo que toca de la del 18.
        val piece = if (sub == 1) whole else Bitmap.createBitmap(whole, pieceX(key, origin) * side, pieceY(key, origin) * side, side, side)
        // A la medida de la pantalla (ni más memoria de la que se ve, ni pedazos diminutos).
        val fitted = if (piece.width == sizePx) piece else Bitmap.createScaledBitmap(piece, sizePx, sizePx, true)
        if (fitted !== piece && piece !== whole) piece.recycle()
        if (fitted !== whole) whole.recycle()
        return fitted.asImageBitmap()
    }

    private companion object {
        const val LABEL_ON_DARK = 0xFFE6E9EE.toInt()
        const val LABEL_ON_LIGHT = 0xFF2E3238.toInt()
        const val HALO_ON_DARK = 0xFF15181C.toInt()
        const val HALO_ON_LIGHT = 0xFFFFFFFF.toInt()
        const val HALO_ON_PHOTO = 0xFF101010.toInt()
        const val LARGE_FROM_PX = 320
        /** Con el reloj de la pantalla mal (sin pila: 1970, 2015…) los créditos no dicen un año anterior a esta versión. */
        const val MIN_YEAR = 2026
    }
}

/**
 * Los nombres del mapa de HERE (Vector Tile API v2): las calles, los sitios y negocios, los números de las casas y los
 * lugares, como datos y no como parte de la imagen, para escribirlos derechos aunque el mapa gire. No dibuja nada: de
 * cada tesela solo se guarda lo que va escrito ([names], [points]) y lo que entrega como «imagen» es un punto en blanco
 * (así el almacén la baja, la guarda en disco y avisa cuando llega, igual que con las demás).
 */
class HereLabelTiles(private val apiKey: String) : TileSource {
    override val folder = "map_here_names"
    override val attribution = hereAttribution(Calendar.getInstance().get(Calendar.YEAR))
    override val attributionUrl = HereMaps.TERMS_URL
    override val gzip = true
    override val maxZoom = HERE_DRIVE_ZOOM
    override val downloads = HERE_LABEL_DOWNLOADS
    override val staleFirst = true

    private val tiles = LruCache<Long, HereLabelTile>(TILES_KEPT)
    private val blank: ImageBitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565).asImageBitmap() }

    override fun origin(key: Long): Long = hereLabelOrigin(key)

    // HERE da nombres del zoom 1 en adelante.
    override fun url(origin: Long): String? = if (keyZ(origin) < 1) null else hereLabelUrl(origin, apiKey)

    override fun decode(data: ByteArray, key: Long, origin: Long, roads: RoadGraph?): ImageBitmap? {
        if (data.isEmpty()) return null
        if (tiles.get(origin) == null) tiles.put(origin, parseHereLabels(unzip(data)) ?: return null)
        return blank
    }

    override fun draw(key: Long, origin: Long): ImageBitmap? = if (tiles.get(origin) != null) blank else null

    override fun kept(origin: Long): Boolean = tiles.get(origin) != null

    override fun trim() = tiles.evictAll()

    override fun forget(affected: (Long) -> Boolean) {
        for (origin in tiles.snapshot().keys) if (affected(origin)) tiles.remove(origin)
    }

    override fun names(origin: Long): TileNames? = tiles.get(origin)?.names

    override fun points(origin: Long): TilePoints? = tiles.get(origin)?.points

    private companion object {
        /** Más que las teselas de nombres que caben a la vista de cerca. */
        const val TILES_KEPT = 160
    }
}

/** Descargas a la vez de las imágenes y de los nombres de HERE (su límite es de decenas por segundo). */
private const val HERE_DOWNLOADS = 6
private const val HERE_LABEL_DOWNLOADS = 3
