package com.pixelpulse.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.pixelpulse.app.data.PixelPulseSettings
import com.pixelpulse.app.data.PixelPulseSettingsRepository
import com.pixelpulse.app.events.IslandEvent
import com.pixelpulse.app.events.IslandEventManager
import com.pixelpulse.app.events.IslandEventType
import com.pixelpulse.app.events.AppTimerProvider
import com.pixelpulse.app.events.CallStateProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class IslandOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: PixelPulseSettingsRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var islandView: LinearLayout? = null
    private var currentEventId: String? = null
    private var expanded = false
    private var renderGeneration = 0
    private var currentSettings = PixelPulseSettings()
    private var batteryReceiverRegistered = false
    private var callStateProvider: CallStateProvider? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!currentSettings.showBatteryEvents) return
            val title = when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> "Зарядка подключена"
                Intent.ACTION_POWER_DISCONNECTED -> "Зарядка отключена"
                Intent.ACTION_BATTERY_LOW -> "Низкий заряд батареи"
                else -> return
            }
            val now = System.currentTimeMillis()
            IslandEventManager.shared.publish(
                IslandEvent(
                    id = "battery-event",
                    type = IslandEventType.BATTERY,
                    title = title,
                    subtitle = "Системное событие батареи",
                    startedAtMillis = now,
                    expiresAtMillis = now + 4500L,
                    isOngoing = false
                )
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settingsRepository = PixelPulseSettingsRepository(this)
        callStateProvider = CallStateProvider(this, settingsRepository, IslandEventManager.shared).also { it.start(scope) }
        createNotificationChannel()
        startServiceForeground()
        registerBatteryReceiver()

        scope.launch {
            settingsRepository.settings.collect { settings ->
                currentSettings = settings
                if (!settings.showCalls) IslandEventManager.shared.removeType(IslandEventType.ACTIVE_CALL)
                if (!settings.islandEnabled) {
                    stopSelf()
                } else {
                    render(IslandEventManager.shared.events.value)
                }
            }
        }
        scope.launch {
            IslandEventManager.shared.events.collect { events -> render(events) }
        }
        AppTimerProvider(settingsRepository, IslandEventManager.shared).start(scope)
        scope.launch {
            while (true) {
                IslandEventManager.shared.clearExpired(System.currentTimeMillis())
                delay(500L)
            }
        }
    }

    private fun startServiceForeground() {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Pixel Pulse активен")
            .setContentText("Островок появляется только при системных событиях")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerBatteryReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(batteryReceiver, filter)
        }
        batteryReceiverRegistered = true
    }

    private fun render(events: List<IslandEvent>) {
        if (!currentSettings.islandEnabled) {
            hideIsland()
            return
        }
        val event = events.firstOrNull() ?: if (currentSettings.showDemo) {
            IslandEvent(
                id = "demo-preview",
                type = IslandEventType.MUSIC,
                title = "Pixel Pulse",
                subtitle = "Демонстрационный режим",
                startedAtMillis = 0L
            )
        } else null

        if (event == null) {
            hideIsland()
            return
        }
        showOrUpdateIsland(event)
    }

    private fun showOrUpdateIsland(event: IslandEvent) {
        renderGeneration++
        val view = islandView ?: createIslandView().also { islandView = it }
        val isNewEvent = currentEventId != event.id
        if (isNewEvent) expanded = false
        currentEventId = event.id

        val title = view.getChildAt(0) as TextView
        val subtitle = view.getChildAt(1) as TextView
        val progress = view.getChildAt(2) as ProgressBar
        view.background = roundedBackground(currentSettings.cornerRadiusDp)
        title.text = event.title
        subtitle.text = event.subtitle.orEmpty()
        subtitle.visibility = if (expanded && event.subtitle != null) View.VISIBLE else View.GONE
        progress.visibility = if (expanded && event.progress != null) View.VISIBLE else View.GONE
        if (event.progress != null) progress.progress = (event.progress * 100).toInt()

        val width = dp(currentSettings.widthDp + if (expanded) 64f else 0f)
        val height = dp(currentSettings.heightDp + if (expanded) 24f else 0f)
        val params = (view.layoutParams as? WindowManager.LayoutParams)
            ?: createLayoutParams(width, height)
        params.width = width
        params.height = height
        params.y = if (currentSettings.autoPosition) calculateCutoutPosition(height) else dp(currentSettings.topOffsetDp)
        try {
            view.animate().cancel()
            if (!view.isAttachedToWindow) {
                view.alpha = 0f
                windowManager.addView(view, params)
                view.animate().alpha(currentSettings.opacity)
                    .setDuration(animationDuration()).start()
            } else {
                view.alpha = currentSettings.opacity
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: WindowManager.BadTokenException) {
            islandView = null
            currentEventId = null
        } catch (_: IllegalArgumentException) {
            islandView = null
            currentEventId = null
        } catch (_: SecurityException) {
            islandView = null
            currentEventId = null
            stopSelf()
        }
    }

    private fun createIslandView(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(6f), dp(18f), dp(6f))
            background = roundedBackground(currentSettings.cornerRadiusDp)
            alpha = 0f
            setOnClickListener {
                expanded = !expanded
                val id = currentEventId
                val event = IslandEventManager.shared.events.value.firstOrNull { it.id == id }
                if (event != null) showOrUpdateIsland(event) else render(IslandEventManager.shared.events.value)
            }
        }
        val title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            maxLines = 1
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF555555.toInt())
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(96f), dp(2f)).apply {
                topMargin = dp(6f)
            }
        }
        container.addView(title)
        container.addView(subtitle)
        container.addView(progress)
        return container
    }

    private fun createLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
        val y = if (currentSettings.autoPosition) {
            calculateCutoutPosition(height)
        } else {
            dp(currentSettings.topOffsetDp)
        }
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            this.y = y
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun calculateCutoutPosition(overlayHeight: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val cutoutRects: List<Rect> = metrics.windowInsets.displayCutout?.boundingRects.orEmpty()
            val centeredCutout = cutoutRects.minByOrNull {
                kotlin.math.abs(it.centerX() - metrics.bounds.centerX())
            }
            if (centeredCutout != null) {
                return centeredCutout.centerY() - overlayHeight / 2
            }
            val statusBarInset = metrics.windowInsets.getInsets(
                android.view.WindowInsets.Type.statusBars()
            ).top
            return statusBarInset / 2 - overlayHeight / 2
        }

        val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarHeight = if (resourceId > 0) resources.getDimensionPixelSize(resourceId) else dp(24f)
        return statusBarHeight / 2 - overlayHeight / 2
    }

    private fun hideIsland() {
        val view = islandView ?: return
        if (!view.isAttachedToWindow) {
            islandView = null
            currentEventId = null
            return
        }
        val generation = ++renderGeneration
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .setDuration(animationDuration())
            .withEndAction {
                if (generation != renderGeneration) return@withEndAction
                try {
                    if (view.isAttachedToWindow) windowManager.removeView(view)
                } catch (_: IllegalArgumentException) {
                    // The window may have been removed by the system.
                } catch (_: SecurityException) {
                    // Permission may have been revoked while the animation was running.
                }
                if (islandView === view) islandView = null
                currentEventId = null
                expanded = false
            }
            .start()
    }

    private fun roundedBackground(radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun animationDuration(): Long {
        val scale = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (scale <= 0f) return 0L
        return (currentSettings.animationDurationMs * scale).toLong().coerceIn(0L, 800L)
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render(IslandEventManager.shared.events.value)
    }

    override fun onDestroy() {
        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (_: IllegalArgumentException) {
                // Already unregistered.
            }
        }
        islandView?.let {
            it.animate().cancel()
            if (it.isAttachedToWindow) {
                try {
                    windowManager.removeView(it)
                } catch (_: IllegalArgumentException) {
                    // Window already removed.
                } catch (_: SecurityException) {
                    // Overlay permission was revoked.
                }
            }
        }
        islandView = null
        callStateProvider?.stop()
        callStateProvider = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_CALL_PERMISSION) {
            callStateProvider?.stop()
            callStateProvider = CallStateProvider(this, settingsRepository, IslandEventManager.shared).also { it.start(scope) }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pixel Pulse",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Уведомление о работе сервиса островка"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "pixel_pulse_overlay"
        private const val NOTIFICATION_ID = 2101
        const val ACTION_REFRESH_CALL_PERMISSION = "com.pixelpulse.app.REFRESH_CALL_PERMISSION"
    }
}
