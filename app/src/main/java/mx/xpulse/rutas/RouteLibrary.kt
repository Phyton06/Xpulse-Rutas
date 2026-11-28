package mx.xpulse.rutas

import android.content.Context
import android.util.AtomicFile
import java.io.File
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Maneuver
import mx.xpulse.rutas.navigation.Point
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedRoute(
    val id: String,
    val title: String,
    val steps: List<LegStep>,
    val saved: Boolean = false,
    val favorite: Boolean = false,
    val modifiedAt: Long = 0L,
) {
    val points: List<Point> get() = steps.flatMap { it.geometry }
    fun matchesItinerary(other: SavedRoute?): Boolean = other != null && id == other.id && steps == other.steps
}

internal data class TrackSample(val point: Point, val timestamp: Long)

internal data class Trip(
    val routeId: String,
    val startedAt: Long,
    val endedAt: Long,
    val meters: Int,
    val arrived: Boolean,
    val samples: List<TrackSample> = emptyList(),
) {
    val track: List<Point> get() = samples.map { it.point }
    val hasSampleTimes: Boolean get() = samples.size >= 2 && samples.all { it.timestamp > 0L }
    val stopMarkers: List<Pair<Point, Long>> get() {
        val result = mutableListOf<Pair<Point, Long>>()
        if (!hasSampleTimes) return result
        var anchor: TrackSample? = null
        var lastStill: TrackSample? = null
        for (sample in samples) {
            if (anchor == null) { anchor = sample; lastStill = sample; continue }
            val (x,y) = sample.point.offsetFrom(anchor!!.point)
            if (kotlin.math.hypot(x,y) <= 30.0) lastStill = sample else {
                val end = lastStill
                if (end != null && end.timestamp - anchor!!.timestamp >= 180_000L) result += anchor!!.point to (end.timestamp-anchor!!.timestamp)
                anchor = sample; lastStill = sample
            }
        }
        val end = lastStill
        if (anchor != null && end != null && end.timestamp-anchor!!.timestamp >= 180_000L) result += anchor!!.point to (end.timestamp-anchor!!.timestamp)
        return result
    }
    val movingSeconds: Long get() {
        var stopped = 0L
        for ((point,duration) in stopMarkers) stopped += duration/1000L
        return ((endedAt-startedAt)/1000L-stopped).coerceAtLeast(1L)
    }
    val averageKmh: Double get() = meters / 1000.0 / (movingSeconds / 3600.0)
    val estimatedFuelLiters: Double get() = meters / 1000.0 / 40.0
}

internal class RouteLibrary(
    context: Context, val userId: String? = null,
    private val beforeLegacyMetadataCommit: (() -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val file = AtomicFile(File(context.filesDir,
        if (userId == null) "route-library.json" else "route-library-$userId.json"))
    private val routes = linkedMapOf<String, SavedRoute>()
    private val trips = mutableListOf<Trip>()
    private var localRevision = 0L
    private var acknowledgedRevision = 0L
    private var hasSyncMetadata = false

    init {
        withOwnerLock {
            reload()
            if (userId != null && !hasSyncMetadata && (routes.isNotEmpty() || trips.isNotEmpty())) {
                beforeLegacyMetadataCommit?.invoke()
                localRevision = 1L
                acknowledgedRevision = 0L
                armPendingRevision(localRevision)
                write(routes.values, trips, localRevision, acknowledgedRevision)
                hasSyncMetadata = true
            }
        }
    }

    fun reload() = withOwnerLock {
        routes.clear()
        trips.clear()
        localRevision = 0L
        acknowledgedRevision = 0L
        hasSyncMetadata = false
        if (file.baseFile.exists()) {
            val root = JSONObject(String(file.readFully(), Charsets.UTF_8))
            hasSyncMetadata = root.has(SYNC_REVISION) && root.has(SYNC_ACKNOWLEDGED)
            localRevision = root.optLong(SYNC_REVISION, 0L)
            acknowledgedRevision = root.optLong(SYNC_ACKNOWLEDGED, 0L)
            val saved = root.getJSONArray("routes")
            for (i in 0 until saved.length()) {
                val row = saved.getJSONObject(i)
                val steps = row.getJSONArray("steps")
                val route = SavedRoute(
                    row.getString("id"), row.getString("title"),
                    List(steps.length()) { j -> decodeStep(steps.getJSONObject(j)) },
                    row.getBoolean("saved"), row.getBoolean("favorite"), row.optLong("modifiedAt"),
                )
                routes[route.id] = route
            }
            val history = root.getJSONArray("trips")
            for (i in 0 until history.length()) {
                val row = history.getJSONObject(i)
                val track = row.optJSONArray("track")
                trips += Trip(row.getString("route"), row.getLong("start"), row.getLong("end"),
                    row.getInt("meters"), row.getBoolean("arrived"),
                    if (track == null) emptyList() else List(track.length()) { j ->
                        track.getJSONArray(j).let { a -> TrackSample(Point(a.getDouble(0), a.getDouble(1)), a.optLong(2, 0L)) }
                    })
            }
        }
    }

    fun snapshot(): JSONObject = withOwnerLock {
        reload()
        snapshotPayload()
    }

    fun syncSnapshot(): Pair<Long?, JSONObject> = withOwnerLock {
        reload()
        pendingSyncRevisionLocked() to snapshotPayload()
    }

    private fun snapshotPayload(): JSONObject = if (file.baseFile.exists())
        JSONObject(String(file.readFully(), Charsets.UTF_8)).apply {
            remove(SYNC_REVISION)
            remove(SYNC_ACKNOWLEDGED)
        }
    else JSONObject().put("routes", JSONArray()).put("trips", JSONArray())

    fun pendingSyncRevision(): Long? = withOwnerLock {
        reload()
        pendingSyncRevisionLocked()
    }

    private fun pendingSyncRevisionLocked(): Long? =
        localRevision.takeIf { it > acknowledgedRevision }

    fun acknowledgeSync(revision: Long): Boolean {
        val acknowledged = withOwnerLock {
            reload()
            if (localRevision != revision || revision <= acknowledgedRevision) return@withOwnerLock false
            write(routes.values, trips, localRevision, revision)
            reload()
            acknowledgedRevision == revision && localRevision == revision
        }
        if (acknowledged) userId?.let { RouteSyncScheduler.disarmThrough(appContext, it, revision) }
        return acknowledged
    }

    private fun nextLocalRevision(): Long = maxOf(localRevision, acknowledgedRevision) + 1L

    private fun armPendingRevision(revision: Long) {
        if (revision > 0L) userId?.let { runCatching { RouteSyncScheduler.armBeforeCommit(appContext, it, revision) } }
    }

    private fun enqueuePendingRevision(revision: Long) {
        userId?.let { owner -> RouteSyncScheduler.enqueue(appContext, owner, revision) }
    }

    private inline fun <T> withOwnerLock(block: () -> T): T =
        synchronized(ownerLock(userId, file.baseFile.absolutePath), block)

    fun mergeSnapshot(remote: JSONObject) = withOwnerLock {
        reload()
        val mergedRoutes = LinkedHashMap(routes)
        val remoteRoutes = remote.optJSONArray("routes") ?: JSONArray()
        for (i in 0 until remoteRoutes.length()) {
            val row = remoteRoutes.getJSONObject(i)
            val steps = row.getJSONArray("steps")
            val incoming = SavedRoute(row.getString("id"), row.getString("title"),
                List(steps.length()) { j -> decodeStep(steps.getJSONObject(j)) },
                row.getBoolean("saved"), row.getBoolean("favorite"), row.optLong("modifiedAt"))
            val existing = mergedRoutes[incoming.id]
            if (existing == null || incoming.modifiedAt > existing.modifiedAt) mergedRoutes[incoming.id] = incoming
        }
        val mergedTrips = trips.toMutableList()
        val seen = trips.map { "${it.routeId}:${it.startedAt}" }.toMutableSet()
        val remoteTrips = remote.optJSONArray("trips") ?: JSONArray()
        for (i in 0 until remoteTrips.length()) {
            val row = remoteTrips.getJSONObject(i)
            val key = "${row.getString("route")}:${row.getLong("start")}" 
            if (seen.add(key)) {
                val track = row.optJSONArray("track")
                mergedTrips += Trip(row.getString("route"), row.getLong("start"), row.getLong("end"),
                    row.getInt("meters"), row.getBoolean("arrived"),
                    if (track == null) emptyList() else List(track.length()) { j ->
                        track.getJSONArray(j).let { a -> TrackSample(Point(a.getDouble(0), a.getDouble(1)), a.optLong(2, 0L)) }
                    })
            }
        }
        write(mergedRoutes.values, mergedTrips, localRevision, acknowledgedRevision)
        reload()
    }

    fun route(id: String) = withOwnerLock { routes[id] }
    fun saved() = withOwnerLock { routes.values.filter { it.saved }.asReversed() }
    fun favorites() = saved().filter { it.favorite }
    fun history() = withOwnerLock { trips.asReversed().toList() }

    fun save(route: SavedRoute): SavedRoute {
        val saved = route.copy(saved = true, modifiedAt = System.currentTimeMillis())
        val revision = withOwnerLock { put(saved) }
        enqueuePendingRevision(revision)
        return saved
    }

    fun toggleFavorite(route: SavedRoute): SavedRoute {
        val updated = route.copy(saved = true, favorite = !route.favorite, modifiedAt = System.currentTimeMillis())
        val revision = withOwnerLock { put(updated) }
        enqueuePendingRevision(revision)
        return updated
    }

    fun record(route: SavedRoute, trip: Trip) {
        val revision = withOwnerLock {
            reload()
            if (trips.any { it.routeId == trip.routeId && it.startedAt == trip.startedAt }) return@withOwnerLock null
            val updatedRoutes = LinkedHashMap(routes).apply { putIfAbsent(route.id, route) }
            val next = nextLocalRevision()
            armPendingRevision(next)
            write(updatedRoutes.values, trips + trip, next, acknowledgedRevision)
            reload()
            next
        }
        revision?.let(::enqueuePendingRevision)
    }

    /** Commits trip and dirty watermark together, then verifies the durable record before scheduling. */
    fun recordConfirmed(route: SavedRoute, trip: Trip): Boolean {
        val result = withOwnerLock {
            reload()
            if (trips.any { it.routeId == trip.routeId && it.startedAt == trip.startedAt }) return@withOwnerLock true to null
            val revision = runCatching {
                val updatedRoutes = LinkedHashMap(routes).apply { putIfAbsent(route.id, route) }
                val next = nextLocalRevision()
                armPendingRevision(next)
                write(updatedRoutes.values, trips + trip, next, acknowledgedRevision)
                reload()
                next.takeIf { trips.any { saved -> saved.routeId == trip.routeId && saved.startedAt == trip.startedAt } }
            }.getOrNull()
            (revision != null) to revision
        }
        result.second?.let(::enqueuePendingRevision)
        return result.first
    }

    private fun put(route: SavedRoute): Long {
        reload()
        val updated = LinkedHashMap(routes).apply { put(route.id, route) }
        val revision = nextLocalRevision()
        armPendingRevision(revision)
        write(updated.values, trips, revision, acknowledgedRevision)
        reload()
        return revision
    }

    private fun write(
        routes: Collection<SavedRoute>, history: List<Trip>, revision: Long = localRevision,
        acknowledged: Long = acknowledgedRevision,
    ) {
        val root = JSONObject().put(SYNC_REVISION, revision).put(SYNC_ACKNOWLEDGED, acknowledged)
            .put("routes", JSONArray(routes.map { route ->
            JSONObject().put("id", route.id).put("title", route.title)
                .put("saved", route.saved).put("favorite", route.favorite).put("modifiedAt", route.modifiedAt)
                .put("steps", JSONArray(route.steps.map { encodeStep(it) }))
        })).put("trips", JSONArray(history.map { trip ->
            JSONObject().put("route", trip.routeId).put("start", trip.startedAt)
                .put("end", trip.endedAt).put("meters", trip.meters).put("arrived", trip.arrived)
                .put("track", JSONArray(trip.samples.map { JSONArray(listOf(it.point.latitude, it.point.longitude, it.timestamp)) }))
        }))
        val output = file.startWrite()
        try {
            output.write(root.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun encodeStep(step: LegStep): JSONObject =
        JSONObject().put("duration", step.durationSeconds).put("maneuver", step.maneuver?.name.orEmpty())
            .put("street", step.street).put("instruction", step.instruction)
            .put("points", JSONArray(step.geometry.map { JSONArray(listOf(it.latitude, it.longitude)) }))

    private fun decodeStep(row: JSONObject): LegStep {
        val points = row.getJSONArray("points")
        val maneuver = row.optString("maneuver").takeIf { it.isNotEmpty() }?.let(Maneuver::valueOf)
        return LegStep(List(points.length()) { i ->
            points.getJSONArray(i).let { Point(it.getDouble(0), it.getDouble(1)) }
        }, row.getDouble("duration"), maneuver, row.optString("street"), row.optString("instruction"))
    }

    companion object {
        private const val SYNC_REVISION = "_localSyncRevision"
        private const val SYNC_ACKNOWLEDGED = "_acknowledgedSyncRevision"
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private fun ownerLock(owner: String?, path: String): Any =
            locks.computeIfAbsent(owner ?: "local:$path") { Any() }
    }
}

/** Guards library construction, local record and disk read-back as one free-ride commit attempt. */
internal fun recordRideConfirmed(context: android.content.Context, userId: String, route: SavedRoute, trip: Trip): Boolean =
    runCatching { RouteLibrary(context, userId).recordConfirmed(route, trip) }.getOrDefault(false)
