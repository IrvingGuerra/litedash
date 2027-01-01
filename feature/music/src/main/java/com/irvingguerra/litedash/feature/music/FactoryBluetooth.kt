package com.irvingguerra.litedash.feature.music

import android.media.MediaMetadata
import android.media.session.PlaybackState

/**
 * Un perfil de Bluetooth de fábrica: lo que LiteDash sabe de una familia de apps de Bluetooth (chip propio, no el de
 * Android), gemelo de [FactoryRadioKind]. El motor le pregunta lo mismo a todos: quién es ([apps]), cómo se hace sonar
 * ([recipes]), qué suena ([readBroadcast]) y su renglón del reporte. Sin perfil de marca, [GenericBluetooth] (el
 * Bluetooth de Android): hace lo de siempre.
 *
 * [all] aplanado da EXACTAMENTE la lista de apps de antes de los perfiles, en el mismo orden (lo fija
 * `FactoryBluetoothTest`).
 */
internal abstract class FactoryBluetoothKind(
    val id: String,
    val family: HeadUnit,
    vararg apps: BrandBluetooth,
    /** Recetas propias, entre «sin hacer nada» y abrir la app de fábrica (que van en todas). */
    own: List<String> = emptyList(),
) {
    /** Sus apps, en el orden de prioridad de siempre. */
    val apps: List<BrandBluetooth> = apps.toList()

    /**
     * Sus recetas para que suene, de la primera a la última (la calibración las prueba en orden). Primero lo de la marca
     * (inocuo si no hace falta y es lo que se hacía antes de calibrar: así «sin hacer nada» no queda guardado por
     * casualidad cuando otra app ya había pedido la fuente), luego no hacer nada y al final abrir su app.
     */
    val recipes: List<String> = own + Recipes.PLAIN + Recipes.OPEN_FACTORY

    /**
     * Cuando el celular empieza a sonar por su Bluetooth, eso cuenta como el ▶ y se pide el sonido con la receta ya
     * guardada ([phoneStartAsks]). Solo los perfiles con un reporte que lo pidió (regla 3: no se generaliza).
     */
    open val asksSoundWhenPhoneStarts: Boolean = false

    /** Los avisos de qué suena que lee con sus propias claves ([readBroadcast]); van en [BroadcastMeta.ACTIONS]. */
    open val broadcasts: List<String> = emptyList()

    /**
     * Lee uno de sus [broadcasts]; null = no trae nada suyo y [BroadcastMeta.parse] lo lee como el aviso de cualquier app.
     * Lo que devuelve sin canción ni estado se descarta igual que siempre.
     */
    open fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? = null

    /**
     * Su renglón del reporte, puro (solo lectura, no decide nada). [chosen] = el perfil que usa el motor
     * ([forFamily] de la familia de la pantalla); [present] = sus apps que trae la pantalla (paquete → es del sistema);
     * [usable] = las recetas que se pueden ahora; [applied] = la receta aplicada ahora (solo en el que está en uso).
     * Formato fijo en `FactoryBluetoothTest`.
     */
    fun reportLine(chosen: Boolean, present: Map<String, Boolean>, usable: Set<String>, applied: String?): String = buildString {
        append("Perfil Bluetooth ").append(id)
        if (chosen) append(" (en uso)")
        append(": familia=").append(family.id)
        val mine = apps.filter { it.pkg in present }.joinToString(",") { app ->
            app.pkg + (if (present[app.pkg] == false) " (instalada)" else "") + (if (!app.music) " (servicio)" else "")
        }
        append(" apps=").append(mine.ifEmpty { "ninguna" })
        append(" lee avisos=").append(if (broadcasts.isEmpty()) "no" else "sí (${broadcasts.size})")
        append(" recetas=").append(recipes.joinToString(",") { if (it in usable) it else "$it(no)" })
        if (asksSoundWhenPhoneStarts) append(" pide sonido al sonar el celular")
        if (chosen) append(" aplicada=").append(applied ?: "-")
    }

    companion object {
        /**
         * Los perfiles de marca en el orden de prioridad de siempre (antes una sola lista `BRAND_BLUETOOTH`; las nuevas,
         * NWD, Jancar y Reglink, al final según las estadísticas de 315 pantallas, 2026-11-13). Perezosa: si se armara al
         * iniciarse esta clase, el perfil que se tocara primero quedaría como null en la lista (ProfileInitOrderTest).
         */
        val all: List<FactoryBluetoothKind> by lazy {
            listOf(
                FytBluetooth, TopWayBluetooth, MicrontekBluetooth, ClinkwayBluetooth, GoodocomBluetooth,
                AutochipsBluetooth, YfTechBluetooth, NwdBluetooth, JancarBluetooth, ReglinkBluetooth, QfBluetooth,
            )
        }

        /** El perfil de la familia de la pantalla ([HeadUnit.of]); sin uno de marca, el genérico. */
        fun forFamily(family: HeadUnit): FactoryBluetoothKind =
            all.firstOrNull { it.family == family && it.family != HeadUnit.GENERIC } ?: GenericBluetooth

        /** Los perfiles que leen avisos con claves propias: los de marca y el AVRCP de Android. */
        val withBroadcasts: List<FactoryBluetoothKind> get() = all + AndroidAvrcpBluetooth

        /** Quién lee cada aviso con claves propias ([broadcasts]). */
        val readers: Map<String, FactoryBluetoothKind> by lazy { withBroadcasts.flatMap { k -> k.broadcasts.map { it to k } }.toMap() }

        /**
         * Los renglones del reporte: primero el perfil en uso ([chosen]) y luego cada perfil de marca con alguna app en
         * la pantalla ([present], paquete → es del sistema), aunque no sea el elegido (p. ej. Goodocom junto a otro).
         */
        fun reportLines(chosen: FactoryBluetoothKind, present: Map<String, Boolean>, usable: Set<String>, applied: String?): List<String> =
            (listOf(chosen) + all.filter { k -> k !== chosen && k.apps.any { it.pkg in present } })
                .map { it.reportLine(it === chosen, present, usable, applied) }

        /** El perfil al que pertenece la app [pkg]; null si no es de marca. */
        fun ofPackage(pkg: String): FactoryBluetoothKind? = all.firstOrNull { k -> k.apps.any { it.pkg == pkg } }
    }
}

/** Una app de Bluetooth de marca: [music] = la que toca la música del celular (las demás son servicios). */
internal class BrandBluetooth(val pkg: String, val family: HeadUnit, val music: Boolean = true)

/** Todas las apps de marca en orden de prioridad, aplanando los perfiles (lo que leen [HeadUnit.detect] y las listas). */
internal val BRAND_BLUETOOTH: List<BrandBluetooth> = FactoryBluetoothKind.all.flatMap { it.apps }

/** Sin perfil de marca: el Bluetooth de Android, sin chip propio (la mayoría); sin recetas propias. */
internal object GenericBluetooth : FactoryBluetoothKind("generic", HeadUnit.GENERIC)

/**
 * El AVRCP de Android (el celular por el Bluetooth de Android, en cualquier pantalla que lo traiga): no es una app de marca
 * (no va en [FactoryBluetoothKind.all]) ni una familia. Aquí, su aviso de la canción; su sesión y sus paquetes viven en
 * [BluetoothAvrcp].
 */
internal object AndroidAvrcpBluetooth : FactoryBluetoothKind("android", HeadUnit.GENERIC) {
    // Android 5–8: manda MediaMetadata y PlaybackState, no textos.
    private const val PROFILE = "android.bluetooth.avrcp-controller.profile."
    const val TRACK_EVENT = PROFILE + "action.TRACK_EVENT"
    private const val EXTRA_METADATA = PROFILE + "extra.METADATA"
    private const val EXTRA_PLAYBACK = PROFILE + "extra.PLAYBACK"
    private val TITLE_KEYS = arrayOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
    private val ARTIST_KEYS = arrayOf(
        MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
    )

    /** Los textos de un MediaMetadata que se copian al leer el aviso (ver `toMap`). */
    val METADATA_KEYS = (TITLE_KEYS + ARTIST_KEYS).toList()

    override val broadcasts = listOf(TRACK_EVENT)

    /**
     * Con los objetos ya pasados a mapa (canción) y número (estado); cada aviso puede traer uno solo. Sin nada de eso
     * (alguna ROM lo manda con textos), null: sigue la lectura de cualquier aviso.
     */
    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? {
        @Suppress("UNCHECKED_CAST")
        val song = extras[EXTRA_METADATA] as? Map<String, Any?>
        val playing = when (extras[EXTRA_PLAYBACK] as? Int) {
            PlaybackState.STATE_PLAYING -> true
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> false
            else -> null
        }
        val meta = BroadcastMeta(
            title = song?.text(*TITLE_KEYS), artist = song?.text(*ARTIST_KEYS),
            playing = playing, pkg = null, bluetooth = true,
        )
        return meta.takeIf { it.title != null || it.artist != null || it.playing != null }
    }
}

internal object FytBluetooth : FactoryBluetoothKind(
    "fyt", HeadUnit.FYT,
    BrandBluetooth(HeadUnit.FYT_BLUETOOTH, HeadUnit.FYT),
    BrandBluetooth("com.syu.ms", HeadUnit.FYT, music = false),
    BrandBluetooth("com.fyt.bt", HeadUnit.FYT, music = false),
    own = listOf(Recipes.FYT_TOGGLE),
)

internal object TopWayBluetooth : FactoryBluetoothKind(
    "topway", HeadUnit.TOPWAY,
    BrandBluetooth(HeadUnit.TOPWAY_BLUETOOTH, HeadUnit.TOPWAY),
    BrandBluetooth("com.tw.service", HeadUnit.TOPWAY, music = false),
    BrandBluetooth("com.ts.bt", HeadUnit.TOPWAY, music = false),
    own = listOf(Recipes.TW_SOURCE8),
) {
    /** La canción del celular, si se le pide ([TopWaySongLink], #154). */
    const val SONG = "com.unisound.intent.action.SEND_ID3_INFO"
    /** Se conectó un celular: su app ya puede tener canción. */
    const val PHONE_HERE = "com.android.bt.connected"
    const val TITLE = "musicTitle"
    const val ARTIST = "musicArtist"
    const val PROGRESS = "musicProgress"

    override val broadcasts = listOf(SONG)

    /** Solo la canción: el aviso no dice si suena ([TopWaySong] lo saca del avance). */
    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? {
        if (action != SONG) return null
        val (title, artist) = songTexts(HeadUnit.TOPWAY_BLUETOOTH, extras.text(TITLE).orEmpty(), extras.text(ARTIST).orEmpty())
        return BroadcastMeta(
            title = title.ifEmpty { null }, artist = artist.ifEmpty { null }, playing = null,
            pkg = HeadUnit.TOPWAY_BLUETOOTH, bluetooth = true,
        )
    }
}

/**
 * Microntek/HCT: `com.microntek.bt` o, en otras ROM, `com.microntek.btmusic` / `com.microntek.bluetooth` (reportes 394FA2 y
 * D55102, que salían como genéricas), con el servicio del MCU `android.microntek.mtcser`. Avisa la canción en un solo
 * texto (`music_info`) y si suena en otro aviso; las órdenes van por [MicrontekBluetoothLink]. Sin probar en una pantalla
 * nuestra.
 */
internal object MicrontekBluetooth : FactoryBluetoothKind(
    "microntek", HeadUnit.MICRONTEK,
    BrandBluetooth("com.microntek.bt", HeadUnit.MICRONTEK),
    BrandBluetooth(MicrontekBluetooth.MUSIC_APP, HeadUnit.MICRONTEK),
    BrandBluetooth(MicrontekBluetooth.OLD_MUSIC_APP, HeadUnit.MICRONTEK),
    BrandBluetooth("android.microntek.mtcser", HeadUnit.MICRONTEK, music = false),
) {
    const val MUSIC_APP = "com.microntek.btmusic"
    const val OLD_MUSIC_APP = "com.microntek.bluetooth"
    const val REPORT = "com.microntek.bt.report"
    const val STATE = "com.microntek.widget.btstatechange"
    private const val PLAYING = 16
    private const val PAUSED = 17

    override val broadcasts = listOf(REPORT, STATE)

    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? = when (action) {
        REPORT -> song(extras)
        STATE -> playing(extras)?.let { BroadcastMeta(title = null, artist = null, playing = it, pkg = null, bluetooth = true) }
        else -> null
    }

    /** La canción de `music_info`: título, artista y álbum (que no se usa), uno por renglón; null = no trae. */
    fun song(extras: Map<String, Any?>): BroadcastMeta? {
        val lines = (extras["music_info"] as? String)?.split('\n').orEmpty()
        val title = cleanText(lines.getOrNull(0))
        val artist = cleanText(lines.getOrNull(1))
        if (title == null && artist == null) return null
        return BroadcastMeta(title = title, artist = artist, playing = null, pkg = null, bluetooth = true)
    }

    /** ¿Suena el celular?; null = su `state` dice otra cosa. */
    fun playing(extras: Map<String, Any?>): Boolean? = when ((extras["state"] as? Number)?.toInt()) {
        PLAYING -> true
        PAUSED -> false
        else -> null
    }

    /** ¿El celular está conectado para música? (`connect_state` es el de las llamadas); null = no lo dice. */
    fun connected(extras: Map<String, Any?>): Boolean? = (extras["connect_avstate"] as? Number)?.let { it.toInt() >= 1 }
}

/** Clinkway: su widget multimedia avisa canción y estado de cualquier fuente; `Media_Type` 3 = Bluetooth. */
internal object ClinkwayBluetooth : FactoryBluetoothKind("clinkway", HeadUnit.CLINKWAY, BrandBluetooth("com.clw.btmusic", HeadUnit.CLINKWAY)) {
    const val INFO = "com.clw.intent.MEDIA_INFO"
    const val STATE = "com.clw.intent.MEDIA_PLAY_STATE"
    private const val BLUETOOTH = 3

    override val broadcasts = listOf(INFO, STATE)

    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta {
        val info = action == INFO
        return BroadcastMeta(
            title = if (info) extras.text("Media_Title") else null,
            artist = if (info) extras.text("Media_Artist") else null,
            playing = if (info) null else playingFlag(extras["Play_State"]),
            pkg = null,
            bluetooth = (extras["Media_Type"] as? Number)?.toInt() == BLUETOOTH,
        )
    }
}

/** Goodocom (gocsdk): módulo que usan varias marcas; dice que hay chip propio, no la familia. */
internal object GoodocomBluetooth : FactoryBluetoothKind(
    "goodocom", HeadUnit.GENERIC, BrandBluetooth("com.goodocom.gocsdk", HeadUnit.GENERIC, music = false),
)

/** Autochips (AC8227L, Essgoo): avisa la canción y el estado por `AvrcpCtPlayerUtility`, cada uno en su aviso. */
internal object AutochipsBluetooth : FactoryBluetoothKind("autochips", HeadUnit.AUTOCHIPS, BrandBluetooth("com.autochips.bluetooth", HeadUnit.AUTOCHIPS)) {
    /** #13 (Essgoo, 3FE18D y 664682): el celular ya sonaba y nadie pedía la entrada de audio. */
    override val asksSoundWhenPhoneStarts = true

    private const val AVRCP = "com.autochips.bluetooth.avrcpct.AvrcpCtPlayerUtility."
    const val MEDIA = AVRCP + "action.ACTION_MEDIA_DATA_UPDATE"
    const val PLAYBACK = AVRCP + "action.ACTION_PLAYBACK_DATA_UPDATE"

    /** Canción y estado llegan sin paquete: [BroadcastMeta.over] los junta. */
    override val broadcasts = listOf(MEDIA, PLAYBACK)

    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? = when (action) {
        MEDIA -> BroadcastMeta(
            title = extras.text(AVRCP + "extra.MEDIA_TITLE"),
            artist = extras.text(AVRCP + "extra.MEDIA_ARTIST"),
            // El álbum viene como "MEIDA" (errata de la app de Autochips) y no se lee.
            playing = null, pkg = null, bluetooth = true,
        )
        PLAYBACK -> BroadcastMeta(
            title = null, artist = null,
            playing = (extras[AVRCP + "extra.PLAYBACK_STATUS"] as? Number)?.let { it.toInt() == 1 },
            pkg = null, bluetooth = true,
        )
        else -> null
    }
}

/** YF Tech: módulo como Goodocom (chip propio, familia no). */
internal object YfTechBluetooth : FactoryBluetoothKind(
    "yftech", HeadUnit.GENERIC, BrandBluetooth("com.yftech.service.bluetooth", HeadUnit.GENERIC, music = false),
)

/**
 * NWD (Allwinner T3): su servicio de Bluetooth `com.bt.bc03` avisa la canción del celular (`ACTION_AVRCP_MUSIC_ID3`) y el
 * play/pausa por avisos `com.bt.*`, sin paquete. Sin probar en una NWD real.
 */
internal object NwdBluetooth : FactoryBluetoothKind(
    "nwd", HeadUnit.NWD,
    BrandBluetooth("com.nwd.bt.music", HeadUnit.NWD),
    own = listOf(Recipes.NWD_APP_BT),
) {
    const val ID3 = "com.bt.ACTION_AVRCP_MUSIC_ID3"
    const val PLAY = "com.bt.ACTION_BT_MUSIC_PLAY"
    const val PAUSE = "com.bt.ACTION_BT_MUSIC_PAUSE"

    override val broadcasts = listOf(ID3, PLAY, PAUSE)

    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? = when (action) {
        ID3 -> BroadcastMeta(
            title = extras.text("extra_avrcp_id3_title"),
            artist = extras.text("extra_avrcp_id3_artist"),
            playing = null, pkg = null, bluetooth = true,
        )
        PLAY -> BroadcastMeta(title = null, artist = null, playing = true, pkg = null, bluetooth = true)
        PAUSE -> BroadcastMeta(title = null, artist = null, playing = false, pkg = null, bluetooth = true)
        else -> null
    }
}

internal object JancarBluetooth : FactoryBluetoothKind("jancar", HeadUnit.JANCAR, BrandBluetooth("com.jancar.bluetooth", HeadUnit.JANCAR))

internal object ReglinkBluetooth : FactoryBluetoothKind("reglink", HeadUnit.REGLINK, BrandBluetooth("com.reglink.apps.bluetooth", HeadUnit.REGLINK))

/**
 * QF (TS10 y parecidas, `com.qf.bluetooth`): su app avisa la canción del celular (`com.qf.action.BT.MUSIC.INFO`, con
 * `songName` y `songSinger`) y recibe play, pausa, siguiente y anterior por un aviso a su paquete ([QfBluetoothLink]).
 * Protocolo de su app de fábrica; al final de la lista: no le quita el lugar a ninguna marca de antes.
 * Sin probar en una QF real.
 */
internal object QfBluetooth : FactoryBluetoothKind("qf", HeadUnit.QF, BrandBluetooth(QfBluetoothLink.PACKAGE, HeadUnit.QF)) {
    const val INFO = "com.qf.action.BT.MUSIC.INFO"

    override val broadcasts = listOf(INFO)

    /** Su aviso no trae el estado: solo avisa mientras suena, así que con canción cuenta como sonando. */
    override fun readBroadcast(action: String, extras: Map<String, Any?>): BroadcastMeta? {
        if (action != INFO) return null
        val title = extras.text("songName")
        val artist = extras.text("songSinger")
        return BroadcastMeta(
            title = title, artist = artist,
            playing = if (title != null || artist != null) true else null,
            pkg = null, bluetooth = true,
        )
    }
}
