package com.irvingguerra.litedash.feature.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Los botones propios de la música de fábrica de dos familias, que no atiende la tecla de play ni tiene sesión (reporte
 * 68EAD2, NWD: «receptor=no sesión=no» en cada orden): se intentan primero ([withFactoryButtons]), solo con esas apps y solo
 * si no hay otra vía ([needsFactoryButtons]).
 * - FYT, `com.syu.music`: una acción a su servicio.
 * - NWD, `com.nwd.android.music.ui`: el aviso de los botones de su widget, si su receptor existe y está abierto. Sin
 *   confirmar en ninguna pantalla.
 * Si no lo aceptan, la orden sigue por donde iba antes. Play y pausa son la misma orden, que alterna.
 */
internal class FactoryMusicButtons(private val context: Context, private val trace: (String) -> Unit) {
    // Los lee también el reporte, en otro hilo.
    @Volatile private var sent = 0
    @Volatile private var refused = 0
    /** La última app a la que se le mandó o se intentó. */
    @Volatile private var last: String? = null

    /** Por dónde se le manda a [pkg]; null = no es una de estas apps o esta versión no lo trae. */
    fun pathOf(pkg: String?): ButtonPath? = buttonPath(pkg, ::receiverOpen)

    /** Manda [command] a [pkg]; false = no se pudo (la orden sigue por el camino de siempre). */
    fun send(pkg: String, command: Command): Boolean {
        last = pkg
        val problem = when (pathOf(pkg) ?: return false) {
            ButtonPath.SERVICE -> runCatching {
                context.startService(Intent(fytAction(command)).setComponent(ComponentName(FYT_MUSIC, FYT_SERVICE)))
            }.fold({ if (it == null) "no está su servicio" else null }, { it.javaClass.simpleName })
            ButtonPath.RECEIVER -> runCatching {
                context.sendBroadcast(
                    Intent(NWD_ACTION).setComponent(ComponentName(NWD_MUSIC, NWD_RECEIVER)).putExtra(NWD_EXTRA, nwdCode(command))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                )
            }.exceptionOrNull()?.javaClass?.simpleName
        }
        if (problem == null) sent++ else {
            refused++
            trace("botones de $pkg: ${command.label} no se pudo ($problem), sigue como siempre")
        }
        return problem == null
    }

    /** Para el reporte: el camino de la app elegida ([preferred]) o de la última a la que se le mandó; null = no es de estas. */
    fun describe(preferred: String?): String? {
        val pkg = preferred?.takeIf { it == FYT_MUSIC || it == NWD_MUSIC } ?: last ?: return null
        return "Botones de la música de fábrica $pkg: ${pathOf(pkg)?.label ?: "como siempre (sin su receptor abierto)"}, mandadas=$sent, sin aceptar=$refused"
    }

    private fun receiverOpen(): Boolean = runCatching {
        context.packageManager.getReceiverInfo(ComponentName(NWD_MUSIC, NWD_RECEIVER), 0).let { it.exported && it.enabled }
    }.getOrDefault(false)

    companion object {
        const val FYT_MUSIC = "com.syu.music"
        private const val FYT_SERVICE = "com.syu.music.MService"
        const val NWD_MUSIC = "com.nwd.android.music.ui"
        /** Con las erratas de la app: así se llama. */
        private const val NWD_RECEIVER = "com.visualframe.nwdmusic.SLMusicWidegtButtonReveiver"
        private const val NWD_ACTION = "com.nwd.action.music.on_widget_button_click"
        private const val NWD_EXTRA = "extra_button"

        internal fun fytAction(command: Command): String = when (command) {
            Command.PLAY, Command.PAUSE -> "com.syu.music.playpause"
            Command.NEXT -> "com.syu.music.next"
            Command.PREVIOUS -> "com.syu.music.prev"
        }

        internal fun nwdCode(command: Command): Int = when (command) {
            Command.NEXT -> 0
            Command.PREVIOUS -> 1
            Command.PLAY, Command.PAUSE -> 2
        }
    }
}

/** Cómo recibe órdenes una música de fábrica ([FactoryMusicButtons]). */
internal enum class ButtonPath(val label: String) {
    SERVICE("por su servicio"),
    RECEIVER("por el aviso de su widget"),
}

/** El camino de [pkg]: solo las dos apps conocidas; la de NWD, si su receptor existe y está abierto ([receiverOpen]). */
internal fun buttonPath(pkg: String?, receiverOpen: () -> Boolean): ButtonPath? = when (pkg) {
    FactoryMusicButtons.FYT_MUSIC -> ButtonPath.SERVICE
    FactoryMusicButtons.NWD_MUSIC -> ButtonPath.RECEIVER.takeIf { receiverOpen() }
    else -> null
}

/**
 * ¿Hacen falta los botones de fábrica? Solo si la app no tiene otra vía: ni sesión que anuncie la orden ([session]) ni
 * receptor de teclas ([receiver]). Mandarlos casi siempre «funciona» aunque la app los ignore, así que no deben tapar a
 * lo que ya servía (68EAD2 no tenía ninguna de las dos).
 */
internal fun needsFactoryButtons(session: Boolean, receiver: Boolean): Boolean = !session && !receiver

/** [plan] con los botones de fábrica por delante (detrás del celular, si la orden es para él); lo demás queda de respaldo. */
internal fun withFactoryButtons(plan: Plan): Plan {
    val (phone, rest) = plan.route.partition { it == Channel.PHONE }
    return plan.copy(route = phone + Channel.FACTORY + rest)
}

/**
 * ¿La música de fábrica ya suena, y un play (que alterna) la pausaría? Lo dice su sesión ([session]) o que Android tenga
 * audio ([audio]) sin que sea de otra app ([others]) ni del celular ([phone]: el Bluetooth de FYT pasa por Android y no
 * tiene sesión); esto último solo si se pueden leer las sesiones ([readable]): si no, no se sabe de quién es.
 */
internal fun factoryMusicSounds(session: Boolean, audio: Boolean, others: Boolean, readable: Boolean, phone: Boolean): Boolean =
    session || readable && audio && !others && !phone

/**
 * ¿Se manda la pausa por los botones de fábrica? Alternan, así que solo si consta que suena.
 * - FYT ([ButtonPath.SERVICE]): su audio pasa por Android; se manda si hay [audio] y no es de otra app ([others]).
 * - NWD ([ButtonPath.RECEIVER]): su audio puede ir por el chip y Android no lo ve; se manda la que pide la persona y no
 *   la [automatic] (al cambiar de método arrancaría la música encima de la fuente nueva).
 */
internal fun pauseByButtons(path: ButtonPath, audio: Boolean, others: Boolean, automatic: Boolean): Boolean = when (path) {
    ButtonPath.SERVICE -> audio && !others
    ButtonPath.RECEIVER -> !automatic
}
