package com.samluiz.gyst.android.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.samluiz.gyst.android.MainActivity
import com.samluiz.gyst.android.R
import com.samluiz.gyst.domain.service.FinancialNotificationCandidate
import com.samluiz.gyst.domain.service.FinancialNotificationCategory
import com.samluiz.gyst.domain.service.FinancialReminderDispatcher
import com.samluiz.gyst.logging.AppLogger
import java.util.Locale

object FinancialReminderDeepLink {
    const val EXTRA_TARGET_TAB = "gyst.reminder.target_tab"

    fun parseTargetTab(intent: Intent?): String? = intent?.getStringExtra(EXTRA_TARGET_TAB)?.trim()?.takeIf(String::isNotBlank)
}

class AndroidFinancialReminderDispatcher(
    private val appContext: Context,
) : FinancialReminderDispatcher {
    private val notificationManager = NotificationManagerCompat.from(appContext)

    override val isSupported: Boolean = true

    override suspend fun dispatch(notifications: List<FinancialNotificationCandidate>): Int {
        if (notifications.isEmpty() || !canPostNotifications()) return 0
        ensureChannels()
        var posted = 0
        notifications.forEach { item ->
            val channelId = channelIdFor(item.category)
            val notificationId = NOTIFICATION_ID_BASE + (item.dedupKey.hashCode() and 0x7FFF)
            val intent =
                Intent(appContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(FinancialReminderDeepLink.EXTRA_TARGET_TAB, item.targetTab)
                }
            val pendingIntent =
                PendingIntent.getActivity(
                    appContext,
                    notificationId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val notification =
                NotificationCompat.Builder(appContext, channelId)
                    .setSmallIcon(R.drawable.ic_notification_transaction)
                    .setColor(BRAND_ACCENT_COLOR)
                    .setContentTitle(item.title)
                    .setContentText(item.body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent)
                    .setPriority(priorityFor(item.category))
                    .build()
            if (post(notificationId, notification)) posted++
        }
        return posted
    }

    override suspend fun sendTestNotification(
        title: String,
        body: String,
    ): Boolean {
        if (!canPostNotifications()) return false
        ensureChannels()
        val intent =
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(FinancialReminderDeepLink.EXTRA_TARGET_TAB, "SUMMARY")
            }
        val pendingIntent =
            PendingIntent.getActivity(
                appContext,
                TEST_NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(appContext, CHANNEL_CYCLE_INSIGHTS)
                .setSmallIcon(R.drawable.ic_notification_transaction)
                .setColor(BRAND_ACCENT_COLOR)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        return post(TEST_NOTIFICATION_ID, notification)
    }

    override fun scheduleBackgroundChecks() {
        runCatching { FinancialReminderWorker.schedulePeriodicChecks(appContext) }
    }

    private fun post(
        notificationId: Int,
        notification: Notification,
    ): Boolean =
        try {
            notificationManager.notify(notificationId, notification)
            true
        } catch (error: SecurityException) {
            // The permission can be revoked between the check and this call.
            AppLogger.w(TAG, "Notification permission was revoked: ${error.message}")
            false
        } catch (error: RuntimeException) {
            AppLogger.w(TAG, "Failed to post reminder notification: ${error.message}")
            false
        }

    private fun canPostNotifications(): Boolean {
        if (!notificationManager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val systemManager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val isPt = Locale.getDefault().language.lowercase().startsWith("pt")
        val dueChannel =
            NotificationChannel(
                CHANNEL_DUE_REMINDERS,
                if (isPt) "Vencimentos e receitas" else "Bills & income reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description =
                    if (isPt) {
                        "Avisos de faturas, contas a vencer e receitas previstas."
                    } else {
                        "Alerts for card bills, upcoming bills, and expected incomes."
                    }
            }
        val insightsChannel =
            NotificationChannel(
                CHANNEL_CYCLE_INSIGHTS,
                if (isPt) "Ritmo e resumo do ciclo" else "Cycle pace & digests",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description =
                    if (isPt) {
                        "Alertas de teto variável, resumo semanal e virada de ciclo."
                    } else {
                        "Variable cap alerts, weekly digest, and cycle turnover summaries."
                    }
            }
        systemManager.createNotificationChannel(dueChannel)
        systemManager.createNotificationChannel(insightsChannel)
    }

    private fun channelIdFor(category: FinancialNotificationCategory): String =
        when (category) {
            FinancialNotificationCategory.DUE_REMINDER,
            FinancialNotificationCategory.PLANNED_INCOME,
            -> CHANNEL_DUE_REMINDERS
            FinancialNotificationCategory.PACE_AND_CAP,
            FinancialNotificationCategory.WEEKLY_DIGEST,
            FinancialNotificationCategory.CYCLE_TURNOVER,
            FinancialNotificationCategory.SUBSCRIPTION_PRICE_HIKE,
            FinancialNotificationCategory.DUPLICATE_CHARGE,
            -> CHANNEL_CYCLE_INSIGHTS
        }

    private fun priorityFor(category: FinancialNotificationCategory): Int =
        when (category) {
            FinancialNotificationCategory.DUE_REMINDER,
            FinancialNotificationCategory.PACE_AND_CAP,
            -> NotificationCompat.PRIORITY_HIGH
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

    companion object {
        private const val TAG = "FinancialReminderNotif"
        const val CHANNEL_DUE_REMINDERS = "gyst_due_reminders"
        const val CHANNEL_CYCLE_INSIGHTS = "gyst_cycle_insights"
        private const val NOTIFICATION_ID_BASE = 41_000
        private const val TEST_NOTIFICATION_ID = 40_999
        private const val BRAND_ACCENT_COLOR = 0xFFD4AF37.toInt()
    }
}
