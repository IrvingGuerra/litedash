package com.irvingguerra.litedash

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Respaldo de los ajustes en un archivo (D#143): el inicio, la apariencia y los ajustes de cada sección, con los fondos,
 * las imágenes y los diseños propios. Es un .zip con `litedash-backup.json` (de qué versión y pantalla salió),
 * `prefs/<almacén>.json` y `files/…`.
 *
 * No lleva lo que se baja (mapas, autos, idiomas), ni lo que es de esta instalación: el enlace con el celular (su
 * llave), el código de desarrollador, las estadísticas, los widgets de otras apps que Android le dio a esta
 * instalación, ni los registros (viajes, historial de llantas).
 *
 * Restaurar no toca nada con la app andando: lo deja listo en una carpeta ([stage] → [arm]) y reinicia ([restart]); al
 * arrancar, antes de que nadie lea un ajuste, [applyPending] lo pone. Así nada de lo que está en memoria lo pisa.
 *
 * Lo que había antes se guarda aparte unos segundos: si LiteDash no llega a [settled] (un respaldo dañado que la
 * cierra al abrir), el siguiente arranque regresa todo a como estaba. Un inicio que se cierra siempre no tendría otra
 * salida que borrar los datos.
 */
internal object Backup {
    /** Sube si el archivo cambia de forma que una versión vieja no lo sabría leer. */
    const val FORMAT = 1

    /** Los almacenes que se guardan, por su nombre en el dispositivo (ver el KDoc para los que no). */
    val STORES = listOf(PrefKeys.FILE, "dashboard", "music", "obd", "tires", "reminders", "engine_hours", "service_distance", "pro_car", "player", "weather")

    /** Estos solo se restauran en la misma pantalla: son de su radio, su Bluetooth y su sonido de fábrica. */
    val SAME_SCREEN_ONLY = setOf("music")

    /** Ajustes de [PrefKeys.FILE] que son de la pantalla (sus faros, su brillo, lo que le falló): en otra se quedan los de ella. */
    val SCREEN_KEYS = setOf(
        PrefKeys.LIGHTS_KEY, PrefKeys.LIGHTS_ON, PrefKeys.BRIGHTNESS_ORIGINAL, PrefKeys.SPLIT_PENDING, PrefKeys.SPLIT_FAILS,
        PrefKeys.SPLIT_OFF_BY_FAILURE, PrefKeys.DONT_ASK_HOME,
    )

    /** Lo que no viaja de un almacén: el último clima leído (con su lugar) se vuelve a pedir. */
    val LEFT_OUT = mapOf("weather" to setOf("last"))

    /** Carpetas propias que van enteras; además, los archivos sueltos que pasan [ownFile]. */
    val FOLDERS = listOf("images", "designs", "pages")

    private const val MANIFEST = "litedash-backup.json"
    private const val PREFS = "prefs/"
    private const val FILES = "files/"
    /** Va al final del .zip, con la fecha de cada archivo: sin ella el respaldo quedó a medias y no se usa. */
    private const val END = "litedash-backup.end"
    private const val STAGED = "restore-staged"
    private const val PENDING = "restore-pending"
    private const val UNDO = "restore-undo"
    private const val UNDO_FILES_DONE = "files.done"

    /** Tras restaurar, lo que LiteDash debe durar abierta para dar el respaldo por bueno. */
    const val SETTLE_MS = 10_000L

    // Topes al leer: un archivo ajeno (o roto) no llena la memoria de la pantalla.
    private const val MAX_ENTRIES = 3_000
    private const val MAX_FILE_BYTES = 24L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 96L * 1024 * 1024
    private const val MAX_JSON_BYTES = 8 * 1024 * 1024

    /** De qué versión y pantalla salió un respaldo. */
    class Info(val format: Int, val app: Int, val version: String, val madeMs: Long, val screen: String, val install: Long = 0)

    sealed interface Staged {
        class Ready(val info: Info) : Staged
        /** No es un respaldo de LiteDash, o está roto. */
        data object NotValid : Staged
        /** Lo hizo una versión más nueva que esta. */
        data object Newer : Staged
    }

    /** Fondo, animación de entrada e imagen del modo estacionado: los archivos sueltos que son del usuario. */
    fun ownFile(name: String) = name.startsWith("wallpaper.") || name == "intro.png" || name == "parked.png"

    /** La pantalla, para saber si un respaldo salió de esta misma. */
    fun screen() = "${Build.MANUFACTURER}|${Build.MODEL}|${Build.DEVICE}"

    /** Cuándo se instaló esta LiteDash: cambia al reinstalar, y con ello los widgets de otras apps que Android le dio. */
    private fun install(context: Context) =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(0L)

    fun fileName(now: Date = Date()) = "$NAME_PREFIX${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)}.zip"

    private const val NAME_PREFIX = "litedash-backup-"

    /** Lo que distingue a un respaldo en un botón: su fecha (el nombre sin lo que todos traen). */
    fun label(name: String) = name.removePrefix(NAME_PREFIX).removeSuffix(".zip")

    /** Donde quedan los respaldos cuando la pantalla no trae el selector de archivos de Android. */
    fun folder(context: Context): File? = context.getExternalFilesDir(null)?.resolve("backup")

    /**
     * Descargas de la memoria, donde un respaldo sobrevive a desinstalar. Solo hasta Android 10: después una app ya no
     * puede volver a leer ahí un .zip suyo tras reinstalarse (y esas pantallas traen el selector de archivos).
     */
    @Suppress("DEPRECATION")
    fun downloads(): File? =
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) else null

    /** Los respaldos de [folder] y de [downloads] (estos, solo con el permiso de archivos dado), el más nuevo primero. */
    fun saved(context: Context): List<File> = listOfNotNull(folder(context), downloads())
        .flatMap { dir -> runCatching { dir.listFiles { f -> f.isFile && isBackupName(f.name) } }.getOrNull().orEmpty().toList() }
        .sortedByDescending { it.lastModified() }
        // El mismo nombre en las dos carpetas se vería como dos botones iguales: queda el más nuevo.
        .distinctBy { it.name }

    /** ¿[name] es de un respaldo nuestro? (en Descargas hay .zip de cualquier cosa). */
    fun isBackupName(name: String) = name.startsWith(NAME_PREFIX) && name.endsWith(".zip", ignoreCase = true)

    // ---- Guardar

    /** Escribe el respaldo de esta pantalla en [out]. false si algo falló (lo escrito no sirve). En otro hilo. */
    fun write(context: Context, out: OutputStream): Boolean = runCatching {
        val prefs = STORES.associateWith { store ->
            context.getSharedPreferences(store, Context.MODE_PRIVATE).all.filterKeys { it !in LEFT_OUT[store].orEmpty() }
        }
        val info = Info(FORMAT, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, System.currentTimeMillis(), screen(), install(context))
        writeZip(out, info, prefs, context.filesDir)
    }.isSuccess

    /** El .zip: [prefs] por almacén y, de [filesDir], lo que es del usuario. */
    fun writeZip(out: OutputStream, info: Info, prefs: Map<String, Map<String, *>>, filesDir: File) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(encodeInfo(info).toString().toByteArray())
            zip.closeEntry()
            for ((store, values) in prefs) {
                zip.putNextEntry(ZipEntry("$PREFS$store.json"))
                zip.write(encodePrefs(values).toString().toByteArray())
                zip.closeEntry()
            }
            // La fecha de cada archivo va aparte (la del .zip redondea a 2 s): de ella sale la huella con que se sabe qué
            // fondo puso un Diseño.
            val times = JSONObject()
            for (file in userFiles(filesDir)) {
                val path = file.relativeTo(filesDir).invariantSeparatorsPath
                times.put(path, file.lastModified())
                zip.putNextEntry(ZipEntry(FILES + path))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(END))
            zip.write(times.toString().toByteArray())
            zip.closeEntry()
        }
    }

    /** Lo que es del usuario dentro de [filesDir]: los sueltos de [ownFile] y lo de [FOLDERS]. */
    fun userFiles(filesDir: File): List<File> =
        filesDir.listFiles().orEmpty().filter { it.isFile && ownFile(it.name) } +
            FOLDERS.flatMap { folder -> File(filesDir, folder).walkTopDown().filter { it.isFile }.toList() }

    fun encodeInfo(info: Info): JSONObject = JSONObject()
        .put("format", info.format).put("app", info.app).put("version", info.version).put("made", info.madeMs).put("screen", info.screen)
        .put("install", info.install)

    private fun decodeInfo(json: JSONObject) = Info(
        json.getInt("format"), json.optInt("app"), json.optString("version"), json.optLong("made"), json.optString("screen"),
        json.optLong("install"),
    )

    /** Cada ajuste con su tipo (`b`, `i`, `l`, `f`, `s`, `ss`): al volver tiene que ser el mismo, o la app lo leería mal. */
    fun encodePrefs(values: Map<String, *>): JSONObject {
        val json = JSONObject()
        for ((key, value) in values) {
            val (type, plain) = when (value) {
                is Boolean -> "b" to value
                is Int -> "i" to value
                is Long -> "l" to value
                // Como texto: un número de JSON no distingue 1.0 de 1 y un Float no siempre cabe exacto en un Double escrito.
                is Float -> "f" to value.toString()
                is String -> "s" to value
                is Set<*> -> "ss" to JSONArray(value.filterIsInstance<String>())
                else -> continue
            }
            json.put(key, JSONObject().put("t", type).put("v", plain))
        }
        return json
    }

    /** Lo contrario de [encodePrefs]; lo que no se entiende se salta (no tira todo el respaldo). */
    fun decodePrefs(json: JSONObject): Map<String, Any> {
        val values = HashMap<String, Any>()
        for (key in json.keys()) {
            val entry = json.optJSONObject(key) ?: continue
            val value: Any? = runCatching {
                when (entry.optString("t")) {
                    "b" -> entry.getBoolean("v")
                    "i" -> entry.getInt("v")
                    "l" -> entry.getLong("v")
                    "f" -> entry.getString("v").toFloat().takeIf { it.isFinite() }
                    "s" -> entry.getString("v")
                    "ss" -> entry.getJSONArray("v").let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
                    else -> null
                }
            }.getOrNull()
            if (value != null) values[key] = value
        }
        return values
    }

    // ---- Restaurar

    /**
     * Lee un respaldo de [input] y lo deja desarmado en la carpeta de espera, sin cambiar ningún ajuste. En otro hilo.
     * Con [Staged.Ready], [arm] lo deja listo para el siguiente arranque.
     */
    @Synchronized
    fun stage(context: Context, input: InputStream): Staged {
        val staged = File(context.filesDir, STAGED)
        staged.deleteRecursively()
        val result = runCatching { unpack(input, staged, BuildConfig.VERSION_CODE) }.getOrDefault(Staged.NotValid)
        if (result !is Staged.Ready) staged.deleteRecursively()
        return result
    }

    /**
     * Desarma el .zip en [into]: `prefs/<almacén>.json` de [STORES] y `files/…` de lo que es del usuario. Lo demás se
     * ignora (un archivo con rutas raras no escribe fuera de [into]). [appCode] = la versión de esta app.
     */
    fun unpack(input: InputStream, into: File, appCode: Int): Staged {
        var info: Info? = null
        var times: JSONObject? = null
        var entries = 0
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > MAX_ENTRIES) return Staged.NotValid
                val name = entry.name
                if (entry.isDirectory) continue
                when {
                    name == MANIFEST -> {
                        val text = zip.readCapped(MAX_JSON_BYTES.toLong()) ?: return Staged.NotValid
                        info = decodeInfo(JSONObject(String(text)))
                        File(into, MANIFEST).apply { parentFile?.mkdirs() }.writeBytes(text)
                    }
                    name == END -> times = JSONObject(String(zip.readCapped(MAX_JSON_BYTES.toLong()) ?: return Staged.NotValid))
                    name.startsWith(PREFS) -> {
                        val store = name.removePrefix(PREFS).removeSuffix(".json")
                        if (store !in STORES || !name.endsWith(".json")) continue
                        val text = zip.readCapped(MAX_JSON_BYTES.toLong()) ?: return Staged.NotValid
                        // Se lee aquí para tirar el respaldo entero si viene roto, no a medio restaurar.
                        JSONObject(String(text))
                        File(into, name).apply { parentFile?.mkdirs() }.writeBytes(text)
                        total += text.size
                    }
                    name.startsWith(FILES) -> {
                        val path = name.removePrefix(FILES)
                        if (!wanted(path)) continue
                        val target = File(into, name).apply { parentFile?.mkdirs() }
                        val copied = target.outputStream().use { zip.copyCapped(it, MAX_FILE_BYTES) } ?: return Staged.NotValid
                        total += copied
                    }
                }
                if (total > MAX_TOTAL_BYTES) return Staged.NotValid
            }
        }
        val read = info ?: return Staged.NotValid
        if (read.format > FORMAT || read.app > appCode) return Staged.Newer
        // Sin el final, el respaldo se quedó a medias al guardarse: ponerlo borraría lo que no alcanzó a entrar.
        val stamps = times ?: return Staged.NotValid
        if (read.format < 1) return Staged.NotValid
        for (path in stamps.keys()) {
            if (wanted(path)) File(into, FILES + path).takeIf { it.isFile }?.setLastModified(stamps.optLong(path))
        }
        return Staged.Ready(read)
    }

    /** ¿Esta ruta (dentro de `files/`) es de las que el respaldo lleva? Solo nombres simples, sin subir de carpeta. */
    fun wanted(path: String): Boolean {
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it || '\u0000' in it }) return false
        return when (parts.size) {
            1 -> ownFile(parts[0])
            2 -> parts[0] in FOLDERS
            else -> false
        }
    }

    private fun InputStream.readCapped(max: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        return if (copyCapped(out, max) == null) null else out.toByteArray()
    }

    /** Copia hasta [max] bytes; null si había más (lo ya copiado no sirve). */
    private fun InputStream.copyCapped(out: OutputStream, max: Long): Long? {
        val buffer = ByteArray(16 * 1024)
        var copied = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) return copied
            copied += n
            if (copied > max) return null
            out.write(buffer, 0, n)
        }
    }

    /** Lo que [stage] dejó desarmado se pondrá en el siguiente arranque. false si ya no estaba. */
    fun arm(context: Context): Boolean {
        val pending = File(context.filesDir, PENDING)
        pending.deleteRecursively()
        return File(context.filesDir, STAGED).renameTo(pending)
    }

    /** Suelta lo que [stage] dejó (se canceló). */
    fun discard(context: Context) {
        File(context.filesDir, STAGED).deleteRecursively()
    }

    /**
     * Al arrancar, antes de leer cualquier ajuste: si hay un respaldo esperando, lo pone y lo suelta (pase lo que pase:
     * uno que falla no se reintenta en cada arranque). Si el arranque anterior puso uno y LiteDash no llegó a [settled],
     * regresa lo de antes. true = acaba de poner uno: quien llama avisa con [settled] cuando la app ya duró abierta.
     */
    fun applyPending(context: Context): Boolean {
        val files = context.filesDir
        val pending = File(files, PENDING)
        val undo = File(files, UNDO)
        // Uno que se quedó a medias (se cerró la app antes de confirmar) no se usa.
        File(files, STAGED).let { if (it.exists()) it.deleteRecursively() }
        if (undo.isDirectory) {
            runCatching { rollBack(context, undo) }
            undo.deleteRecursively()
            pending.deleteRecursively()
            return false
        }
        if (!pending.isDirectory) return false
        try {
            val info = runCatching { decodeInfo(JSONObject(File(pending, MANIFEST).readText())) }.getOrNull() ?: return false
            val sameScreen = info.screen == screen()
            val stores = restorable(File(pending, PREFS).list().orEmpty().toList(), sameScreen)
            val read = stores.mapNotNull { store ->
                runCatching { store to decodePrefs(JSONObject(File(pending, "$PREFS$store.json").readText())) }.getOrNull()
            }
            // Primero la copia de lo de ahora; hasta que está completa no se toca nada.
            val building = File(files, "$UNDO.tmp").apply { deleteRecursively() }
            for ((store, _) in read) {
                val now = context.getSharedPreferences(store, Context.MODE_PRIVATE).all
                File(building, "$PREFS$store.json").apply { parentFile?.mkdirs() }.writeText(encodePrefs(now).toString())
            }
            building.mkdirs()
            if (!building.renameTo(undo)) return false
            moveFiles(userFiles(files), files, File(undo, FILES))
            File(undo, UNDO_FILES_DONE).createNewFile()

            for ((store, values) in read) {
                val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
                val keep = if (store == PrefKeys.FILE && !sameScreen) SCREEN_KEYS else emptySet()
                put(prefs, merged(values, prefs.all, keep + LEFT_OUT[store].orEmpty()))
            }
            val from = File(pending, FILES)
            moveFiles(from.walkTopDown().filter { it.isFile && wanted(it.relativeTo(from).invariantSeparatorsPath) }.toList(), from, files)
            // En otra instalación los números de los widgets de otras apps no valen: sin esta marca pasan todos a «toca para ponerlo».
            if (info.install == 0L || info.install != install(context)) {
                context.getSharedPreferences(HostWidgets.PREFS, Context.MODE_PRIVATE).edit().remove(HostWidgets.KEY_READY).commit()
            }
            return true
        } catch (_: Exception) {
            // Lo que alcanzó a ponerse se queda; si con eso LiteDash no abre, el siguiente arranque regresa lo de antes.
            return undo.isDirectory
        } finally {
            pending.deleteRecursively()
        }
    }

    /** LiteDash ya duró abierta con el respaldo puesto: la copia de lo de antes se suelta. En otro hilo. */
    fun settled(context: Context) {
        File(context.filesDir, UNDO).deleteRecursively()
    }

    /** Regresa lo que [applyPending] guardó antes de poner el respaldo. */
    private fun rollBack(context: Context, undo: File) {
        for (name in File(undo, PREFS).list().orEmpty()) {
            val store = name.removeSuffix(".json")
            if (store !in STORES) continue
            val values = runCatching { decodePrefs(JSONObject(File(undo, PREFS + name).readText())) }.getOrNull() ?: continue
            put(context.getSharedPreferences(store, Context.MODE_PRIVATE), values)
        }
        val files = context.filesDir
        // Solo si lo de antes se alcanzó a guardar entero se quita lo que el respaldo trajo.
        if (File(undo, UNDO_FILES_DONE).exists()) for (file in userFiles(files)) file.delete()
        val from = File(undo, FILES)
        moveFiles(from.walkTopDown().filter { it.isFile }.toList(), from, files)
    }

    /** Deja [prefs] con [values] y nada más. */
    private fun put(prefs: SharedPreferences, values: Map<String, Any>) {
        val edit = prefs.edit().clear()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is String -> edit.putString(key, value)
                is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        edit.commit()
    }

    /**
     * Lo que queda en un almacén al restaurar: lo del respaldo ([backup]), salvo lo que aquí ya está guardado con otro
     * tipo (leerlo cerraría la app: se queda lo de aquí) y las claves de [keep], que conservan su valor de [current].
     */
    fun merged(backup: Map<String, Any>, current: Map<String, *>, keep: Set<String>): Map<String, Any> {
        val out = HashMap<String, Any>()
        for ((key, value) in backup) {
            if (key in keep) continue
            val here = current[key]
            out[key] = if (here != null && kind(here) != kind(value)) here else value
        }
        for (key in keep) current[key]?.let { out[key] = it }
        return out
    }

    private fun kind(value: Any) = if (value is Set<*>) Set::class else value::class

    /** De los `<almacén>.json` que trae el respaldo, los que se ponen aquí. */
    fun restorable(names: List<String>, sameScreen: Boolean): List<String> =
        names.map { it.removeSuffix(".json") }.filter { it in STORES && (sameScreen || it !in SAME_SCREEN_ONLY) }

    /** Pasa [files] (que cuelgan de [from]) a [to] con la misma ruta y la misma fecha. */
    fun moveFiles(files: List<File>, from: File, to: File) {
        for (file in files) {
            val target = File(to, file.relativeTo(from).invariantSeparatorsPath).apply { parentFile?.mkdirs() }
            val time = file.lastModified()
            target.delete()
            if (!file.renameTo(target)) {
                file.copyTo(target, overwrite = true)
                target.setLastModified(time)
                file.delete()
            }
        }
    }

    /** Lo del usuario en [filesDir] se cambia por lo de [from] (lo que el respaldo no trae, deja de estar). */
    fun replaceFiles(from: File, filesDir: File) {
        for (file in userFiles(filesDir)) file.delete()
        moveFiles(from.walkTopDown().filter { it.isFile && wanted(it.relativeTo(from).invariantSeparatorsPath) }.toList(), from, filesDir)
    }

    /** Cierra LiteDash y la abre de nuevo (los ajustes ya en memoria no deben escribirse encima del respaldo). */
    fun restart(context: Context) {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        runCatching { context.startActivity(intent) }
        Runtime.getRuntime().exit(0)
    }
}
