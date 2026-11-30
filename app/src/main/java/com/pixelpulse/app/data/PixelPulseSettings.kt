package com.pixelpulse.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.pixelPulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "pixel_pulse_settings")

data class PixelPulseSettings(
    val islandEnabled: Boolean = false,
    val widthDp: Float = 190f,
    val heightDp: Float = 36f,
    val cornerRadiusDp: Float = 36f,
    val topOffsetDp: Float = 0f,
    val opacity: Float = 1f,
    val animationDurationMs: Float = 220f,
    val showMusic: Boolean = true,
    val showNotifications: Boolean = true,
    val showTimer: Boolean = true,
    val showCalls: Boolean = true,
    val showNavigation: Boolean = true,
    val showBatteryEvents: Boolean = true,
    val hideOnLockScreen: Boolean = true
)

class PixelPulseSettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.pixelPulseDataStore

    val settings: Flow<PixelPulseSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { preferences -> preferences.toSettings() }

    suspend fun update(transform: (PixelPulseSettings) -> PixelPulseSettings) {
        dataStore.edit { preferences ->
            val updated = transform(preferences.toSettings())
            preferences[Keys.islandEnabled] = updated.islandEnabled
            preferences[Keys.widthDp] = updated.widthDp.coerceIn(120f, 320f)
            preferences[Keys.heightDp] = updated.heightDp.coerceIn(24f, 80f)
            preferences[Keys.cornerRadiusDp] = updated.cornerRadiusDp.coerceIn(8f, 48f)
            preferences[Keys.topOffsetDp] = updated.topOffsetDp.coerceIn(0f, 64f)
            preferences[Keys.opacity] = updated.opacity.coerceIn(0.35f, 1f)
            preferences[Keys.animationDurationMs] = updated.animationDurationMs.coerceIn(80f, 800f)
            preferences[Keys.showMusic] = updated.showMusic
            preferences[Keys.showNotifications] = updated.showNotifications
            preferences[Keys.showTimer] = updated.showTimer
            preferences[Keys.showCalls] = updated.showCalls
            preferences[Keys.showNavigation] = updated.showNavigation
            preferences[Keys.showBatteryEvents] = updated.showBatteryEvents
            preferences[Keys.hideOnLockScreen] = updated.hideOnLockScreen
        }
    }

    suspend fun reset() {
        dataStore.edit { it.clear() }
    }

    private fun Preferences.toSettings() = PixelPulseSettings(
        islandEnabled = this[Keys.islandEnabled] ?: false,
        widthDp = this[Keys.widthDp] ?: 190f,
        heightDp = this[Keys.heightDp] ?: 36f,
        cornerRadiusDp = this[Keys.cornerRadiusDp] ?: 36f,
        topOffsetDp = this[Keys.topOffsetDp] ?: 0f,
        opacity = this[Keys.opacity] ?: 1f,
        animationDurationMs = this[Keys.animationDurationMs] ?: 220f,
        showMusic = this[Keys.showMusic] ?: true,
        showNotifications = this[Keys.showNotifications] ?: true,
        showTimer = this[Keys.showTimer] ?: true,
        showCalls = this[Keys.showCalls] ?: true,
        showNavigation = this[Keys.showNavigation] ?: true,
        showBatteryEvents = this[Keys.showBatteryEvents] ?: true,
        hideOnLockScreen = this[Keys.hideOnLockScreen] ?: true
    )

    private object Keys {
        val islandEnabled = booleanPreferencesKey("island_enabled")
        val widthDp = floatPreferencesKey("width_dp")
        val heightDp = floatPreferencesKey("height_dp")
        val cornerRadiusDp = floatPreferencesKey("corner_radius_dp")
        val topOffsetDp = floatPreferencesKey("top_offset_dp")
        val opacity = floatPreferencesKey("opacity")
        val animationDurationMs = floatPreferencesKey("animation_duration_ms")
        val showMusic = booleanPreferencesKey("show_music")
        val showNotifications = booleanPreferencesKey("show_notifications")
        val showTimer = booleanPreferencesKey("show_timer")
        val showCalls = booleanPreferencesKey("show_calls")
        val showNavigation = booleanPreferencesKey("show_navigation")
        val showBatteryEvents = booleanPreferencesKey("show_battery_events")
        val hideOnLockScreen = booleanPreferencesKey("hide_on_lock_screen")
    }
}
