package com.irvingguerra.litedash.feature.car

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Los autos del segundo catálogo llegan en paquetes cerrados ([SEALED]) que solo abre un módulo opcional de la APK
 * oficial. Este repo solo trae el enchufe: sin el módulo ese catálogo no se lee y nada de esto corre.
 */
interface CarVault {
    /** De dónde se lee el segundo catálogo; vacío = el módulo vino sin sus llaves y no se usa. */
    val catalogUrl: String

    /**
     * Abre [sealed] (publicado como [name]) y deja en [zip] el paquete de siempre. Lanza IOException si no hay red
     * (puede hacer falta la primera vez de cada archivo); cualquier otra cosa = el archivo no sirve. Solo en IO.
     */
    fun open(context: Context, name: String, sealed: File, zip: File)

    /** El pedido de lo que hace falta para abrir [name], para que otro con internet (el celular) lo lleve por esta pantalla. */
    fun ticket(context: Context, name: String): JSONObject

    /** Guarda lo que trajo el celular para abrir [name] (versión de llaves [kid]); si no sirve, [open] lo pide de nuevo. */
    fun keep(context: Context, name: String, kid: Int, half: String)

    companion object {
        /** Con qué termina el nombre de un paquete cerrado. */
        const val SEALED = ".ldc"

        /** El módulo, si viene en esta APK. Se busca por nombre: este repo no lo conoce. */
        val module: CarVault? by lazy {
            try {
                (Class.forName("com.irvingguerra.litedash.pro.ProCarVault").getDeclaredConstructor().newInstance() as CarVault)
                    .takeIf { it.catalogUrl.isNotEmpty() }
            } catch (e: ReflectiveOperationException) {
                null
            } catch (e: ClassCastException) {
                null
            } catch (e: LinkageError) {
                // Un módulo armado contra otra versión de esta interfaz: como si no viniera.
                null
            }
        }
    }
}
