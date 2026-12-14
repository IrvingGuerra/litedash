package com.irvingguerra.litedash.feature.obd

import com.irvingguerra.litedash.core.vehicle.KPA_PER_PSI

/*
 * Las recetas de esta tabla son derivadas de OBDb (https://github.com/OBDb), CC BY-SA 4.0,
 * adaptadas (compatible en un solo sentido con la GPL-3.0 de LiteDash). Solo las confirmadas con
 * capturas reales; el motor en CAN (de 11 bits, salvo el Renegade: 29 bits, y lee su módulo en otra red y regresa).
 * La investigación completa está en lo interno
 * (docs/tpms/OBD_TPMS.md).
 */

/**
 * La presión de llantas que ya sabe la computadora del auto (TPMS de fábrica). No hay un PID
 * estándar: cada marca la guarda en otro módulo y con otra petición. Cada [TireProfile] es una
 * de esas recetas. El orden de las llantas en todo esto: delantera izq., der., trasera izq., der.
 */
internal class TireProfile(
    /** Se guarda (el que contestó) y sale en Ajustes → Llantas. */
    val id: String,
    /** Primeras letras del VIN de los autos donde se prueba primero ("JA3" = Mitsubishi). */
    val vinPrefixes: List<String>,
    /** Comandos antes de las peticiones: la dirección del módulo, quién contesta y lo que pida. */
    val setup: List<String>,
    /** Las peticiones al módulo ("2123"); todas deben contestar que sí para que la receta sea de este auto. */
    val requests: List<String>,
    /**
     * El módulo vive en otra red del auto ([setup] cambia el protocolo del adaptador): solo se prueba si el VIN es de
     * [vinPrefixes] (nunca a ciegas en otro auto) y al terminar el adaptador regresa al protocolo del motor.
     */
    val otherBus: Boolean = false,
    /** De las respuestas (en el orden de [requests]) a las presiones y temperaturas. */
    val decode: (List<IntArray>) -> FactoryTires.Values,
)

/**
 * ¿Se puede probar esta receta en el auto de este [vin]? Las de otra red solo con su VIN y si la persona dijo que su
 * adaptador llega a esa red ([bodyNetwork], D#93): un ELM327 común no cambia de red y la pregunta saldría por la del motor.
 */
internal fun TireProfile.allowedFor(vin: String?, bodyNetwork: Boolean): Boolean =
    !otherBus || (bodyNetwork && vin != null && vinPrefixes.any { vin.startsWith(it) })

/** ¿El auto de este [vin] tiene sus llantas en otra red (y se pregunta si el adaptador llega)? */
fun bodyNetworkCar(vin: String?): Boolean = vin != null && TireProfiles.any { p -> p.otherBus && p.vinPrefixes.any { vin.startsWith(it) } }

/** "ATDPN" (p. ej. "A6") sin la A de «automático». */
private fun protocolOf(dpn: String?) = dpn?.removePrefix("A")

/** El motor habla CAN (11 o 29 bits, a 500 o 250 kbps): solo ahí hay recetas. */
internal fun canEngine(dpn: String?) = protocolOf(dpn) in setOf("6", "7", "8", "9")

/**
 * El motor habla CAN de 29 bits (D#93: el Renegade, "A7"): los módulos de las recetas de 11 bits no están ahí; solo
 * valen las de otra red.
 */
internal fun wideEngine(dpn: String?) = protocolOf(dpn) in setOf("7", "9")

/**
 * Lo que deja el adaptador como estaba tras una receta: si cambió de red, primero el protocolo del motor ([engineDpn] =
 * lo que dijo "ATDPN", p. ej. "A6"; fijo, sin volver a buscar) y luego [RESTORE_ENGINE] (con el motor en 29 bits, su
 * encabezado de 29: 18DB33F1).
 */
internal fun restoreFor(p: TireProfile, engineDpn: String?): List<String> {
    if (!p.otherBus) return RESTORE_ENGINE
    val proto = protocolOf(engineDpn)?.takeIf { it.length == 1 } ?: "0"
    val engine = if (wideEngine(engineDpn)) listOf("ATSHDB33F1") + RESTORE_ENGINE.drop(1) else RESTORE_ENGINE
    return listOf("ATSP$proto", "ATCP18") + engine
}

/** Lo que dan las recetas: sin receta (el repositorio le pone la que contestó). */
private fun tireValues(kpa: List<Float?>, tempC: List<Float?> = emptyList()) = FactoryTires.Values(kpa, tempC, "")

/** Lo que contestó el auto (o por qué no). */
sealed interface FactoryTires {
    data object NotConnected : FactoryTires
    /** El auto no da la presión (se buscó todas las veces) o su protocolo no es de los que tienen receta. */
    data object Unsupported : FactoryTires
    /** Aún no se sabe: el escáner está conectando o la receta se vuelve a buscar al rato. */
    data object Waiting : FactoryTires
    /** Las cuatro llantas: kPa manométrica y °C (null = el sensor aún no dijo). [profile] = la receta que contestó. */
    data class Values(val kpa: List<Float?>, val tempC: List<Float?>, val profile: String) : FactoryTires
}

/** Lo que se le regresa al adaptador después: el motor otra vez (CAN de 11 bits) y lo demás de fábrica. */
internal val RESTORE_ENGINE = listOf("ATSH7DF", "ATCRA", "ATFCSM0", "ATCEA", "ATTAF1", "ATST32")

/** La dirección del módulo [header], quién contesta ([reply]) y el control de flujo hacia él (respuestas largas). */
private fun moduleSetup(header: String, reply: String, flow: Boolean = true) =
    listOf("ATSH$header", "ATCRA$reply") + if (flow) listOf("ATFCSH$header", "ATFCSD300000", "ATFCSM1") else emptyList()

/** Un byte que no es dato (0, FE, FF: el sensor aún no dijo) → null. */
private fun byteOf(d: IntArray, i: Int): Int? = d.getOrNull(i)?.takeIf { it != 0 && it < 0xFE }

/** Fuera de 0–600 kPa no es una llanta: se toma como "no dijo". */
private fun Float.orNullIfOdd(): Float? = takeIf { it in 0f..600f }

private fun psiByte(d: IntArray, i: Int, divisor: Float) = byteOf(d, i)?.let { (it / divisor * KPA_PER_PSI).orNullIfOdd() }
private fun tempByte(d: IntArray, i: Int, offset: Int) = byteOf(d, i)?.let { (it - offset).toFloat() }
private fun word(d: IntArray, i: Int): Int? {
    val hi = d.getOrNull(i) ?: return null
    val lo = d.getOrNull(i + 1) ?: return null
    return (hi * 256 + lo).takeIf { it != 0 && it != 0xFFFF }
}

/** Hyundai/Kia "22 C0 0B": presión y temperatura de cada llanta cada [step] bytes desde el 4. */
private fun hyundai(d: IntArray, step: Int) = tireValues(
    List(4) { psiByte(d, 4 + it * step, 5f) },
    List(4) { tempByte(d, 5 + it * step, 50) },
)

/**
 * Jeep (módulo de llantas 740 → 4C0, "22 A0F1…A0F4", una llanta por petición), en dos acomodos según el modelo:
 * Wrangler JL y Gladiator traen un 0 al inicio, la presión en el byte 1 (÷ 4 psi) y la temperatura en el 2 (− 50 °C);
 * Grand Cherokee trae la presión en el byte 0 (× 0.398 psi) y la temperatura en el 1. Se elige por las cuatro: el de
 * Wrangler solo si todas empiezan en 0 y su temperatura es creíble (en Grand Cherokee ese byte es otra cosa).
 */
private fun jeep(r: List<IntArray>): FactoryTires.Values {
    val wrangler = r.all { d -> d.getOrNull(0) == 0 && d.getOrNull(2)?.let { it in JEEP_TEMP_BYTES } == true }
    return if (wrangler) tireValues(r.map { psiByte(it, 1, 4f) }, r.map { tempByte(it, 2, 50) })
    else tireValues(r.map { d -> byteOf(d, 0)?.let { (it * 0.398f * KPA_PER_PSI).orNullIfOdd() } }, r.map { tempByte(it, 1, 50) })
}

/**
 * Renegade (y Compass hecho en Melfi): el RFHUB en la red de carrocería (CAN-B, 29 bits). Por llanta: los dos primeros
 * bytes = kPa × 10 y el quinto = °C + 60 (comprobado contra el tablero: 2.3/2.3/2.1/2.3 bar a −1 °C afuera).
 */
private fun renegade(r: List<IntArray>) = tireValues(
    r.map { d -> word(d, 0)?.let { (it / 10f).orNullIfOdd() } },
    r.map { d -> byteOf(d, 4)?.let { (it - 60).toFloat() }?.takeIf { it in -40f..130f } },
)

/** Temperaturas creíbles en el byte de Wrangler/Gladiator: −10 a 130 °C (con −50). */
private val JEEP_TEMP_BYTES = 40..180

/** Las recetas que se prueban, en orden; las de la marca del VIN van primero ([ordered]). */
internal val TireProfiles: List<TireProfile> = listOf(
    // ASX, RVR, Outlander Sport (plataforma GS; el Lancer la comparte, sin captura que lo confirme).
    TireProfile(
        "Mitsubishi", listOf("JA3", "JA4", "4A3", "4A4"), moduleSetup("600", "500"),
        listOf("2123", "2126", "2124", "2125"),
    ) { r -> tireValues(r.map { psiByte(it, 8, 5f) }, r.map { tempByte(it, 9, 50) }) },
    // Nissan reciente (≈2018+) y Mitsubishi con base Nissan (Outlander 2021+).
    TireProfile(
        "Nissan / Mitsubishi", listOf("JN1", "JN8", "1N4", "1N6", "3N1", "3N6", "3N8", "5N1", "JA4"), moduleSetup("743", "763"),
        listOf("220E26", "220E25", "220E28", "220E27"),
    ) { r -> tireValues(r.map { psiByte(it, 0, 4f) }) },
    // Nissan anterior (≈2014–2022).
    TireProfile(
        "Nissan", listOf("JN1", "JN8", "1N4", "1N6", "3N1", "3N6", "3N8", "5N1"), moduleSetup("758", "778", flow = false),
        listOf("220201", "220202", "220204", "220203"),
    ) { r -> tireValues(r.map { psiByte(it, 0, 4f) }) },
    // Toyota y Lexus (≈2012–2023): direccionamiento extendido 2A (adaptadores ELM327 v1.4b o mejores).
    TireProfile(
        "Toyota / Lexus", listOf("JT", "2T1", "2T2", "2T3", "4T1", "4T3", "4T4", "5TD", "5TF"),
        listOf("ATSH750", "ATCRA758", "ATCEA2A", "ATTA2A", "ATFCSH750", "ATFCSD2A300000", "ATFCSM1"),
        listOf("2130"),
    ) { r -> tireValues(List(4) { i -> byteOf(r[0], i)?.let { ((it / 58f - 0.5f) * 100f).orNullIfOdd() } }) },
    // Hyundai y Kia: dos acomodos según el modelo; el de 5 bytes por llanta si la respuesta alcanza y da presiones.
    TireProfile(
        "Hyundai / Kia", listOf("KMH", "KM8", "KNA", "KND", "5NP", "5NM", "5XX", "5XY", "3KP"), moduleSetup("7A0", "7A8"),
        listOf("22C00B"),
    ) { r ->
        val five = hyundai(r[0], 5)
        if (r[0].size >= 21 && five.kpa.all { it == null || it in 100f..450f } && five.kpa.any { it != null }) five else hyundai(r[0], 4)
    },
    // GM Global A (≈2013–2023): Chevrolet, GMC, Buick, Cadillac.
    TireProfile(
        "GM", listOf("1G", "2G", "3G", "KL"), moduleSetup("241", "641", flow = false),
        listOf("225005", "225006", "225008", "225007"),
    ) { r -> tireValues(r.map { d -> word(d, 0)?.let { (it / 16f).orNullIfOdd() } }) },
    // Ford y Lincoln (casi toda la gama 2011+).
    TireProfile(
        "Ford", listOf("1F", "2F", "3F", "1L", "5L", "MAJ", "NM0", "WF0"), moduleSetup("726", "72E", flow = false),
        listOf("222813", "222814", "222816", "222815"),
    ) { r -> tireValues(r.map { d -> word(d, 0)?.let { (it / 20f * KPA_PER_PSI).orNullIfOdd() } }) },
    // Mazda Skyactiv de 2.ª gen. (Mazda3 2019+, CX-30, CX-50…): presión y luego temperatura.
    TireProfile(
        "Mazda", listOf("JM1", "JM3", "3MZ", "3MV", "3MD"), moduleSetup("726", "72E", flow = false),
        listOf("22D922", "22D923", "22D924", "22D925", "22D926", "22D927", "22D928", "22D929"),
    ) { r -> tireValues(r.take(4).map { psiByte(it, 0, 5f) }, r.drop(4).map { tempByte(it, 0, 50) }) },
    // Subaru: las cuatro juntas, en el orden trasera izq., trasera der., delantera der., delantera izq.
    TireProfile(
        "Subaru", listOf("JF1", "JF2", "4S3", "4S4"), listOf("ATST64") + moduleSetup("753", "75B"),
        listOf("221022"),
    ) { r -> tireValues(listOf(3, 2, 0, 1).map { psiByte(r[0], it, 5f) }) },
    // Jeep con el módulo de llantas en 740 (Wrangler JL 2018+, Gladiator, Grand Cherokee ≈2016–2021); Ram y Dodge
    // comparten el prefijo del VIN. Patriot y Renegade no lo contestan (capturas de OBDb); el Renegade va aparte.
    TireProfile(
        "Jeep", listOf("1C4", "1C6", "1J4", "1J8", "3C4", "3C6"), moduleSetup("740", "4C0"),
        listOf("22A0F1", "22A0F2", "22A0F4", "22A0F3"),
    ) { r -> jeep(r) },
    // Jeep Renegade (1C4BU en América, ZAC en Europa): RFHUB en CAN-B de 29 bits, que solo alcanzan los adaptadores
    // que cambian de red (vLinker MC, OBDLink MX…). Un ELM327 común no contesta y la receta se descarta sola.
    TireProfile(
        "Jeep Renegade", listOf("1C4BU", "ZAC"),
        listOf("ATSPB", "ATCP18", "ATSHDAC7F1", "ATCRA18DAF1C7"),
        listOf("2240B1", "2240B2", "2240B3", "2240B4"),
        otherBus = true,
    ) { r -> renegade(r) },
)

/**
 * Antes de buscar receta en una conexión que ya hizo [searches] búsquedas (la última hace [sinceLastMs]): null = buscar
 * ya; si no, lo que se contesta. Entre búsquedas aún no se sabe (el módulo de llantas puede despertar al rato); tras
 * [ObdTiming.TIRE_SEARCHES] sin respuesta, el auto no la da.
 */
internal fun tireSearchGate(searches: Int, sinceLastMs: Long): FactoryTires? = when {
    searches >= ObdTiming.TIRE_SEARCHES -> FactoryTires.Unsupported
    searches > 0 && sinceLastMs < ObdTiming.TIRE_SEARCH_GAP_MS -> FactoryTires.Waiting
    else -> null
}

/** La búsqueda número [searches] terminó sin que ninguna receta contestara. */
internal fun tireSearchFailed(searches: Int): FactoryTires =
    if (searches < ObdTiming.TIRE_SEARCHES) FactoryTires.Waiting else FactoryTires.Unsupported

/**
 * Motor en 29 bits y ninguna receta para este auto: con el VIN leído es definitivo; sin VIN aún no se sabe
 * qué auto es y se trata como una búsqueda sin respuesta.
 */
internal fun wideWithoutRecipe(vinKnown: Boolean, searches: Int): FactoryTires =
    if (vinKnown) FactoryTires.Unsupported else tireSearchFailed(searches)

/** [TireProfiles] con primero las que corresponden al VIN (si se sabe); con el motor en 29 bits ([wide]), solo las de otra red. */
internal fun ordered(vin: String?, bodyNetwork: Boolean, wide: Boolean = false): List<TireProfile> {
    val allowed = TireProfiles.filter { it.allowedFor(vin, bodyNetwork) && (!wide || it.otherBus) }
    if (vin.isNullOrEmpty()) return allowed
    val (mine, rest) = allowed.partition { p -> p.vinPrefixes.any { vin.startsWith(it) } }
    return mine + rest
}
