package com.pixelpulse.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private const val PREFS = "pixel_pulse"

class MainActivity : ComponentActivity() {
    private val overlayPermissionState = mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        overlayPermissionState.value = Settings.canDrawOverlays(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val islandWidth = mutableFloatStateOf(prefs.getFloat("width", 190f))
        val cornerRadius = mutableFloatStateOf(prefs.getFloat("radius", 36f))
        val topOffset = mutableFloatStateOf(prefs.getFloat("top", 0f))
        val opacity = mutableFloatStateOf(prefs.getFloat("opacity", 0.98f))
        val animationSpeed = mutableFloatStateOf(prefs.getFloat("speed", 220f))

        setContent {
            val darkTheme = androidx.compose.foundation.isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && darkTheme -> dynamicDarkColorScheme(this@MainActivity)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(this@MainActivity)
                darkTheme -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    HomeScreen(
                        hasOverlayPermission = overlayPermissionState.value,
                        width = islandWidth.floatValue,
                        radius = cornerRadius.floatValue,
                        top = topOffset.floatValue,
                        opacity = opacity.floatValue,
                        speed = animationSpeed.floatValue,
                        onWidthChange = { islandWidth.floatValue = it; prefs.edit().putFloat("width", it).apply() },
                        onRadiusChange = { cornerRadius.floatValue = it; prefs.edit().putFloat("radius", it).apply() },
                        onTopChange = { topOffset.floatValue = it; prefs.edit().putFloat("top", it).apply() },
                        onOpacityChange = { opacity.floatValue = it; prefs.edit().putFloat("opacity", it).apply() },
                        onSpeedChange = { animationSpeed.floatValue = it; prefs.edit().putFloat("speed", it).apply() },
                        onGrantPermission = {
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                        },
                        onStartIsland = {
                            if (Settings.canDrawOverlays(this@MainActivity)) {
                                stopService(Intent(this@MainActivity, IslandOverlayService::class.java))
                                startService(Intent(this@MainActivity, IslandOverlayService::class.java))
                            }
                        },
                        onStopIsland = { stopService(Intent(this@MainActivity, IslandOverlayService::class.java)) },
                        onReset = {
                            islandWidth.floatValue = 190f
                            cornerRadius.floatValue = 36f
                            topOffset.floatValue = 0f
                            opacity.floatValue = 0.98f
                            animationSpeed.floatValue = 220f
                            prefs.edit().clear().apply()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    hasOverlayPermission: Boolean,
    width: Float,
    radius: Float,
    top: Float,
    opacity: Float,
    speed: Float,
    onWidthChange: (Float) -> Unit,
    onRadiusChange: (Float) -> Unit,
    onTopChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onGrantPermission: () -> Unit,
    onStartIsland: () -> Unit,
    onStopIsland: () -> Unit,
    onReset: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.background).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("PIXEL PULSE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text("Your Pixel, in motion.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text("Чёрный Dynamic Island с настройками под себя.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card(shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Предпросмотр", style = MaterialTheme.typography.titleMedium)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.Black,
                    shape = RoundedCornerShape(radius.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("♫  Pixel Pulse", color = Color.White)
                        Text("•••", color = Color.White.copy(alpha = 0.7f))
                    }
                }
                Text("Фон островка всегда чёрный. Цвета Material You используются в самом приложении.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Кастомизация", style = MaterialTheme.typography.titleLarge)
                SettingSlider("Ширина", width, " ${width.toInt()} dp", 140f..260f, onWidthChange)
                SettingSlider("Скругление", radius, " ${radius.toInt()} dp", 18f..48f, onRadiusChange)
                SettingSlider("Отступ сверху", top, " ${top.toInt()} dp", 0f..36f, onTopChange)
                SettingSlider("Прозрачность", opacity, " ${(opacity * 100).toInt()}%", 0.65f..1f, onOpacityChange)
                SettingSlider("Скорость анимации", speed, " ${speed.toInt()} мс", 100f..500f, onSpeedChange)
                Text("Изменения сохраняются автоматически. Нажми «Применить», чтобы обновить островок.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Сбросить настройки") }
            }
        }

        Text(
            if (hasOverlayPermission) "Разрешение поверх других приложений: включено" else "Нужно разрешение на отображение поверх других приложений",
            color = if (hasOverlayPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
        Button(onClick = onGrantPermission, modifier = Modifier.fillMaxWidth(), enabled = !hasOverlayPermission) { Text("Выдать разрешение") }
        Button(onClick = onStartIsland, modifier = Modifier.fillMaxWidth(), enabled = hasOverlayPermission) { Text("Применить и показать островок") }
        Button(onClick = onStopIsland, modifier = Modifier.fillMaxWidth()) { Text("Скрыть островок") }
        Spacer(Modifier.height(2.dp))
        Text("PIXEL PULSE • v0.2.0 • Prototype", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingSlider(
    title: String,
    value: Float,
    valueLabel: String,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
