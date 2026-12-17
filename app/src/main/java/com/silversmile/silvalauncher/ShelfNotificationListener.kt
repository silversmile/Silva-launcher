package com.silversmile.silvalauncher

import android.service.notification.NotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object NotificationTracker {
    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount

    fun updateCount(count: Int) {
        _activeCount.value = count.coerceAtLeast(0)
    }
}

class ShelfNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        refreshCount()
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        refreshCount()
    }

    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        refreshCount()
    }

    private fun refreshCount() {
        val count = try {
            activeNotifications?.size ?: 0
        } catch (_: SecurityException) {
            0
        }
        NotificationTracker.updateCount(count)
    }
}
