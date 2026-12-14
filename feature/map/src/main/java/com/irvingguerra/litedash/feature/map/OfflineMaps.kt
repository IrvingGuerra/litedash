package com.irvingguerra.litedash.feature.map

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Una zona descargada: un círculo de [km] alrededor de ([lat], [lon]) con sus [tiles] teselas ([bytes] en disco). */
class OfflineArea(val id: String, val lat: Double, val lon: Double, val km: Int, val tiles: Int, val bytes: Long, val savedAt: Long) {
    /**
     * ¿([lat], [lon]) tiene bajada su tesela? La zona trae las teselas cuyo CENTRO cae a [km] o menos: en la orilla, la
     * tesela de debajo puede no estar. Se cuenta adentro solo a media diagonal de tesela de la orilla.
     */
    fun contains(lat: Double, lon: Double) = distanceKm(this.lat, this.lon, lat, lon) <= km - areaTileKm(this.lat) * HALF_DIAGONAL
}

/**
 * La descarga en curso: [done] de [total] teselas, [bytes] en disco; [waiting] = el servidor pidió calma y
 * se está esperando; con [error] ya se detuvo (se reanuda al volver a bajar).
 */
class OfflineJob(val done: Int, val total: Int, val bytes: Long, val error: OfflineError? = null, val waiting: Boolean = false)

/**
 * BLOCKED = el servidor nos cortó (403/418); NETWORK = sin internet o falló varias veces seguidas; TOO_BIG = la descarga
 * pasa del tope de OpenFreeMap ([OfflineMaps.MAX_TILES] / [OfflineMaps.MAX_BYTES]).
 */
enum class OfflineError { BLOCKED, NETWORK, TOO_BIG }

/**
 * El mapa minimalista sin conexión: zonas que el usuario descarga completas (las teselas del 14 en un
 * círculo y las del 12 y 13 que las cubren, para lo lejano del mapa inclinado) en `filesDir/map_offline`,
 * tal como llegan (comprimidas). No caducan ni se recortan: solo se van al borrar su zona. OSM no
 * permite bajar en bloque. OpenFreeMap sí, con sus reglas (openfreemap.org/tos, revisadas el 2026-11-16): cada
 * descarga para usar sin conexión de máximo 3 000 teselas o 50 MB, a lo más 4 a la vez y con nuestro User-Agent.
 * Aquí: dos a la vez, y una descarga que pasaría de [MAX_TILES] o [MAX_BYTES] no se hace (ni al volver a bajar).
 *
 * Todo el estado se cambia con [lock] y por [generation]: lo que haga una descarga ya cancelada o
 * reemplazada no toca el estado ni deja archivos. En disco solo se queda lo de alguna zona o de la
 * descarga en curso ([areaKeys] y [runningKeys]); lo demás se borra al cancelar y al arrancar.
 */
class OfflineMaps private constructor(private val app: Context) {
    private val dir = File(app.filesDir, FOLDER)
    // Sin manejador, un error que se escape de un `launch` cerraría la app (como en MapPacks).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
    private val lock = Any()
    private var running: Job? = null
    private var generation = 0
    /** Se reemplazan enteras (nunca se cambian por dentro): [tile] las lee sin candado. */
    @Volatile private var runningKeys: Set<Long> = emptySet()
    @Volatile private var areaKeys: Set<Long> = emptySet()
    /**
     * ¿La lista en memoria es la de verdad? Si existe pero no se pudo leer (un apagón al guardarla) NO se barre nada en
     * esta sesión: borraría las zonas del usuario. Sin lista (nunca guardó una zona) o con una vacía bien leída (borró
     * todas) sí se barre: lo bajado de una zona cancelada a medias no es de nadie.
     */
    @Volatile private var trusted = false
    /** La lista se lee del disco una vez, fuera del hilo principal; lo que la cambia espera a que esté. */
    private val ready = scope.async {
        trusted = readAreas()
        sweep(startup = true)
    }

    var areas by mutableStateOf<List<OfflineArea>>(emptyList())
        private set
    var job by mutableStateOf<OfflineJob?>(null)
        private set
    /** ¿El último borrado de una zona no se pudo guardar (disco lleno) y la zona sigue? Se quita al siguiente intento. */
    var deleteFailed by mutableStateOf(false)
        private set

    /** Cuántas teselas lleva una zona (por [AVG_TILE_BYTES], su tamaño aproximado); fuera del hilo principal. */
    suspend fun estimate(lat: Double, lon: Double, km: Int): Int = withContext(Dispatchers.Default) { areaTiles(lat, lon, km).size }

    /** ¿([lat], [lon]) está dentro de alguna zona descargada? */
    fun covers(lat: Double, lon: Double): Boolean = areas.any { it.contains(lat, lon) }

    /**
     * La tesela tal como se bajó (vacía = ahí no hay nada que dibujar); null = no está en ninguna zona. Sin zonas, o si
     * no es de ninguna (ni de la descarga en curso), sale sin tocar el disco; mientras se lee la lista al arrancar, se busca.
     */
    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        val key = tileKey(z, x, y)
        if (ready.isCompleted && key !in areaKeys && key !in runningKeys) return null
        val file = File(dir, "${z}_${x}_${y}")
        if (!file.exists()) return null
        return try {
            file.readBytes()
        } catch (_: IOException) {
            // Se borró con su zona en ese momento.
            null
        }
    }

    /** Baja la zona de [km] alrededor de ([lat], [lon]); sigue aunque se cierre el panel. Lo ya bajado se salta. */
    fun download(lat: Double, lon: Double, km: Int, source: VectorTiles, userAgent: String) = synchronized(lock) {
        if (running?.isActive == true) return@synchronized
        val gen = ++generation
        // Mientras se calculan las teselas (en IO) ya se ve que empezó.
        job = OfflineJob(0, 0, 0L)
        running = scope.launch {
            val keys = areaTiles(lat, lon, km)
            val run = Run(gen, keys.size)
            // Desde ya, nadie borra estas teselas (ni borrar otra zona ni la limpieza); lo que se borró antes se baja otra vez.
            synchronized(lock) {
                if (!run.current) return@launch
                runningKeys = keys.toHashSet()
                job = OfflineJob(0, keys.size, 0L)
            }
            run(run, keys, lat, lon, km, source, userAgent)
        }
    }

    /** Detiene la descarga y borra lo que bajó que no sea de ninguna zona. */
    fun cancel() {
        synchronized(lock) {
            generation++
            running?.cancel()
            running = null
            runningKeys = emptySet()
            job = null
        }
        scope.launch { sweep(startup = false) }
    }

    /**
     * Quita la zona [id] y borra solo sus teselas que ninguna otra zona (ni la descarga en curso) usa. Si la lista nueva
     * no se puede guardar (disco lleno), no se borra nada: la zona sigue en la lista y en disco, como antes, y se avisa
     * con [deleteFailed].
     */
    fun delete(id: String) {
        deleteFailed = false
        scope.launch {
            try {
                ready.await()
                val area = synchronized(lock) { areas.firstOrNull { it.id == id } } ?: return@launch
                // Fuera del candado: una zona grande son decenas de miles (el botón de descargar lo espera).
                val mine = areaTiles(area.lat, area.lon, area.km)
                val kept = changeAreas { list -> list.filter { it.id != id } } ?: return@launch
                removeTiles(mine.filter { it !in kept })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // `writeAreas` falla antes de cambiar la lista en memoria: zona y teselas se quedan juntas. Se avisa solo si
                // la zona sigue (si ya salió de la lista, lo que falló fue quitar teselas: se barren al arrancar).
                deleteFailed = synchronized(lock) { areas.any { it.id == id } }
            }
        }
    }

    /** Una descarga: su [gen] y su avance. Solo publica mientras sea la vigente. */
    private inner class Run(val gen: Int, val total: Int) {
        val done = AtomicInteger()
        val bytes = AtomicLong()
        val waiting = AtomicInteger()

        val current get() = gen == generation

        fun publish() = synchronized(lock) {
            if (current) job = OfflineJob(done.get(), total, bytes.get(), waiting = waiting.get() > 0)
        }

        /** Termina (con [error] o guardando la zona [area]) y suelta sus teselas. */
        fun finish(error: OfflineError?, area: OfflineArea?) {
            if (area != null && changeAreas(allowed = { current }) { list -> list.filter { it.id != area.id } + area } == null) return
            synchronized(lock) {
                if (!current) return
                job = if (error != null) OfflineJob(done.get(), total, bytes.get(), error) else null
                running = null
                runningKeys = emptySet()
            }
        }
    }

    private suspend fun run(run: Run, keys: List<Long>, lat: Double, lon: Double, km: Int, source: VectorTiles, userAgent: String) {
        try {
            ready.await()
            dir.mkdirs()
            val missing = keys.filter { !File(dir, name(it)).isFile }
            // Las reglas de OpenFreeMap: lo que falta es lo que se pide en esta descarga.
            if (!withinLimits(missing.size)) {
                run.finish(OfflineError.TOO_BIG, null)
                return
            }
            run.done.set(keys.size - missing.size)
            run.bytes.set(keys.sumOf { File(dir, name(it)).length() })
            run.publish()
            val next = AtomicInteger(0)
            val fetched = AtomicLong(0)
            val failed = AtomicReference<OfflineError?>(null)
            coroutineScope {
                List(MAX_DOWNLOADS) {
                    async {
                        while (failed.get() == null) {
                            val i = next.getAndIncrement()
                            if (i >= missing.size) break
                            val size = fetch(run, missing[i], source, userAgent)
                            if (size < 0) failed.compareAndSet(null, if (size == BLOCKED) OfflineError.BLOCKED else OfflineError.NETWORK)
                            else if (fetched.addAndGet(size) > MAX_BYTES) {
                                // Las teselas pesaron más que el promedio: se para aquí en vez de pasarse del tope.
                                failed.compareAndSet(null, OfflineError.TOO_BIG)
                            } else {
                                run.done.incrementAndGet()
                                run.bytes.addAndGet(size)
                                run.publish()
                            }
                        }
                    }
                }.awaitAll()
            }
            val error = failed.get()
            run.finish(error, if (error == null) OfflineArea(areaId(lat, lon, km), lat, lon, km, keys.size, run.bytes.get(), System.currentTimeMillis()) else null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Disco lleno o sin permiso de escribir: se detiene como un error de red (se puede reintentar).
            run.finish(OfflineError.NETWORK, null)
        }
    }

    /** Baja y guarda una tesela: sus bytes, o [BLOCKED] / [FAILED]. 429/503 = esperar y otra vez; lo demás, unos reintentos. */
    private suspend fun fetch(run: Run, key: Long, source: VectorTiles, userAgent: String): Long {
        var attempts = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val url = source.url(key)
            val result: Any = if (url == null) Reply.RETRY else try {
                httpGet(app, url, userAgent, setup = { it.setRequestProperty("Accept-Encoding", "gzip") }) { c, code ->
                    when (tileResponse(code)) {
                        // Un portal cautivo contesta 200 con su página: no sirve.
                        TileResponse.OK -> if (c.contentType?.startsWith("text/html") == true) Reply.RETRY else c.inputStream.use { it.readBytes() }
                        TileResponse.EMPTY -> ByteArray(0)
                        TileResponse.SLOW_DOWN -> Reply.SLOW_DOWN
                        TileResponse.BLOCKED -> Reply.BLOCKED
                        else -> Reply.RETRY
                    }
                }
            } catch (_: IOException) {
                // Sin red o se cortó: otra vez al rato.
                Reply.RETRY
            }
            when (result) {
                is ByteArray -> {
                    saveTile(run, key, result)
                    return result.size.toLong()
                }
                Reply.BLOCKED -> return BLOCKED
                Reply.SLOW_DOWN -> {
                    if (++attempts > MAX_ATTEMPTS) return FAILED
                    // Que se vea por qué no avanza.
                    run.waiting.incrementAndGet()
                    run.publish()
                    try {
                        delay(SLOW_DOWN_MS)
                    } finally {
                        run.waiting.decrementAndGet()
                    }
                    run.publish()
                }
                else -> {
                    if (++attempts > MAX_ATTEMPTS) return FAILED
                    delay(RETRY_MS * attempts)
                }
            }
        }
    }

    private enum class Reply { SLOW_DOWN, BLOCKED, RETRY }

    /**
     * Temporal propio y luego renombrar: una tesela a medias nunca queda con su nombre. El renombre va con
     * el candado: una descarga ya cancelada tira lo suyo en vez de dejarlo sin zona.
     */
    private fun saveTile(run: Run, key: Long, data: ByteArray) {
        val temp = File.createTempFile(name(key), ".tmp", dir)
        try {
            temp.writeBytes(data)
            val saved = synchronized(lock) { !run.current || temp.renameTo(File(dir, name(key))) }
            check(saved) { "No se pudo guardar ${name(key)}" }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** Borra [keys] una por una (fuera del hilo principal), salvo las que una zona o la descarga en curso usen en ese momento. */
    private fun removeTiles(keys: Collection<Long>) {
        for (key in keys) synchronized(lock) {
            if (key !in areaKeys && key !in runningKeys) File(dir, name(key)).delete()
        }
    }

    /**
     * Lo que no es de ninguna zona ni de la descarga en curso (solo con una lista cierta: [trusted]) y, al arrancar, los
     * temporales que dejó un apagón.
     */
    private fun sweep(startup: Boolean) {
        val names = dir.list() ?: return
        if (startup) for (n in names) if (n.endsWith(".tmp")) File(dir, n).delete()
        if (!trusted) return
        val keep = synchronized(lock) { areaKeys + runningKeys }
        removeTiles(strayTiles(names.asList(), keep))
    }

    /**
     * Cambia la lista con [change], la guarda y pone sus teselas, todo junto. La cuenta de las teselas (de una zona de
     * 200 km son decenas de miles) va fuera del candado, que también toma la interfaz; si mientras tanto otra la cambió,
     * se cuenta de nuevo. Devuelve las teselas de la lista nueva; null si [allowed] ya no lo deja (descarga cancelada).
     */
    private fun changeAreas(allowed: () -> Boolean = { true }, change: (List<OfflineArea>) -> List<OfflineArea>): Set<Long>? {
        while (true) {
            val before = synchronized(lock) { areas }
            val after = change(before)
            val keys = tilesOf(after)
            synchronized(lock) {
                if (!allowed()) return null
                if (areas === before) {
                    writeAreas(after)
                    areas = after
                    areaKeys = keys
                    return keys
                }
            }
        }
    }

    /**
     * Lee la lista guardada; true si es cierta (no existe, o se leyó bien aunque esté vacía): solo entonces se puede
     * barrer lo que no es de ninguna zona. False si existe y no se pudo leer (0 bytes o JSON roto).
     */
    private fun readAreas(): Boolean {
        val list = readAreaList(File(dir, AREAS)) ?: return false
        val keys = tilesOf(list)
        synchronized(lock) {
            areas = list
            areaKeys = keys
        }
        return true
    }

    private fun writeAreas(list: List<OfflineArea>) {
        val array = JSONArray()
        for (a in list) {
            array.put(
                JSONObject().put("id", a.id).put("lat", a.lat).put("lon", a.lon).put("km", a.km)
                    .put("tiles", a.tiles).put("bytes", a.bytes).put("savedAt", a.savedAt),
            )
        }
        dir.mkdirs()
        val temp = File.createTempFile(AREAS, ".tmp", dir)
        // Al disco de verdad antes de renombrar: si se va la corriente, queda la lista vieja o la nueva, nunca vacía.
        java.io.FileOutputStream(temp).use {
            it.write(array.toString().toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        if (!temp.renameTo(File(dir, AREAS))) {
            temp.delete()
            error("No se pudo guardar $AREAS")
        }
    }

    companion object {
        /**
         * Promedio por tesela comprimida para el tamaño aproximado. Medido el 2026-11-14 en OpenFreeMap
         * (CDMX, 30 teselas del 14 al azar en 25 km: ~44 KB; las del 12 y 13 pesan más pero son pocas):
         * con todo, ~45 KB. Ciudades menos densas pesan menos, así que se queda como techo razonable.
         */
        const val AVG_TILE_BYTES = 45L * 1024

        /** Topes de OpenFreeMap por descarga para usar sin conexión (openfreemap.org/tos). */
        const val MAX_TILES = 3_000
        const val MAX_BYTES = 50L * 1024 * 1024

        /** ¿Una descarga de [tiles] teselas cabe en los dos topes (el peso, con el promedio)? */
        fun withinLimits(tiles: Int) = tiles <= MAX_TILES && tiles * AVG_TILE_BYTES <= MAX_BYTES

        private const val FOLDER = "map_offline"
        private const val AREAS = "areas.json"
        private const val MAX_ATTEMPTS = 5
        private const val RETRY_MS = 5_000L
        private const val SLOW_DOWN_MS = 60_000L
        private const val BLOCKED = -1L
        private const val FAILED = -2L

        @SuppressLint("StaticFieldLeak") // solo el contexto de la aplicación
        @Volatile private var instance: OfflineMaps? = null

        /** La única por proceso (la usan el mapa, su panel y el chip de conexión). */
        fun get(context: Context): OfflineMaps =
            instance ?: synchronized(this) {
                // Se crea en la instantánea global: si se crea dentro de una composición, su lista (estado de Compose) nace en
                // la instantánea de esa composición y, al aplicarse, su valor inicial vacío pisaba lo que el hilo de fondo ya
                // había leído del disco (los mapas bajados salían como no bajados tras abrir la app).
                instance ?: Snapshot.global { OfflineMaps(context.applicationContext) }.also { instance = it }
            }

        private fun name(key: Long) = "${keyZ(key)}_${keyX(key)}_${keyY(key)}"
    }
}

/** Las zonas se bajan en el zoom de los datos (y los dos más lejanos del mapa inclinado). */
private const val AREA_ZOOM = DATA_ZOOM

/** Media diagonal de una tesela, en veces su lado. */
private const val HALF_DIAGONAL = 0.7072

/** Ancho de una tesela de las zonas en km a la latitud [lat] (en Mercator es igual de alta que de ancha). */
private fun areaTileKm(lat: Double) = 2 * PI * EARTH_RADIUS_KM * cos(Math.toRadians(lat)) / (1 shl AREA_ZOOM)

/**
 * Las teselas de una zona: las del 14 cuyo centro cae a [km] o menos de ([lat], [lon]) (más la de en
 * medio), de la más cercana a la más lejana; luego las del 13 y del 12 que las cubren.
 */
internal fun areaTiles(lat: Double, lon: Double, km: Int): List<Long> {
    val n = 1 shl AREA_ZOOM
    val cx = tileX(lon, AREA_ZOOM)
    val cy = tileY(lat, AREA_ZOOM)
    val r = km / areaTileKm(lat) + 1
    val near = ArrayList<Pair<Long, Double>>()
    for (x in floor(cx - r).toInt().coerceAtLeast(0)..ceil(cx + r).toInt().coerceAtMost(n - 1)) {
        for (y in floor(cy - r).toInt().coerceAtLeast(0)..ceil(cy + r).toInt().coerceAtMost(n - 1)) {
            val d = distanceKm(lat, lon, tileLat(y + 0.5, AREA_ZOOM), tileLon(x + 0.5, AREA_ZOOM))
            if (d <= km || (x == cx.toInt() && y == cy.toInt())) near += tileKey(AREA_ZOOM, x, y) to d
        }
    }
    val z14 = near.sortedBy { it.second }.map { it.first }
    val z13 = z14.map { tileKey(AREA_ZOOM - 1, keyX(it) shr 1, keyY(it) shr 1) }.distinct()
    val z12 = z14.map { tileKey(AREA_ZOOM - 2, keyX(it) shr 2, keyY(it) shr 2) }.distinct()
    return z14 + z13 + z12
}

/** Todas las teselas de [areas] (las que no se pueden borrar). */
internal fun tilesOf(areas: List<OfflineArea>): Set<Long> {
    val keys = HashSet<Long>()
    for (a in areas) keys += areaTiles(a.lat, a.lon, a.km)
    return keys
}

/** Las zonas guardadas en [file]: vacía si no existe (nunca guardó una) o trae `[]`; null si existe y no se puede leer. */
internal fun readAreaList(file: File): List<OfflineArea>? {
    if (!file.exists()) return emptyList()
    return runCatching {
        val array = JSONArray(file.readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            OfflineArea(o.getString("id"), o.getDouble("lat"), o.getDouble("lon"), o.getInt("km"), o.getInt("tiles"), o.getLong("bytes"), o.getLong("savedAt"))
        }
    }.getOrNull()
}

/** De los archivos [names] de la carpeta, las teselas (`z_x_y`) que no están en [keep]; lo demás no se toca. */
internal fun strayTiles(names: List<String>, keep: Set<Long>): List<Long> = names.mapNotNull { name ->
    val parts = name.split('_')
    if (parts.size != 3) return@mapNotNull null
    val (z, x, y) = parts.map { it.toIntOrNull() ?: return@mapNotNull null }
    tileKey(z, x, y).takeIf { it !in keep }
}

/** Misma zona = mismo centro (a ~100 m) y radio: volver a bajarla la actualiza en vez de repetirla. */
internal fun areaId(lat: Double, lon: Double, km: Int) = String.format(Locale.US, "%.3f_%.3f_%d", lat, lon, km)
