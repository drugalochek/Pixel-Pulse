package com.pixelpulse.app.events

import android.graphics.Bitmap

enum class IslandEventType(val priority: Int) {
    ACTIVE_CALL(0),
    TIMER(1),
    NAVIGATION(2),
    MUSIC(3),
    IMPORTANT_NOTIFICATION(4),
    BATTERY(5),
    NOTIFICATION(6)
}

/** A normalized, source-independent event consumed by the overlay renderer. */
data class IslandEvent(
    val id: String,
    val type: IslandEventType,
    val title: String,
    val subtitle: String? = null,
    val startedAtMillis: Long,
    val expiresAtMillis: Long? = null,
    val isOngoing: Boolean = true,
    val progress: Float? = null,
    val sourcePackage: String? = null,
    val artwork: Bitmap? = null
) {
    fun isExpired(nowMillis: Long): Boolean =
        !isOngoing && expiresAtMillis != null && expiresAtMillis <= nowMillis
}
