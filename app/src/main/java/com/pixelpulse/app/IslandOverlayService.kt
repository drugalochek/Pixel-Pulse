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
import android.graphics.drawable.BitmapDrawable
import android.graphics.Color
import android.app.WallpaperManager
import android.widget.ImageView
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
    private var sizeAnimator: ValueAnimator? = null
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
            collapseIsland()
            return
        }
        if (currentEventId != event.id) expanded = false
        showOrUpdateIsland(event)
    }

    private fun showOrUpdateIsland(event: IslandEvent) {
        val view = islandView ?: createIslandView().also { islandView = it }
        currentEventId = event.id

        val artwork = view.getChildAt(0) as ImageView
        val content = view.getChildAt(1) as LinearLayout
        val title = content.getChildAt(0) as TextView
        val subtitle = content.getChildAt(1) as TextView
        val progress = content.getChildAt(2) as ProgressBar
        title.text = event.title
        title.visibility = if (expanded) View.VISIBLE else View.GONE
        subtitle.text = event.subtitle.orEmpty()
        subtitle.visibility = if (expanded && event.subtitle != null) View.VISIBLE else View.GONE
        progress.visibility = if (expanded && event.progress != null) View.VISIBLE else View.GONE
        if (event.progress != null) progress.progress = (event.progress * 100).toInt()
        artwork.visibility = if (expanded && (event.artwork != null || !event.sourcePackage.isNullOrBlank())) View.VISIBLE else View.INVISIBLE
        artwork.setImageDrawable(event.artwork?.let { BitmapDrawable(resources, it) } ?: event.sourcePackage?.let {
            try { packageManager.getApplicationIcon(it) } catch (_: Exception) { null }
        })
        animateToTarget(view, expanded)
    }

    private fun animateToTarget(view: LinearLayout, expand: Boolean) {
        val collapsedSize = dp(44f)
        val targetWidth = if (expand) dp(currentSettings.widthDp) else collapsedSize
        val targetHeight = if (expand) dp(currentSettings.heightDp) else collapsedSize
        view.setPadding(
            if (expand) dp(7f) else 0,
            if (expand) dp(5f) else 0,
            if (expand) dp(12f) else 0,
            if (expand) dp(5f) else 0
        )
        val params = (view.layoutParams as? WindowManager.LayoutParams)
            ?: createLayoutParams(collapsedSize, collapsedSize)

        sizeAnimator?.cancel()
        try {
            if (!view.isAttachedToWindow) {
                params.width = collapsedSize
                params.height = collapsedSize
                params.y = calculateCutoutPosition(collapsedSize)
                view.alpha = currentSettings.opacity
                view.background = roundedBackground(22f)
                windowManager.addView(view, params)
            }
        } catch (_: WindowManager.BadTokenException) {
            islandView = null
            currentEventId = null
            return
        } catch (_: IllegalArgumentException) {
            islandView = null
            currentEventId = null
            return
        } catch (_: SecurityException) {
            islandView = null
            currentEventId = null
            stopSelf()
            return
        }

        view.alpha = currentSettings.opacity
        val startWidth = params.width
        val startHeight = params.height
        val animDuration = animationDuration()
        if (animDuration == 0L || (startWidth == targetWidth && startHeight == targetHeight)) {
            params.width = targetWidth
            params.height = targetHeight
            params.y = calculateCutoutPosition(targetHeight) + dp(currentSettings.topOffsetDp)
            view.background = roundedBackground(if (expand) currentSettings.cornerRadiusDp else 22f)
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
                // The system can revoke overlay permission during a transition.
            }
            return
        }

        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = animDuration
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                params.width = (startWidth + (targetWidth - startWidth) * fraction).toInt()
                params.height = (startHeight + (targetHeight - startHeight) * fraction).toInt()
                params.y = calculateCutoutPosition(params.height) + dp(currentSettings.topOffsetDp)
                view.background = roundedBackground(
                    if (expand) currentSettings.cornerRadiusDp
                    else 22f * (1f - fraction) + currentSettings.cornerRadiusDp * fraction
                )
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: Exception) {
                    cancel()
                }
            }
            start()
        }
    }

    private fun createIslandView(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7f), dp(5f), dp(12f), dp(5f))
            background = roundedBackground(currentSettings.cornerRadiusDp)
            alpha = 1f
            isClickable = true
            isFocusable = false
            setOnClickListener {
                val events = IslandEventManager.shared.events.value
                val event = events.firstOrNull { it.id == currentEventId } ?: events.firstOrNull()
                when {
                    event != null -> {
                        expanded = !expanded
                        showOrUpdateIsland(event)
                    }
                    !expanded -> {
                        expanded = true
                        showOrUpdateIsland(
                            IslandEvent(
                                id = "idle-puck",
                                type = IslandEventType.MUSIC,
                                title = "Pixel Pulse",
                                subtitle = "Нет активных событий",
                                startedAtMillis = System.currentTimeMillis()
                            )
                        )
                    }
                    else -> collapseIsland()
                }
            }
        }
        val artwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBackground(10f)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                marginEnd = dp(9f)
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
        }
        val subtitle = TextView(this).apply {
            setTextColor(materialAccent)
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(materialAccent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(tonalSurface())
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(96f), dp(2f)).apply {
                topMargin = dp(4f)
            }
        }
        content.addView(title)
        content.addView(subtitle)
        content.addView(progress)
        container.addView(artwork)
        container.addView(content)
        return container
    }

    private fun createLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
        val y = calculateCutoutPosition(height) + dp(currentSettings.topOffsetDp)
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
        val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets.displayCutout
        } else null
        val topCutout = cutout?.boundingRects
            ?.filter { !it.isEmpty && it.top <= dp(80f) }
            ?.minByOrNull { kotlin.math.abs(it.centerX() - resources.displayMetrics.widthPixels / 2) }

        val cameraCenterY = when {
            topCutout != null -> topCutout.centerY()
            cutout != null && cutout.safeInsetTop > 0 -> cutout.safeInsetTop / 2
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val topInset = windowManager.currentWindowMetrics.windowInsets.getInsets(
                    android.view.WindowInsets.Type.statusBars()
                ).top
                topInset / 2
            }
            else -> {
                val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
                val statusBarHeight = if (resourceId > 0) resources.getDimensionPixelSize(resourceId) else dp(24f)
                statusBarHeight / 2
            }
        }
        return cameraCenterY - overlayHeight / 2
    }

    private fun hideIsland() {
        sizeAnimator?.cancel()
        val view = islandView
        if (view != null && view.isAttachedToWindow) {
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Already removed.
            } catch (_: SecurityException) {
                // Overlay permission was revoked.
            }
        }
        islandView = null
        currentEventId = null
        expanded = false
    }

    /** Keep a small camera-centered puck mounted; never remove it just because events went idle. */
    private fun collapseIsland() {
        val view = islandView ?: createIslandView().also { islandView = it }
        currentEventId = null
        expanded = false
        val content = view.getChildAt(1) as LinearLayout
        content.getChildAt(0).visibility = View.GONE
        content.getChildAt(1).visibility = View.GONE
        content.getChildAt(2).visibility = View.GONE
        (view.getChildAt(0) as ImageView).visibility = View.INVISIBLE
        animateToTarget(view, expand = false)
    }

    // Material You-inspired tonal colors, derived from the user's system wallpaper.
    private val materialAccent: Int by lazy {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                    ?.primaryColor?.toArgb() ?: 0xFFB8C5FF.toInt()
            } else 0xFFB8C5FF.toInt()
        } catch (_: Exception) {
            0xFFB8C5FF.toInt()
        }
    }

    private fun tonalSurface(): Int {
        val base = if ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES) 0xFF202127.toInt() else 0xFFF0EFF7.toInt()
        val tint = if (base == 0xFF202127.toInt()) 0.20f else 0.10f
        return blendColors(base, materialAccent, tint)
    }

    private fun blendColors(from: Int, to: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(from) * (1f - t) + Color.red(to) * t).toInt(),
            (Color.green(from) * (1f - t) + Color.green(to) * t).toInt(),
            (Color.blue(from) * (1f - t) + Color.blue(to) * t).toInt()
        )
    }

    private fun roundedBackground(radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(tonalSurface())
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1f), (materialAccent and 0x00FFFFFF) or 0x66000000)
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
        sizeAnimator?.cancel()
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
