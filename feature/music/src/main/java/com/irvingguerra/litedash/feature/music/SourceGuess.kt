package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Intent

/** Palabras con las que se reconoce la app de radio de la pantalla (en el paquete o en el nombre). */
private val RADIO_WORDS = listOf("radio", "fm")

/**
 * Adivina, una vez, la app de radio de la pantalla: entre las del sistema que atienden el botón de
 * play y se pueden abrir, la que lleva "radio" o "fm" en el paquete o en el nombre. Solo si hay una
 * sola candidata (si hay dudas, mejor nada: se elige en Ajustes → Apps → Radio). El Bluetooth no se
 * adivina: [bluetoothApp] ya usa la app de marca instalada (adivinar por nombre enlazó ZLink en una
 * TopWay). Corre en un hilo aparte (son varias consultas al sistema); el resultado se guarda en el principal.
 */
internal fun MusicRepository.guessSources() {
    val launchable = runCatching {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())
    val players = mediaButtonReceivers().map { it.packageName }.distinct()
        .filter { it != context.packageName && it in launchable && isSystemApp(context, it) }
    val radio = players.filter { pkg -> RADIO_WORDS.any { it in tokens(pkg, appLabel(pkg)) } }.singleOrNull() ?: return
    mainHandler.post { if (SourceKind.RADIO !in sourceApps) setSource(SourceKind.RADIO, radio) }
}

/**
 * Adivina, una vez, la radio que vive dentro de otra app de fábrica ([radioScreenOf]: `com.ts.MainUI` de las 8227L/AC8257,
 * issues #58 y #81). Su nombre es el del Bluetooth, así que [guessSources] no la ve y la pieza Radio se quedaba sin app
 * (la gente instalaba atajos de otra tienda para abrir su radio). Solo si su pantalla de radio existe y se puede abrir
 * desde fuera, y solo si aún no hay radio enlazada (no pisa lo que el usuario eligió). Corre aparte de [guessSources]
 * con su propia marca para que también llegue a quien ya pasó por la adivinanza normal.
 */
internal fun MusicRepository.guessRadioScreen() {
    val pm = context.packageManager
    val radio = radioScreenApp { pkg, screen ->
        runCatching { pm.getActivityInfo(ComponentName(pkg, screen), 0).let { it.exported && it.enabled } }.getOrDefault(false)
    } ?: return
    mainHandler.post {
        if (SourceKind.RADIO in sourceApps) return@post
        trace("radio de fábrica dentro de $radio: se enlaza su pantalla de radio")
        setSource(SourceKind.RADIO, radio)
    }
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
    mainHandler.post {
        store.edit().putBoolean(KEY_TOPWAY_RADIO_GUESSED, true).apply()
        if (radio == null || SourceKind.RADIO in sourceApps) return@post
        trace("radio de fábrica TopWay: se enlaza $radio")
        setSource(SourceKind.RADIO, radio)
    }
}

/** La radio de fábrica de una TopWay ([link] = trae su enlace) si está entre las apps del sistema con pantalla ([system]). */
internal fun topWayRadioApp(link: Boolean, system: Set<String>): String? = TopWayRadio.PACKAGE.takeIf { link && it in system }

/** La búsqueda cuenta como hecha: no es TopWay, o Android sí dio sus apps (toda pantalla trae alguna; vacío = la consulta falló). */
internal fun topWayGuessDone(link: Boolean, system: Set<String>): Boolean = !link || system.isNotEmpty()

/** Palabras sueltas del paquete y del nombre, en minúsculas ("com.syu.bt" → com, syu, bt). */
internal fun MusicRepository.tokens(pkg: String, label: String): Set<String> =
    (pkg.split('.') + label.split(Regex("[^\\p{L}\\p{N}]+"))).map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()
