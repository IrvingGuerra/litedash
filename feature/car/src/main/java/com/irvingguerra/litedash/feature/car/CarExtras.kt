package com.irvingguerra.litedash.feature.car

import android.graphics.Bitmap
import androidx.compose.runtime.Composable

/**
 * Lo que un módulo opcional de la APK oficial agrega al auto: cambios sobre cada cuadro ya pintado y una capa bajo
 * el auto. Este repo solo trae el enchufe: sin el módulo no hay nada y nada corre (ni se lee, ni se baja).
 */
interface CarExtras {
    /** Qué agrega ahora al auto [p] ("" = nada); va en la llave de la caché. [night] = la app se ve de noche. */
    @Composable
    fun look(p: CarPackage, night: Boolean): String

    /** Cambia el cuadro [name] ya pintado ([base], editable, a su ancho) según [look]. Solo en IO. */
    fun paint(p: CarPackage, name: String, look: String, base: Bitmap)

    /** Dónde va la capa bajo el auto en [name] (en anchos del auto, como el piso); null = no hay. */
    fun underBox(p: CarPackage, name: String, look: String): FloorBox?

    /** La capa bajo el auto en [name] para un auto de [widthPx] de ancho; null = nada. Solo en IO. */
    fun under(p: CarPackage, name: String, look: String, widthPx: Int): Bitmap?

    /** Sus ajustes, dentro de los del auto [p]. */
    @Composable
    fun Settings(p: CarPackage?)

    companion object {
        /** Lo pone la app: si esta pantalla tiene Pro (estado de Compose: quien lo lea al componer se entera del cambio). */
        var hasPro: () -> Boolean = { false }

        /** Lo pone la app: el pase de Pro vigente de la cuenta, para bajar lo de paga; null si no hay. Solo en IO. */
        var pass: () -> String? = { null }

        /** El módulo, si viene en esta APK. Se busca por nombre: este repo no lo conoce. */
        val module: CarExtras? by lazy {
            try {
                Class.forName("com.irvingguerra.litedash.pro.ProCarExtras").getDeclaredConstructor().newInstance() as CarExtras
            } catch (e: ReflectiveOperationException) {
                null
            } catch (e: ClassCastException) {
                null
            }
        }
    }
}
