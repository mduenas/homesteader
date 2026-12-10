package com.markduenas.homesteader.fakes

import com.markduenas.homesteader.domain.model.Reminder
import com.markduenas.homesteader.domain.notification.NotificationService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalTime

/**
 * In-memory NotificationService that records what was scheduled.
 */
class FakeNotificationService(
    permissionGranted: Boolean = false,
    private val grantOnRequest: Boolean = true
) : NotificationService {

    private val _hasPermission = MutableStateFlow(permissionGranted)
    override val hasPermission: StateFlow<Boolean> = _hasPermission

    val scheduled = mutableListOf<Reminder>()
    val cancelledIds = mutableListOf<String>()
    val rescheduledBatches = mutableListOf<List<Reminder>>()
    var permissionRequests = 0
        private set

    override suspend fun requestPermission(): Boolean {
        permissionRequests++
        _hasPermission.value = grantOnRequest
        return grantOnRequest
    }

    override suspend fun scheduleNotification(reminder: Reminder, notifyTime: LocalTime) {
        scheduled.add(reminder)
    }

    override suspend fun cancelNotification(reminderId: String) {
        cancelledIds.add(reminderId)
    }

    override suspend fun cancelAllNotifications() {
        scheduled.clear()
    }

    override suspend fun rescheduleAllReminders(reminders: List<Reminder>) {
        rescheduledBatches.add(reminders)
    }

    override suspend fun isNotificationScheduled(reminderId: String): Boolean =
        scheduled.any { it.id == reminderId }
}
