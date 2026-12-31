package com.irvingguerra.litedash

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Radius
import com.irvingguerra.litedash.core.ui.Segmented
import com.irvingguerra.litedash.core.ui.Typography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lo más grande que se pide para ver en vivo: de sobra para una pantalla de auto y ligero para cualquier chip. */
private val LIVE_MAX = Size(1280, 720)

/** Alto que ocupan el título, los botones y los márgenes alrededor de la imagen, en dp. */
private const val LIVE_AROUND = 230f

/** Lo menos que mide de alto la imagen, en dp. */
private const val LIVE_MIN_HEIGHT = 160f

/** Lo que se espera el primer cuadro antes de decir que la cámara no manda imagen. */
private const val LIVE_BLANK_MS = 4_000L

/** Si la cámara no dice sus tamaños. */
private val LIVE_DEFAULT = Size(1280, 720)

/**
 * El tamaño para ver en vivo entre los que ofrece la cámara ([sizes]): el más grande que no pase de [LIVE_MAX]; si
 * todos pasan, el más chico.
 */
internal fun liveSize(sizes: List<Size>): Size =
    sizes.filter { it.width <= LIVE_MAX.width && it.height <= LIVE_MAX.height }.maxByOrNull { it.width * it.height }
        ?: sizes.minByOrNull { it.width * it.height }
        ?: LIVE_DEFAULT

/** El giro siguiente al tocar «Girar»: 0 → 90 → 180 → 270 → 0. */
internal fun nextTurn(turn: Int): Int = (turn + 90).mod(360)

/** Cómo va la cámara que se está viendo. */
internal sealed interface LiveState {
    data object Opening : LiveState
    data class On(val size: Size) : LiveState
    data class Failed(val why: String) : LiveState
}

/**
 * Lo último que pasó al ver una cámara en vivo, para el reporte: en pantallas de auto las cámaras que enseña Android
 * son entradas del chip (reversa, DVR) y solo en la pantalla real se sabe cuál abre y si da imagen.
 */
internal object CameraLiveLog {
    private val last = LinkedHashMap<String, String>()

    @Synchronized
    fun note(id: String, what: String) {
        last[id] = what
    }

    @Synchronized
    fun describe(): String? =
        if (last.isEmpty()) null else "Cámara en vivo: " + last.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

/**
 * Un solo hilo para todas: al cambiar de cámara, la anterior termina de soltarse (y de soltar la imagen) antes de que
 * abra la siguiente. Nace la primera vez que se ve una cámara.
 */
private val liveHandler by lazy { Handler(HandlerThread("camera-live").also { it.start() }.looper) }

/**
 * Una cámara abierta solo para verla: nada se graba ni se guarda. Vive mientras su vista está en pantalla.
 */
private class LiveCamera(context: Context, private val id: String, private val onState: (LiveState) -> Unit) {
    private val manager = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val handler = liveHandler
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null

    @Volatile
    private var closed = false

    @Volatile
    var frames = 0
        private set

    /** Abrió y lleva [LIVE_BLANK_MS] sin un solo cuadro: en pantallas de auto es una entrada sin nada conectado. */
    @Volatile
    private var blank: Size? = null

    fun frame() {
        frames++
        // Llegó imagen tarde (se puso la reversa): se quita el aviso.
        blank?.let {
            blank = null
            onState(LiveState.On(it))
        }
    }

    @SuppressLint("MissingPermission") // Solo se crea con el permiso dado.
    fun open(texture: SurfaceTexture) {
        handler.post {
            runCatching {
                val map = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val size = liveSize(map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty())
                texture.setDefaultBufferSize(size.width, size.height)
                val surface = Surface(texture)
                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed) return camera.close()
                        device = camera
                        runCatching { start(camera, surface, size) }.onFailure { failed(it.javaClass.simpleName) }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        failed("desconectada")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        failed("error $error")
                    }
                }, handler)
            }.onFailure { failed(it.javaClass.simpleName) }
        }
    }

    private fun start(camera: CameraDevice, surface: Surface, size: Size) {
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }
        // La forma nueva de crear la sesión es de Android 9; esta sirve en todos.
        @Suppress("DEPRECATION")
        camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (closed) return
                session = configured
                runCatching { configured.setRepeatingRequest(request.build(), null, handler) }
                    .onSuccess {
                        CameraLiveLog.note(id, "abierta ${size.width}x${size.height}")
                        onState(LiveState.On(size))
                        handler.postDelayed({
                            if (!closed && frames == 0) {
                                blank = size
                                CameraLiveLog.note(id, "abierta ${size.width}x${size.height}, sin imagen")
                                onState(LiveState.Failed("sin imagen"))
                            }
                        }, LIVE_BLANK_MS)
                    }
                    .onFailure { failed(it.javaClass.simpleName) }
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) = failed("sesión rechazada")
        }, handler)
    }

    private fun failed(why: String) {
        if (closed) return
        CameraLiveLog.note(id, "no abrió ($why)")
        onState(LiveState.Failed(why))
    }

    fun close() {
        if (closed) return
        closed = true
        val seen = frames
        handler.post {
            if (device != null) CameraLiveLog.note(id, if (seen == 0) "abierta, sin imagen" else "abierta, $seen cuadros")
            runCatching { session?.close() }
            runCatching { device?.close() }
        }
    }
}

/**
 * Ajustes → Cámaras: ver en vivo las cámaras que esta pantalla enseña a las apps. El permiso solo se pide al tocar
 * «Permitir cámara»; sin él no se abre nada.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CameraSettings(d: Dependencies, revision: Int) {
    val context = LocalContext.current
    val c = LocalColors.current
    fun granted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var allowed by remember(revision) { mutableStateOf(granted()) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = granted()
        denied = !allowed
    }
    SettingsCard(help = stringResource(R.string.camera_help)) {
        if (!allowed) {
            // Tras un «no», Android puede ya no enseñar su pregunta: se da en sus Ajustes.
            Button(stringResource(R.string.camera_allow), { if (denied) openAppSettings(context) else ask.launch(Manifest.permission.CAMERA) }, primary = true)
            return@SettingsCard
        }
        val ids by produceState<List<String>?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching { (context.getSystemService(Context.CAMERA_SERVICE) as CameraManager).cameraIdList.toList() }.getOrDefault(emptyList())
            }
        }
        val all = ids ?: return@SettingsCard
        if (all.isEmpty()) {
            Label(stringResource(R.string.camera_none), Typography.small, c.textMuted)
            return@SettingsCard
        }
        val id = d.prefs.cameraId.takeIf { it in all } ?: all.first()
        var state by remember(id) { mutableStateOf<LiveState>(LiveState.Opening) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (all.size > 1) {
                Segmented(all.mapIndexed { i, each -> each to stringResource(R.string.camera_n, i + 1) }, id, { d.prefs.cameraId = it })
            }
            Button(stringResource(R.string.camera_turn), { d.prefs.cameraTurn = nextTurn(d.prefs.cameraTurn) })
        }
        val turn = d.prefs.cameraTurn
        val size = (state as? LiveState.On)?.size ?: LIVE_DEFAULT
        val sideways = turn % 180 != 0
        val aspect = if (sideways) size.height.toFloat() / size.width else size.width.toFloat() / size.height
        // Entera a la vista, sin deslizar: en pantallas anchas y bajas manda el alto.
        val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp().value }
        val tall = (window - LIVE_AROUND).coerceAtLeast(LIVE_MIN_HEIGHT)
        Box(
            Modifier.widthIn(max = (tall * aspect).dp).fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(Radius.inner)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            LiveView(id, turn) { state = it }
            // Tapa el último cuadro de la cámara anterior.
            if (state is LiveState.Failed) Box(Modifier.fillMaxSize().background(Color.Black).padding(16.dp), contentAlignment = Alignment.Center) {
                Label(stringResource(R.string.camera_failed), Typography.small, Color.White)
            }
        }
    }
}

/** La cámara [id] en vivo, girada [turn] grados; se abre al verse y se suelta al taparse o salir. */
@Composable
private fun LiveView(id: String, turn: Int, onState: (LiveState) -> Unit) {
    val context = LocalContext.current
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    val camera = remember { arrayOfNulls<LiveCamera>(1) }
    LifecycleStartEffect(id, texture) {
        val live = texture?.let { surface -> LiveCamera(context, id, onState).also { it.open(surface) } }
        camera[0] = live
        onStopOrDispose {
            camera[0] = null
            live?.close()
        }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                // Al girar cambia la forma de la vista: el giro se vuelve a poner con su medida nueva.
                addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> (view as TextureView).turnTo(view.tag as? Int ?: 0) }
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        texture = surface
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        texture = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                        camera[0]?.frame()
                    }
                }
            }
        },
        update = { view ->
            view.tag = turn
            view.turnTo(turn)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun TextureView.turnTo(turn: Int) = setTransform(turned(turn, width.toFloat(), height.toFloat()))

/** La imagen girada [turn] grados dentro de una vista de [width] × [height], llenándola. */
private fun turned(turn: Int, width: Float, height: Float): Matrix = Matrix().apply {
    if (turn == 0 || width <= 0f || height <= 0f) return@apply
    postRotate(turn.toFloat(), width / 2, height / 2)
    if (turn % 180 != 0) postScale(width / height, height / width, width / 2, height / 2)
}
