package io.github.pushinmail.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PriorityMapperTest {
    private fun channel(
        priority: Int,
        override: Boolean = false,
        urgent: Boolean = true,
        category: String? = null,
        mapping: PriorityMapping = PriorityMapping()
    ) = PriorityMapper(mapping).channelFor(PrioritySignal(priority, category, override, urgent))

    @Test
    fun `maps every priority and override combination`() {
        val urgent = listOf(AlertChannel.QUIET, AlertChannel.URGENT, AlertChannel.URGENT, AlertChannel.CRITICAL)
        (0..3).forEach { priority ->
            assertEquals(urgent[priority], channel(priority))
            assertEquals(AlertChannel.CRITICAL, channel(priority, override = true))
            assertEquals(AlertChannel.QUIET, channel(priority, urgent = false))
            assertEquals(AlertChannel.QUIET, channel(priority, override = true, urgent = false))
        }
    }

    @Test
    fun `clamps priorities outside the scale`() {
        assertEquals(AlertChannel.QUIET, channel(-5))
        assertEquals(AlertChannel.CRITICAL, channel(99))
    }

    @Test
    fun `remapping changes delivery but never channel ids`() {
        val ids = AlertChannel.entries.map { it.id }
        val mapping = PriorityMapping(
            urgentByPriority = listOf(AlertChannel.URGENT),
            urgentByCategory = mapOf("billing" to AlertChannel.CRITICAL)
        )
        assertEquals(AlertChannel.URGENT, channel(3, mapping = mapping))
        assertEquals(AlertChannel.CRITICAL, channel(0, category = "billing", mapping = mapping))
        assertEquals(listOf("critical_alert", "urgent_alert", "quiet_alert", "background_sync"), ids)
    }
}
