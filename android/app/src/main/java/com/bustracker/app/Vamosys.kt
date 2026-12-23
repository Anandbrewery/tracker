package com.bustracker.app

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLDecoder
import java.util.Base64

/** The details in a VamoSys share link that are needed to ask for the bus location. */
data class ShareLink(val vehicleCode: String, val userId: String, val group: String) {

    fun toJson(): String = JSONObject()
        .put("vehicleList", JSONArray().put(vehicleCode))
        .put("userId", userId)
        .put("group", group)
        .toString()

    companion object {
        private val PATH = Regex("/shareLinkForMultipleVehicles/([^/]+)/?")

        /** @throws IllegalArgumentException with a message that can be shown to the user. */
        fun parse(text: String): ShareLink {
            val uri = try {
                URI(text.trim())
            } catch (e: URISyntaxException) {
                throw IllegalArgumentException("This is not a valid link.")
            }
            val match = PATH.matchEntire(uri.path.orEmpty())
            require(uri.host == "gpsvtspro.vamosys.com" && match != null) {
                "This is not a gpsvtspro.vamosys.com share link."
            }
            val query = uri.rawQuery.orEmpty().split("&").associate {
                it.substringBefore("=") to URLDecoder.decode(it.substringAfter("=", ""), "UTF-8")
            }
            val key = query["key"]
            val group = query["group"]
            require(!key.isNullOrEmpty() && !group.isNullOrEmpty()) {
                "The link is incomplete. Copy all of it."
            }
            val userId = try {
                String(Base64.getDecoder().decode(key.replace(' ', '+')))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("The link is damaged. Copy it again.")
            }
            return ShareLink(match.groupValues[1], userId, group)
        }
    }
}

object Vamosys {
    private const val API = "https://gpsvtsprobend.vamosys.com/v2/getSelectedVehicleLocationV2"

    /** Fetches the live location. Call from a background thread. */
    @Throws(IOException::class)
    fun fetch(link: ShareLink): BusReading {
        val connection = URL(API).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(link.toJson().toByteArray()) }
            if (connection.responseCode != 200) {
                throw IOException("The bus server returned error ${connection.responseCode}.")
            }
            return parse(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    @Throws(IOException::class)
    fun parse(body: String): BusReading {
        try {
            val bus = JSONObject(body).optJSONArray("data")?.optJSONObject(0)
                ?: throw IOException("No bus found. The share link may have expired.")
            return BusReading(
                point = Point(bus.getDouble("latitude"), bus.getDouble("longitude")),
                // "lastSeen" is a 12-hour clock without AM/PM, so use the epoch time.
                timeMs = bus.getLong("date"),
                name = bus.optString("regNo", "Bus"),
                speedKmh = bus.optInt("speed"),
            )
        } catch (e: JSONException) {
            throw IOException("The bus server sent an unexpected reply.", e)
        }
    }
}
