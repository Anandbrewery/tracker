package com.bustracker.app

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_000.0

data class Point(val lat: Double, val lng: Double)

/** Straight-line (haversine) distance in metres. */
fun distanceMeters(a: Point, b: Point): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val dLat = lat2 - lat1
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLng / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h))
}

/** Closest distance in metres from [p] to the straight line between [from] and [to]. */
fun distanceToPathMeters(p: Point, from: Point, to: Point): Double {
    // Flat x/y metres centred on p; accurate enough over a few kilometres.
    val scaleX = cos(Math.toRadians(p.lat))
    fun x(q: Point) = Math.toRadians(q.lng - p.lng) * scaleX * EARTH_RADIUS_M
    fun y(q: Point) = Math.toRadians(q.lat - p.lat) * EARTH_RADIUS_M
    val dx = x(to) - x(from)
    val dy = y(to) - y(from)
    val lengthSquared = dx * dx + dy * dy
    if (lengthSquared == 0.0) return hypot(x(from), y(from))
    val t = (-(x(from) * dx + y(from) * dy) / lengthSquared).coerceIn(0.0, 1.0)
    return hypot(x(from) + t * dx, y(from) + t * dy)
}
