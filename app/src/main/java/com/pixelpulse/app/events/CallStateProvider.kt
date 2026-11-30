package com.pixelpulse.app.events

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.pixelpulse.app.data.PixelPulseSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Observes only coarse call state. Phone numbers and audio are deliberately ignored. */
class CallStateProvider(
    context: Context,
    private val settingsRepository: PixelPulseSettingsRepository,
    private val eventManager: IslandEventManager
) {
    private val appContext = context.applicationContext
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private var callbackScope: CoroutineScope? = null
    private var registered = false

    private val listener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            val scope = callbackScope ?: return
            scope.launch {
                val settings = settingsRepository.settings.first()
                if (!settings.showCalls) {
                    eventManager.remove(EVENT_ID)
                    return@launch
                }
                val title = when (state) {
                    TelephonyManager.CALL_STATE_RINGING -> "Входящий звонок"
                    TelephonyManager.CALL_STATE_OFFHOOK -> "Активный звонок"
                    else -> null
                }
                if (title == null) {
                    eventManager.remove(EVENT_ID)
                } else {
                    eventManager.publish(
                        IslandEvent(
                            id = EVENT_ID,
                            type = IslandEventType.ACTIVE_CALL,
                            title = title,
                            subtitle = "Телефонный вызов",
                            startedAtMillis = System.currentTimeMillis(),
                            isOngoing = true
                        )
                    )
                }
            }
        }
    }

    fun start(scope: CoroutineScope): Boolean {
        callbackScope = scope
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) return false

        return try {
            @Suppress("DEPRECATION")
            telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            registered = true
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun stop() {
        if (registered) {
            try {
                @Suppress("DEPRECATION")
                telephonyManager.listen(listener, PhoneStateListener.LISTEN_NONE)
            } catch (_: SecurityException) {
                // Permission may have been revoked while the service was active.
            }
        }
        registered = false
        callbackScope = null
        eventManager.remove(EVENT_ID)
    }

    companion object {
        private const val EVENT_ID = "call-state"
    }
}
