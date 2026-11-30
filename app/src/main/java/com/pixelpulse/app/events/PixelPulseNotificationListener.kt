package com.pixelpulse.app.events

import android.app.KeyguardManager
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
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
    private val mediaNotificationEvents = linkedMapOf<String, IslandEvent>()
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
            val isMedia = category == NotificationCompat.CATEGORY_TRANSPORT ||
                notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
            val isNavigation = category == NotificationCompat.CATEGORY_NAVIGATION ||
                packageName.contains("maps", ignoreCase = true) ||
                packageName.contains("waze", ignoreCase = true)

            if (isMedia) {
                if (!settings.showMusic) return@launch
                val extras = notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    ?.takeIf { it.isNotBlank() } ?: "Сейчас играет"
                val artist = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
                    ?: packageName
                val now = System.currentTimeMillis()
                mediaNotificationEvents[packageName] = IslandEvent(
                    id = "media-notification:$packageName",
                    type = IslandEventType.MUSIC,
                    title = title.take(80),
                    subtitle = artist.take(100),
                    startedAtMillis = now,
                    isOngoing = true,
                    sourcePackage = packageName,
                    artwork = notificationArtwork(extras)
                )
                refreshMediaEvents()
                return@launch
            }
            if (category == NotificationCompat.CATEGORY_PROGRESS) return@launch
            if (isNavigation && !settings.showNavigation) return@launch
            if (!isNavigation && !settings.showNotifications) return@launch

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
        if (mediaNotificationEvents.containsKey(sbn.packageName)) {
            mediaNotificationEvents.remove(sbn.packageName)
            refreshMediaEvents()
        }
    }

    private fun notificationArtwork(extras: Bundle): Bitmap? {
        return try {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap::class.java)
                    ?: extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                (extras.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap)
                    ?: (extras.getParcelable(Notification.EXTRA_PICTURE) as? Bitmap)
            }
            val icon = if (bitmap == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.getParcelable(Notification.EXTRA_LARGE_ICON, Icon::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelable(Notification.EXTRA_LARGE_ICON) as? Icon
                }
            } else null
            val resolved = bitmap ?: icon?.loadDrawable(this)?.let { drawable ->
                val size = 128
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { result ->
                    val canvas = android.graphics.Canvas(result)
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(canvas)
                }
            }
            resolved?.let { source ->
                val scale = minOf(1f, 128f / maxOf(source.width, source.height).coerceAtLeast(1))
                if (scale < 1f) Bitmap.createScaledBitmap(
                    source, (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1), true
                ) else source
            }
        } catch (_: Exception) {
            null
        }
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
                if (paused != null) {
                    if (settings.hidePausedMusic) {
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
                            sourcePackage = paused.packageName,
                            artwork = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        )
                    )
                    return@launch
                }
                val notificationEvent = mediaNotificationEvents.values.firstOrNull()
                if (notificationEvent != null) {
                    IslandEventManager.shared.publish(notificationEvent)
                    return@launch
                }
                IslandEventManager.shared.removeType(IslandEventType.MUSIC)
                return@launch
            }

            val metadata = playing.metadata
            val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val artwork = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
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
                    sourcePackage = playing.packageName,
                    artwork = artwork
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
