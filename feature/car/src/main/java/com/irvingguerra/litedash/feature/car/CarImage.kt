package com.irvingguerra.litedash.feature.car

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.irvingguerra.litedash.core.ui.LocalColors
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** Anchos de la pieza que hay que arrastrar para dar una vuelta completa. */
private const val WIDTHS_PER_TURN = 0.83f

/** Cuadros que se preparan adelante, hacia donde va el dedo. */
private const val PREFETCH = 3

/** «Girar solo»: lo que tarda una vuelta completa (lenta, para que no distraiga). */
private const val SPIN_TURN_MS = 10_000L

/** «Girar solo»: lo más que espera entre cuadros (con pocos cuadros la vuelta tarda menos, pero no da saltos). */
private const val SPIN_STEP_MAX_MS = 250L

/** «Girar solo»: cuánto se queda quieto antes de girar (al aparecer y después de que lo sueltas). */
private const val SPIN_REST_MS = 3_000L

/** El cuadro de tres cuartos con el frente a la izquierda (3/8 de vuelta): donde empieza el auto. */
private fun restFrame(count: Int) = count * 3 / 8

/**
 * El auto del paquete, con su [paint]: gira con el dedo a los lados (como
 * una vuelta real, con su sombra y su reflejo en el piso) y se queda donde lo
 * dejas. [angle] es la vuelta en fracción (0..1; null = tres cuartos con el
 * frente a la izquierda) y [onAngle] la recibe al soltar para guardarla.
 * [onReady] se llama una vez, cuando ya se ve (para animar sin que se vea vacío).
 * Con [spin] da vueltas despacio mientras nadie lo toca, si la vuelta entera cabe en la caché
 * ([CarRepository.lapFits]; si no, se queda quieto). No guarda el ángulo (solo el
 * dedo guarda): al apagarlo o taparlo se queda donde iba, y si la pieza se vuelve a
 * armar (al regresar de Ajustes) empieza otra vez desde el ángulo guardado.
 */
@Composable
fun CarTurntable(
    repo: CarRepository,
    p: CarPackage,
    paint: CarPaint,
    modifier: Modifier = Modifier,
    angle: Float? = null,
    onAngle: ((Float) -> Unit)? = null,
    onReady: (() -> Unit)? = null,
    wheels: (@Composable (spots: () -> WheelSpots) -> Unit)? = null,
    spin: Boolean = false,
    /** La plataforma de exhibición; null = sin ella. */
    stage: StageLook? = null,
) {
    val frames = remember(p) { spinFrames(p) }
    // La plataforma sale de dónde pisan las ruedas: si aún no están, se bajan (sin ellas, sin plataforma).
    if (stage != null) LaunchedEffect(p.id) { repo.fetchWheels(p) }
    val carStage = rememberCarStage(p.wheels.takeIf { stage != null }, stage ?: StageLook())
    val n = frames.size
    val extra = rememberCarExtra(p)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val widthPx = size.width
    val saved = angle?.let { (it * n).roundToInt().mod(n) } ?: restFrame(n)
    // Un solo estado por auto: el gesto sigue moviendo este mismo aunque cambie el
    // ángulo guardado (si se recreara al guardar, el dedo movería uno que ya no se dibuja).
    var frame by remember(p) { mutableIntStateOf(saved) }
    // El cuadro que ya se ve (el que se pidió puede seguir cargando): las ruedas siguen a ese.
    var shown by remember(p) { mutableIntStateOf(saved) }
    var direction by remember(p) { mutableIntStateOf(1) }
    var dragging by remember(p) { mutableStateOf(false) }
    // Si lo giraron en otra pantalla (Ajustes o la vista en grande), aquí se pone igual.
    LaunchedEffect(saved) { if (!dragging) frame = saved }
    // Se preparan los cuadros que siguen (con sus capas), para que aparezcan al instante.
    // Solo al cambiar de cuadro: al arrastrar el selector de color no se precargan colores de paso.
    val currentPaint by rememberUpdatedState(paint)
    LaunchedEffect(p, frame, widthPx, extra) {
        if (widthPx <= 0) return@LaunchedEffect
        for (k in 1..PREFETCH) repo.layers(p, frames[(frame + direction * k + n) % n], currentPaint, widthPx, extra = extra)
    }
    // Girar solo: un cuadro a la vez, al ritmo de una vuelta lenta; tocarlo lo detiene y,
    // ya suelto, sigue tras una pausa. Cada paso es un cuadro del paquete (con los de en medio si la fluidez es Media).
    // Solo si la vuelta entera cabe en la caché: si no (auto muy grande para la memoria), se queda quieto.
    var lapFits by remember(p, widthPx) { mutableStateOf(false) }
    LaunchedEffect(p, widthPx, spin, extra) {
        if (spin && widthPx > 0) lapFits = repo.lapFits(p, frames[frame], currentPaint, widthPx, n, extra)
    }
    LaunchedEffect(p, spin, dragging, lapFits) {
        if (!spin || dragging || !lapFits) return@LaunchedEffect
        delay(SPIN_REST_MS)
        val pause = minOf(SPIN_TURN_MS / n, SPIN_STEP_MAX_MS)
        while (true) {
            direction = 1
            frame = (frame + 1) % n
            delay(pause)
        }
    }
    val turn = Modifier.pointerInput(p) {
        // La misma vuelta por arrastre, tenga los cuadros que tenga (más fluidez = pasos más chicos).
        val step = size.width * WIDTHS_PER_TURN / n
        var accumulated = 0f
        fun release() {
            dragging = false
            onAngle?.invoke(frame.toFloat() / n)
        }
        detectHorizontalDragGestures(
            onDragStart = { accumulated = 0f; dragging = true },
            onDragEnd = ::release,
            onDragCancel = ::release,
        ) { change, dx ->
            change.consume()
            accumulated += dx
            while (accumulated > step) { accumulated -= step; frame = (frame - 1 + n) % n; direction = -1 }
            while (accumulated < -step) { accumulated += step; frame = (frame + 1) % n; direction = 1 }
        }
    }
    Box(modifier.onSizeChanged { size = it }.then(turn)) {
        CarLayersImage(repo, p, frames[frame], paint, widthPx, Modifier, onReady, onShown = { shown = frames.indexOf(it) }, extra = extra, stage = carStage)
        // Los datos van en medios pasos (00, m00, 01…): en calidad normal, un cuadro sí y uno no. El
        // cuadro se lee al acomodar (no al componer): al girar las pastillas solo se mueven.
        val w = p.wheels
        if (wheels != null && w != null && widthPx > 0) {
            val spots: () -> WheelSpots = remember(w, size, p.high) {
                val box = Size(size.width.toFloat(), size.height.toFloat())
                val read: () -> WheelSpots = { w.spots(if (p.high) shown else shown * 2, box) }
                read
            }
            wheels(spots)
        }
    }
}

/** La vuelta en que el auto se ve de espaldas (en 0.25 se ve de frente; en 3/8, de tres cuartos). */
const val REAR_TURN = 0.75f

/**
 * El auto quieto, con su [paint]: en tres cuartos para las tarjetas de la lista
 * de modelos, o en la vuelta [turn] (como [REAR_TURN], de espaldas en la carretera).
 */
@Composable
fun CarStill(
    repo: CarRepository,
    p: CarPackage,
    paint: CarPaint,
    modifier: Modifier = Modifier,
    turn: Float? = null,
    onReady: (() -> Unit)? = null,
    reflection: Boolean = true,
) {
    var widthPx by remember { mutableIntStateOf(0) }
    val frame = turn?.let { (it * p.spin).roundToInt().mod(p.spin) } ?: restFrame(p.spin)
    val extra = rememberCarExtra(p)
    CarLayersImage(repo, p, baseFrame(frame), paint, widthPx, modifier.onSizeChanged { widthPx = it.width }, onReady, reflection = reflection, extra = extra)
}

/** El auto desde arriba ([CarViews.TOP_VIEW] del paquete) pintado del [color] (satinado); solo si [CarPackage.topView]. */
@Composable
internal fun CarTopImage(repo: CarRepository, p: CarPackage, paint: CarPaint, modifier: Modifier = Modifier, onReady: (() -> Unit)? = null) {
    var widthPx by remember { mutableIntStateOf(0) }
    CarLayersImage(repo, p, CarViews.TOP_VIEW, paint, widthPx, modifier.onSizeChanged { widthPx = it.width }, onReady)
}

/**
 * Dibuja la imagen [name] con sus capas: si trae piso, la sombra y el reflejo
 * van debajo y se salen de la caja hacia abajo y a los lados, así el auto parece
 * parado en el fondo de la pantalla y no dentro de una tarjeta. Mientras carga
 * la siguiente se queda la anterior (el giro no parpadea).
 */
@Composable
private fun CarLayersImage(
    repo: CarRepository,
    p: CarPackage,
    name: String,
    paint: CarPaint,
    widthPx: Int,
    modifier: Modifier,
    onReady: (() -> Unit)?,
    reflection: Boolean = true,
    onShown: ((String) -> Unit)? = null,
    extra: String = "",
    stage: CarStage? = null,
) {
    var layers by remember(p.id) { mutableStateOf<CarLayers?>(null) }
    val shown by rememberUpdatedState(onShown)
    var notified by remember(p.id) { mutableStateOf(false) }
    val ready by rememberUpdatedState(onReady)
    val wanted by rememberUpdatedState(Wanted(name, paint, widthPx, extra))
    LaunchedEffect(p) {
        // La imagen que se está cargando siempre termina y luego se pasa a la más reciente
        // (las de en medio se saltan): al girar rápido o al arrastrar el selector de color,
        // el auto avanza al ritmo en que se pintan, sin apilar trabajo. Si cada cambio
        // cancelara al anterior, ninguno terminaría y el auto se quedaría quieto.
        snapshotFlow { wanted }.conflate().collect { w ->
            if (w.widthPx <= 0) return@collect
            layers = repo.layers(p, w.name, w.paint, w.widthPx, extra = w.extra) ?: return@collect
            shown?.invoke(w.name)
            if (!notified) {
                notified = true
                ready?.invoke()
            }
        }
    }
    Canvas(modifier.fillMaxSize()) {
        drawCarLayers(layers ?: return@Canvas, reflection, stage)
    }
}

/** El auto con su sombra y (si [reflection]) su reflejo, centrado en el lienzo. */
private fun DrawScope.drawCarLayers(c: CarLayers, reflection: Boolean = true, stage: CarStage? = null) {
    val scale = minOf(size.width / c.car.width, size.height / c.car.height)
    val w = c.car.width * scale
    val h = c.car.height * scale
    drawCarLayersAt(c, Rect(Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h)), reflection, stage)
}

/** Las capas con el auto en [car]: la sombra y el reflejo se salen de esa caja. */
private fun DrawScope.drawCarLayersAt(c: CarLayers, car: Rect, reflection: Boolean, stage: CarStage? = null) {
    // La plataforma va hasta abajo: la sombra, el reflejo y lo de abajo quedan sobre ella.
    stage?.run { draw(car) }
    // Lo que cae al piso (sombra, reflejo y lo de abajo): sobre la plataforma se queda en su disco.
    val floor = {
        c.floorBox(car)?.let { box ->
            c.shadow?.let { drawLayer(it, box) }
            if (reflection) c.reflection?.let { drawLayer(it, box) }
        }
        c.under?.let { u -> c.underBox?.let { drawLayer(u, it.inCar(car)) } }
    }
    if (stage == null) floor() else clipPath(stage.topPath(car)) { floor() }
    drawLayer(c.car, car)
}

/** Dónde caen la sombra y el reflejo si el auto ocupa [car]; null sin piso. */
private fun CarLayers.floorBox(car: Rect) = floor?.inCar(car)

/** La caja (en anchos del auto) cuando el auto ocupa [car]. */
private fun FloorBox.inCar(car: Rect) = Rect(Offset(car.left + x * car.width, car.top + y * car.width), Size(width * car.width, height * car.width))

/**
 * El auto quieto en tres cuartos, como en el inicio, en una imagen suelta de [widthPx] de ancho (el auto; la
 * sombra y el reflejo pueden agrandarla): para LiteDash Connect. Con [turn] (fracción de vuelta desde el primer
 * cuadro del giro), ese cuadro; sin [floor], solo el auto (sin sombra ni reflejo: llena la imagen); sin [p], el auto
 * de fábrica. Fondo transparente.
 */
suspend fun CarRepository.snapshot(p: CarPackage?, paint: CarPaint, widthPx: Int, turn: Float? = null, floor: Boolean = true): Bitmap? {
    if (p == null) {
        val view = FactoryView.QUARTER
        return withContext(Dispatchers.Default) {
            val car = view.paint(resources, paint.color, view.sampleFor(widthPx)) ?: return@withContext null
            val image = ImageBitmap(widthPx, (widthPx / view.aspect).roundToInt())
            image.drawOffscreen { drawFactoryCar(car.asImageBitmap()) }
            car.recycle()
            image.asAndroidBitmap().trimmed()
        }
    }
    // Sin guardar en la caché: la foto es más grande que el auto en pantalla y sacaría de ella los cuadros del giro.
    val frame = turn?.let { Math.floorMod((it * p.spin).roundToInt(), p.spin) } ?: restFrame(p.spin)
    val c = layers(p, baseFrame(frame), paint, widthPx, keep = false) ?: return null
    val car = Rect(Offset.Zero, Size(widthPx.toFloat(), widthPx * c.car.height.toFloat() / c.car.width))
    val all = c.floorBox(car)?.takeIf { floor }?.let { car.union(it) } ?: car
    val image = ImageBitmap(all.width.roundToInt(), all.height.roundToInt())
    return withContext(Dispatchers.Default) {
        image.drawOffscreen { drawCarLayersAt(c, car.translate(-all.left, -all.top), reflection = floor) }
        image.asAndroidBitmap().trimmed()
    }
}

/**
 * Lista para mostrarse sobre cualquier fondo: la sombra y el reflejo traen un velo casi invisible que llena su caja
 * y corta de golpe en la orilla (en fondo claro se ve como un rectángulo), así que se le resta [HAZE_ALPHA] a la
 * transparencia; y sin el aire de las orillas (la caja del piso es mucho más grande que lo que se ve), con un margen
 * chico, para que el auto llene el espacio donde lo pongan.
 */
private fun Bitmap.trimmed(): Bitmap {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    var top = height
    var bottom = -1
    var left = width
    var right = -1
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * width + x
        val alpha = pixels[i] ushr 24
        if (alpha == 255) {
            // Lo sólido (el auto) no cambia.
        } else if (alpha <= HAZE_ALPHA) {
            pixels[i] = 0
            continue
        } else {
            val faded = (alpha - HAZE_ALPHA) * 255 / (255 - HAZE_ALPHA)
            pixels[i] = (faded shl 24) or (pixels[i] and 0xFFFFFF)
        }
        if (y < top) top = y
        bottom = y
        if (x < left) left = x
        if (x > right) right = x
    }
    if (bottom < 0) return this
    val margin = width / 50
    val x0 = (left - margin).coerceAtLeast(0)
    val y0 = (top - margin).coerceAtLeast(0)
    val x1 = (right + margin).coerceAtMost(width - 1)
    val y1 = (bottom + margin).coerceAtMost(height - 1)
    val out = Bitmap.createBitmap(x1 - x0 + 1, y1 - y0 + 1, Bitmap.Config.ARGB_8888)
    out.setPixels(pixels, y0 * width + x0, width, 0, 0, out.width, out.height)
    return out
}

/** El velo de la sombra y el reflejo (de 255): menos que esto no se nota en fondo oscuro y en claro estorba. */
private const val HAZE_ALPHA = 10

private fun Rect.union(o: Rect) = Rect(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))

private fun ImageBitmap.drawOffscreen(block: DrawScope.() -> Unit) =
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(this), Size(width.toFloat(), height.toFloat()), block)

/** Qué imagen debe verse: cuadro, pintura y ancho. */
private data class Wanted(val name: String, val paint: CarPaint, val widthPx: Int, val extra: String)

/** Lo que agrega ahora el módulo de [CarExtras] al auto [p] ("" sin módulo: entonces no corre nada). */
@Composable
private fun rememberCarExtra(p: CarPackage): String = CarExtras.module?.look(p, LocalColors.current.dark) ?: ""

private fun DrawScope.drawLayer(img: ImageBitmap, box: Rect) = drawImage(
    img,
    dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()),
    dstSize = IntSize(box.width.roundToInt(), box.height.roundToInt()),
    filterQuality = FilterQuality.Medium,
)

/** Los cuadros del giro en orden: los del paquete ("NN") y, en calidad alta, el de en medio de cada par ("mNN"). */
private fun spinFrames(p: CarPackage): List<String> = (0 until p.spin).flatMap { i ->
    if (p.high) listOf(baseFrame(i), midFrame(i)) else listOf(baseFrame(i))
}

// Dígitos latinos siempre: con "%02d" un sistema en árabe o persa daba "٠٣" y el archivo no existía.
internal fun baseFrame(i: Int) = "${CarFiles.SPIN}/${frameNumber(i)}"

internal fun midFrame(i: Int) = "${CarFiles.SPIN}/m${frameNumber(i)}"

private fun frameNumber(i: Int) = i.toString().padStart(2, '0')
