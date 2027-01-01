package com.gsynk.app

import com.gsynk.app.core.PulseEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PulseEngineTest {

    @Test
    fun eventIsStableInsideOneHour() {
        val time = LocalDateTime.of(2026, 10, 12, 10, 15)
        assertEquals(PulseEngine.eventNow(time), PulseEngine.eventNow(time.plusMinutes(30)))
    }

    @Test
    fun eventChangesWithHour() {
        val time = LocalDateTime.of(2026, 10, 12, 10, 0)
        val hours = (0L until 48L).map { PulseEngine.eventNow(time.plusHours(it)).id }.toSet()
        assertTrue("события не должны зацикливаться на одном", hours.size > 1)
    }

    @Test
    fun everyEventHasAnOpenableRoute() {
        val time = LocalDateTime.of(2026, 10, 12, 0, 0)
        val events = (0L until 24L * 30L).map { PulseEngine.eventNow(time.plusHours(it)) } +
            (1..30).map { PulseEngine.randomEvent(it) }
        events.forEach { event ->
            assertTrue(event.route.contains(':'))
            assertTrue(event.title.isNotBlank())
            assertTrue(event.body.isNotBlank())
        }
    }
}
