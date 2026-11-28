package mx.xpulse.rutas.navigation

import java.time.LocalTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import mx.xpulse.rutas.protocol.FrameFields

internal data class Point(val latitude: Double, val longitude: Double) {
    fun offsetFrom(origin: Point): Pair<Double, Double> =
        (longitude - origin.longitude) * 111_195 * cos(Math.toRadians(origin.latitude)) to
            (latitude - origin.latitude) * 111_195
}

internal enum class Maneuver(val label: String, val code: String) {
    SLIGHT_LEFT("Izquierda leve", "C"),
    SLIGHT_RIGHT("Derecha leve", "D"),
    LEFT("Izquierda", "I"),
    RIGHT("Derecha", "J"),
    SHARP_LEFT("Izquierda cerrada", "E"),
    SHARP_RIGHT("Derecha cerrada", "F"),
    STRAIGHT("Sigue recto", "G");

    companion object {
        fun fromModifier(modifier: String): Maneuver? =
            entries.firstOrNull { it.name.lowercase(Locale.ROOT).replace('_', ' ') == modifier }
    }
}

internal data class LegStep(
    val geometry: List<Point>,
    val durationSeconds: Double,
    val maneuver: Maneuver?,
    val street: String,
    val instruction: String = maneuver?.label.orEmpty(),
)

internal data class Guidance(
    val stepIndex: Int,
    val maneuver: Maneuver?,
    val street: String,
    val meters: Int,
    val remainingSeconds: Long,
    val arrived: Boolean,
    val instruction: String = maneuver?.label ?: "Consulta el trazado",
    val remainingMeters: Int = meters,
) {
    fun frame(eta: LocalTime): FrameFields? {
        val direction = maneuver?.code ?: return null
        val kilometers = meters > 999
        val distance = if (kilometers) {
            String.format(Locale.ROOT, "%03d.%d", (meters / 1000).coerceAtMost(999), (meters / 100) % 10)
        } else {
            String.format(Locale.ROOT, "%05d", meters)
        }
        return FrameFields(
            direction, distance, if (kilometers) "k" else "1",
            String.format(Locale.ROOT, "%02d", (eta.hour + 11) % 12 + 1),
            if (eta.hour < 12) "A" else "P",
            String.format(Locale.ROOT, "%02d", eta.minute), "M", "00", "0",
        )
    }
}

/** Projects fresh fixes onto nearby route segments and advances monotonically through steps. */
internal class RouteProgress(private val steps: List<LegStep>) {
    private data class Segment(val start: Point, val end: Point, val length: Double, val offset: Double)
    private class StepGeometry(points: List<Point>) {
        var length = 0.0
            private set
        val segments = points.zipWithNext { start, end ->
            val (x, y) = end.offsetFrom(start)
            val segment = Segment(start, end, hypot(x, y), length)
            length += segment.length
            segment
        }.filter { it.length > 0 }
    }

    private val geometry = steps.map { StepGeometry(it.geometry) }
    private var stepIndex = 0
    private var offset = 0.0

    init {
        require(steps.size >= 2 && geometry.first().length > 0)
    }

    fun rejoin(point: Point, accuracy: Float): Guidance? {
        if (accuracy > 40 || !accuracy.isFinite()) return null
        var best = 45.0
        var candidate = -1
        var candidateOffset = 0.0
        for (index in stepIndex until steps.lastIndex) for (segment in geometry[index].segments) {
            val (x, y) = segment.end.offsetFrom(segment.start)
            val (px, py) = point.offsetFrom(segment.start)
            val fraction = ((x * px + y * py) / (segment.length * segment.length)).coerceIn(0.0, 1.0)
            val projected = segment.offset + fraction * segment.length
            if (index == stepIndex && projected + 35 < offset) continue
            val distance = hypot(px - fraction * x, py - fraction * y)
            if (distance < best) { best = distance; candidate = index; candidateOffset = projected }
        }
        if (candidate < 0) return null
        if (candidate > stepIndex) { stepIndex = candidate; offset = candidateOffset }
        return update(point, accuracy)
    }

    fun update(point: Point, accuracy: Float): Guidance? {
        if (accuracy > 40 || !accuracy.isFinite()) return null
        var bestDistance = 45.0
        var bestStep = stepIndex
        var bestOffset = offset
        var matched = false
        val lastCandidate = minOf(stepIndex + 1, steps.lastIndex - 1)
        for (index in stepIndex..lastCandidate) {
            for (segment in geometry[index].segments) {
                val (x, y) = segment.end.offsetFrom(segment.start)
                val (px, py) = point.offsetFrom(segment.start)
                val fraction = ((x * px + y * py) / (segment.length * segment.length)).coerceIn(0.0, 1.0)
                val projected = segment.offset + fraction * segment.length
                if (index == stepIndex && projected + 35 < offset) continue
                if (index > stepIndex && geometry[stepIndex].length - offset > 90) continue
                val distance = hypot(px - fraction * x, py - fraction * y)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestStep = index
                    bestOffset = projected
                    matched = true
                }
            }
        }
        if (!matched) return null
        offset = if (bestStep == stepIndex) maxOf(offset, bestOffset) else bestOffset
        stepIndex = bestStep
        val length = geometry[stepIndex].length
        val meters = (length - offset).roundToInt().coerceAtLeast(0)
        val finalStep = stepIndex == steps.lastIndex - 1
        val following = steps[stepIndex + 1]
        val remaining = steps[stepIndex].durationSeconds * ((length - offset) / length) +
            steps.drop(stepIndex + 1).sumOf { it.durationSeconds }
        return Guidance(
            stepIndex,
            if (finalStep) Maneuver.STRAIGHT else following.maneuver,
            following.street,
            meters,
            remaining.toLong().coerceAtLeast(0),
            finalStep && meters <= 12 && bestDistance <= 20,
            if (finalStep) "Sigue hasta el destino" else following.instruction.ifBlank { "Consulta el trazado" },
            (length - offset + geometry.drop(stepIndex + 1).sumOf { it.length }).roundToInt().coerceAtLeast(0),
        )
    }
}
