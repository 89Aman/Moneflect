package com.moneflect.app.integration.part2

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.moneflect.app.MoneflectApp
import com.moneflect.part2.connectors.notifications.IncomingNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android NotificationListenerService bridging banking/UPI app notifications into Part 2's
 * [com.moneflect.part2.connectors.notifications.BankingNotificationProcessor].
 *
 * All allowlist checks, financial-relevance filtering, and OTP/PIN/CVV blocking happen in memory
 * before anything touches the local ledger.
 */
class MoneflectNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        val pkg = notification.packageName ?: return
        val extras = notification.notification?.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()

        if (title.isNullOrBlank() && text.isNullOrBlank() && subText.isNullOrBlank()) return

        val cachedCoordinator = Part2BridgeRegistry.coordinator
        val incoming = IncomingNotification(
            notificationId = notification.key ?: "${pkg}_${notification.id}_${notification.postTime}",
            packageName = pkg,
            title = title,
            text = text,
            subText = subText,
            postedAtEpochMillis = notification.postTime,
        )

        serviceScope.launch {
            val coordinator = cachedCoordinator
                ?: (applicationContext as? MoneflectApp)?.container?.part2Coordinator
                ?: return@launch
            coordinator.onNotificationPosted(incoming)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
