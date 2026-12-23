package com.bustracker.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class VamosysTest {
    private val base = "https://gpsvtspro.vamosys.com/shareLinkForMultipleVehicles/abc123"

    @Test
    fun readsShareLink() {
        // The key is "DEMO-USER" in base64.
        val link = ShareLink.parse(" $base?key=REVNTy1VU0VS&group=DEMO-USER:SMP&vehicleId=X1 \n")
        assertEquals(ShareLink("abc123", "DEMO-USER", "DEMO-USER:SMP"), link)
    }

    @Test
    fun rejectsBadLinks() {
        for (bad in listOf("", "hello world", "https://example.com/x", base, "$base?key=%25%25&group=G")) {
            assertThrows(bad, IllegalArgumentException::class.java) { ShareLink.parse(bad) }
        }
    }

    @Test
    fun readsBusReply() {
        val body = """{"data":[{"latitude":"12.5","longitude":"80.25","speed":31,"date":1700000000000,"regNo":"X1"}]}"""
        assertEquals(BusReading(Point(12.5, 80.25), 1700000000000, "X1", 31), Vamosys.parse(body))
    }

    @Test
    fun rejectsReplyWithoutBus() {
        for (bad in listOf("""{"data":null}""", """{"data":[]}""", "<html>")) {
            assertThrows(IOException::class.java) { Vamosys.parse(bad) }
        }
    }
}
