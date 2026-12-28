package com.irvingguerra.litedash.feature.map

/** Lo que salió de pedir la ruta por internet. */
internal sealed interface OnlineTry {
    class Got(val route: Route) : OnlineTry

    /** No salió, y por qué. */
    class Missed(val why: OnlineMiss) : OnlineTry

    /** Ni se pidió: un viaje tan largo no cabe en la memoria de esta pantalla. */
    data object TooBig : OnlineTry
}

/**
 * En qué orden se prueban la ruta de la pantalla ([screen]) y la de internet ([online]):
 *
 * - Lo normal: la de la pantalla; la de internet solo si falta un mapa, las calles o las carreteras del país.
 * - De un estado a otro por las carreteras del país ya bajadas ([byRoads]): al pedirla manda la de internet (suele ser
 *   mejor: las carreteras solo traen las vías principales) y la de la pantalla queda de respaldo; al recalcular
 *   manejando ([guiding]), primero la de la pantalla, que no depende de la señal, y si no sale, la de internet.
 *
 * [fromRoads] = desde fuera de tus estados bajados, la ruta por las carreteras del país (null = no sale): también es de
 * la pantalla, así que manejando va antes que internet y al pedirla, después.
 */
internal fun planInOrder(
    byRoads: Boolean, guiding: Boolean, screen: () -> RoutePlan, fromRoads: (RoutePlan.NoState) -> RoutePlan?, online: () -> OnlineTry,
): RoutePlan {
    if (byRoads && !guiding) return (online() as? OnlineTry.Got)?.let { RoutePlan.Found(it.route) } ?: screen()
    val local = screen()
    val needsRoutes = local is RoutePlan.NeedsRoutes || local is RoutePlan.NeedsRoads
    val failedByRoads = byRoads && local is RoutePlan.Failed
    // Mientras carga la lista de estados se espera (al llegar se vuelve a planear): quizá sí está bajado.
    if (!local.missingMap && !needsRoutes && !failedByRoads) return local
    if (guiding && local is RoutePlan.NoState) fromRoads(local)?.let { return it }
    // Sin ruta en línea, a media carretera (fuera de los estados bajados) queda la de las carreteras del país.
    fun offline(miss: OnlineMiss) = (if (guiding) null else (local as? RoutePlan.NoState)?.let(fromRoads)) ?: local.missed(miss)
    return when (val answer = online()) {
        is OnlineTry.Got -> RoutePlan.Found(answer.route, (local as? RoutePlan.NeedsRoutes)?.region, local as? RoutePlan.NeedsRoads)
        is OnlineTry.Missed -> offline(answer.why)
        OnlineTry.TooBig ->
            if (needsRoutes || failedByRoads) local else offline(OnlineMiss.FAILED).takeIf { it is RoutePlan.Found } ?: RoutePlan.Failed(RouteError.TOO_BIG)
    }
}
