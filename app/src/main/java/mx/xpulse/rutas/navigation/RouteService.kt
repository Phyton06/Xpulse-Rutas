package mx.xpulse.rutas.navigation

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

internal object RouteService {
    private val unsupported = setOf("roundabout", "rotary", "roundabout turn", "exit roundabout", "exit rotary")
    private val straight = setOf("continue", "new name", "notification", "depart")

    internal data class Place(
        val label: String,
        val point: Point,
        val name: String? = null,
        val address: String? = null,
    ) {
        val displayName: String get() = name?.takeIf(String::isNotBlank) ?: label
        val displayAddress: String? get() = address?.takeIf { it.isNotBlank() && it != displayName }
    }
    internal data class RouteOption(
        val steps: List<LegStep>,
        val distanceMeters: Int,
        val durationSeconds: Long,
        val unpaved: Boolean,
    )

    fun search(query: String, near: Point): Place {
        return suggestions(query, near).firstOrNull() ?: throw IOException("No se encontró el lugar.")
    }

    fun suggestions(query: String, near: Point): List<Place> {
        val expanded = query.replace(Regex("^ut\\s+", RegexOption.IGNORE_CASE), "Universidad Tecnológica ")
        val encoded = URLEncoder.encode(expanded, StandardCharsets.UTF_8.name())
        val dy = 0.27
        val dx = dy / kotlin.math.cos(Math.toRadians(near.latitude)).coerceAtLeast(0.05)
        val bounds = "${near.longitude-dx},${near.latitude-dy},${near.longitude+dx},${near.latitude+dy}"
        val root = getJson("https://photon.komoot.io/api/?q=$encoded&lat=${near.latitude}&lon=${near.longitude}&bbox=$bounds&limit=12")
        val features = root.getJSONArray("features")
        return List(features.length()) { place(features.getJSONObject(it)) }.filter { val (x,y) = it.point.offsetFrom(near); kotlin.math.hypot(x,y) <= 30000 }
    }

    fun searchNearby(query: String, near: Point): List<Place> {
        val amenity = when(query) {
            "Gasolineras" -> "fuel"
            "Farmacias" -> "pharmacy"
            "Cajeros" -> "atm"
            else -> "restaurant"
        }
        val radius = 20000
        val q = if (query == "Cajeros") {
            // Some local maps record the ATM only as a bank branch. Include those nearby
            // cash access points so this category does not look empty in sparsely mapped areas.
            "[out:json][timeout:20];(nwr[amenity=atm](around:$radius,${near.latitude},${near.longitude});nwr[atm=yes](around:$radius,${near.latitude},${near.longitude});nwr[amenity=bank][atm!=no](around:$radius,${near.latitude},${near.longitude}););out center;"
        } else "[out:json][timeout:15];nwr[amenity=$amenity](around:$radius,${near.latitude},${near.longitude});out center;"
        val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
        val root = runCatching { getJson("https://overpass-api.de/api/interpreter?data=$encoded") }
            .recoverCatching { getJson("https://overpass.kumi.systems/api/interpreter?data=$encoded") }
            .getOrThrow()
        val rows = root.getJSONArray("elements")
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val pos = row.optJSONObject("center") ?: row
            val tags = row.optJSONObject("tags") ?: JSONObject()
            Place(tags.optString("name", tags.optString("brand", query)), Point(pos.getDouble("lat"), pos.getDouble("lon")))
        }.sortedBy { val (x,y) = it.point.offsetFrom(near); kotlin.math.hypot(x,y) }.take(80)
    }

    private fun place(feature: JSONObject): Place {
        val properties = feature.getJSONObject("properties")
        val coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates")
        val address = listOfNotNull(
            properties.optString("street").takeIf(String::isNotBlank),
            properties.optString("housenumber").takeIf(String::isNotBlank),
            properties.optString("postcode").takeIf(String::isNotBlank),
            properties.optString("city").takeIf(String::isNotBlank),
        ).joinToString(" ")
        val name = properties.optString("name")
        val label = listOf(name, address).filter(String::isNotBlank)
            .distinct().joinToString(" · ").ifBlank { "Lugar seleccionado" }
        return Place(label, Point(coordinates.getDouble(1), coordinates.getDouble(0)),
            name.takeIf(String::isNotBlank), address.takeIf(String::isNotBlank))
    }

    private fun getJson(url: String): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "XPulse-Rutas/1.0 (Android personal navigation)")
        return try {
            if (connection.responseCode != 200) throw IOException("Búsqueda de lugares: HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    fun route(points: List<Point>, preferUnpaved: Boolean = false): List<LegStep> {
        val options = routeOptions(points)
        return options.firstOrNull { it.unpaved == preferUnpaved }?.steps
            ?: options.first().steps
    }

    fun routeOptions(points: List<Point>): List<RouteOption> {
        require(points.size >= 2)
        val coordinates = points.joinToString(";") { "${it.longitude},${it.latitude}" }
        val connection = URL(
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/$coordinates" +
                "?alternatives=3&steps=true&geometries=geojson&overview=false",
        ).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "XPulse-Rutas/1.0 (personal navigation prototype)")
        try {
            if (connection.responseCode != 200) throw IOException("Servicio de rutas: HTTP ${connection.responseCode}")
            val root = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            if (root.optString("code") != "Ok") throw IOException("No se encontró una ruta.")
            val candidates = root.getJSONArray("routes")
            if (candidates.length() == 0) throw IOException("No se encontró una ruta por carretera.")
            val parsed = (0 until candidates.length()).map { parseRoute(candidates.getJSONObject(it)) }
            val dirt = classifyUnpaved(parsed)
            return parsed.mapIndexed { index, option -> option.copy(unpaved = index in dirt) }
                .sortedWith(compareBy<RouteOption> { it.unpaved }.thenBy { it.distanceMeters })
        } finally {
            connection.disconnect()
        }
    }

    private fun parseRoute(route: JSONObject): RouteOption {
        var duration = 0.0
        val legs = route.getJSONArray("legs")
        val steps = buildList {
            for (legIndex in 0 until legs.length()) {
                val leg = legs.getJSONObject(legIndex)
                val legSteps = leg.getJSONArray("steps")
                for (index in 0 until legSteps.length()) {
                    val step = legSteps.getJSONObject(index)
                    val maneuver = step.getJSONObject("maneuver")
                    val type = maneuver.getString("type")
                    val modifier = maneuver.optString("modifier")
                    val nodes = step.getJSONObject("geometry").getJSONArray("coordinates")
                    val direction = when {
                        type in unsupported || modifier == "uturn" -> null
                        type in straight && modifier.isBlank() -> Maneuver.STRAIGHT
                        else -> Maneuver.fromModifier(modifier)
                    }
                    val instruction = when {
                        modifier == "uturn" -> "Da vuelta en U"
                        type == "roundabout" || type == "rotary" || type == "roundabout turn" -> {
                            val exit = maneuver.optInt("exit")
                            if (exit > 0) "Toma la salida $exit de la glorieta" else "Entra en la glorieta"
                        }
                        type == "exit roundabout" || type == "exit rotary" -> "Sal de la glorieta"
                        else -> direction?.label.orEmpty()
                    }
                    duration += step.optDouble("duration")
                    add(LegStep(
                        List(nodes.length()) { node ->
                            val position = nodes.getJSONArray(node)
                            Point(position.getDouble(1), position.getDouble(0))
                        },
                        step.getDouble("duration"), direction, step.optString("name"), instruction,
                    ))
                }
            }
        }
        return RouteOption(steps, route.optDouble("distance").toInt(), duration.toLong(), false)
    }

    /** Uses explicit OSM surface/track tags; if Overpass is unavailable, never guesses that a road is dirt. */
    private fun classifyUnpaved(routes: List<RouteOption>): Set<Int> {
        if (routes.size < 2) return emptySet()
        return runCatching {
        val samples = routes.map { option ->
            option.steps.mapNotNull { step -> step.geometry.getOrNull(step.geometry.size / 2) }.distinct()
        }
        val allSamples = samples.flatten().distinctBy { "${it.latitude.format(5)},${it.longitude.format(5)}" }.take(80)
        if (allSamples.isEmpty()) return@runCatching emptySet()
        val query = buildString {
            append("[out:json][timeout:6];(")
            allSamples.forEach { append("way(around:15,${it.latitude},${it.longitude})[\"highway\"];") }
            append(");out tags geom;")
        }
        val connection = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 7_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("User-Agent", "XPulse-Rutas/1.0 (personal navigation)")
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        val body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        val ways = try {
            if (connection.responseCode != 200) throw IOException("Overpass HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()).getJSONArray("elements") }
        } finally { connection.disconnect() }
        val roughWays = (0 until ways.length()).mapNotNull { index ->
            val way = ways.getJSONObject(index)
            val tags = way.optJSONObject("tags") ?: return@mapNotNull null
            val surface = tags.optString("surface").lowercase()
            val trackType = tags.optString("tracktype").lowercase()
            val highway = tags.optString("highway").lowercase()
            val unpaved = surface in setOf("unpaved", "gravel", "fine_gravel", "dirt", "earth", "ground", "mud", "sand", "grass", "compacted") ||
                (highway == "track" && trackType in setOf("grade2", "grade3", "grade4", "grade5"))
            if (!unpaved) return@mapNotNull null
            val geometry = way.optJSONArray("geometry") ?: return@mapNotNull null
            val points = List(geometry.length()) { n ->
                val position = geometry.getJSONObject(n)
                Point(position.getDouble("lat"), position.getDouble("lon"))
            }
            points.takeIf { it.size >= 2 }
        }
        routes.indices.filter { index ->
            samples[index].any { sample -> roughWays.any { nearPolyline(sample, it, 18.0) } }
        }.toSet()
        }.getOrDefault(emptySet())
    }

    private fun nearPolyline(point: Point, line: List<Point>, toleranceMeters: Double): Boolean =
        line.zipWithNext().any { (start, end) ->
            val (dx, dy) = end.offsetFrom(start)
            val (px, py) = point.offsetFrom(start)
            val lengthSquared = dx * dx + dy * dy
            val fraction = if (lengthSquared == 0.0) 0.0 else ((px * dx + py * dy) / lengthSquared).coerceIn(0.0, 1.0)
            kotlin.math.hypot(px - fraction * dx, py - fraction * dy) <= toleranceMeters
        }

    private fun Double.format(digits: Int) = String.format(java.util.Locale.ROOT, "%.${digits}f", this)
}
