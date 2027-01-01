package com.irvingguerra.litedash

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.FileBrowser
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import java.io.InputStream
import com.irvingguerra.litedash.feature.player.R as PlayerR

/**
 * Elegir un archivo para leerlo (un respaldo, una lista): el selector de Android y, si no se abrió, el explorador propio
 * (hasta Android 12, con el permiso de archivos). Quien llama pone [Hints] y [Browser] donde van en su tarjeta.
 */
internal class FilePick(
    browsing: MutableState<Boolean>,
    missed: MutableState<Boolean>,
    private val ask: PermissionAsk,
    private val extension: String,
    private val browse: () -> Unit,
    private val pick: () -> Boolean,
    private val onFile: (open: () -> InputStream?) -> Unit,
) {
    private var browsing by browsing

    /** El selector de Android regresó sin archivo: quizá ni se abrió (se ofrece el explorador propio). */
    private var missed by missed

    fun open() {
        if (!pick()) { if (CAN_BROWSE) browse() else missed = true }
    }

    /** Ya hay archivo (de aquí o de otro lado): se cierra lo que haya quedado abierto. */
    fun close() {
        browsing = false
        missed = false
    }

    /** Lo que se ofrece si no se abrió nada o falta el permiso. [noPicker] = qué decir si no hay con qué elegir. */
    @Composable
    fun Hints(noPicker: Int) {
        val c = LocalColors.current
        val context = LocalContext.current
        if (missed && !browsing) {
            if (CAN_BROWSE) Button(stringResource(PlayerR.string.library_browse_memory), browse)
            else Label(stringResource(noPicker), Typography.small, c.textMuted)
        }
        if (ask.denied) {
            Label(stringResource(R.string.image_no_permission), Typography.small, c.danger)
            Button(stringResource(R.string.local_network_settings), { openAppSettings(context) })
        }
    }

    @Composable
    fun Browser() {
        if (browsing) FileBrowser(
            pickFolder = false,
            accept = { name -> name.endsWith(extension, ignoreCase = true) },
            onPick = { file ->
                close()
                onFile { file.inputStream() }
            },
            onCancel = { browsing = false },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** [extension] (con su punto) filtra el explorador propio. [onFile] recibe cómo abrir lo elegido: leerlo va fuera del hilo principal. */
@Composable
internal fun rememberFilePick(extension: String, onFile: (open: () -> InputStream?) -> Unit): FilePick {
    val context = LocalContext.current
    val browsing = remember { mutableStateOf(false) }
    val missed = remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        missed.value = uri == null
        if (uri != null) {
            browsing.value = false
            onFile { context.contentResolver.openInputStream(uri) }
        }
    }
    val ask = rememberPermissionAsk(Manifest.permission.READ_EXTERNAL_STORAGE) { ok -> if (ok) browsing.value = true }
    val browse = {
        if (context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) ask.ask()
        else {
            ask.denied = false
            browsing.value = true
        }
    }
    // Cualquier tipo: las memorias USB suelen no decir de qué tipo es un archivo.
    return FilePick(browsing, missed, ask, extension, browse, { runCatching { picker.launch(arrayOf("*/*")) }.isSuccess }, onFile)
}

/** El explorador propio lee la memoria con el permiso de archivos, que desde Android 13 ya no existe. */
private val CAN_BROWSE = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
