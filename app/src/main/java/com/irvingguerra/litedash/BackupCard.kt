package com.irvingguerra.litedash

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.irvingguerra.litedash.core.ui.Button
import com.irvingguerra.litedash.core.ui.FileBrowser
import com.irvingguerra.litedash.core.ui.Label
import com.irvingguerra.litedash.core.ui.LocalColors
import com.irvingguerra.litedash.core.ui.Typography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread
import com.irvingguerra.litedash.feature.player.R as PlayerR

/** En qué va lo último que se pidió en la tarjeta del respaldo. */
private sealed interface BackupState {
    data object Working : BackupState
    /** [local] = quedó en la carpeta de LiteDash (se va con la app si se desinstala). */
    class Saved(val where: String, val local: Boolean = false) : BackupState
    data object SaveFailed : BackupState
    data object NotValid : BackupState
    data object Newer : BackupState
    data object Unreadable : BackupState
}

/**
 * Ajustes → Acerca de y ayuda → Respaldo (D#143). «Guardar respaldo» usa el selector de Android (memoria o USB, sin
 * permisos) y, si la pantalla no lo trae, Descargas (hasta Android 10, con el permiso de archivos: ahí sobrevive a
 * desinstalar) o la carpeta de LiteDash. «Restaurar» abre el selector; si no se abrió, el
 * explorador propio (hasta Android 12, con el permiso de archivos). Los que quedaron en la carpeta de LiteDash salen
 * aquí mismo: en Android 11+ ningún explorador llega a esa carpeta. Antes de restaurar se pregunta, diciendo de cuándo es.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupCard() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val c = LocalColors.current
    val alerts = LocalAlerts.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BackupState?>(null) }
    var browsing by remember { mutableStateOf(false) }
    // El selector de Android regresó sin archivo: quizá ni se abrió (se ofrece el explorador propio).
    var missed by remember { mutableStateOf(false) }
    // Lo mismo al guardar: se ofrece guardar sin el selector.
    var saveMissed by remember { mutableStateOf(false) }
    // Sube al guardar uno sin el selector (carpeta de LiteDash o Descargas): se vuelve a leer la lista.
    var savedHere by remember { mutableStateOf(0) }
    val local by produceState(emptyList<File>(), savedHere) { value = withContext(Dispatchers.IO) { Backup.saved(context).take(LOCAL_SHOWN) } }
    val busy = state == BackupState.Working
    val question = stringResource(R.string.backup_restore_question)
    val confirm = stringResource(R.string.backup_restore)

    // Lo que se dejó desarmado sin confirmar no se queda ocupando lugar al salir de aquí. Con la pregunta abierta no se
    // suelta (el botón de inicio cierra Ajustes y la pregunta sigue): se limpia al arrancar o al restaurar otro.
    DisposableEffect(Unit) { onDispose { if (!alerts.showing) thread(name = "backup-discard") { Backup.discard(context) } } }

    fun save(write: () -> String?) {
        if (state == BackupState.Working) return
        state = BackupState.Working
        scope.launch { state = withContext(Dispatchers.IO) { write() }?.let { BackupState.Saved(it) } ?: BackupState.SaveFailed }
    }

    val locale = currentLocale()
    fun restore(open: () -> InputStream?) {
        if (state == BackupState.Working) return
        browsing = false
        missed = false
        state = BackupState.Working
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                runCatching { open()?.use { Backup.stage(context, it) } ?: Backup.Staged.Unreadable }.getOrElse(Backup::failure)
            }
            state = when (staged) {
                is Backup.Staged.Ready -> {
                    val date = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(staged.info.madeMs))
                    val message = resources.getString(R.string.backup_restore_message, date, staged.info.version)
                    alerts.ask(Alert(question, confirm, message) {
                        if (Backup.arm(context)) Backup.restart(context) else state = BackupState.Unreadable
                    })
                    null
                }
                Backup.Staged.Newer -> BackupState.Newer
                Backup.Staged.NotValid -> BackupState.NotValid
                Backup.Staged.Unreadable -> BackupState.Unreadable
            }
        }
    }

    val fileName = remember { Backup.fileName() }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) saveMissed = true else save {
            val ok = runCatching { context.contentResolver.openOutputStream(uri)?.use { Backup.write(context, it) } }.getOrNull() == true
            // Uno que falló a medias no se deja ahí con nombre de respaldo.
            if (!ok) runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            if (ok) displayName(context, uri) ?: fileName else null
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) missed = true else restore { context.contentResolver.openInputStream(uri) }
    }
    fun writeTo(dir: File?): String? {
        val file = dir?.apply { mkdirs() }?.resolve(fileName)
        // Por un temporal: si falla a medias, el respaldo de hace rato (mismo día, mismo nombre) sigue ahí.
        val ok = file != null && runCatching {
            replaceFile(file) { temp -> temp.outputStream().use { if (!Backup.write(context, it)) throw IOException("backup") } }
        }.isSuccess
        return file?.takeIf { ok }?.absolutePath
    }
    // Sin selector de archivos: a [dir]; [local] = la carpeta de LiteDash, que se va al desinstalar. Si en Descargas no se pudo, a la de LiteDash.
    fun saveTo(dir: File?, local: Boolean) {
        if (state == BackupState.Working) return
        saveMissed = false
        state = BackupState.Working
        scope.launch {
            state = withContext(Dispatchers.IO) {
                writeTo(dir)?.let { BackupState.Saved(it, local) }
                    ?: (if (local) null else writeTo(Backup.folder(context))?.let { BackupState.Saved(it, true) })
                    ?: BackupState.SaveFailed
            }
            savedHere++
        }
    }
    // Con el permiso, a Descargas; negado, a la carpeta de LiteDash.
    val askWrite = rememberPermissionAsk(Manifest.permission.WRITE_EXTERNAL_STORAGE) { ok ->
        if (ok) saveTo(Backup.downloads(), local = false) else saveTo(Backup.folder(context), local = true)
    }
    val saveWithoutPicker = {
        val downloads = Backup.downloads()
        when {
            downloads == null -> saveTo(Backup.folder(context), local = true)
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED -> saveTo(downloads, local = false)
            else -> askWrite.ask()
        }
    }
    val ask = rememberPermissionAsk(Manifest.permission.READ_EXTERNAL_STORAGE) { ok -> if (ok) browsing = true }
    val browse = {
        if (context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) ask.ask()
        else {
            ask.denied = false
            browsing = true
        }
    }

    SettingsCard(stringResource(R.string.backup_title), stringResource(R.string.backup_help)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(stringResource(R.string.backup_save), {
                saveMissed = false
                // Pantalla recortada sin selector de archivos (o que no deja abrirlo).
                if (runCatching { create.launch(fileName) }.isFailure) saveWithoutPicker()
            }, enabled = !busy)
            Button(stringResource(R.string.backup_restore), {
                // Cualquier tipo: las memorias USB suelen no decir que un .zip lo es.
                val opened = runCatching { pick.launch(arrayOf("*/*")) }.isSuccess
                if (!opened) { if (CAN_BROWSE) browse() else missed = true }
            }, enabled = !busy)
            // Los guardados en la carpeta de LiteDash o en Descargas: un toque restaura ese (se pregunta antes, como con cualquiera).
            for (file in local) Button("$confirm · ${Backup.label(file.name)}", { restore { file.inputStream() } }, enabled = !busy)
        }
        if (saveMissed) Button(stringResource(R.string.backup_save_memory), saveWithoutPicker, enabled = !busy)
        if (missed && !browsing) {
            if (CAN_BROWSE) Button(stringResource(PlayerR.string.library_browse_memory), browse)
            else Label(stringResource(R.string.backup_no_picker), Typography.small, c.textMuted)
        }
        if (ask.denied) {
            Label(stringResource(R.string.image_no_permission), Typography.small, c.danger)
            Button(stringResource(R.string.local_network_settings), { openAppSettings(context) })
        }
        when (val s = state) {
            BackupState.Working -> Label(stringResource(R.string.bt_export_saving), Typography.small, c.textMuted)
            is BackupState.Saved -> {
                Label(stringResource(R.string.bt_export_saved, s.where), Typography.small, c.textMuted)
                if (s.local) Label(stringResource(localNote(Build.VERSION.SDK_INT)), Typography.small, c.textMuted)
            }
            BackupState.SaveFailed -> Label(stringResource(R.string.bt_export_failed), Typography.small, c.danger)
            BackupState.NotValid -> Label(stringResource(R.string.backup_not_valid), Typography.small, c.danger)
            BackupState.Newer -> Label(stringResource(R.string.backup_newer), Typography.small, c.danger)
            BackupState.Unreadable -> Label(stringResource(R.string.backup_unreadable), Typography.small, c.danger)
            null -> Unit
        }
        Label(stringResource(R.string.backup_privacy), Typography.small, c.textMuted)
        if (browsing) FileBrowser(
            pickFolder = false,
            accept = { name -> name.endsWith(".zip", ignoreCase = true) },
            onPick = { file -> restore { file.inputStream() } },
            onCancel = { browsing = false },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Lo que se dice del que quedó en la carpeta de LiteDash: desde Android 11 nadie más llega a ella, así que no se pide copiarlo. */
internal fun localNote(sdk: Int) = if (sdk >= Build.VERSION_CODES.R) R.string.backup_local_note_closed else R.string.backup_local_note

/** Cuántos respaldos de la carpeta de LiteDash y de Descargas se ofrecen (los más nuevos). */
private const val LOCAL_SHOWN = 3

/** El explorador propio lee la memoria con el permiso de archivos, que desde Android 13 ya no existe. */
private val CAN_BROWSE = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
