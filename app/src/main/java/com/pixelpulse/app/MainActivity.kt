package com.pixelpulse.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val overlayPermissionState = mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        overlayPermissionState.value = Settings.canDrawOverlays(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val darkTheme = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && darkTheme ->
                    dynamicDarkColorScheme(this@MainActivity)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    dynamicLightColorScheme(this@MainActivity)
                darkTheme -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    HomeScreen(
                        hasOverlayPermission = overlayPermissionState.value,
                        onGrantPermission = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                            startActivity(intent)
                        },
                        onStartIsland = {
                            if (Settings.canDrawOverlays(this)) {
                                startService(Intent(this, IslandOverlayService::class.java))
                            }
                        },
                        onStopIsland = {
                            stopService(Intent(this, IslandOverlayService::class.java))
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
    onGrantPermission: () -> Unit,
    onStartIsland: () -> Unit,
    onStopIsland: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "PIXEL PULSE",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Your Pixel, in motion.",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "A Material You-inspired island for music, alerts and live activities.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(shape = RoundedCornerShape(28.dp)) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Island preview", style = MaterialTheme.typography.titleMedium)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF20232B),
                    shape = RoundedCornerShape(32.dp)
                ) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("♫  Pixel Pulse", color = Color(0xFFF1F0FA))
                        Text("•••", color = Color(0xFFC5C9E8))
                    }
                }
                Text(
                    "This is the first visual prototype. Live media and notification events are the next build stage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Text(
            if (hasOverlayPermission) "Overlay permission: enabled" else "Overlay permission: not enabled",
            style = MaterialTheme.typography.bodyMedium,
            color = if (hasOverlayPermission) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error
        )

        Button(
            onClick = onGrantPermission,
            modifier = Modifier.fillMaxWidth(),
            enabled = !hasOverlayPermission
        ) {
            Text("Grant display-over-other-apps permission")
        }
        Button(
            onClick = onStartIsland,
            modifier = Modifier.fillMaxWidth(),
            enabled = hasOverlayPermission
        ) {
            Text("Show Pixel Pulse")
        }
        Button(
            onClick = onStopIsland,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Hide Pixel Pulse")
        }

        Spacer(Modifier.weight(1f))
        Text(
            "PIXEL PULSE  •  v0.1.0  •  Prototype",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
