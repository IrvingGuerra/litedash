package com.irvingguerra.litedash.feature.map

import java.util.Locale

/**
 * HERE (opcional y apagado de fábrica): el mapa y las rutas con tráfico de HERE, con la clave de API de quien usa
 * LiteDash (Ajustes → Apps → Navegación → Aspecto del mapa). Sin clave nada de esto corre ni sale un solo pedido a HERE;
 * LiteDash no trae ninguna. La app pone aquí lo guardado al arrancar y al cambiarlo.
 */
object HereMaps {
    /** La clave de API ya revisada ([cleanHereKey]); null = sin HERE. */
    @Volatile var apiKey: String? = null
        private set

    /** Con clave: ¿las rutas salen primero de HERE (con el tráfico de ahora)? */
    @Volatile var routes: Boolean = true
        private set

    /** ¿Las rutas van por HERE? */
    val routing: Boolean get() = routes && apiKey != null

    /** Lo guardado en Ajustes: la clave tal como se escribió ([key]) y si las rutas van por HERE. */
    fun set(key: String?, routes: Boolean) {
        apiKey = cleanHereKey(key)
        this.routes = routes
    }

    /** A dónde llevan los créditos del mapa de HERE. */
    const val TERMS_URL = "https://legal.here.com/terms"
}

/** De dónde sale el dibujo del mapa: el minimalista de LiteDash (de fábrica) o las teselas de HERE, de calles o de satélite. */
enum class MapSource(val stored: String) { LITEDASH("litedash"), HERE("here"), HERE_SATELLITE("here_sat") }

/**
 * La clave de API de HERE como va en los pedidos: sin espacios ni saltos (al pegarla suelen venir) y solo si tiene la
 * forma de una (letras, números, guion y guion bajo; de 40 a 128: las de HERE miden 43); null si no. El mínimo es alto a
 * propósito: quien la escribe a mano no dispara pedidos con cada letra.
 */
fun cleanHereKey(text: String?): String? =
    text?.filterNot { it.isWhitespace() }?.takeIf { key -> key.length in 40..128 && key.all { it.isHereKeyChar() } }

private fun Char.isHereKeyChar() = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9' || this == '-' || this == '_'

/** Lo más cerca que se piden teselas a HERE; del 19 en adelante se amplía el pedazo que toca de la del 18. */
internal const val HERE_DATA_ZOOM = 18

/** El zoom de la cámara al manejar con el mapa de HERE (el minimalista se acerca más: sus calles no traen letreros dibujados). */
internal const val HERE_DRIVE_ZOOM = 18

/** Idiomas (ISO 639-1) que acepta `lang` en las teselas de HERE; con otro no se manda y los letreros salen en el idioma del lugar. */
private val HERE_TILE_LANGUAGES = setOf(
    "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "cy", "da", "de", "el", "en", "es", "et", "eu", "fi", "fo", "fr", "ga",
    "gl", "gn", "gu", "he", "hi", "hr", "hu", "hy", "id", "is", "it", "ja", "ka", "kk", "km", "kn", "ko", "ky", "lt", "lv", "mk",
    "ml", "mr", "ms", "mt", "my", "nl",
)

/** La tesela que se pide a HERE para dibujar [key]: la misma hasta [HERE_DATA_ZOOM]; más cerca, la del 18 que la contiene. */
internal fun hereOrigin(key: Long): Long {
    val z = keyZ(key)
    if (z <= HERE_DATA_ZOOM) return withoutDrop(key)
    val shift = z - HERE_DATA_ZOOM
    return tileKey(HERE_DATA_ZOOM, keyX(key) shr shift, keyY(key) shr shift)
}

/**
 * La tesela de nombres (HERE Vector Tile API v2) que hay que bajar para escribir sobre [key]: ella misma hasta el zoom
 * [HERE_LABEL_ZOOM] (el más cercano que da HERE: ahí vienen todos los sitios y números de casa); más cerca, su ancestro en él.
 */
internal fun hereLabelOrigin(key: Long): Long {
    val z = keyZ(key)
    if (z <= HERE_LABEL_ZOOM) return withoutDrop(key)
    val shift = z - HERE_LABEL_ZOOM
    return tileKey(HERE_LABEL_ZOOM, keyX(key) shr shift, keyY(key) shr shift)
}

/** La dirección de la tesela de nombres [origin] en HERE Vector Tile API v2 (formato OMV). */
internal fun hereLabelUrl(origin: Long, apiKey: String): String =
    "https://vector.hereapi.com/v2/vectortiles/base/mc/${keyZ(origin)}/${keyX(origin)}/${keyY(origin)}/omv?apikey=$apiKey"

/** El zoom más cercano de HERE Vector Tile API v2 (acepta del 1 al 17). */
internal const val HERE_LABEL_ZOOM = 17

/** El estilo de HERE Raster Tile API v3: calles de día o de noche, o la foto de satélite sola (no tiene de noche). */
internal fun hereStyle(night: Boolean, satellite: Boolean): String = when {
    satellite -> "satellite.day"
    night -> "explore.night"
    else -> "explore.day"
}

/**
 * La dirección de la tesela [origin] en HERE Raster Tile API v3. [large] = de 512 px con letreros al doble (pantallas
 * densas); si no, de 256 px. Satélite va en JPEG (HERE lo manda así aunque se pida PNG); calles, en PNG de 8 bits (pesa menos).
 */
internal fun hereTileUrl(origin: Long, apiKey: String, night: Boolean, satellite: Boolean, large: Boolean, language: String?): String = buildString {
    // Sin letreros: las teselas son imágenes y el mapa gira con tu rumbo, así que los nombres pintados en ellas salían
    // de cabeza. Calles: el recurso `background` (líneas y áreas, sin nombres). Satélite: `base` con el estilo de la foto
    // sola, que tampoco trae nombres.
    append("https://maps.hereapi.com/v3/").append(if (satellite) "base" else "background").append("/mc/")
    append(keyZ(origin)).append('/').append(keyX(origin)).append('/').append(keyY(origin))
    append(if (satellite) "/jpeg" else "/png8")
    append("?style=").append(hereStyle(night, satellite))
    append(if (large) "&size=512&ppi=200" else "&size=256&ppi=100")
    language?.lowercase(Locale.ROOT)?.takeIf { it in HERE_TILE_LANGUAGES }?.let { append("&lang=").append(it) }
    append("&apiKey=").append(apiKey)
}

/** Los créditos que pide HERE en sus mapas. */
internal fun hereAttribution(year: Int) = "© $year HERE"
