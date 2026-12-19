package com.irvingguerra.litedash.feature.map

/** Qué es un nombre suelto del mapa: un lugar (colonia, ciudad), un negocio o sitio de interés, o el número de una casa. */
enum class PointKind { PLACE, POI, HOUSE }

/**
 * Un nombre que va en un punto del mapa (no a lo largo de una calle): dónde, en unidades de su tesela, qué dice, qué es
 * y desde qué zoom conviene mostrarlo ([rank]: menos = más importante).
 */
class MapPoint(val x: Float, val y: Float, val text: String, val kind: PointKind, val rank: Float)

/** Los nombres sueltos de una tesela y el lado de la tesela en sus unidades. */
class TilePoints(val extent: Int, val points: List<MapPoint>)

/** Lo que LiteDash escribe encima del mapa de HERE en una tesela: los nombres de sus calles y sus nombres sueltos. */
class HereLabelTile(val names: TileNames, val points: TilePoints)

/**
 * Los nombres de una tesela de HERE Vector Tile API v2 ([data], formato OMV: protobuf de Mapbox Vector Tile, ya sin gzip):
 * las calles con nombre (capa `roads`), los negocios y sitios (`pois`), los números de las casas y los edificios con
 * nombre (`buildings`: los puntos de tipo `address` traen `addr_housenumber`) y los lugares (`places`). Lo demás de la
 * tesela (las formas de las calles, el agua, los edificios) no se lee: el dibujo viene en las imágenes de HERE, sin
 * letreros, y aquí solo se saca lo que va escrito, para escribirlo derecho aunque el mapa gire.
 * null si [data] no es una tesela; sin nombres, vacía.
 */
fun parseHereLabels(data: ByteArray): HereLabelTile? {
    val layers = tileLayers(data, HERE_LABEL_LAYERS) ?: return null
    val roads = ArrayList<RoadName>()
    val points = ArrayList<MapPoint>()
    var extent = 4096
    var houses = 0
    var pois = 0
    for (layer in layers) {
        extent = layer.extent
        val nameKey = layer.keys.indexOf("name")
        val kindKey = layer.keys.indexOf("kind")
        val detailKey = layer.keys.indexOf("kind_detail")
        val zoomKey = layer.keys.indexOf("min_zoom")
        val houseKey = layer.keys.indexOf("addr_housenumber")
        for (f in layer.features) {
            try {
                when (layer.name) {
                    "roads" -> {
                        if (f.type != LINE) continue
                        val name = f.value(layer, nameKey)?.takeIf { it.isNotBlank() } ?: continue
                        val tier = hereRoadTier(f.value(layer, kindKey), f.value(layer, detailKey)) ?: continue
                        roads += RoadName(name, tier, f.shape())
                    }
                    "pois", "places", "buildings" -> {
                        if (f.type != POINT) continue
                        val kind = f.value(layer, kindKey)
                        val number = if (layer.name == "buildings") f.value(layer, houseKey)?.takeIf { it.isNotBlank() } else null
                        val text: String
                        val what: PointKind
                        if (number != null && (kind == null || kind == "address")) {
                            if (houses++ >= MAX_HOUSES) continue
                            text = number
                            what = PointKind.HOUSE
                        } else {
                            // Los cruces con nombre y los semáforos también vienen entre los sitios: no son letreros.
                            if (kind != null && HERE_NOT_SIGNS.any { kind.contains(it) }) continue
                            text = f.value(layer, nameKey)?.takeIf { it.isNotBlank() } ?: continue
                            what = if (layer.name == "places") PointKind.PLACE else PointKind.POI
                            if (what == PointKind.POI && pois++ >= MAX_POIS) continue
                        }
                        val p = f.shape().points
                        if (p.size < 2) continue
                        // Solo lo que cae en la tesela: lo del margen viene también en la vecina y saldría dos veces.
                        if (p[0] < 0f || p[1] < 0f || p[0] >= layer.extent || p[1] >= layer.extent) continue
                        val rank = f.value(layer, zoomKey)?.toFloatOrNull() ?: DEFAULT_RANK[what.ordinal]
                        points += MapPoint(p[0], p[1], text.take(MAX_TEXT), what, rank)
                    }
                }
            } catch (_: RuntimeException) {
                // Un elemento dañado no tira los demás.
            }
        }
    }
    return HereLabelTile(TileNames(extent, roads), TilePoints(extent, points))
}

/**
 * El tipo de calle de LiteDash para una de HERE (`kind` y `kind_detail` del esquema de sus teselas); null = no lleva
 * nombre (senderos, vías, transbordadores…).
 */
internal fun hereRoadTier(kind: String?, detail: String?): RoadTier? = when (kind) {
    "highway" -> RoadTier.MOTORWAY
    "major_road" -> if (detail != null && (detail.startsWith("trunk") || detail.startsWith("primary"))) RoadTier.PRIMARY else RoadTier.SECONDARY
    "minor_road" -> if (detail == "service") RoadTier.SERVICE else RoadTier.MINOR
    else -> null
}

internal const val POINT = 1

private val HERE_LABEL_LAYERS = setOf("roads", "pois", "places", "buildings")

/** Tipos de «sitio» de HERE que no son letreros de un lugar. */
private val HERE_NOT_SIGNS = listOf("traffic", "intersection", "junction", "exit")

/** Desde qué zoom se muestra lo que no lo dice: un lugar, un sitio, un número de casa. */
private val DEFAULT_RANK = floatArrayOf(12f, 17f, 18f)

/** A lo más tantos números de casa y sitios por tesela, y tantas letras por nombre. */
private const val MAX_HOUSES = 500
private const val MAX_POIS = 300
private const val MAX_TEXT = 40
