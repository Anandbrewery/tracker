package com.bustracker.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** Tracks one trip. A foreground service, so it keeps working while the phone is locked. */
class TrackingService : Service() {

    private lateinit var notifications: NotificationManager
    private lateinit var locations: LocationManager
    private var wakeLock: PowerManager.WakeLock? = null

    // Everything below is only used on the worker thread, apart from starting and stopping.
    private var thread: HandlerThread? = null
    private lateinit var worker: Handler
    private lateinit var engine: AlertEngine
    private var link: ShareLink? = null
    private var startMs = 0L
    private var demoStep = 0
    private var bus: BusReading? = null
    private var phone: Location? = null

    @Volatile
    private var stopped = false

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val current = phone
            if (current == null || ageMs(current) > 30_000 || location.accuracy <= current.accuracy * 1.5f) {
                phone = location
            }
        }

        // Android 10 has no default versions of these and would crash without them.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Needed on Android 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ONGOING, "Tracking in progress", NotificationManager.IMPORTANCE_LOW),
        )
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Bus alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            ID_ONGOING,
            ongoingNotification("Starting…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        if (thread == null) begin(demo = intent.action == ACTION_DEMO)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // MainActivity checks the permission before starting.
    private fun begin(demo: Boolean) {
        startMs = System.currentTimeMillis()
        engine = AlertEngine(startMs)
        if (!demo) {
            link = loadLink(this)
            if (link == null) {
                stopSelf()
                return
            }
        }

        val newThread = HandlerThread("tracking").apply { start() }
        thread = newThread
        worker = Handler(newThread.looper)
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bustracker:trip")
            .apply { acquire(MAX_TRIP_MS + 60_000) }

        if (!demo) {
            val fused = Build.VERSION.SDK_INT >= 31 && locations.hasProvider(LocationManager.FUSED_PROVIDER)
            val providers = if (fused) {
                listOf(LocationManager.FUSED_PROVIDER)
            } else {
                listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                    .filter { it in locations.allProviders }
            }
            for (provider in providers) {
                locations.requestLocationUpdates(provider, 5_000L, 0f, locationListener, newThread.looper)
            }
        }

        publish(running = true, headline = "Starting…", detail = "")
        worker.post { tick(demo) }
    }

    private fun tick(demo: Boolean) {
        if (stopped) return

        var problem: String? = null
        if (demo) {
            bus = demoReading()
        } else {
            try {
                bus = Vamosys.fetch(checkNotNull(link))
            } catch (e: IOException) {
                problem = "Can't reach the bus server"
            }
        }
        if (stopped) return

        val now = System.currentTimeMillis()
        val me = if (demo) DEMO_STOP else phone?.takeIf { ageMs(it) < PHONE_FIX_MAX_AGE_MS }
            ?.let { Point(it.latitude, it.longitude) }
        val alert = engine.update(now, bus, me)

        val distance = engine.distance
        val reading = bus
        val headline = when {
            distance != null -> "${distance.roundToInt()} m away"
            reading != null && me == null -> "Finding your location…"
            else -> "Waiting for the bus location…"
        }
        val detail = listOfNotNull(
            if (demo) "TEST" else null,
            reading?.let { "${it.name} · ${it.speedKmh} km/h · GPS ${max(0, (now - it.timeMs) / 1000)} s old" },
            problem,
        ).joinToString("\n")

        when {
            alert != null && alert.endsTrip -> return finish(alert)
            now - startMs > MAX_TRIP_MS ->
                return finish(Alert("Tracking stopped", "It ran for 3 hours, so it stopped to save battery."))
            alert != null -> showAlert(alert)
        }
        notifications.notify(ID_ONGOING, ongoingNotification(headline))
        publish(running = true, headline = headline, detail = detail)
        worker.postDelayed({ tick(demo) }, if (demo) 4_000L else 10_000L)
    }

    private fun finish(alert: Alert) {
        showAlert(alert)
        stopped = true
        publish(running = false, headline = alert.title, detail = alert.text)
        stopSelf()
    }

    override fun onDestroy() {
        val finishedByItself = stopped
        stopped = true
        locations.removeUpdates(locationListener)
        thread?.quitSafely()
        wakeLock?.let { if (it.isHeld) it.release() }
        if (!finishedByItself) publish(running = false, headline = "Not tracking", detail = "")
        super.onDestroy()
    }

    /** A pretend bus that starts 1200 m away and drives to the stop. */
    private fun demoReading(): BusReading {
        val metres = max(0, 1200 - 120 * demoStep++)
        val point = Point(DEMO_STOP.lat + metres / 111_195.0, DEMO_STOP.lng)
        return BusReading(point, System.currentTimeMillis(), "Test bus", 30)
    }

    private fun showAlert(alert: Alert) {
        val notification = Notification.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_bus)
            .setContentTitle(alert.title)
            .setContentText(alert.text)
            .setStyle(Notification.BigTextStyle().bigText(alert.text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        notifications.notify(ID_ALERT, notification)
    }

    private fun ongoingNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_bus)
            .setContentTitle("Tracking your bus")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp())
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
    )

    data class State(val running: Boolean, val headline: String, val detail: String)

    companion object {
        const val ACTION_START = "start"
        const val ACTION_DEMO = "demo"
        const val ACTION_STOP = "stop"

        private const val CHANNEL_ONGOING = "ongoing"
        private const val CHANNEL_ALERTS = "alerts"
        private const val ID_ONGOING = 1
        private const val ID_ALERT = 2
        private const val MAX_TRIP_MS = 3 * 60 * 60_000L
        private const val PHONE_FIX_MAX_AGE_MS = 2 * 60_000L
        private val DEMO_STOP = Point(13.0, 80.0)

        private val mainThread = Handler(Looper.getMainLooper())

        /** Only changed on the main thread. */
        var state = State(running = false, headline = "Not tracking", detail = "")
            private set
        var onStateChanged: (() -> Unit)? = null

        private fun publish(running: Boolean, headline: String, detail: String) {
            mainThread.post {
                state = State(running, headline, detail)
                onStateChanged?.invoke()
            }
        }

        private fun ageMs(location: Location) =
            (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

        private fun preferences(context: Context) = context.getSharedPreferences("settings", MODE_PRIVATE)

        fun savedLinkText(context: Context): String = preferences(context).getString("link", null).orEmpty()

        fun saveLinkText(context: Context, text: String) =
            preferences(context).edit().putString("link", text).apply()

        fun loadLink(context: Context): ShareLink? = try {
            ShareLink.parse(savedLinkText(context))
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
