package com.pixelpulse.app.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IslandEventManagerTest {
    private fun event(
        id: String,
        type: IslandEventType,
        startedAt: Long = 1L,
        ongoing: Boolean = true,
        expiresAt: Long? = null,
        title: String = id
    ) = IslandEvent(
        id = id,
        type = type,
        title = title,
        startedAtMillis = startedAt,
        isOngoing = ongoing,
        expiresAtMillis = expiresAt
    )

    @Test
    fun primaryEventUsesConfiguredPriority() {
        val manager = IslandEventManager()
        manager.publish(event("music", IslandEventType.MUSIC))
        manager.publish(event("timer", IslandEventType.TIMER))
        manager.publish(event("call", IslandEventType.ACTIVE_CALL))
        assertEquals("call", manager.primaryEvent.value?.id)
        manager.remove("call")
        assertEquals("timer", manager.primaryEvent.value?.id)
    }

    @Test
    fun removingPrimaryRestoresNextActiveEvent() {
        val manager = IslandEventManager()
        manager.publish(event("navigation", IslandEventType.NAVIGATION))
        manager.publish(event("music", IslandEventType.MUSIC))
        manager.remove("navigation")
        assertEquals("music", manager.primaryEvent.value?.id)
    }

    @Test
    fun expiredTransientEventsAreRemovedButOngoingEventsRemain() {
        val manager = IslandEventManager()
        manager.publish(event("notice", IslandEventType.NOTIFICATION, ongoing = false, expiresAt = 50L))
        manager.publish(event("timer", IslandEventType.TIMER, ongoing = true))
        manager.clearExpired(nowMillis = 50L)
        assertEquals(listOf("timer"), manager.events.value.map { it.id })
    }

    @Test
    fun clearingEventsResetsPrimaryEvent() {
        val manager = IslandEventManager()
        manager.publish(event("battery", IslandEventType.BATTERY))
        manager.clear()
        assertNull(manager.primaryEvent.value)
        assertEquals(emptyList<IslandEvent>(), manager.events.value)
    }

    @Test
    fun duplicateUpdatesDoNotResetOriginalStartTime() {
        val manager = IslandEventManager()
        manager.publish(event("media", IslandEventType.MUSIC, startedAt = 10L, title = "Track"))
        manager.publish(event("media", IslandEventType.MUSIC, startedAt = 90L, title = "Track"))
        assertEquals(10L, manager.primaryEvent.value?.startedAtMillis)
    }
}
