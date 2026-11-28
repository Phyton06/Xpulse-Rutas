package mx.xpulse.rutas

data class MapNetworkPresentation(val title: String, val detail: String)

internal fun mapNetworkPresentation(
    validatedInternet: Boolean,
    routeVisible: Boolean,
): MapNetworkPresentation = when {
    validatedInternet -> MapNetworkPresentation(
        title = "Internet disponible",
        detail = if (routeVisible) {
            "La ruta que estás viendo permanece visible; la carga de cartografía depende del servicio de mapas."
        } else {
            "La carga de cartografía depende del servicio de mapas."
        },
    )
    routeVisible -> MapNetworkPresentation(
        title = "Sin Internet",
        detail = "La ruta que estás viendo permanece visible. El mapa base en línea no está disponible; la señal GPS se indica por separado.",
    )
    else -> MapNetworkPresentation(
        title = "Sin Internet",
        detail = "No hay una ruta en pantalla. El mapa base en línea no está disponible; la señal GPS se indica por separado.",
    )
}
