package com.irvingguerra.litedash.feature.obd

import com.irvingguerra.litedash.core.vehicle.Signal

/**
 * Un dato que el auto no da tal cual y se calcula de otros: [needs] son los que hacen
 * falta, [extras] los que mejoran la cuenta si el auto los tiene. [smoothing] (0–1]
 * suaviza los que brincan mucho (1 = sin suavizar).
 */
class Derived(
    val signal: String,
    val needs: List<String>,
    /** De estos hace falta al menos uno, en orden de preferencia: se pide solo el primero que dé el auto. */
    val anyOf: List<String> = emptyList(),
    val extras: List<String> = emptyList(),
    val smoothing: Float = 1f,
    val compute: (Map<String, Float>) -> Float?,
)

/** Gasolina: 14.7 g de aire por cada gramo que se quema, y un litro pesa 737 g. */
private const val AIR_FUEL = 14.7f
private const val FUEL_GRAMS_PER_LITER = 737f
/** Litros de gasolina por cada gramo de aire (lo usa también el registro de viajes). */
internal const val LITERS_PER_GRAM_AIR = 1f / (AIR_FUEL * FUEL_GRAMS_PER_LITER)
/** Presión del aire a nivel del mar (kPa), si el auto no la reporta. */
private const val SEA_LEVEL_KPA = 101.3f

/** Kilómetros por litro con el flujo de aire (MAF) y la velocidad; null parado (no hay km). */
fun consumption(mafGramsPerSecond: Float, speedKmh: Float): Float? {
    if (speedKmh < 5f || mafGramsPerSecond <= 0f) return null
    val litersPerHour = mafGramsPerSecond * 3600f / (AIR_FUEL * FUEL_GRAMS_PER_LITER)
    return speedKmh / litersPerHour
}

/** Constante del aire en kPa·L/(g·K), lo que llena un motor de gasolina sin turbo (0.85 es lo típico) y el aire si el auto no da su temperatura. */
private const val AIR_GAS_CONSTANT = 0.28705f
private const val VOLUMETRIC_EFFICIENCY = 0.85f
private const val DEFAULT_INTAKE_C = 25f

/**
 * Flujo de aire (g/s) estimado para autos sin sensor MAF: el motor de [liters] aspira su volumen cada dos vueltas, a la
 * presión de admisión [mapKpa] y la temperatura [intakeC]. Un estimado (±15 %); null si falta rpm o presión.
 */
fun estimatedAirFlow(rpm: Float?, mapKpa: Float?, intakeC: Float?, liters: Float): Float? {
    if (rpm == null || mapKpa == null || liters <= 0f) return null
    val kelvin = (intakeC ?: DEFAULT_INTAKE_C) + 273.15f
    return (rpm / 120f * liters * mapKpa / (AIR_GAS_CONSTANT * kelvin) * VOLUMETRIC_EFFICIENCY).coerceAtLeast(0f)
}

val DerivedSignals = listOf(
    // Consumo: con el gasto de gasolina (PID 5E) si el auto lo da, que es más exacto; si no, con el MAF
    // (por eso FUEL_RATE va primero: es el único de los dos que se pide).
    Derived(Signal.CONSUMPTION, needs = listOf(Signal.SPEED), anyOf = listOf(Signal.FUEL_RATE, Signal.MAF), smoothing = 0.2f) { v ->
        val speed = v[Signal.SPEED] ?: return@Derived null
        val litersPerHour = v[Signal.FUEL_RATE]
        when {
            litersPerHour != null && litersPerHour > 0f -> if (speed >= 5f) speed / litersPerHour else null
            else -> consumption(v[Signal.MAF] ?: return@Derived null, speed)
        }
    },
    // Turbo: presión de admisión menos la del aire (con la de la altura si el auto la da).
    Derived(Signal.BOOST, needs = listOf(Signal.MAP), extras = listOf(Signal.BARO)) { v ->
        (v[Signal.MAP] ?: return@Derived null) - (v[Signal.BARO] ?: SEA_LEVEL_KPA)
    },
)
