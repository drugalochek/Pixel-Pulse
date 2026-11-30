package com.pixelpulse.app.events

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-process event reducer shared by providers and the overlay service. */
class IslandEventManager {
    private val lock = Any()
    private val active = linkedMapOf<String, IslandEvent>()

    private val _events = MutableStateFlow<List<IslandEvent>>(emptyList())
    val events: StateFlow<List<IslandEvent>> = _events.asStateFlow()

    private val _primaryEvent = MutableStateFlow<IslandEvent?>(null)
    val primaryEvent: StateFlow<IslandEvent?> = _primaryEvent.asStateFlow()

    fun publish(event: IslandEvent) {
        synchronized(lock) {
            val previous = active[event.id]
            val stableEvent = if (
                previous != null &&
                previous.title == event.title &&
                previous.subtitle == event.subtitle &&
                previous.type == event.type
            ) {
                event.copy(startedAtMillis = previous.startedAtMillis)
            } else event
            if (previous == stableEvent) return
            active[event.id] = stableEvent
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
            compareBy<IslandEvent> { it.type.priority }
                .thenByDescending { it.startedAtMillis }
        )
        _events.value = snapshot
        _primaryEvent.value = snapshot.firstOrNull()
    }

    companion object {
        val shared: IslandEventManager by lazy { IslandEventManager() }
    }
}
