package com.irvingguerra.litedash

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

/** Kilómetros que hay en una milla. */
const val KM_PER_MILE = 1.609344f

/** Kilómetros (o km/h) a millas (o mph) si [imperial]; si no, tal cual. */
fun Float.toMiles(imperial: Boolean): Float = if (imperial) this / KM_PER_MILE else this

/** Lo más que se le puede quitar o sumar a la velocidad que se enseña, en por ciento. */
const val SPEED_CORRECTION_MIN = -10
const val SPEED_CORRECTION_MAX = 15

/**
 * La velocidad que se ENSEÑA, con la corrección del usuario en [percent] para que coincida con su tablero. Solo para el
 * número y la aguja: el viaje, el servicio y el aviso del límite siguen con la velocidad real.
 */
fun shownKmh(kmh: Float?, percent: Int): Float? =
    if (kmh == null || percent == 0) kmh else kmh * (1f + percent.coerceIn(SPEED_CORRECTION_MIN, SPEED_CORRECTION_MAX) / 100f)

/** Metros a la unidad de distancia que se muestra: millas o kilómetros. */
fun Double.metersToDistance(imperial: Boolean): Double = if (imperial) this / (KM_PER_MILE * 1000.0) else this / 1000.0

/**
 * Un radio en [km] como millas «bonitas» para la etiqueta: múltiplos de 5 desde 15 mi, entero abajo de eso
 * (10 km → 6, 25 → 15, 50 → 30, 100 → 60, 200 → 125).
 */
fun roundMiles(km: Int): Int {
    val miles = km / KM_PER_MILE
    return if (miles < 15f) miles.roundToInt() else (miles / 5f).roundToInt() * 5
}

/** Grados Celsius a Fahrenheit si [imperial]; si no, tal cual. */
fun Double.toFahrenheit(imperial: Boolean): Double = if (imperial) this * 9.0 / 5.0 + 32.0 else this

fun Float.toFahrenheit(imperial: Boolean): Float = toDouble().toFahrenheit(imperial).toFloat()

/**
 * Las unidades que se ven: [miles] = mph, millas, mpg y galones (si no, km/h, km, km/l y
 * litros); [economy] = cómo se dice el consumo (AUTO = mpg o km/l según [miles]); [fahrenheit] = °F (si no, °C). [fuelTankL] = litros del tanque si la gasolina se ve
 * en volumen (0 = en %, de fábrica). Sale de [Preferences.units].
 */
data class UnitChoice(val miles: Boolean, val fahrenheit: Boolean, val fuelTankL: Float = 0f, val economy: FuelEconomy = FuelEconomy.AUTO)

/** Cómo se dice el consumo; AUTO = con las unidades de velocidad (km/l, o mpg con millas). Los galones son de EE. UU. */
enum class FuelEconomy(val stored: String) {
    AUTO("auto"), KM_PER_L("km_l"), KM_PER_GAL("km_gal"), L_PER_100KM("l_100km"), MPG("mpg");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: AUTO
    }
}

/** La unidad de consumo que se ve de verdad (nunca AUTO). */
val UnitChoice.shownEconomy: FuelEconomy
    get() = if (economy != FuelEconomy.AUTO) economy else if (miles) FuelEconomy.MPG else FuelEconomy.KM_PER_L

/** Lo más que se muestra en l/100 km: parado o arrancando el consumo por distancia se va al infinito. */
private const val MAX_L_PER_100KM = 99.9f

/** Un consumo del bus (km/l) en la unidad que se ve. */
fun economyShown(kmPerL: Float, units: UnitChoice): Float = when (units.shownEconomy) {
    FuelEconomy.KM_PER_GAL -> kmPerL / GAL_PER_L
    FuelEconomy.L_PER_100KM -> if (kmPerL <= 0f) MAX_L_PER_100KM else (100f / kmPerL).coerceAtMost(MAX_L_PER_100KM)
    FuelEconomy.MPG -> kmPerL * MPG_PER_KML
    else -> kmPerL
}

/** km/l → millas por galón. */
internal const val MPG_PER_KML = 2.352f

/** Galones (EE. UU.) que hay en un litro. */
internal const val GAL_PER_L = 0.2642f

/** Cómo se ve la gasolina: el % que da el auto (de fábrica) o su volumen con el tamaño del tanque. */
enum class FuelShow(val stored: String) {
    PERCENT("percent"), VOLUME("volume");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: PERCENT
    }
}

/** El tanque más chico y más grande que se acepta (litros): fuera de eso es un error al escribir. */
private const val TANK_MIN_L = 1f
private const val TANK_MAX_L = 2000f

/** El tanque para la autonomía: vale aunque la gasolina se vea en %; 0 = no se ha puesto. */
fun rangeTank(tankL: Float) = if (tankL in TANK_MIN_L..TANK_MAX_L) tankL else 0f

/** Litros del tanque con que se calcula el volumen: 0 si se ve en % o aún no hay tamaño (sigue en %). */
fun fuelTankFor(show: FuelShow, tankL: Float) = if (show == FuelShow.VOLUME && tankL in TANK_MIN_L..TANK_MAX_L) tankL else 0f

/** El % de gasolina del auto como se ve: el mismo %, o un estimado en litros (galones con [UnitChoice.miles]). */
fun fuelShown(percent: Float, units: UnitChoice): Float {
    if (units.fuelTankL <= 0f) return percent
    val liters = percent.coerceIn(0f, 100f) / 100f * units.fuelTankL
    return if (units.miles) liters * GAL_PER_L else liters
}

/** Un número escrito con coma, punto o el separador árabe (٫), con o sin espacios; null si no se entiende. */
private fun parseDecimal(text: String): Float? =
    text.filterNot { it.isWhitespace() }.replace(',', '.').replace('\u066B', '.').toFloatOrNull()

/**
 * Lo escrito en el campo del tanque (en litros, o galones con [miles]) a litros; null si no es un tamaño válido. Acepta
 * coma, punto o el separador árabe (٫, el que pone [tankText] en persa y árabe) y espacios.
 */
fun parseTank(text: String, miles: Boolean): Float? {
    val n = parseDecimal(text) ?: return null
    val liters = if (miles) n / GAL_PER_L else n
    return liters.takeIf { it in TANK_MIN_L..TANK_MAX_L }
}

/** Cilindradas creíbles en litros: de una moto chica a un camión. */
private const val ENGINE_MIN_L = 0.05f
private const val ENGINE_MAX_L = 20f

/** Lo escrito en el campo del tamaño del motor, en litros ("1,6" o "1.6"); null si no es un número o no es creíble. */
fun parseEngine(text: String): Float? =
    parseDecimal(text)?.takeIf { it in ENGINE_MIN_L..ENGINE_MAX_L }

/**
 * Los litros guardados del tanque como se escriben en el campo (litros o galones), sin ceros de más y con el separador
 * decimal de [locale] ("45,5" en alemán); "" sin tamaño.
 */
fun tankText(liters: Float, miles: Boolean, locale: Locale): String {
    if (liters <= 0f) return ""
    val n = ((if (miles) liters * GAL_PER_L else liters) * 10).roundToInt() / 10f
    if (n % 1f == 0f) return n.toInt().toString()
    return n.toString().replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)
}

/** El litro más barato y más caro que se acepta, en cualquier moneda (hay donde cuesta decenas de miles). */
private const val FUEL_PRICE_MIN = 0.001f
private const val FUEL_PRICE_MAX = 1_000_000f

/** ¿El precio de la gasolina se escribe por galón? Solo si el consumo se ve en galones (mpg o km/gal). */
val UnitChoice.pricePerGallon: Boolean
    get() = shownEconomy == FuelEconomy.MPG || shownEconomy == FuelEconomy.KM_PER_GAL

/** El precio por litro guardado, para calcular; null = sin poner (o no es creíble). */
fun fuelPriceFor(perLiter: Float): Float? = perLiter.takeIf { it in FUEL_PRICE_MIN..FUEL_PRICE_MAX }

/** Lo escrito en el campo del precio (por litro, o por galón con [perGallon]) a precio por litro; null si no es válido. */
fun parseFuelPrice(text: String, perGallon: Boolean): Float? =
    parseDecimal(text)?.let { fuelPriceFor(if (perGallon) it * GAL_PER_L else it) }

/** El precio por litro guardado como se escribe en el campo, con el separador decimal de [locale]; "" sin precio. */
fun fuelPriceText(perLiter: Float, perGallon: Boolean, locale: Locale): String {
    val price = fuelPriceFor(perLiter) ?: return ""
    // A 7 cifras (lo que guarda un Float) para que 3.459 por galón no regrese como 3.4590001.
    val shown = BigDecimal((if (perGallon) price / GAL_PER_L else price).toDouble()).round(MathContext(7)).setScale(3, RoundingMode.HALF_UP)
    return shown.stripTrailingZeros().toPlainString().replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)
}

/** Velocidad y distancia elegidas en Ajustes; AUTO = según idioma y región ([imperialUnits]). */
enum class SpeedUnits(val stored: String) {
    AUTO("auto"), METRIC("metric"), IMPERIAL("imperial");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: AUTO
    }
}

/** Temperatura elegida en Ajustes; AUTO = según idioma y región ([imperialUnits]). */
enum class TempUnits(val stored: String) {
    AUTO("auto"), CELSIUS("celsius"), FAHRENHEIT("fahrenheit");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.stored == value } ?: AUTO
    }
}

/** Resuelve lo elegido; AUTO toma [autoImperial] (la regla de siempre). */
fun resolveUnits(speed: SpeedUnits, temp: TempUnits, autoImperial: Boolean) = UnitChoice(
    miles = when (speed) {
        SpeedUnits.AUTO -> autoImperial
        SpeedUnits.METRIC -> false
        SpeedUnits.IMPERIAL -> true
    },
    fahrenheit = when (temp) {
        TempUnits.AUTO -> autoImperial
        TempUnits.CELSIUS -> false
        TempUnits.FAHRENHEIT -> true
    },
)
