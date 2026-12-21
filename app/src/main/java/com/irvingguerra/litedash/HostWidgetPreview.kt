package com.irvingguerra.litedash

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.core.graphics.createBitmap
import com.irvingguerra.litedash.feature.dashboard.HostWidgetCells
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * La vista previa de un widget en la lista (PLAN_1.12 §4.6): Android 15+ la que generó su app, 12+ su `previewLayout`,
 * luego su `previewImage`; si no trae nada, null (la lista enseña el ícono de su app). Reducida a [MAX_PX] y sin
 * transparencia, sobre [background] (RGB_565: la mitad de memoria; importa en LD_A6). Un widget que truena al dibujar su
 * vista previa solo se queda sin ella.
 */
internal object HostWidgetPreview {
    private const val MAX_PX = 240
    private const val TAG = "HostWidgets"
    /** Lo que el widget pierde por el aire de la cuadrícula: [HostWidgets.GAP] por cada lado. */
    private val INSET_DP = 2 * HostWidgets.GAP.value

    suspend fun load(context: Context, info: AppWidgetProviderInfo, cells: HostWidgetCells, cell: DpSize, background: Int): Bitmap? {
        val density = context.resources.displayMetrics.density
        // Se dibuja al tamaño que tendrá en el inicio: así se acomoda como de verdad.
        val w = ((cells.width * cell.width.value - INSET_DP) * density).roundToInt().coerceAtLeast(1)
        val h = ((cells.height * cell.height.value - INSET_DP) * density).roundToInt().coerceAtLeast(1)
        remoteViews(context, info)?.let { rv ->
            withContext(Dispatchers.Main) { render(context, rv, w, h, background) }?.let { return it }
        }
        return withContext(Dispatchers.IO) {
            runCatching { info.loadPreviewImage(context, 0) }.getOrNull()?.let { drawable(it, background) }
        }
    }

    private suspend fun remoteViews(context: Context, info: AppWidgetProviderInfo): RemoteViews? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            info.generatedPreviewCategories and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0
        ) {
            runCatching {
                AppWidgetManager.getInstance(context).getWidgetPreview(info.provider, info.profile, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            }.onFailure { Log.w(TAG, "generated preview ${info.provider}", it) }.getOrNull()?.let { return@withContext it }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.previewLayout != 0) RemoteViews(info.provider.packageName, info.previewLayout)
        else null
    }

    /** Infla [rv] (en el hilo principal: son vistas) a [w] × [h] y lo dibuja reducido. */
    private fun render(context: Context, rv: RemoteViews, w: Int, h: Int, background: Int): Bitmap? = try {
        val view = rv.apply(context, FrameLayout(context))
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val scale = minOf(1f, MAX_PX.toFloat() / max(w, h))
        val bitmap = createBitmap((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        canvas.scale(scale, scale)
        view.draw(canvas)
        bitmap
    } catch (e: Exception) {
        Log.w(TAG, "preview", e)
        null
    }

    private fun drawable(d: Drawable, background: Int): Bitmap? {
        val iw = d.intrinsicWidth.takeIf { it > 0 } ?: return null
        val ih = d.intrinsicHeight.takeIf { it > 0 } ?: return null
        val scale = minOf(1f, MAX_PX.toFloat() / max(iw, ih))
        val bw = (iw * scale).roundToInt().coerceAtLeast(1)
        val bh = (ih * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            val bitmap = createBitmap(bw, bh, Bitmap.Config.RGB_565)
            val canvas = Canvas(bitmap)
            canvas.drawColor(background)
            d.setBounds(0, 0, bw, bh)
            d.draw(canvas)
            bitmap
        }.onFailure { Log.w(TAG, "preview image", it) }.getOrNull()
    }
}
