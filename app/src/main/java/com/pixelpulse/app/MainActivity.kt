package com.pixelpulse.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Settings.Secure
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pixelpulse.app.data.PixelPulseSettings
import com.pixelpulse.app.data.PixelPulseSettingsRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private lateinit var settingsRepository: PixelPulseSettingsRepository
    private var overlayPermission by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private var phoneStatePermission by mutableStateOf(false)
    private val phonePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        phoneStatePermission = granted
        if (granted && ::settingsRepository.isInitialized) {
            lifecycleScope.launch {
                if (settingsRepository.settings.first().islandEnabled) {
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, IslandOverlayService::class.java)
                            .setAction(IslandOverlayService.ACTION_REFRESH_CALL_PERMISSION)
                    )
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepository = PixelPulseSettingsRepository(this)
        refreshPermissions()

        setContent {
            val settings by settingsRepository.settings.collectAsState(initial = PixelPulseSettings())
            val darkTheme = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && darkTheme -> dynamicDarkColorScheme(this@MainActivity)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(this@MainActivity)
                darkTheme -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    HomeScreen(
                        settings = settings,
                        overlayPermission = overlayPermission,
                        notificationAccess = notificationAccess,
                        phoneStatePermission = phoneStatePermission,
                        onGrantPhonePermission = { phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE) },
                        onUpdate = { transform ->
                            lifecycleScope.launch { settingsRepository.update(transform) }
                        },
                        onGrantOverlay = {
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                        },
                        onGrantNotifications = {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                        onEnable = {
                            if (Settings.canDrawOverlays(this@MainActivity)) {
                                lifecycleScope.launch {
                                    settingsRepository.update { it.copy(islandEnabled = true) }
                                    ContextCompat.startForegroundService(
                                        this@MainActivity,
                                        Intent(this@MainActivity, IslandOverlayService::class.java)
                                    )
                                }
                            }
                        },
                        onDisable = {
                            lifecycleScope.launch {
                                settingsRepository.update { it.copy(islandEnabled = false, showDemo = false) }
                                stopService(Intent(this@MainActivity, IslandOverlayService::class.java))
                            }
                        },
                        onReset = {
                            lifecycleScope.launch {
                                settingsRepository.reset()
                                stopService(Intent(this@MainActivity, IslandOverlayService::class.java))
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun refreshPermissions() {
        overlayPermission = Settings.canDrawOverlays(this)
        val enabledListeners = Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        notificationAccess = enabledListeners.contains(packageName)
        phoneStatePermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    }
}

@androidx.compose.runtime.Composable
private fun HomeScreen(
    settings: PixelPulseSettings,
    overlayPermission: Boolean,
    notificationAccess: Boolean,
    phoneStatePermission: Boolean,
    onGrantPhonePermission: () -> Unit,
    onUpdate: ((PixelPulseSettings) -> PixelPulseSettings) -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantNotifications: () -> Unit,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onReset: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .background(MaterialTheme.colorScheme.background)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("PIXEL PULSE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text("Your Pixel, in motion.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text("Островок появляется только при активных событиях.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card(shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Предпросмотр", style = MaterialTheme.typography.titleMedium)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.Black,
                    shape = RoundedCornerShape(settings.cornerRadiusDp.dp)
                ) {
                    Text(
                        "♫   Название трека",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                        color = Color.White
                    )
                }
                Text("Это только макет в настройках, не активное системное событие.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Внешний вид", style = MaterialTheme.typography.titleLarge)
                SettingSlider("Ширина", settings.widthDp, "${settings.widthDp.toInt()} dp", 120f..320f) { onUpdate { s -> s.copy(widthDp = it) } }
                SettingSlider("Высота", settings.heightDp, "${settings.heightDp.toInt()} dp", 24f..80f) { onUpdate { s -> s.copy(heightDp = it) } }
                SettingSlider("Скругление", settings.cornerRadiusDp, "${settings.cornerRadiusDp.toInt()} dp", 8f..48f) { onUpdate { s -> s.copy(cornerRadiusDp = it) } }
                SettingSlider("Анимация", settings.animationDurationMs, "${settings.animationDurationMs.toInt()} мс", 0f..800f) { onUpdate { s -> s.copy(animationDurationMs = it) } }
                SettingSlider("Вертикальная коррекция", settings.topOffsetDp, "${settings.topOffsetDp.toInt()} dp", -32f..64f, enabled = !settings.autoPosition) { onUpdate { s -> s.copy(topOffsetDp = it) } }
                SettingSlider("Прозрачность", settings.opacity, "${(settings.opacity * 100).toInt()}%", 0.35f..1f) { onUpdate { s -> s.copy(opacity = it) } }
                SettingSlider("Тайм-аут уведомлений", settings.notificationTimeoutMs.toFloat(), "${settings.notificationTimeoutMs / 1000f} с", 1500f..15000f) { onUpdate { s -> s.copy(notificationTimeoutMs = it.toInt()) } }
                SettingSwitch("Автопозиционирование по вырезу", settings.autoPosition) { onUpdate { s -> s.copy(autoPosition = it) } }
            }
        }

        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Источники событий", style = MaterialTheme.typography.titleLarge)
                SettingSwitch("Музыка и MediaSession", settings.showMusic) { onUpdate { s -> s.copy(showMusic = it) } }
                SettingSwitch("Уведомления", settings.showNotifications) { onUpdate { s -> s.copy(showNotifications = it) } }
                SettingSwitch("Навигационные уведомления", settings.showNavigation) { onUpdate { s -> s.copy(showNavigation = it) } }
                SettingSwitch("События батареи", settings.showBatteryEvents) { onUpdate { s -> s.copy(showBatteryEvents = it) } }
                SettingSwitch("Таймер приложения", settings.showTimer) { onUpdate { s -> s.copy(showTimer = it) } }
                SettingSwitch("Состояние звонков", settings.showCalls) { onUpdate { s -> s.copy(showCalls = it) } }
                SettingSwitch("Скрывать текст на экране блокировки", settings.hideOnLockScreen) { onUpdate { s -> s.copy(hideOnLockScreen = it) } }
                SettingSwitch("Скрывать музыку на паузе", settings.hidePausedMusic) { onUpdate { s -> s.copy(hidePausedMusic = it) } }
                SettingSwitch("Показывать демонстрационный островок", settings.showDemo) { onUpdate { s -> s.copy(showDemo = it) } }
            }
        }

        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Таймер приложения", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (settings.timerEndAtMillis != null) "Таймер запущен" else "Таймер не запущен",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val now = System.currentTimeMillis()
                        onUpdate { it.copy(timerStartedAtMillis = now, timerEndAtMillis = now + 60_000L) }
                    }, enabled = settings.showTimer) { Text("1 мин") }
                    Button(onClick = {
                        val now = System.currentTimeMillis()
                        onUpdate { it.copy(timerStartedAtMillis = now, timerEndAtMillis = now + 300_000L) }
                    }, enabled = settings.showTimer) { Text("5 мин") }
                    Button(onClick = {
                        val now = System.currentTimeMillis()
                        onUpdate { it.copy(timerStartedAtMillis = now, timerEndAtMillis = now + 600_000L) }
                    }, enabled = settings.showTimer) { Text("10 мин") }
                }
                Button(
                    onClick = { onUpdate { it.copy(timerStartedAtMillis = null, timerEndAtMillis = null) } },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = settings.timerEndAtMillis != null
                ) { Text("Остановить таймер") }
                Text("Таймер продолжает отсчёт по сохранённому времени окончания, пока работает Pixel Pulse.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Text(
            if (overlayPermission) "Разрешение поверх других приложений: включено" else "Для показа островка требуется разрешение поверх других приложений",
            color = if (overlayPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
        Button(onClick = onGrantOverlay, modifier = Modifier.fillMaxWidth(), enabled = !overlayPermission) {
            Text("Разрешение на отображение поверх приложений")
        }

        Text(
            if (notificationAccess) "Доступ к уведомлениям: включён" else "Доступ к уведомлениям нужен для музыки и уведомлений",
            color = if (notificationAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Button(onClick = onGrantNotifications, modifier = Modifier.fillMaxWidth(), enabled = !notificationAccess) {
            Text("Настроить доступ к уведомлениям")
        }

        Text(
            "Доступ к состоянию звонка используется только для определения входящего/активного вызова. Номер телефона и аудио не читаются.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onGrantPhonePermission, modifier = Modifier.fillMaxWidth(), enabled = !phoneStatePermission) {
            Text("Разрешить доступ к состоянию звонка")
        }

        Button(onClick = onEnable, modifier = Modifier.fillMaxWidth(), enabled = overlayPermission && !settings.islandEnabled) {
            Text("Включить Pixel Pulse")
        }
        Button(onClick = onDisable, modifier = Modifier.fillMaxWidth(), enabled = settings.islandEnabled) {
            Text("Остановить Pixel Pulse")
        }
        Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Сбросить настройки") }
        Spacer(Modifier.height(2.dp))
        Text("v0.3.0 • Системные события", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@androidx.compose.runtime.Composable
private fun SettingSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@androidx.compose.runtime.Composable
private fun SettingSlider(
    title: String,
    value: Float,
    valueLabel: String,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, enabled = enabled)
    }
}
