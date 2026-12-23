package com.bustracker.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {
    private val me = Point(13.0, 80.0)
    private val engine = AlertEngine(0)
    private var now = 0L

    /** Places the bus [north] and [east] metres from me, 10 seconds after the last reading. */
    private fun bus(north: Int, east: Int = 0): Alert? {
        now += 10_000
        val point = Point(me.lat + north / 111_195.0, me.lng + east / (111_195.0 * 0.97437))
        return engine.update(now, BusReading(point, now, "BUS", 30), me)
    }

    @Test
    fun alertsEvery250mThenArrives() {
        val alerts = (1200 downTo 0 step 40).mapNotNull { bus(it) }.takeWhileInclusive { !it.endsTrip }
        assertEquals(
            listOf("Bus is 1000 m away", "Bus is 720 m away", "Bus is 480 m away", "Bus is 240 m away", "Your bus is here"),
            alerts.map { it.title },
        )
    }

    @Test
    fun startingLateGivesOneAlertWithTheRealDistance() {
        assertEquals("Bus is 400 m away", bus(400)?.title)
        assertNull(bus(390))
    }

    @Test
    fun jitterDoesNotRepeatAnAlert() {
        assertNotNull(bus(745))
        assertNull(bus(760))
        assertNull(bus(745))
    }

    @Test
    fun busThatJumpsPastBetweenReadingsHasPassed() {
        assertNotNull(bus(300))
        val alert = bus(-300)
        assertEquals("Your bus has passed you", alert?.title)
        assertTrue(alert!!.endsTrip)
    }

    @Test
    fun bendInTheRoadDoesNotEndTheTrip() {
        assertNotNull(bus(700))
        assertNull(bus(950))
        assertEquals("Bus is 450 m away", bus(450)?.title)
    }

    @Test
    fun busDrivingAwayAfterMissingMeHasPassed() {
        bus(600, 600)
        assertNull(bus(900, 900))
        assertEquals(true, bus(1000, 1000)?.endsTrip)
    }

    @Test
    fun oldBusLocationWarnsOnceAndHidesDistance() {
        bus(900)
        val old = BusReading(me, now, "BUS", 0)
        assertEquals("Bus location is not updating", engine.update(now + 200_000, old, me)?.title)
        assertNull(engine.distance)
        assertNull(engine.update(now + 210_000, old, me))
    }

    @Test
    fun missingPhoneLocationWarnsOnce() {
        fun check(time: Long) = engine.update(time, BusReading(me, time, "BUS", 0), null)
        assertNull(check(10_000))
        assertEquals("Can't find your location", check(200_000)?.title)
        assertNull(check(210_000))
    }

    private fun <T> List<T>.takeWhileInclusive(keep: (T) -> Boolean): List<T> {
        val end = indexOfFirst { !keep(it) }
        return if (end < 0) this else take(end + 1)
    }
}
