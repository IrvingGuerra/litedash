package com.irvingguerra.litedash.feature.music

import org.json.JSONObject

/**
 * Ids de las recetas de sonido. Son fijos: van en las estadísticas (`btRecipe`, `fmRecipe`) y en el catálogo
 * compartido (`litedash.dev/audio/recipes.json`); NO cambiarlos.
 */
internal object Recipes {
    /** Suena sin hacer nada. */
    const val PLAIN = "plain"
    /** TopWay: pedirle al MCU la fuente 8 (la del Bluetooth de fábrica). */
    const val TW_SOURCE8 = "tw.source8"
    /** FYT: alternar la fuente con el servicio de su app de Bluetooth y volver a dar play. */
    const val FYT_TOGGLE = "fyt.toggle"
    /** NWD: avisar que entra la app de música Bluetooth (id 15) y quitar el silencio del amplificador. */
    const val NWD_APP_BT = "nwd.appbt"
    /** Abrir la app de fábrica (Bluetooth o radio) y regresar a LiteDash. */
    const val OPEN_FACTORY = "open.factory"
    /**
     * Radio: el perfil de su marca, sin abrir la app. Si en esta pantalla la radio usa otro número que el de fábrica, va en
     * el id (`profile:10`, [profile]): así lo que aprende una pantalla viaja en las estadísticas y el catálogo.
     */
    const val PROFILE = "profile"
    /** Nada funcionó. */
    const val FAILED = "failed"

    val BLUETOOTH = setOf(PLAIN, TW_SOURCE8, FYT_TOGGLE, NWD_APP_BT, OPEN_FACTORY, FAILED)
    val RADIO = setOf(PROFILE, OPEN_FACTORY, FAILED)
    /** Las de una marca (no "sin hacer nada" ni abrir su app). */
    val BRAND = setOf(TW_SOURCE8, FYT_TOGGLE, NWD_APP_BT)

    /**
     * Sube cuando hay recetas nuevas o se arregla cómo se prueban: un «nada funcionó» de antes se vuelve a probar una vez
     * (12 reportes se quedaron ahí para siempre, aunque la causa ya se hubiera arreglado).
     */
    const val REVISION = 1

    /** El id del perfil de la radio con el número [number]; null = el de fábrica. */
    fun profile(number: Int?): String = if (number == null) PROFILE else "$PROFILE:$number"

    /** Sin el número: `profile:10` → `profile`. */
    fun base(id: String): String = if (number(id) != null) PROFILE else id

    /** El número de `profile:10`; null si no trae uno que sirva. */
    fun number(id: String): Int? = id.removePrefix("$PROFILE:").takeIf { it != id }?.toIntOrNull()?.takeIf { it in 1..0x7F }
}

/** Quién confirmó la receta guardada; [key] es lo que se guarda. */
internal enum class SavedBy(val key: String) {
    /** Android tuvo audio: se vuelve a revisar en cada uso. */
    SIGNAL("signal"),
    /** La persona dijo "Sí": Android no lo ve (camino analógico), no se cuentan fallos. */
    USER("user"),
    /** Venía del catálogo y Android lo confirmó. */
    CATALOG("catalog"),
}

/** [revision] = con qué [Recipes.REVISION] se guardó (0 = antes de la 1.15.3). */
internal data class SavedRecipe(val id: String, val by: SavedBy, val fails: Int = 0, val revision: Int = Recipes.REVISION)

/** Dónde se guarda la receta de una pieza (Bluetooth o radio). */
internal interface RecipeStore {
    val saved: SavedRecipe?
    fun save(recipe: SavedRecipe?)
}

/**
 * El calibrador de una pieza (Bluetooth o radio), sin nada de Android para poder probarlo. Cada vez que la
 * pieza empieza a sonar ([play]) dice qué receta aplicar; quien lo usa la aplica, revisa si suena ([signal])
 * y, si duda, pregunta "¿Se escucha?" ([answer]).
 *
 * - Con receta guardada: se aplica y se revisa. Guardada por la señal (o el catálogo), tres "no" seguidos la
 *   olvidan y se calibra otra vez; guardada por la persona, no se cuentan.
 * - Sin guardada pero con la del catálogo para esta pantalla: se aplica; si suena se guarda, si no se pregunta
 *   una vez y con "No" se calibra completo.
 * - Sin nada: las recetas en orden. Si suena, se guarda (señal); si no, se pregunta ([trustsSignal]: solo en la
 *   última). "Sí" guarda (persona), "No" pasa a la siguiente; sin más, se guarda [Recipes.FAILED] (de la persona si
 *   contestó "No"; si nadie contestó, de la señal: se vuelve a probar una vez en el siguiente arranque).
 * - Abrir la app de fábrica no corre con el auto en movimiento ([moving]): se pospone sin guardar nada.
 */
internal class Calibrator(
    private val store: RecipeStore,
    private val trustsSignal: Boolean,
    private val moving: () -> Boolean,
) {
    sealed interface Step {
        /** Aplicar esta receta (soltando la anterior, si era otra) y revisar si suena. */
        data class Apply(val recipe: String) : Step
        /** Preguntar "¿Se escucha?". */
        data object Ask : Step
        /** Nada más que hacer (la receta aplicada se queda). */
        data object Done : Step
        /** Nada funcionó: soltar la aplicada y avisar. */
        data object Failed : Step
        /** El auto se mueve: soltar la aplicada y esperar al siguiente play. */
        data object Wait : Step
    }

    private enum class Phase { IDLE, SAVED, CATALOG, ASK_CATALOG, TRYING, ASK }

    private var phase = Phase.IDLE
    private var candidates = emptyList<String>()
    private val queue = ArrayDeque<String>()
    /**
     * Las ya rechazadas en esta sesión (por la persona o, con [trustsSignal], por la señal): si se pospuso o no
     * contestó, se sigue desde ahí.
     */
    private val rejected = HashSet<String>()
    /** Ya se volvió a probar (o se falló) en este arranque: un [Recipes.FAILED] de la señal no se repite. */
    private var retriedFailed = false

    /** La receta que se está probando o usando; null = ninguna. */
    var current: String? = null
        private set

    /** Espera la señal o la respuesta: otro play no empieza nada. */
    val pending: Boolean get() = phase != Phase.IDLE

    /** Preguntando "¿Se escucha?". */
    val asking: Boolean get() = phase == Phase.ASK || phase == Phase.ASK_CATALOG

    /** La pieza empezó a sonar: [available] son las recetas que se pueden en esta pantalla, en orden. */
    fun play(available: List<String>, catalog: String?): Step {
        if (pending || available.isEmpty()) return Step.Done
        candidates = available
        var saved = store.saved
        // El perfil se guardó con un número que ya no es el de esta pantalla: no dice nada del nuevo.
        if (saved != null && saved.id !in available && Recipes.base(saved.id) == Recipes.PROFILE && available.any { Recipes.base(it) == Recipes.PROFILE }) {
            store.save(null)
            saved = null
        }
        if (saved != null) {
            if (saved.id == Recipes.FAILED && saved.revision < Recipes.REVISION) {
                // Desde ahora es un fallo sin contestar: si nadie responde, una vez por arranque y no en cada play.
                store.save(SavedRecipe(Recipes.FAILED, SavedBy.SIGNAL))
                retriedFailed = true
                restart()
                return next()
            }
            if (saved.id == Recipes.FAILED) {
                // Lo dijo la persona ("No" a la última): ya no se prueba. Si nadie contestó, una vez más por arranque.
                if (saved.by == SavedBy.USER || retriedFailed) return Step.Done
                retriedFailed = true
                restart()
                return next()
            }
            if (saved.id in available) return use(Phase.SAVED, saved.id)
            // Ahora no se puede (p. ej. el perfil de la radio aún no abre): esta vez lo de siempre, sin borrarla.
            return Step.Done
        }
        if (catalog != null && catalog in available && catalog !in rejected) return use(Phase.CATALOG, catalog)
        restart()
        return next()
    }

    /** Lo que dijo Android a los ~2.5 s: [heard] = suena (y no es otra app). */
    fun signal(heard: Boolean): Step {
        val id = current
        return when (phase) {
            Phase.SAVED -> {
                phase = Phase.IDLE
                val s = store.saved ?: return Step.Done
                when {
                    s.by == SavedBy.USER -> Step.Done
                    heard -> Step.Done.also { if (s.fails > 0) store.save(s.copy(fails = 0)) }
                    s.fails + 1 >= MAX_FAILS -> {
                        // Dejó de servir (¿otra versión del firmware?): se olvida y se calibra desde el principio.
                        store.save(null)
                        restart()
                        next()
                    }
                    else -> Step.Done.also { store.save(s.copy(fails = s.fails + 1)) }
                }
            }
            Phase.CATALOG -> if (heard) done(id, SavedBy.CATALOG) else Step.Ask.also { phase = Phase.ASK_CATALOG }
            Phase.TRYING -> when {
                heard -> done(id, SavedBy.SIGNAL)
                trustsSignal && queue.isNotEmpty() -> {
                    id?.let(rejected::add)
                    next()
                }
                else -> Step.Ask.also { phase = Phase.ASK }
            }
            else -> Step.Done
        }
    }

    /**
     * No hay cómo saber si el celular suena (chip propio sin Connect ni AVRCP, reporte E48170) y Android no tiene su audio.
     * Antes se dejaba a medias y el siguiente play empezaba de cero, una y otra vez. Ahora: la guardada se queda sin contar
     * un fallo; con [trustsSignal] (TopWay, FYT: su Bluetooth pasa por Android, que ya habría dicho «suena») la aplicada
     * se queda puesta sin guardar y sin preguntar (quizá el celular aún no suena); en las demás se pregunta «¿Se escucha?».
     */
    fun unknown(): Step = when (phase) {
        Phase.SAVED -> Step.Done.also { phase = Phase.IDLE }
        Phase.CATALOG, Phase.TRYING -> if (trustsSignal) {
            phase = Phase.IDLE
            Step.Done
        } else {
            phase = if (phase == Phase.CATALOG) Phase.ASK_CATALOG else Phase.ASK
            Step.Ask
        }
        else -> Step.Done
    }

    /**
     * La pantalla aceptó la receta pero no está comprobado que así suene (radio TopWay, reporte 22B193): se pregunta. Con
     * la receta ya guardada no: esa ya se comprobó.
     */
    fun doubt(): Step = when (phase) {
        Phase.SAVED -> Step.Done.also { phase = Phase.IDLE }
        Phase.CATALOG -> Step.Ask.also { phase = Phase.ASK_CATALOG }
        Phase.TRYING -> Step.Ask.also { phase = Phase.ASK }
        else -> Step.Done
    }

    /** La respuesta a "¿Se escucha?". */
    fun answer(yes: Boolean): Step {
        val id = current
        if (!asking) return Step.Done
        if (yes) return done(id, SavedBy.USER)
        id?.let(rejected::add)
        if (phase == Phase.ASK_CATALOG) restart()
        return next(answered = true)
    }

    /** Sin respuesta, se pausó o se cambió de método: se deja así, sin guardar nada. */
    fun abort() {
        phase = Phase.IDLE
    }

    /** "Calibrar otra vez": se borra lo guardado y lo rechazado (quien lo usa suelta la receta aplicada). */
    fun reset() {
        store.save(null)
        rejected.clear()
        phase = Phase.IDLE
        current = null
    }

    private fun restart() {
        queue.clear()
        queue.addAll(candidates.filter { it !in rejected })
    }

    private fun use(next: Phase, id: String): Step {
        if (id == Recipes.OPEN_FACTORY && moving()) return wait()
        phase = next
        current = id
        return Step.Apply(id)
    }

    /** [answered] = viene de un "No" de la persona (si ya no queda nada, el fallo es suyo). */
    private fun next(answered: Boolean = false): Step {
        val id = queue.removeFirstOrNull() ?: return failed(answered)
        if (id == Recipes.OPEN_FACTORY && moving()) {
            queue.addFirst(id)
            return wait()
        }
        phase = Phase.TRYING
        current = id
        return Step.Apply(id)
    }

    private fun wait(): Step {
        phase = Phase.IDLE
        current = null
        return Step.Wait
    }

    /**
     * Nada funcionó. Con [answered] lo decidió la persona y queda para siempre; si no (la señal rechazó todo y la
     * pregunta se quedó sin respuesta), queda como de la señal y se vuelve a probar en el siguiente arranque.
     */
    private fun failed(answered: Boolean): Step {
        store.save(SavedRecipe(Recipes.FAILED, if (answered) SavedBy.USER else SavedBy.SIGNAL))
        retriedFailed = true
        phase = Phase.IDLE
        current = null
        return Step.Failed
    }

    private fun done(id: String?, by: SavedBy): Step {
        phase = Phase.IDLE
        if (id != null) store.save(SavedRecipe(id, by))
        return Step.Done
    }

    companion object {
        /** "No" seguidos de la señal con la receta guardada antes de olvidarla. */
        const val MAX_FAILS = 3
    }
}

/** Lo que el catálogo compartido dice para esta pantalla; null = no dice. */
internal data class CatalogRecipe(val bluetooth: String?, val radio: String?)

/**
 * El catálogo de recetas que funcionaron en otras pantallas (`litedash.dev/audio/recipes.json`, estático y
 * revisado a mano): `{"version":1,"recipes":[{"bluetooth","radio"?,"bt"?,"fm"?}]}`. `bluetooth`/`radio` son los
 * paquetes de [FactoryAudio]; una entrada sin `radio` vale para cualquier radio y la que trae `radio` le gana.
 * Ids desconocidos se ignoran (una versión vieja de LiteDash no sabe aplicarlos). `byPlatform` (desde la 1.15.3) trae
 * entradas iguales con `platform` ([android.os.Build.BOARD]) y les gana a las demás: dos pantallas con las mismas apps
 * pueden usar números distintos. Va aparte porque las versiones viejas las aplicarían a todas.
 */
internal object RecipeCatalog {
    fun match(json: String, bluetooth: String, radio: String, platform: String = ""): CatalogRecipe? = runCatching {
        val root = JSONObject(json)
        if (root.optInt("version") != 1) return null
        fun fitting(name: String): List<JSONObject> {
            val list = root.optJSONArray(name) ?: return emptyList()
            return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                .filter { it.optString("bluetooth") == bluetooth && (!it.has("radio") || it.optString("radio") == radio) }
                // Primero las que nombran la radio: le ganan a las que valen para cualquiera.
                .sortedByDescending { it.has("radio") }
        }
        val entries = fitting("byPlatform").filter { platform.isNotEmpty() && it.optString("platform") == platform } + fitting("recipes")
        fun pick(key: String, known: Set<String>) = entries.firstNotNullOfOrNull { e -> e.optString(key).takeIf { Recipes.base(it) in known } }
        CatalogRecipe(pick("bt", Recipes.BLUETOOTH), pick("fm", Recipes.RADIO)).takeIf { it.bluetooth != null || it.radio != null }
    }.getOrNull()
}
