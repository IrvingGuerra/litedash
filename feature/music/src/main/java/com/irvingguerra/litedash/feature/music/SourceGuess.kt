package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager

/**
 * Las búsquedas de la radio de la pantalla, en el orden en que se hacen: primero las de la marca, al final la que adivina por
 * el nombre. Con dos apps que sirven se queda siempre la de la marca.
 */
internal enum class RadioGuess(val search: (MusicRepository) -> Unit, private val isPending: (SharedPreferences) -> Boolean) {
    FAMILY(MusicRepository::guessFamilyRadios, { FamilyRadio.pending(it).isNotEmpty() }),
    TOPWAY(MusicRepository::guessTopWayRadio, { !it.getBoolean(KEY_TOPWAY_RADIO_GUESSED, false) }),
    SCREEN(MusicRepository::guessRadioScreen, { !it.getBoolean(KEY_RADIO_SCREEN_GUESSED, false) }),
    NAME(MusicRepository::guessSources, { !it.getBoolean(KEY_SOURCES_GUESSED, false) }),
    ;

    companion object {
        /** Las que aún no se hacen en esta pantalla. */
        fun pending(store: SharedPreferences): List<RadioGuess> = entries.filter { it.isPending(store) }
    }
}

/** Palabras con las que se reconoce la app de radio de la pantalla (en el paquete o en el nombre). */
private val RADIO_WORDS = listOf("radio", "fm")

/**
 * Adivina, una vez, la app de radio de la pantalla: entre las del sistema que atienden el botón de
 * play y se pueden abrir, la que lleva "radio" o "fm" en el paquete o en el nombre. Solo si hay una
 * sola candidata (si hay dudas, mejor nada: se elige en Ajustes → Apps → Radio). El Bluetooth no se
 * adivina: [bluetoothApp] ya usa la app de marca instalada (adivinar por nombre enlazó ZLink en una
 * TopWay). Corre fuera del hilo principal (son varias consultas al sistema; [RadioGuess]); el resultado se guarda en el principal ([guessed]).
 */
internal fun MusicRepository.guessSources() {
    val launchable = runCatching {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())
    val buttons = queryMediaButtons()
    if (!sourceGuessDone(launchable, buttons != null)) return
    val players = buttons.orEmpty().map { it.packageName }.distinct()
        .filter { it != context.packageName && it in launchable && isSystemApp(context, it) }
    val radio = players.filter { pkg -> RADIO_WORDS.any { it in tokens(pkg, appLabel(pkg)) } }.singleOrNull()
    guessed(KEY_SOURCES_GUESSED, radio)
}

/** Android contestó: dio las apps que se abren (siempre hay alguna, vacío = falló) y las del botón de play ([buttons]). */
internal fun sourceGuessDone(launchable: Set<String>, buttons: Boolean): Boolean = launchable.isNotEmpty() && buttons

/**
 * Una búsqueda de la radio de fábrica terminó y Android contestó: se marca hecha ([key]; en otra pantalla se repite,
 * [forgetOtherScreen]) y, si halló una [radio] y aún no hay enlazada (no pisa lo que el usuario eligió), se enlaza.
 */
private fun MusicRepository.guessed(key: String, radio: String?, note: String? = null) {
    mainHandler.post {
        store.edit().putBoolean(key, true).apply()
        val found = radioToLink(radio, linked = SourceKind.RADIO in sourceApps) ?: return@post
        note?.let(::trace)
        setSource(SourceKind.RADIO, found)
    }
}

/** La radio hallada ([found]) solo si aún no hay enlazada ([linked]): nunca pisa lo que el usuario eligió. */
internal fun radioToLink(found: String?, linked: Boolean): String? = found.takeUnless { linked }

/**
 * Adivina, una vez, la radio que vive dentro de otra app de fábrica ([radioScreenOf]: `com.ts.MainUI` de las 8227L/AC8257,
 * issues #58 y #81). Su nombre es el del Bluetooth, así que [guessSources] no la ve y la pieza Radio se quedaba sin app
 * (la gente instalaba atajos de otra tienda para abrir su radio). Solo si su pantalla de radio existe y se puede abrir
 * desde fuera, y solo si aún no hay radio enlazada (no pisa lo que el usuario eligió). Va con su
 * propia marca para que también llegue a quien ya pasó por la adivinanza normal.
 */
internal fun MusicRepository.guessRadioScreen() {
    val pm = context.packageManager
    val radio = runCatching {
        radioScreenApp { pkg, screen ->
            // Que no exista es una respuesta; cualquier otro error, no: se intenta la próxima vez.
            try {
                pm.getActivityInfo(ComponentName(pkg, screen), 0).let { it.exported && it.enabled }
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }.getOrElse { return }
    guessed(KEY_RADIO_SCREEN_GUESSED, radio, "radio de fábrica dentro de $radio: se enlaza su pantalla de radio")
}

/**
 * Adivina, una vez, la radio de las TopWay (`com.tw.radio`): no trae receptor del botón de play, así que [guessSources] no
 * la ve y la pieza Radio se quedaba sin app; además, sin radio enlazada no se abre su perfil, nadie sabe que la FM suena
 * y el Bluetooth le quitaba el audio (reporte 5D6B0F). Solo en pantallas con el enlace de TopWay y solo si aún no hay
 * radio enlazada (no pisa lo que el usuario eligió). Con su propia marca, para que llegue a quien ya pasó por las otras; se pone
 * al terminar y solo si Android contestó ([topWayGuessDone]): si no, se intenta la próxima vez.
 */
internal fun MusicRepository.guessTopWayRadio() {
    val link = TopWayRadio.available
    val system = if (link) FactoryAudio.systemLaunchable(context) else emptySet()
    if (!topWayGuessDone(link, system)) return
    val radio = topWayRadioApp(link, system)
    guessed(KEY_TOPWAY_RADIO_GUESSED, radio, "radio de fábrica TopWay: se enlaza $radio")
}

/** La radio de fábrica de una TopWay ([link] = trae su enlace) si está entre las apps del sistema con pantalla ([system]). */
internal fun topWayRadioApp(link: Boolean, system: Set<String>): String? = TopWayRadio.PACKAGE.takeIf { link && it in system }

/** La búsqueda cuenta como hecha: no es TopWay, o Android sí dio sus apps (toda pantalla trae alguna; vacío = la consulta falló). */
internal fun topWayGuessDone(link: Boolean, system: Set<String>): Boolean = !link || system.isNotEmpty()

/**
 * Las demás radios de fábrica que la adivinanza por nombre no ve: si la pantalla trae [signal] (un paquete que solo tiene
 * esa familia), su radio es [pkg]. Enlazarla solo la deja como si el usuario la eligiera; con perfil ([FactoryRadioKind])
 * se controla y, sin él (Jancar, FYT), se abre.
 * - NWD, Jancar y FYT: sin receptor del botón de play (reportes 71B2B2, 916506, AC04AE).
 * - HCN: sí lo tiene, pero su paquete (`autoradio`) no trae la palabra suelta y su nombre va en el idioma de la pantalla: con
 *   «Rádio», en ucraniano o en persa no coincidía con [RADIO_WORDS] (reporte 17CF2A). Su señal es la misma app, como en
 *   [HeadUnit.detect].
 */
internal enum class FamilyRadio(val label: String, val signal: String, val pkg: String) {
    NWD("NWD", NwdRadio.KERNEL_PACKAGE, NwdRadio.PACKAGE),
    HCN("HCN", HcnRadio.PACKAGE, HcnRadio.PACKAGE),
    JANCAR("Jancar", "com.jancar.bluetooth", "com.jancar.radio"),
    FYT("FYT", "com.syu.ms", "com.syu.radio"),
    ;

    /** Ya se buscó en esta pantalla; como [KEY_SOURCES_GUESSED]. */
    val key = "${name.lowercase()}_radio_guessed"

    companion object {
        /** Las que aún no se buscan en esta pantalla. */
        fun pending(store: SharedPreferences): List<FamilyRadio> = entries.filter { !store.getBoolean(it.key, false) }
    }
}

/**
 * Adivina, una vez por familia, la radio de fábrica de [FamilyRadio], igual que [guessTopWayRadio]: solo una app del sistema
 * con pantalla y solo si aún no hay radio enlazada. Si Android no contestó, se intenta la próxima vez.
 */
internal fun MusicRepository.guessFamilyRadios() {
    val system = FactoryAudio.systemLaunchable(context)
    if (system.isEmpty()) return
    for (family in FamilyRadio.pending(store)) {
        val present = try {
            context.packageManager.getPackageInfo(family.signal, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            continue
        }
        guessed(family.key, familyRadioApp(family, present, system), "radio de fábrica ${family.label}: se enlaza ${family.pkg}")
    }
}

/** La radio de [family] si la pantalla trae su señal ([present]) y la app está entre las del sistema con pantalla ([system]). */
internal fun familyRadioApp(family: FamilyRadio, present: Boolean, system: Set<String>): String? =
    family.pkg.takeIf { present && it in system }

/** Palabras sueltas del paquete y del nombre, en minúsculas ("com.syu.bt" → com, syu, bt). */
internal fun MusicRepository.tokens(pkg: String, label: String): Set<String> =
    (pkg.split('.') + label.split(Regex("[^\\p{L}\\p{N}]+"))).map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()
