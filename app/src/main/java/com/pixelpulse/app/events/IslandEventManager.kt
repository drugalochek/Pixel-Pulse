package com.pixelpulse.app.events

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns active events and exposes a deterministic priority-ordered snapshot. */
class IslandEventManager {
    private val lock = Any()
    private val active = linkedMapOf<String, IslandEvent>()

    private val _events = MutableStateFlow<List<IslandEvent>>(emptyList())
    val events: StateFlow<List<IslandEvent>> = _events.asStateFlow()

    private val _primaryEvent = MutableStateFlow<IslandEvent?>(null)
    val primaryEvent: StateFlow<IslandEvent?> = _primaryEvent.asStateFlow()

    fun publish(event: IslandEvent) {
        synchronized(lock) {
            active[event.id] = event
            emitSnapshot()
        }
    }

    fun remove(eventId: String) {
        synchronized(lock) {
            if (active.remove(eventId) != null) emitSnapshot()
        }
    }

    fun removeType(type: IslandEventType) {
        synchronized(lock) {
            val changed = active.entries.removeAll { it.value.type == type }
            if (changed) emitSnapshot()
        }
    }

    fun clearExpired(nowMillis: Long) {
        synchronized(lock) {
            val changed = active.entries.removeAll { it.value.isExpired(nowMillis) }
            if (changed) emitSnapshot()
        }
    }

    fun clear() {
        synchronized(lock) {
            if (active.isNotEmpty()) {
                active.clear()
                emitSnapshot()
            }
        }
    }

    private fun emitSnapshot() {
        val snapshot = active.values.sortedWith(
            compareBy<IslandEvent> { it.type.priority }.thenByDescending { it.startedAtMillis }
        )
        _events.value = snapshot
        _primaryEvent.value = snapshot.firstOrNull()
    }
}
