package com.bustracker.app

import kotlin.math.min
import kotlin.math.roundToInt

data class BusReading(val point: Point, val timeMs: Long, val name: String, val speedKmh: Int)

data class Alert(val title: String, val text: String, val endsTrip: Boolean = false)

/** Decides when to alert during one trip. Has no Android code, so it can be unit tested. */
class AlertEngine(private val startMs: Long) {

    /** Latest trustworthy distance, or null when either location is missing or old. */
    var distance: Double? = null
        private set

    private var closest = Double.MAX_VALUE
    private var lastThreshold = Int.MAX_VALUE
    private var previousBus: Point? = null
    private var phoneMissingSince: Long? = null
    private var warnedAboutBus = false
    private var warnedAboutPhone = false

    /** Call on every check. [bus] is the last known reading, [me] is null if the phone has no fix. */
    fun update(nowMs: Long, bus: BusReading?, me: Point?): Alert? {
        distance = null

        if (nowMs - (bus?.timeMs ?: startMs) > MISSING_AFTER_MS) {
            if (warnedAboutBus) return null
            warnedAboutBus = true
            return Alert("Bus location is not updating", "Distance alerts are paused until it comes back.")
        }
        if (bus == null) return null
        warnedAboutBus = false

        if (me == null) {
            val since = phoneMissingSince ?: nowMs.also { phoneMissingSince = it }
            if (warnedAboutPhone || nowMs - since <= MISSING_AFTER_MS) return null
            warnedAboutPhone = true
            return Alert("Can't find your location", "Check that location is on, or move near a window.")
        }
        phoneMissingSince = null
        warnedAboutPhone = false

        val now = distanceMeters(me, bus.point)
        distance = now

        // The bus can go past between two GPS updates, so check the path as well.
        val previous = previousBus
        previousBus = bus.point
        val nearest = if (previous != null && distanceMeters(previous, bus.point) <= MAX_PATH_M) {
            distanceToPathMeters(me, previous, bus.point)
        } else {
            now
        }
        closest = min(closest, nearest)

        if (now <= ARRIVED_M) {
            return Alert("Your bus is here", "${bus.name} has reached you. Tracking stopped.", endsTrip = true)
        }
        // Roads bend, so the bus must move clearly away before the trip ends,
        // with more room allowed when it has not yet been close.
        val passed = (closest <= NEAR_M && now > closest + 150) || (closest <= 1000 && now > closest + 500)
        if (passed) {
            return Alert(
                "Your bus has passed you",
                "${bus.name} is ${now.roundToInt()} m away and moving away. Tracking stopped.",
                endsTrip = true,
            )
        }

        val threshold = THRESHOLDS_M.firstOrNull { now <= it } ?: return null
        if (threshold >= lastThreshold) return null
        lastThreshold = threshold
        return Alert("Bus is ${now.roundToInt()} m away", "${bus.name} · ${bus.speedKmh} km/h")
    }

    companion object {
        private val THRESHOLDS_M = listOf(250, 500, 750, 1000)
        private const val ARRIVED_M = 50.0
        private const val NEAR_M = 250.0
        private const val MAX_PATH_M = 1000.0
        private const val MISSING_AFTER_MS = 3 * 60_000L
    }
}
