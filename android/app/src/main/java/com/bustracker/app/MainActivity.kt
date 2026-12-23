package com.bustracker.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var linkInput: EditText
    private lateinit var saveButton: Button
    private lateinit var busText: TextView
    private lateinit var headline: TextView
    private lateinit var detail: TextView
    private lateinit var trackButton: Button
    private lateinit var testButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        linkInput = EditText(this).apply {
            hint = "Paste your bus share link"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(TrackingService.savedLinkText(this@MainActivity))
        }
        saveButton = button("Find and save bus") { findBus() }
        busText = TextView(this)
        headline = TextView(this).apply {
            textSize = 34f
            gravity = Gravity.CENTER
            setPadding(0, padding * 2, 0, padding / 2)
        }
        detail = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, padding * 2)
        }
        trackButton = button("") {
            if (TrackingService.state.running) send(TrackingService.ACTION_STOP) else startTracking(demo = false)
        }
        testButton = button("Test alerts with a pretend bus") { startTracking(demo = true) }

        listOf<View>(linkInput, saveButton, busText, headline, detail, trackButton, testButton)
            .forEach(column::addView)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onStart() {
        super.onStart()
        TrackingService.onStateChanged = ::render
        render()
    }

    override fun onStop() {
        TrackingService.onStateChanged = null
        super.onStop()
    }

    private fun render() {
        val state = TrackingService.state
        headline.text = state.headline
        detail.text = state.detail
        trackButton.text = if (state.running) "Stop tracking" else "Start tracking"
        testButton.isEnabled = !state.running
    }

    private fun findBus() {
        val text = linkInput.text.toString().trim()
        val link = try {
            ShareLink.parse(text)
        } catch (e: IllegalArgumentException) {
            busText.text = e.message
            return
        }
        busText.text = "Looking for the bus…"
        saveButton.isEnabled = false
        thread {
            val result = try {
                val bus = Vamosys.fetch(link)
                TrackingService.saveLinkText(applicationContext, text)
                "Saved. Found bus ${bus.name}."
            } catch (e: IOException) {
                "Not saved. ${e.message ?: "Can't reach the bus server."}"
            }
            runOnUiThread {
                busText.text = result
                saveButton.isEnabled = true
            }
        }
    }

    private fun startTracking(demo: Boolean) {
        if (!demo && TrackingService.loadLink(this) == null) {
            toast("Paste your bus share link and save it first.")
            return
        }
        val needed = mutableListOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) needed += POST_NOTIFICATIONS
        if (needed.any { checkSelfPermission(it) != PERMISSION_GRANTED }) {
            requestPermissions(needed.toTypedArray(), if (demo) REQUEST_DEMO else REQUEST_START)
            return
        }
        if (!(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()) {
            toast("Turn on notifications for Bus Tracker.")
            openAppSettings()
            return
        }
        if (!demo && !(getSystemService(LOCATION_SERVICE) as LocationManager).isLocationEnabled) {
            toast("Turn on location, then start again.")
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            return
        }
        send(if (demo) TrackingService.ACTION_DEMO else TrackingService.ACTION_START)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (results.isEmpty()) return // The request was interrupted.
        if (results.all { it == PERMISSION_GRANTED }) {
            startTracking(demo = requestCode == REQUEST_DEMO)
        } else {
            toast("Allow notifications and precise location, then start again.")
            // Android stops asking after repeated refusals, so settings is the only way left.
            if (permissions.none { shouldShowRequestPermissionRationale(it) }) openAppSettings()
        }
    }

    private fun send(action: String) {
        val intent = Intent(this, TrackingService::class.java).setAction(action)
        if (action == TrackingService.ACTION_STOP) startService(intent) else startForegroundService(intent)
    }

    private fun openAppSettings() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQUEST_START = 1
        const val REQUEST_DEMO = 2
    }
}
