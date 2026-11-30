package com.pixelpulse.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.pixelPulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "pixel_pulse_settings")

data class PixelPulseSettings(
    val islandEnabled: Boolean = false,
    val showDemo: Boolean = false,
    val autoPosition: Boolean = true,
    val widthDp: Float = 190f,
    val heightDp: Float = 36f,
    val cornerRadiusDp: Float = 36f,
    val topOffsetDp: Float = 0f,
    val opacity: Float = 1f,
    val animationDurationMs: Float = 220f,
    val notificationTimeoutMs: Int = 5000,
    val showMusic: Boolean = true,
    val showNotifications: Boolean = true,
    val showTimer: Boolean = true,
    val showCalls: Boolean = true,
    val showNavigation: Boolean = true,
    val showBatteryEvents: Boolean = true,
    val hideOnLockScreen: Boolean = true,
    val hidePausedMusic: Boolean = true,
    val timerStartedAtMillis: Long? = null,
    val timerEndAtMillis: Long? = null
)

class PixelPulseSettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.pixelPulseDataStore

    val settings: Flow<PixelPulseSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { it.toPixelPulseSettings() }

    suspend fun update(transform: (PixelPulseSettings) -> PixelPulseSettings) {
        dataStore.edit { preferences ->
            val updated = transform(preferences.toPixelPulseSettings())
            preferences[Keys.islandEnabled] = updated.islandEnabled
            preferences[Keys.showDemo] = updated.showDemo
            preferences[Keys.autoPosition] = updated.autoPosition
            preferences[Keys.widthDp] = updated.widthDp.coerceIn(120f, 320f)
            preferences[Keys.heightDp] = updated.heightDp.coerceIn(24f, 80f)
            preferences[Keys.cornerRadiusDp] = updated.cornerRadiusDp.coerceIn(8f, 48f)
            preferences[Keys.topOffsetDp] = updated.topOffsetDp.coerceIn(-32f, 64f)
            preferences[Keys.opacity] = updated.opacity.coerceIn(0.35f, 1f)
            preferences[Keys.animationDurationMs] = updated.animationDurationMs.coerceIn(0f, 800f)
            preferences[Keys.notificationTimeoutMs] = updated.notificationTimeoutMs.coerceIn(1500, 15000)
            preferences[Keys.showMusic] = updated.showMusic
            preferences[Keys.showNotifications] = updated.showNotifications
            preferences[Keys.showTimer] = updated.showTimer
            preferences[Keys.showCalls] = updated.showCalls
            preferences[Keys.showNavigation] = updated.showNavigation
            preferences[Keys.showBatteryEvents] = updated.showBatteryEvents
            preferences[Keys.hideOnLockScreen] = updated.hideOnLockScreen
            preferences[Keys.hidePausedMusic] = updated.hidePausedMusic
            if (updated.timerStartedAtMillis == null) preferences.remove(Keys.timerStartedAtMillis)
            else preferences[Keys.timerStartedAtMillis] = updated.timerStartedAtMillis
            if (updated.timerEndAtMillis == null) preferences.remove(Keys.timerEndAtMillis)
            else preferences[Keys.timerEndAtMillis] = updated.timerEndAtMillis
        }
    }

    suspend fun reset() {
        dataStore.edit { it.clear() }
    }

    private fun Preferences.toPixelPulseSettings() = PixelPulseSettings(
        islandEnabled = this[Keys.islandEnabled] ?: false,
        showDemo = this[Keys.showDemo] ?: false,
        autoPosition = this[Keys.autoPosition] ?: true,
        widthDp = this[Keys.widthDp] ?: 190f,
        heightDp = this[Keys.heightDp] ?: 36f,
        cornerRadiusDp = this[Keys.cornerRadiusDp] ?: 36f,
        topOffsetDp = this[Keys.topOffsetDp] ?: 0f,
        opacity = this[Keys.opacity] ?: 1f,
        animationDurationMs = this[Keys.animationDurationMs] ?: 220f,
        notificationTimeoutMs = this[Keys.notificationTimeoutMs] ?: 5000,
        showMusic = this[Keys.showMusic] ?: true,
        showNotifications = this[Keys.showNotifications] ?: true,
        showTimer = this[Keys.showTimer] ?: true,
        showCalls = this[Keys.showCalls] ?: true,
        showNavigation = this[Keys.showNavigation] ?: true,
        showBatteryEvents = this[Keys.showBatteryEvents] ?: true,
        hideOnLockScreen = this[Keys.hideOnLockScreen] ?: true,
        hidePausedMusic = this[Keys.hidePausedMusic] ?: true,
        timerStartedAtMillis = this[Keys.timerStartedAtMillis],
        timerEndAtMillis = this[Keys.timerEndAtMillis]
    )

    private object Keys {
        val islandEnabled = booleanPreferencesKey("island_enabled")
        val showDemo = booleanPreferencesKey("show_demo")
        val autoPosition = booleanPreferencesKey("auto_position")
        val widthDp = floatPreferencesKey("width_dp")
        val heightDp = floatPreferencesKey("height_dp")
        val cornerRadiusDp = floatPreferencesKey("corner_radius_dp")
        val topOffsetDp = floatPreferencesKey("top_offset_dp")
        val opacity = floatPreferencesKey("opacity")
        val animationDurationMs = floatPreferencesKey("animation_duration_ms")
        val notificationTimeoutMs = intPreferencesKey("notification_timeout_ms")
        val showMusic = booleanPreferencesKey("show_music")
        val showNotifications = booleanPreferencesKey("show_notifications")
        val showTimer = booleanPreferencesKey("show_timer")
        val showCalls = booleanPreferencesKey("show_calls")
        val showNavigation = booleanPreferencesKey("show_navigation")
        val showBatteryEvents = booleanPreferencesKey("show_battery_events")
        val hideOnLockScreen = booleanPreferencesKey("hide_on_lock_screen")
        val hidePausedMusic = booleanPreferencesKey("hide_paused_music")
        val timerStartedAtMillis = longPreferencesKey("timer_started_at_ms")
        val timerEndAtMillis = longPreferencesKey("timer_end_at_ms")
    }
}
