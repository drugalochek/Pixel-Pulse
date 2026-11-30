package com.pixelpulse.app.events

import com.pixelpulse.app.data.PixelPulseSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Restores and updates the app-owned countdown from persisted wall-clock timestamps. */
class AppTimerProvider(
    private val settingsRepository: PixelPulseSettingsRepository,
    private val eventManager: IslandEventManager
) {
    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val settings = settingsRepository.settings.first()
            val startedAt = settings.timerStartedAtMillis
            val endAt = settings.timerEndAtMillis

            if (!settings.showTimer || startedAt == null || endAt == null) {
                eventManager.remove(TIMER_EVENT_ID)
            } else {
                val now = System.currentTimeMillis()
                val remaining = endAt - now
                if (remaining <= 0L) {
                    eventManager.remove(TIMER_EVENT_ID)
                    settingsRepository.update {
                        it.copy(timerStartedAtMillis = null, timerEndAtMillis = null)
                    }
                } else {
                    val total = (endAt - startedAt).coerceAtLeast(1L)
                    val seconds = (remaining + 999L) / 1000L
                    val minutesPart = seconds / 60L
                    val secondsPart = seconds % 60L
                    eventManager.publish(
                        IslandEvent(
                            id = TIMER_EVENT_ID,
                            type = IslandEventType.TIMER,
                            title = "Таймер",
                            subtitle = "%02d:%02d".format(minutesPart, secondsPart),
                            startedAtMillis = startedAt,
                            isOngoing = true,
                            progress = (1f - remaining.toFloat() / total).coerceIn(0f, 1f)
                        )
                    )
                }
            }
            delay(1000L)
        }
    }

    companion object {
        private const val TIMER_EVENT_ID = "app-timer"
    }
}
