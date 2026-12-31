package com.irvingguerra.litedash

import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.location.LocationManager
import android.media.AudioDeviceCallback
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.irvingguerra.litedash.core.ui.CardOrBare
import com.irvingguerra.litedash.core.ui.Radius
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Icon
import com.irvingguerra.litedash.core.ui.IconButton
import com.irvingguerra.litedash.core.ui.Icons
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.OnSolid
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.TilePadding
import com.irvingguerra.litedash.core.ui.Typography
import com.irvingguerra.litedash.feature.music.FactoryAudio
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Avisos del sistema para LiteDash: escucha solo mientras se ve (con otra app al frente, nada). */
private fun Context.listen(receiver: BroadcastReceiver, action: String) =
    ContextCompat.registerReceiver(this, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)

/**
 * Volumen de la música en la barra: un solo botón (bocina con el nivel). Al tocarlo flota su barra
 * hacia arriba (+ barra −; a un lado en la barra lateral) y se cierra sola a los [VOLUME_OPEN_MS] sin
 * tocarla o al tocar fuera. Con el volumen por tecla ([SystemVolume.byKey]) la barra no se arrastra y solo sale si hay
 * un nivel que enseñar; con «Tecla de volumen» elegida hay además botón de silencio.
 */
@Composable
fun Volume(buttonSize: Dp, vertical: Boolean = false) {
    val c = LocalColors.current
    val volume = rememberVolumeLevel()
    val level = volume.shown
    val max = volume.shownMax
    // Por tecla no hay nivel que leer, salvo en NWD con el volumen de su MCU (se arrastra cuando ya obedeció).
    val known = volume.known
    var open by remember { mutableStateOf(false) }
    // Cada cambio reinicia la cuenta para cerrarse.
    var touched by remember { mutableIntStateOf(0) }
    // Con el inicio tapado (estacionado, el auto en grande) no se ve: la barra flotante se cierra.
    val covered = LocalHomeCovered.current
    LifecycleStartEffect(covered) {
        if (covered) open = false
        onStopOrDispose { open = false }
    }
    LaunchedEffect(open, touched) {
        if (open) {
            delay(VOLUME_OPEN_MS)
            open = false
        }
    }
    // El cambio se hace en otro hilo; el nivel de verdad llega por el aviso del sistema.
    fun adjust(direction: Int) {
        touched++
        volume.adjust(direction)
    }
    fun set(fraction: Float) {
        touched++
        volume.set(fraction)
    }
    val label = stringResource(R.string.bar_item_volume)
    // Dónde está la bocina en la ventana: de ahí se acomoda la barra flotante.
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Box(
        Modifier
            .size(buttonSize)
            .onGloballyPositioned { anchor = it.boundsInWindow() }
            .clip(CircleShape)
            .background(if (open) c.surfaceHigh else Color.Transparent)
            .clickable { open = !open }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.volume, c.text, buttonSize * 0.45f)
        // El nivel en chico, en la esquina de la bocina (no con volumen fijo).
        if (known) Label(
            level.toString(),
            Typography.small.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            c.textMuted,
            maxLines = 1,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = buttonSize * 0.14f, bottom = buttonSize * 0.12f),
        )
    }
    // Flota encima de la barra (o a un lado de la lateral): no le quita lugar a las apps. Cubre toda la
    // ventana con un fondo transparente: tocar fuera solo la cierra (no abre lo que haya abajo). No
    // toma el enfoque: las teclas del volante siguen llegando a LiteDash.
    if (open) Popup(popupPositionProvider = WholeWindow, properties = PopupProperties(focusable = false)) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { open = false } }) {
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val pill = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val (x, y) = if (vertical) {
                                // A la derecha de la bocina, o a la izquierda si no cabe.
                                val right = anchor.right.roundToInt()
                                (if (right + pill.width <= constraints.maxWidth) right else anchor.left.roundToInt() - pill.width) to
                                    anchor.center.y.roundToInt() - pill.height / 2
                            } else {
                                anchor.center.x.roundToInt() - pill.width / 2 to anchor.top.roundToInt() - pill.height
                            }
                            pill.place(x.coerceIn(0, maxOf(0, constraints.maxWidth - pill.width)), y.coerceIn(0, maxOf(0, constraints.maxHeight - pill.height)))
                        }
                    }
                    .padding(6.dp)
                    .shadow(12.dp, RoundedCornerShape(Radius.card))
                    .clip(RoundedCornerShape(Radius.card))
                    // Siempre lisa: flota sobre lo que sea y, con las tarjetas de vidrio, el gris de la barra es translúcido
                    // (no se leía). Los colores de adentro siguen siendo los de la barra.
                    .background(if (c.surfaceHigh.alpha < 1f) c.surface else c.surfaceHigh)
                    .border(1.dp, c.line, RoundedCornerShape(Radius.card))
                    // Tocar dentro de la píldora (fuera de sus botones) no la cierra.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconButton(Icons.plus, { adjust(AudioManager.ADJUST_RAISE) }, size = 48.dp, label = stringResource(R.string.wheel_volume_up))
                if (known) {
                    VolumeBar(
                        level.toFloat() / max, ::set, horizontal = false, thickness = 14.dp, label = label,
                        modifier = Modifier.width(48.dp).height(VOLUME_BAR_LENGTH), enabled = volume.draggable,
                    )
                    OnSolid { Label(level.toString(), Typography.subtitle, maxLines = 1, modifier = Modifier.padding(vertical = 4.dp)) }
                }
                IconButton(Icons.minus, { adjust(AudioManager.ADJUST_LOWER) }, size = 48.dp, label = stringResource(R.string.wheel_volume_down))
                // Con «Tecla de volumen» no se puede arrastrar a cero: el silencio va con su tecla (#136).
                if (volume.chosenKey) IconButton(Icons.mute, { adjust(AudioManager.ADJUST_TOGGLE_MUTE) }, size = 48.dp, label = stringResource(R.string.wheel_mute))
            }
        }
    }
}

/**
 * El nivel de la música, con el mismo cálculo para la barra y el widget (cada uno tiene el suyo y escucha por su
 * cuenta). Escucha los cambios del sistema solo mientras el inicio se ve; con el volumen por tecla
 * ([SystemVolume.byKey]) la barra solo se ve (y solo si hay un nivel que enseñar).
 */
@Stable
private class VolumeLevel(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var level by mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    var fixed by mutableStateOf(SystemVolume.byKeyNow(app))
    /** Pantalla NWD: el volumen que se oye lo lleva su MCU ([McuVolume]); null = no se sabe. */
    var nwd by mutableStateOf(SystemVolume.nwdNow())
    private var mcu by mutableStateOf<McuVolume?>(null)

    /** Lo que se enseña: el del MCU si se sabe (TopWay por su enlace, NWD por sus ajustes), si no el de Android. */
    private val chip: McuVolume? get() = TopWayVolume.chip ?: mcu
    val shown: Int get() = chip?.level ?: level
    val shownMax: Int get() = chip?.max ?: max
    /** Por tecla porque el usuario lo eligió y Android sí lleva un nivel: se enseña (solo se ve) ([showsAndroidLevel]). */
    var androidLevel by mutableStateOf(false)
        private set
    /** El usuario eligió «Tecla de volumen»: además de + y − hay botón de silencio (#136). */
    var chosenKey by mutableStateOf(false)
        private set

    /** Vuelve a decidir cómo se ve, con lo elegido y la familia que ya se sepa. */
    fun decide(byKey: Boolean) {
        val choice = VolumeKeys.chosen(app)
        fixed = byKey
        nwd = SystemVolume.nwdNow()
        if (nwd) NwdVolume.load(app)
        chosenKey = choice == VolumeKeys.KEY
        androidLevel = showsAndroidLevel(choice, audio.isVolumeFixed, nwd)
        refresh()
    }
    /** Hay un nivel que enseñar (por tecla solo si el MCU lo dice o si el de Android sigue a la tecla). */
    val known: Boolean get() = !fixed || chip != null || androidLevel

    private val main = Handler(Looper.getMainLooper())
    private val reread = Runnable { refresh() }

    fun refresh() {
        level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        // Con un nivel pedido al MCU sin comprobar, lo que anote mientras no regresa la barra.
        if (nwd && !NwdVolume.pending) mcu = McuVolume.read(app)
    }

    /** Se arrastra: el nivel es de Android, o el MCU de la NWD ya obedeció ([NwdVolume]). */
    val draggable: Boolean get() = !fixed || (nwd && mcu != null && NwdVolume.obeys)

    /** NWD: [target] al MCU; si no lo confirma, [otherwise] (el toque no se pierde). False = no se le puede pedir. */
    private fun askNwd(target: Int, otherwise: (() -> Unit)?): Boolean {
        val now = mcu?.takeIf { nwd } ?: return false
        if (!NwdVolume.set(app, now, target) { confirmed ->
                refresh()
                if (!confirmed) otherwise?.invoke()
            }) return false
        mcu = now.copy(level = target.coerceIn(0, now.max))
        return true
    }

    /** Como antes: Android o la tecla, y en NWD se vuelve a leer lo que anota su MCU (tarda). */
    private fun adjustBySystem(direction: Int) {
        SystemVolume.adjust(app, direction)
        if (nwd) for (ms in MCU_REREAD_MS) main.postDelayed(reread, ms)
    }

    fun adjust(direction: Int) {
        // TopWay: + y − van a su chip, que es el que se oye; si no lo confirma, el toque va por Android como antes.
        val step = when (direction) {
            AudioManager.ADJUST_RAISE -> 1
            AudioManager.ADJUST_LOWER -> -1
            else -> 0
        }
        val topWay = TopWayVolume.chip
        if (step != 0 && topWay != null && TopWayVolume.set(topWay.level + step) { SystemVolume.adjust(app, direction) }) return
        // NWD: igual, a su MCU por su servicio de ajustes; si no lo confirma, la tecla de siempre.
        val nwdLevel = mcu?.level
        if (step != 0 && fixed && nwdLevel != null && askNwd(nwdLevel + step) { adjustBySystem(direction) }) return
        adjustBySystem(direction)
    }

    fun set(fraction: Float) {
        val topWay = TopWayVolume.chip
        if (topWay != null && TopWayVolume.set((fraction * topWay.max + 0.5f).toInt())) return
        val nwdMax = mcu?.max
        if (fixed) {
            // Por tecla solo se arrastra con el MCU de una NWD que ya obedeció.
            if (draggable && nwdMax != null) askNwd((fraction * nwdMax + 0.5f).toInt(), null)
            return
        }
        val target = (fraction * max + 0.5f).toInt().coerceIn(0, max)
        if (target == level) return
        SystemVolume.set(app, target)
        level = target
    }
}

@Composable
private fun rememberVolumeLevel(): VolumeLevel {
    val context = LocalContext.current
    val volume = remember(context) { VolumeLevel(context) }
    val covered = LocalHomeCovered.current
    LifecycleStartEffect(volume, covered, volume.nwd) {
        if (covered) return@LifecycleStartEffect onStopOrDispose {}
        volume.refresh()
        // TopWay: el volumen que se oye es el de su chip; se sigue (y se anota para el reporte) mientras esto se vea.
        TopWayVolume.acquire(context)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = volume.refresh()
        }
        context.listen(receiver, VOLUME_CHANGED)
        // Silenciar no mueve el nivel: Android lo avisa aparte.
        context.listen(receiver, MUTE_CHANGED)
        // NWD: su MCU avisa por sus propios avisos (de otras apps: por eso este registro va exportado) y anota el nivel
        // en los ajustes del sistema.
        val nwd = volume.nwd
        val observer = if (!nwd) null else object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = volume.refresh()
        }
        if (observer != null) {
            runCatching { context.contentResolver.registerContentObserver(Settings.System.getUriFor(McuVolume.LEVEL), false, observer) }
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter().apply { McuVolume.ACTIONS.forEach(::addAction) }, ContextCompat.RECEIVER_EXPORTED,
            )
        }
        onStopOrDispose {
            TopWayVolume.release()
            context.unregisterReceiver(receiver)
            if (observer != null) context.contentResolver.unregisterContentObserver(observer)
        }
    }
    // Por tecla (elegida, volumen fijo o pantalla NWD): + y −; barra y número solo si hay un nivel que enseñar. La familia de la pantalla se busca
    // una vez y fuera del hilo principal; mientras, lo que ya se sepa.
    val fixed by produceState(SystemVolume.byKeyNow(context), VolumeKeys.version) {
        value = withContext(Dispatchers.IO) { SystemVolume.byKey(context) }
        // La familia ya se sabe: con «Tecla» elegida el valor no cambia y el efecto de abajo no volvería a correr.
        volume.decide(value)
    }
    LaunchedEffect(fixed, VolumeKeys.version) { volume.decide(fixed) }
    return volume
}

/**
 * El widget Volumen: la barra de la música siempre a la vista, acostada o de pie según lo que mida.
 * Con el volumen por tecla solo quedan + y −, como en la barra. Acomodando el inicio ([editing]) no se toca.
 */
@Composable
fun VolumeTile(data: String, editing: Boolean) {
    val volume = rememberVolumeLevel()
    val level = volume.shown
    val max = volume.shownMax
    val up = stringResource(R.string.wheel_volume_up)
    val down = stringResource(R.string.wheel_volume_down)
    val label = stringResource(R.string.bar_item_volume)
    val buttons = WidgetFlags.on(data, WidgetFlags.BUTTONS)
    val number = WidgetFlags.value(data, WidgetFlags.NUMBER)
        ?.takeIf { it == WidgetFlags.NUMBER_START || it == WidgetFlags.NUMBER_END || it == WidgetFlags.NUMBER_OFF }
        ?: WidgetFlags.NUMBER_END
    val thickness = when (WidgetFlags.value(data, WidgetFlags.BAR)) {
        WidgetFlags.BAR_THIN -> 8.dp
        WidgetFlags.BAR_THICK -> 22.dp
        else -> 14.dp
    }
    CardOrBare(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // En una fila o una columna el aire de siempre se come la barra: ahí va más pegada a la orilla.
            val pad = if (minOf(maxWidth, maxHeight) < 48.dp) 2.dp else TilePadding
            val horizontal = maxWidth >= maxHeight
            val innerW = maxWidth - pad * 2
            val innerH = maxHeight - pad * 2
            val barThickness = minOf(thickness, (if (horizontal) innerH else innerW) - 2.dp).coerceAtLeast(4.dp)
            val buttonsFit = if (horizontal) innerW >= 96.dp else innerH >= 112.dp
            val numberFit = if (horizontal) innerW >= 64.dp else innerH >= 64.dp
            val showButtons = (buttons || volume.fixed) && buttonsFit
            // Con el volumen por tecla y sin lugar para botones, el número es lo único que puede quedar (sin nivel del MCU,
            // ni eso: no hay qué enseñar).
            val showNumber = numberFit && (if (!volume.known) false else if (volume.fixed && !showButtons) true else number != WidgetFlags.NUMBER_OFF)
            val showBar = volume.known
            // El del MCU solo se ve: no se arrastra.
            val drag = !editing && volume.draggable
            val buttonSize = minOf(44.dp, if (horizontal) innerH else innerW)
            // Con «Tecla de volumen» no se puede arrastrar a cero: el silencio va con su tecla, si cabe junto a + y − (#136).
            val showMute = volume.chosenKey && showButtons && (if (horizontal) innerW else innerH) >= MUTE_FITS
            val mute = stringResource(R.string.wheel_mute)
            Box(Modifier.fillMaxSize().padding(pad)) {
                if (horizontal) Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    if (showMute) IconButton(Icons.mute, { volume.adjust(AudioManager.ADJUST_TOGGLE_MUTE) }, size = buttonSize, label = mute)
                    if (showButtons) IconButton(Icons.minus, { volume.adjust(AudioManager.ADJUST_LOWER) }, size = buttonSize, label = down)
                    if (showNumber && number == WidgetFlags.NUMBER_START) Label(level.toString(), Typography.subtitle, maxLines = 1)
                    if (showBar) VolumeBar(
                        level.toFloat() / max, volume::set, horizontal = true, thickness = barThickness, label = label,
                        modifier = Modifier.weight(1f).fillMaxHeight(), enabled = drag,
                    )
                    if (showNumber && number != WidgetFlags.NUMBER_START) Label(level.toString(), Typography.subtitle, maxLines = 1)
                    if (showButtons) IconButton(Icons.plus, { volume.adjust(AudioManager.ADJUST_RAISE) }, size = buttonSize, label = up)
                } else Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    if (showButtons) IconButton(Icons.plus, { volume.adjust(AudioManager.ADJUST_RAISE) }, size = buttonSize, label = up)
                    if (showNumber && number != WidgetFlags.NUMBER_START) Label(level.toString(), Typography.subtitle, maxLines = 1)
                    if (showBar) VolumeBar(
                        level.toFloat() / max, volume::set, horizontal = false, thickness = barThickness, label = label,
                        modifier = Modifier.weight(1f).fillMaxWidth(), enabled = drag,
                    )
                    if (showNumber && number == WidgetFlags.NUMBER_START) Label(level.toString(), Typography.subtitle, maxLines = 1)
                    if (showButtons) IconButton(Icons.minus, { volume.adjust(AudioManager.ADJUST_LOWER) }, size = buttonSize, label = down)
                    if (showMute) IconButton(Icons.mute, { volume.adjust(AudioManager.ADJUST_TOGGLE_MUTE) }, size = buttonSize, label = mute)
                }
            }
        }
    }
}

/** La capa de la barra del volumen ocupa toda la ventana desde su esquina (la píldora se acomoda adentro). */
private object WholeWindow : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
}

/** Posición de [offset] en una barra de [length]: de izquierda a derecha o, de pie, de abajo hacia arriba. */
internal fun volumeFraction(offset: Float, length: Int, horizontal: Boolean): Float {
    val f = offset / length.coerceAtLeast(1)
    return (if (horizontal) f else 1f - f).coerceIn(0f, 1f)
}

/**
 * Un toque o arrastre sobre la barra del volumen. El primer contacto NO cambia nada (#76: al dejar presionado para
 * acomodar el inicio, el volumen saltaba de 15 a 9): cambia al soltar un toque corto o al empezar a arrastrar de
 * verdad (más allá de [slop]). Si otro gesto se queda con el dedo (dejar presionado consume los eventos), se cancela.
 */
internal class VolumeTouch(private val slop: Float, private val start: Offset) {
    var dragging = false
        private set
    private var cancelled = false

    /** El dedo se movió a [position]: true si ya arrastra y el volumen debe seguirlo. */
    fun move(position: Offset, consumed: Boolean): Boolean {
        if (cancelled) return false
        if (!dragging) {
            if (consumed) {
                cancelled = true
                return false
            }
            if ((position - start).getDistance() <= slop) return false
            dragging = true
        }
        return true
    }

    /** El dedo se levantó: true si fue un toque corto que debe poner el volumen donde se tocó. */
    fun up(consumed: Boolean): Boolean = !cancelled && !dragging && !consumed
}

/** La barra del volumen: se toca o se arrastra a cualquier punto; lleno = [fraction]. Con [enabled] en false no se toca. */
@Composable
private fun VolumeBar(
    fraction: Float, onChange: (Float) -> Unit, horizontal: Boolean, thickness: Dp, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val c = LocalColors.current
    val change by rememberUpdatedState(onChange)
    fun at(position: Offset, size: IntSize) =
        volumeFraction(if (horizontal) position.x else position.y, if (horizontal) size.width else size.height, horizontal)
    Canvas(
        modifier
            .semantics { contentDescription = label }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(horizontal) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val touch = VolumeTouch(viewConfiguration.touchSlop, down.position)
                        while (true) {
                            val move = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!move.pressed) {
                                if (touch.up(move.isConsumed)) change(at(move.position, size))
                                break
                            }
                            if (touch.move(move.position, move.isConsumed)) {
                                move.consume()
                                change(at(move.position, size))
                            }
                        }
                    }
                },
            ),
    ) {
        val thick = thickness.toPx()
        val f = fraction.coerceIn(0f, 1f)
        if (horizontal) {
            val y = size.height / 2
            val left = thick / 2
            val right = size.width - thick / 2
            val x = left + (right - left) * f
            drawLine(c.line, Offset(left, y), Offset(right, y), thick, StrokeCap.Round)
            drawLine(c.primary, Offset(left, y), Offset(x, y), thick, StrokeCap.Round)
        } else {
            // Como la de iOS: una píldora ancha que se llena desde abajo.
            val x = size.width / 2
            val top = thick / 2
            val bottom = size.height - thick / 2
            val y = bottom - (bottom - top) * f
            drawLine(c.line, Offset(x, top), Offset(x, bottom), thick, StrokeCap.Round)
            drawLine(c.primary, Offset(x, y), Offset(x, bottom), thick, StrokeCap.Round)
        }
    }
}

/** Lo que la barra del volumen sigue abierta sin tocarla. */
private const val VOLUME_OPEN_MS = 4_000L

private val VOLUME_BAR_LENGTH = 160.dp


/**
 * El volumen de la música, uno solo para la barra y el volante. Muchas pantallas lo manejan con su propio chip
 * (Android lo tiene fijo, o no lo deja cambiar: NWD, reporte 895416): ahí va por tecla, como el botón físico, que
 * el sistema lleva a ese chip (y muestra su barra). En las demás, el nivel de Android y, si no cambió (en el tope,
 * en 0 o la pantalla no lo deja), la tecla igual ([volumeKey]). En las Autochips el + y el − ponen el nivel que sigue,
 * como al arrastrar la barra: ahí «subir uno» mueve el número y no el sonido ([steppedLevel]).
 */
object SystemVolume {
    /** Las teclas que LiteDash aprieta (por su hora de apretar): [WheelKeys] las deja pasar al sistema. */
    private val injected = ArrayDeque<Long>()
    // Todo en un solo hilo y en orden: Instrumentation no se puede usar en el principal y la familia de la pantalla
    // se busca con varias consultas al sistema.
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "volume") }
    @Volatile private var family: String? = null
    @Volatile private var mode = "-"
    @Volatile private var last = "-"

    /**
     * Va por tecla: lo eligió el usuario ([VolumeKeys]), o en Automático el volumen es fijo para Android o la pantalla
     * es NWD. Bloquea la primera vez (busca la familia): no en el hilo principal.
     */
    fun byKey(context: Context): Boolean {
        val choice = VolumeKeys.chosen(context)
        val fixed = context.getSystemService(AudioManager::class.java).isVolumeFixed
        // La familia se busca siempre: en NWD el widget lee el nivel de su MCU aunque el usuario elija otra cosa.
        val nwd = nwd(context)
        mode = when {
            choice == VolumeKeys.KEY -> "tecla (elegida)"
            choice == VolumeKeys.ANDROID -> "stream (elegido)"
            fixed -> "tecla (fijo)"
            nwd -> "tecla (nwd)"
            else -> "stream"
        }
        return volumeByKey(choice, fixed, nwd)
    }

    /** ¿Pantalla NWD? Se busca una vez (varias consultas al sistema): no en el hilo principal. */
    fun nwd(context: Context): Boolean = family(context) == NWD_FAMILY

    /** ¿Pantalla FYT/SYU? Como [nwd]: no en el hilo principal. */
    fun fyt(context: Context): Boolean = family(context) == FYT_FAMILY

    /** La familia de la pantalla; se busca una vez (varias consultas al sistema): no en el hilo principal. */
    private fun family(context: Context): String = family ?: FactoryAudio.family(context).also { family = it }

    /** Pantalla NWD (ya buscada por [byKey]); false si aún no se sabe. */
    fun nwdNow(): Boolean = family == NWD_FAMILY

    /** [byKey] sin bloquear: si la familia aún no se sabe, solo el volumen fijo. */
    fun byKeyNow(context: Context): Boolean =
        volumeByKey(VolumeKeys.chosen(context), context.getSystemService(AudioManager::class.java).isVolumeFixed, family == NWD_FAMILY)

    /** Sube, baja o silencia ([direction] de AudioManager); [ui] = la barra de Android (el volante). En su hilo. */
    fun adjust(context: Context, direction: Int, ui: Boolean = false) {
        val app = context.applicationContext
        worker.execute {
            val audio = app.getSystemService(AudioManager::class.java)
            val byKey = byKey(app)
            val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val flags = if (ui) AudioManager.FLAG_SHOW_UI else 0
            val step = if (!setsLevel(family(app), byKey, audio.isStreamMute(AudioManager.STREAM_MUSIC))) null
            else steppedLevel(direction, before, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            if (!byKey) runCatching {
                if (step != null) audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, flags)
                else audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, flags)
            }
            val after = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val key = volumeKey(direction, byKey, before, after)
            val sign = when (direction) { AudioManager.ADJUST_RAISE -> "+"; AudioManager.ADJUST_LOWER -> "−"; else -> "silencio" }
            val mcu = McuVolume.read(app)
            val down = key?.let(::press)
            val note = "$sign $before→$after${if (step != null) " (nivel)" else ""}, tecla=${keySent(key != null, down)}"
            last = note
            // El reporte dice si la tecla regresó a la ventana ([keyArrival]); el volumen real
            // de las NWD es el del MCU: si la tecla no lo mueve, que el reporte lo diga (87765A).
            if (down != null || mcu != null) worker.schedule({
                val arrival = down?.let { ", ${keyArrival(arrived(it))}" }.orEmpty()
                val chip = mcu?.let { ", mcu ${it.level}→${McuVolume.read(app)?.level ?: "?"} de ${it.max}" }.orEmpty()
                last = note + arrival + chip
            }, MCU_CHECK_MS, TimeUnit.MILLISECONDS)
        }
    }

    /** El volumen de la música a [level] (arrastrar la barra), en su hilo: si llegan varios seguidos, solo cuenta el último. */
    fun set(context: Context, level: Int) {
        val app = context.applicationContext
        if (pendingLevel.getAndSet(level) != NO_LEVEL) return
        worker.execute {
            val target = pendingLevel.getAndSet(NO_LEVEL)
            runCatching { app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
        }
    }
    private val pendingLevel = AtomicInteger(NO_LEVEL)

    /**
     * Aprieta la tecla dentro de la ventana de LiteDash (se permite sin permisos porque es la propia app): el
     * sistema la intercepta antes, como la del volante o la del panel. Se marca por su hora de apretar.
     */
    private fun press(code: Int): Long? {
        val down = SystemClock.uptimeMillis()
        synchronized(injected) {
            injected.addLast(down)
            while (injected.size > INJECTED_KEPT) injected.removeFirst()
        }
        return runCatching {
            val i = Instrumentation()
            i.sendKeySync(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0))
            i.sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
        }.fold({ down }, { lastError = it.javaClass.simpleName; null })
    }
    @Volatile private var lastError = ""

    /** El texto de «tecla=» para el reporte: no tocaba, enviada o el error al mandarla. */
    private fun keySent(wanted: Boolean, down: Long?): String = when {
        !wanted -> "no"
        down != null -> "enviada"
        lastError == "SecurityException" -> "rechazada por Android (SecurityException)"
        else -> "error $lastError"
    }

    /** ¿La apretó LiteDash? Entonces no es un botón del volante: sigue de largo al sistema. Anota que sí llegó. */
    fun isOwn(event: KeyEvent): Boolean = synchronized(injected) {
        (event.downTime in injected).also { if (it) arrivedKeys.add(event.downTime) }
    }
    private val arrivedKeys = HashSet<Long>()

    /** ¿Llegó a la ventana la tecla apretada a [down]? Se olvida al leerla. */
    private fun arrived(down: Long): Boolean = synchronized(injected) {
        arrivedKeys.remove(down).also { arrivedKeys.retainAll(injected.toSet()) }
    }

    /** Para el reporte: modo, último toque y si se mandó la tecla. */
    fun describe(): String = "Volumen: modo=$mode; último=$last" + if (nwdNow()) "\n" + NwdVolume.describe() else ""

    private const val NWD_FAMILY = "nwd"
    private const val FYT_FAMILY = "fyt"
    /** Cuándo revisar si la tecla llegó y leer otra vez el volumen del MCU (el kernel lo anota con retraso). */
    private const val MCU_CHECK_MS = 700L
    private const val NO_LEVEL = -1
    private const val INJECTED_KEPT = 8
}

/**
 * Para el reporte: si la tecla que apretó LiteDash regresó a su ventana. Que no regrese no dice quién se la quedó: el
 * sistema pudo atenderla antes de la ventana, o Android la descartó (en Android 14+ una app no puede apretar teclas sin
 * INJECT_EVENTS, aunque esté al frente; ahí casi siempre lanza SecurityException y el reporte lo dice aparte).
 */
internal fun keyArrival(arrived: Boolean): String =
    if (arrived) "llegó" else "no regresó a LiteDash (el sistema la atendió antes o Android la descartó)"

/**
 * La tecla de volumen que hay que apretar para [direction] (de AudioManager), o null: por tecla ([byKey]) siempre; si
 * no, solo si el nivel de Android no se movió ([before] = [after]) y no es silenciar (eso no mueve el nivel).
 */
internal fun volumeKey(direction: Int, byKey: Boolean, before: Int, after: Int): Int? {
    if (!byKey && (direction == AudioManager.ADJUST_TOGGLE_MUTE || after != before)) return null
    return when (direction) {
        AudioManager.ADJUST_RAISE -> KeyEvent.KEYCODE_VOLUME_UP
        AudioManager.ADJUST_LOWER -> KeyEvent.KEYCODE_VOLUME_DOWN
        else -> KeyEvent.KEYCODE_VOLUME_MUTE
    }
}

/**
 * El nivel que sigue al subir o bajar uno desde [before] (tope [max]); null si no hay (silenciar, ya en el tope o en 0):
 * ahí se sigue como siempre. Para las Autochips (#136, reporte E0CFB3: «subir uno» no cambia el sonido y poner el nivel sí).
 */
internal fun steppedLevel(direction: Int, before: Int, max: Int): Int? = when (direction) {
    AudioManager.ADJUST_RAISE -> (before + 1).takeIf { it <= max }
    AudioManager.ADJUST_LOWER -> (before - 1).takeIf { it >= 0 }
    else -> null
}

/**
 * ¿El + y el − ponen el nivel ([steppedLevel])? Solo en la familia Autochips y sin ir por tecla. Silenciado no: Android
 * dice nivel 0 y «subir uno» de siempre es lo que regresa al volumen que había.
 */
internal fun setsLevel(family: String, byKey: Boolean, muted: Boolean): Boolean =
    family == AUTOCHIPS_FAMILY && !byKey && !muted

private const val AUTOCHIPS_FAMILY = "autochips"

/**
 * Cómo cambian el volumen los botones de LiteDash (barra, widget y volante). Automático = como siempre ([SystemVolume]);
 * Tecla = aprieta la tecla de volumen como la perilla: para pantallas que siguen otro volumen (el del celular por
 * Bluetooth, su propio chip) y donde mover el de Android no cambia el sonido (#136, reporte 7A828E).
 */
object VolumeKeys {
    const val AUTO = 0
    const val ANDROID = 1
    const val KEY = 2
    val CHOICES = listOf(AUTO, ANDROID, KEY)

    fun chosen(context: Context): Int =
        context.getSharedPreferences(PrefKeys.FILE, Context.MODE_PRIVATE).getInt(PrefKeys.VOLUME_KEYS, AUTO)

    /** Sube al cambiar la opción: la barra y el widget vuelven a decidir si van por tecla. */
    var version by mutableIntStateOf(0)
        private set

    fun changed() { version++ }
}

/**
 * Con «Tecla de volumen» elegida a mano, ¿se enseña el nivel de Android? Sí, salvo donde Android no lleva nivel
 * (volumen fijo) o lo lleva el MCU (NWD): en esas pantallas la tecla mueve el sonido y también el número de Android
 * (#136: la perilla lo mueve), así que el número dice la verdad aunque no se pueda arrastrar.
 */
internal fun showsAndroidLevel(choice: Int, volumeFixed: Boolean, nwd: Boolean): Boolean =
    choice == VolumeKeys.KEY && !volumeFixed && !nwd

/** ¿Por tecla? Lo elegido manda; en Automático, por tecla con el volumen fijo para Android o en pantallas NWD. */
internal fun volumeByKey(choice: Int, fixed: Boolean, nwd: Boolean): Boolean = when (choice) {
    VolumeKeys.KEY -> true
    VolumeKeys.ANDROID -> false
    else -> fixed || nwd
}

/** Lo que debe medir el widget Volumen (a lo largo) para que quepa el botón de silencio junto a + y −. */
private val MUTE_FITS = 200.dp

/** El sistema lo manda al cambiar cualquier volumen; no está en el SDK público. */
private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
private const val MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
/** Cuándo volver a leer el volumen del MCU tras apretar + o −. */
private val MCU_REREAD_MS = longArrayOf(60, 250, 600)

/**
 * El volumen de las pantallas NWD: lo lleva su MCU, no Android, y lo anota en los ajustes del sistema
 * (`mcu_system_volume` de `mcu_max_volume`, nombres que usa el MCU de las NWD). Solo se lee: se cambia con
 * la tecla, como siempre. Sin el ajuste (otra NWD, o no lo anota) es null y todo queda como antes.
 */
internal data class McuVolume(val level: Int, val max: Int) {
    companion object {
        const val LEVEL = "mcu_system_volume"
        private const val MAX = "mcu_max_volume"
        private const val DEFAULT_MAX = 40
        val ACTIONS = listOf("com.nwd.action.ACTION_VOLUME_STATE_CHANGE", "com.nwd.android.ACTION_OS_VOLUME_STATE_CHANGE")

        fun read(context: Context): McuVolume? = runCatching {
            val r = context.contentResolver
            of(Settings.System.getString(r, LEVEL), Settings.System.getString(r, MAX))
        }.getOrNull()

        /** De lo que dicen los ajustes; null si no hay nivel o no es un número. */
        fun of(level: String?, max: String?): McuVolume? {
            val l = level?.trim()?.toIntOrNull() ?: return null
            val m = max?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_MAX
            return McuVolume(l.coerceIn(0, m), m)
        }
    }
}

/**
 * Los perfiles que cuentan como «hay un aparato conectado»: música y llamadas, de los dos lados. 11 (recibir la música
 * del celular) y 16 (llamadas del celular) son los del estéreo y no están en el SDK público.
 */
private val BT_LINK_PROFILES = intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, 11, 16)

/** Los avisos de Android cuando se conecta o se va un aparato de esos perfiles, o se apaga el Bluetooth. */
private val BT_LINK_ACTIONS = arrayOf(
    BluetoothAdapter.ACTION_STATE_CHANGED,
    BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
    "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
    "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED",
    "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
    "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED",
)

/** Con el Bluetooth prendido, si alguno de los perfiles está conectado. [states] = el estado de cada uno; null = no se pudo leer. */
internal fun bluetoothLinked(enabled: Boolean, states: List<Int?>): Boolean =
    enabled && states.any { it == BluetoothProfile.STATE_CONNECTED }

/**
 * El Bluetooth de Android tiene un aparato conectado. Sin el permiso de aparatos cercanos (Android 12+) o con el
 * Bluetooth en un chip propio del estéreo, Android no lo dice: false, como antes.
 */
@SuppressLint("MissingPermission") // sin el permiso solo no se sabe (runCatching): no se pide aquí
private fun bluetoothLinked(adapter: BluetoothAdapter?): Boolean {
    adapter ?: return false
    return runCatching {
        bluetoothLinked(adapter.isEnabled, BT_LINK_PROFILES.map { runCatching { adapter.getProfileConnectionState(it) }.getOrNull() })
    }.getOrDefault(false)
}

/**
 * Wi-Fi o datos, Bluetooth con un aparato conectado y ubicación encendida, en la barra de arriba.
 * Escucha al sistema solo mientras se ve (nada de revisar cada rato) y sin pedir permisos: el Bluetooth se nota
 * por el audio conectado o porque el Bluetooth de Android tiene un celular enlazado ([bluetoothLinked]).
 */
@Composable
fun StatusIcons() {
    val c = LocalColors.current
    val context = LocalContext.current
    var network by remember { mutableStateOf<Boolean?>(null) } // true Wi-Fi, false datos, null nada
    var bluetooth by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf(false) }
    // Con el inicio tapado (estacionado, el auto en grande) no escucha: al destaparse lee todo de nuevo.
    val covered = LocalHomeCovered.current
    LifecycleStartEffect(covered) {
        if (covered) return@LifecycleStartEffect onStopOrDispose {}
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        // Siempre se lee la red activa: Android 6 y 7 no avisan cómo está al registrarse (solo
        // cambios) y, escuchando cualquier red, perder una no quiere decir quedarse sin internet.
        fun check(lost: Network? = null) {
            // Al perder una red, Android 6 puede seguir dándola como activa un instante.
            val caps = runCatching { connectivity.activeNetwork?.takeIf { it != lost }?.let(connectivity::getNetworkCapabilities) }.getOrNull()
            network = when {
                caps == null -> null
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> false
                else -> null
            }
        }
        val netCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) = check()
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) = check()
            override fun onLost(n: Network) = check(lost = n)
        }
        runCatching {
            // Android 6 no tiene "la red de ahora": se escucha cualquier red con internet.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) connectivity.registerDefaultNetworkCallback(netCallback)
            else connectivity.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netCallback)
        }
        check()

        val audio = context.getSystemService(AudioManager::class.java)
        val adapter = runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()
        fun checkAudio() {
            val sound = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
            // En un estéreo el celular es quien manda el sonido: no sale como salida de audio (D#143).
            bluetooth = sound || bluetoothLinked(adapter)
        }
        val linkReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = checkAudio()
        }
        // Exportado: estos avisos los manda la app de Bluetooth, no el sistema, y a uno sin exportar no le llegan (D#143).
        // Solo vuelve a leer el estado: no usa nada del aviso.
        if (adapter != null) BT_LINK_ACTIONS.forEach {
            ContextCompat.registerReceiver(context, linkReceiver, IntentFilter(it), ContextCompat.RECEIVER_EXPORTED)
        }
        val audioCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = checkAudio()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = checkAudio()
        }
        audio.registerAudioDeviceCallback(audioCallback, null)
        checkAudio()

        val locations = context.getSystemService(LocationManager::class.java)
        fun checkLocation() {
            location = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) locations.isLocationEnabled
            else locations.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }
        val locationReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = checkLocation()
        }
        context.listen(locationReceiver, LocationManager.PROVIDERS_CHANGED_ACTION)
        checkLocation()

        onStopOrDispose {
            runCatching { connectivity.unregisterNetworkCallback(netCallback) }
            audio.unregisterAudioDeviceCallback(audioCallback)
            if (adapter != null) runCatching { context.unregisterReceiver(linkReceiver) }
            context.unregisterReceiver(locationReceiver)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (bluetooth) Icon(Icons.bluetooth, c.textMuted, 20.dp)
        if (location) Icon(Icons.location, c.textMuted, 20.dp)
        when (network) {
            true -> Icon(Icons.wifi, c.textMuted, 20.dp)
            false -> Icon(Icons.signal, c.textMuted, 20.dp)
            null -> Unit
        }
    }
}
