package com.pixelpulse.app.events

import android.app.KeyguardManager
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.pixelpulse.app.data.PixelPulseSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PixelPulseNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settingsRepository: PixelPulseSettingsRepository
    private lateinit var mediaSessionManager: MediaSessionManager
    private val controllers = mutableMapOf<String, MediaController>()
    private var progressJob: Job? = null

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshMediaEvents()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshMediaEvents()
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { sessions ->
        updateControllers(sessions.orEmpty())
        refreshMediaEvents()
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = PixelPulseSettingsRepository(this)
        mediaSessionManager = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(
                sessionsListener,
                ComponentName(this, PixelPulseNotificationListener::class.java),
                Handler(Looper.getMainLooper())
            )
            updateControllers(mediaSessionManager.getActiveSessions(
                ComponentName(this, PixelPulseNotificationListener::class.java)
            ))
            refreshMediaEvents()
            progressJob?.cancel()
            progressJob = scope.launch {
                while (isActive) {
                    refreshMediaEvents()
                    delay(1000L)
                }
            }
        } catch (_: SecurityException) {
            IslandEventManager.shared.removeType(IslandEventType.MUSIC)
        }
    }

    override fun onListenerDisconnected() {
        try {
            mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Exception) {
            // The system may already have disconnected the listener.
        }
        progressJob?.cancel()
        progressJob = null
        controllers.values.forEach { it.unregisterCallback(mediaCallback) }
        controllers.clear()
        IslandEventManager.shared.removeType(IslandEventType.MUSIC)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        scope.launch {
            val settings = settingsRepository.settings.first()
            val notification = sbn.notification
            val category = notification.category.orEmpty()
            val packageName = sbn.packageName
            val isNavigation = category == NotificationCompat.CATEGORY_NAVIGATION ||
                packageName.contains("maps", ignoreCase = true) ||
                packageName.contains("waze", ignoreCase = true)

            if (isNavigation && !settings.showNavigation) return@launch
            if (!isNavigation && !settings.showNotifications) return@launch
            if (category == NotificationCompat.CATEGORY_TRANSPORT ||
                category == NotificationCompat.CATEGORY_PROGRESS
            ) return@launch

            val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
            val locked = keyguard.isKeyguardLocked
            val appLabel = try {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(packageName, 0)
                ).toString()
            } catch (_: Exception) {
                packageName
            }
            val extras: Bundle = notification.extras
            val title = if (locked && settings.hideOnLockScreen) {
                appLabel
            } else {
                extras.getCharSequence(android.app.Notification.EXTRA_TITLE)
                    ?.toString()?.takeIf { it.isNotBlank() } ?: appLabel
            }
            val text = if (locked && settings.hideOnLockScreen) {
                "Новое уведомление"
            } else {
                (extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(android.app.Notification.EXTRA_TEXT))
                    ?.toString()?.take(120)
            }
            val now = System.currentTimeMillis()
            val ongoing = sbn.isOngoing || isNavigation
            val type = when {
                isNavigation -> IslandEventType.NAVIGATION
                category == NotificationCompat.CATEGORY_ALARM ||
                    category == NotificationCompat.CATEGORY_EVENT -> IslandEventType.IMPORTANT_NOTIFICATION
                else -> IslandEventType.NOTIFICATION
            }
            IslandEventManager.shared.publish(
                IslandEvent(
                    id = "notification:${sbn.key}",
                    type = type,
                    title = title.take(60),
                    subtitle = text,
                    startedAtMillis = now,
                    expiresAtMillis = if (ongoing) null else now + settings.notificationTimeoutMs,
                    isOngoing = ongoing,
                    sourcePackage = packageName
                )
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandEventManager.shared.remove("notification:${sbn.key}")
    }

    private fun updateControllers(sessions: List<MediaController>) {
        val next = sessions.associateBy { it.sessionToken.toString() }
        controllers.forEach { (key, controller) ->
            if (key !in next) controller.unregisterCallback(mediaCallback)
        }
        next.forEach { (key, controller) ->
            if (key !in controllers) controller.registerCallback(mediaCallback)
        }
        controllers.clear()
        controllers.putAll(next)
    }

    private fun refreshMediaEvents() {
        scope.launch {
            val settings = settingsRepository.settings.first()
            if (!settings.showMusic) {
                IslandEventManager.shared.removeType(IslandEventType.MUSIC)
                return@launch
            }

            val playing = controllers.values.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            }
            if (playing == null) {
                val paused = controllers.values.firstOrNull {
                    it.playbackState?.state == PlaybackState.STATE_PAUSED
                }
                if (paused == null || settings.hidePausedMusic) {
                    IslandEventManager.shared.removeType(IslandEventType.MUSIC)
                    return@launch
                }
                val metadata = paused.metadata
                val now = System.currentTimeMillis()
                IslandEventManager.shared.publish(
                    IslandEvent(
                        id = "media-session",
                        type = IslandEventType.MUSIC,
                        title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                            ?: "Воспроизведение на паузе",
                        subtitle = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "Пауза",
                        startedAtMillis = now,
                        expiresAtMillis = now + settings.notificationTimeoutMs,
                        isOngoing = false,
                        sourcePackage = paused.packageName
                    )
                )
                return@launch
            }

            val metadata = playing.metadata
            val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val playback = playing.playbackState
            val basePosition = playback?.position ?: 0L
            val elapsed = if (playback != null && playback.lastPositionUpdateTime > 0L) {
                (SystemClock.elapsedRealtime() - playback.lastPositionUpdateTime).coerceAtLeast(0L)
            } else 0L
            val position = (basePosition + (elapsed * (playback?.playbackSpeed ?: 0f)).toLong())
                .coerceIn(0L, duration.coerceAtLeast(0L))
            val progress = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else null
            IslandEventManager.shared.publish(
                IslandEvent(
                    id = "media-session",
                    type = IslandEventType.MUSIC,
                    title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                        ?: "Воспроизведение",
                    subtitle = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: playing.packageName,
                    startedAtMillis = System.currentTimeMillis(),
                    isOngoing = true,
                    progress = progress,
                    sourcePackage = playing.packageName
                )
            )
        }
    }

    override fun onDestroy() {
        controllers.values.forEach { it.unregisterCallback(mediaCallback) }
        controllers.clear()
        scope.cancel()
        super.onDestroy()
    }
}
