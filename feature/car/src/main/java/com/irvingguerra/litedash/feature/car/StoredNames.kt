package com.irvingguerra.litedash.feature.car

// Nombres que vienen del catálogo publicado (catalogo.json) y de los paquetes de
// autos (auto.json, giro/ y sus capas) van en español porque así están publicados:
// las versiones viejas los leen, traducirlos rompería el catálogo. Lo que la app
// crea por su cuenta en el dispositivo (carpetas, temporales, preferencias) va en
// inglés desde la 1.4.47.

/** Carpetas y archivos dentro de files/ en el dispositivo (y el archivo de preferencias). */
internal object CarFiles {
    const val ROOT = "cars"
    const val THUMBNAILS = ".thumbnails"
    const val PACKAGE_INFO = "auto.json"
    /** SHA-256 del paquete instalado: si el catálogo trae otro, hay imágenes nuevas. */
    const val PACKAGE_HASH = ".package.sha256"
    /** Carpeta del giro: viene así dentro del paquete (formato remoto, no se traduce). */
    const val SPIN = "giro"
    const val DOWNLOAD_PREFIX = ".downloading-"
    const val STAGING_SUFFIX = ".staging"
    const val PARTIAL_SUFFIX = ".partial"
}

/** Campos de catalogo.json y de auto.json. */
internal object CarJson {
    const val CARS = "autos"
    const val NAME = "nombre"
    const val MAKE = "marca"
    const val YEAR = "anio"
    /** Años en que el auto se ve igual (su generación), p. ej. "2016–2018"; sin él, [YEAR]. */
    const val YEARS = "anios"
    const val AUTHOR = "autor"
    const val LICENSE = "licencia"
    const val SOURCE = "fuente"
    const val THUMBNAIL = "miniatura"
    const val EXTRAS = "extras"
    const val LEVEL = "nivel"
    const val GRAY = "gris"
    const val SPIN = "giro"
    const val FLOOR = "piso"
    /** La vista desde arriba en el catálogo (url, bytes y sha256 de su zip). */
    const val TOP_VIEW = "planta"
    /** Dónde pisa cada rueda en el giro (url, bytes y sha256 de su zip). */
    const val WHEELS = "wheels"
    /** Capas del acabado de la pintura (url, bytes y sha256 de su zip). */
    const val FINISH = "acabado"
}

/**
 * Campos del segundo catálogo (catalog2.json, paquetes cerrados): nació en inglés. Una entrada puede venir de
 * cualquiera de los dos catálogos, así que cada campo se busca primero aquí y luego en [CarJson].
 */
internal object CarJson2 {
    const val CARS = "cars"
    /** Autos que ya estaban en el catálogo de siempre y ahora van cerrados (las versiones que no lo saben los ignoran). */
    const val MOVED = "moved"
    /** SHA-256 del zip abierto que va dentro del paquete cerrado: la huella con la que ya lo tiene quien lo bajó antes. */
    const val PLAIN = "plain"
    const val NAME = "name"
    const val MAKE = "make"
    const val YEAR = "year"
    const val YEARS = "years"
    const val AUTHOR = "author"
    const val LICENSE = "license"
    const val THUMBNAIL = "thumbnail"
    const val LEVEL = "level"
    const val TOP_VIEW = "topView"
    const val FINISH = "finish"
}

/** Capas que acompañan a cada imagen del paquete (vista o cuadro del giro). */
internal object CarViews {
    const val PAINT_MASK_SUFFIX = "-pintura"
    const val SHADOW_SUFFIX = "-sombra"
    const val REFLECTION_SUFFIX = "-reflejo"
    /** Cuánto brilla la pintura de fábrica sobre una sin brillo (gris, solo en la pintura). */
    const val SHINE_SUFFIX = "-brillo"
    /** Cuánto brilla la pintura encerada sobre una sin brillo (gris, solo en la pintura). */
    const val MIRROR_SUFFIX = "-espejo"
    /** El auto desde arriba, con el frente hacia arriba, en la caja de [CAR_TOP_ASPECT]. */
    const val TOP_VIEW = "planta"
    /** Dónde pisa cada rueda en cada cuadro del giro ([CarWheels]). */
    const val WHEELS = "wheels"
}
