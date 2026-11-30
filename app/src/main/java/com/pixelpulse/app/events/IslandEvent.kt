package com.pixelpulse.app.events

enum class IslandEventType(val priority: Int) {
    ACTIVE_CALL(0),
    TIMER(1),
    NAVIGATION(2),
    MUSIC(3),
    IMPORTANT_NOTIFICATION(4),
    BATTERY(5),
    NOTIFICATION(6)
}

/** A normalized event. Providers should keep sensitive notification data in memory only. */
data class IslandEvent(
    val id: String,
    val type: IslandEventType,
    val title: String,
    val subtitle: String? = null,
    val startedAtMillis: Long,
    val expiresAtMillis: Long? = null,
    val isOngoing: Boolean = true,
    val progress: Float? = null
) {
    fun isExpired(nowMillis: Long): Boolean =
        !isOngoing && expiresAtMillis != null && expiresAtMillis <= nowMillis
}
