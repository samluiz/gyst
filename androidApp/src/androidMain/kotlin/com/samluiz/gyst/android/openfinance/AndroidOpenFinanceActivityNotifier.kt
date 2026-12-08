package com.samluiz.gyst.android.openfinance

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
import com.samluiz.gyst.android.detection.NotificationDisplaySafety
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEvent
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEventKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityNotifier
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.logging.AppLogger
import kotlinx.datetime.LocalDate
import java.security.MessageDigest
import kotlin.math.abs

data class OpenFinanceTransactionDeepLink(
    val kind: OpenFinanceEntityKind,
    val targetId: String,
    val occurredAt: LocalDate? = null,
)

object OpenFinanceActivityDeepLink {
    const val EXTRA_TARGET_KIND = "gyst.open_finance.target_kind"
    const val EXTRA_TARGET_ID = "gyst.open_finance.target_id"
    const val EXTRA_OCCURRED_AT = "gyst.open_finance.occurred_at"

    fun parse(intent: Intent?): OpenFinanceTransactionDeepLink? {
        val rawKind = intent?.getStringExtra(EXTRA_TARGET_KIND)?.trim()?.takeIf(String::isNotBlank) ?: return null
        val targetId = intent.getStringExtra(EXTRA_TARGET_ID)?.trim()?.takeIf(String::isNotBlank) ?: return null
        val kind = runCatching { OpenFinanceEntityKind.valueOf(rawKind) }.getOrNull() ?: return null
        if (kind != OpenFinanceEntityKind.EXPENSE && kind != OpenFinanceEntityKind.INCOME) return null
        val occurredAt =
            intent.getStringExtra(EXTRA_OCCURRED_AT)
                ?.trim()
                ?.takeIf(String::isNotBlank)
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return OpenFinanceTransactionDeepLink(
            kind = kind,
            targetId = targetId,
            occurredAt = occurredAt,
        )
    }
}

data class OpenFinanceNotificationMessage(
    val stableKey: String,
    val title: String,
    val body: String,
    val expandedLines: List<String> = emptyList(),
    val targetKind: OpenFinanceEntityKind? = null,
    val targetId: String? = null,
    val occurredAtIso: String? = null,
)

data class OpenFinanceNotificationStrings(
    val expenseTitle: (bank: String) -> String,
    val expenseBody: (amount: String, merchant: String) -> String,
    val transferOutTitle: (bank: String) -> String,
    val transferOutBody: (amount: String, target: String) -> String,
    val incomeTitle: (bank: String) -> String,
    val incomeBody: (amount: String, source: String) -> String,
    val incomeBodyWithBalance: (amount: String, source: String, balance: String) -> String,
    val refundTitle: (bank: String) -> String,
    val refundBody: (amount: String, source: String) -> String,
    val internalTitle: String,
    val internalBody: (amount: String) -> String,
    val balanceUpTitle: (bank: String) -> String,
    val balanceUpBody: (delta: String, currentBalance: String) -> String,
    val batchTitle: (count: Int) -> String,
    val batchMore: (extraCount: Int) -> String,
)

object OpenFinanceActivityFormatter {
    const val MAX_INDIVIDUAL_NOTIFICATIONS = 3
    private const val MAX_BATCH_PREVIEW_LINES = 4

    fun format(
        events: List<OpenFinanceActivityEvent>,
        strings: OpenFinanceNotificationStrings,
    ): List<OpenFinanceNotificationMessage> {
        if (events.isEmpty()) return emptyList()
        if (events.size <= MAX_INDIVIDUAL_NOTIFICATIONS) {
            return events.map { event -> formatSingle(event, strings) }
        }
        val previewLines =
            events.take(MAX_BATCH_PREVIEW_LINES).map { event ->
                val msg = formatSingle(event, strings)
                "${msg.title}: ${msg.body}"
            }
        val extra = events.size - previewLines.size
        val allLines = if (extra > 0) previewLines + strings.batchMore(extra) else previewLines
        val batchKey = "batch:${events.joinToString("|") { it.id }}"
        val leadTarget = events.firstOrNull { it.targetKind != null && !it.targetId.isNullOrBlank() }
        return listOf(
            OpenFinanceNotificationMessage(
                stableKey = batchKey,
                title = strings.batchTitle(events.size),
                body = previewLines.first(),
                expandedLines = allLines,
                targetKind = leadTarget?.targetKind,
                targetId = leadTarget?.targetId,
                occurredAtIso = leadTarget?.occurredAt?.toString(),
            ),
        )
    }

    fun formatSingle(
        event: OpenFinanceActivityEvent,
        strings: OpenFinanceNotificationStrings,
    ): OpenFinanceNotificationMessage {
        val safeBank = NotificationDisplaySafety.safeOneLine(event.institutionName).ifBlank { "Open Finance" }
        val safeTitle = NotificationDisplaySafety.safeOneLine(event.title).ifBlank { safeBank }
        val formattedAmount = formatBrlCents(event.amountCents)
        val formattedBalance = event.newBalanceCents?.let(::formatBrlCents)
        val (title, body) =
            when (event.kind) {
                OpenFinanceActivityEventKind.EXPENSE ->
                    strings.expenseTitle(safeBank) to strings.expenseBody(formattedAmount, safeTitle)

                OpenFinanceActivityEventKind.TRANSFER_OUT ->
                    strings.transferOutTitle(safeBank) to strings.transferOutBody(formattedAmount, safeTitle)

                OpenFinanceActivityEventKind.INCOME ->
                    if (formattedBalance != null) {
                        strings.incomeTitle(safeBank) to
                            strings.incomeBodyWithBalance(formattedAmount, safeTitle, formattedBalance)
                    } else {
                        strings.incomeTitle(safeBank) to strings.incomeBody(formattedAmount, safeTitle)
                    }

                OpenFinanceActivityEventKind.REFUND ->
                    strings.refundTitle(safeBank) to strings.refundBody(formattedAmount, safeTitle)

                OpenFinanceActivityEventKind.INTERNAL_TRANSFER ->
                    strings.internalTitle to strings.internalBody(formattedAmount)

                OpenFinanceActivityEventKind.BALANCE_INCREASE ->
                    strings.balanceUpTitle(safeBank) to
                        strings.balanceUpBody(formattedAmount, formattedBalance ?: formattedAmount)
            }
        return OpenFinanceNotificationMessage(
            stableKey = event.id,
            title = title,
            body = body,
            targetKind = event.targetKind,
            targetId = event.targetId,
            occurredAtIso = event.occurredAt?.toString(),
        )
    }

    internal fun formatBrlCents(cents: Long): String {
        val sign = if (cents < 0L) "- " else ""
        val absCents = abs(cents)
        val whole = absCents / 100L
        val frac = (absCents % 100L).toString().padStart(2, '0')
        val grouped =
            whole.toString()
                .reversed()
                .chunked(3)
                .joinToString(".")
                .reversed()
        return "${sign}R$ $grouped,$frac"
    }
}

class AndroidOpenFinanceActivityNotifier(
    context: Context,
) : OpenFinanceActivityNotifier {
    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val systemManager = appContext.getSystemService(NotificationManager::class.java)
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.open_finance_activity_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = appContext.getString(R.string.open_finance_activity_channel_description)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        systemManager.createNotificationChannel(channel)
    }

    override suspend fun notifyEvents(events: List<OpenFinanceActivityEvent>) {
        if (events.isEmpty()) return
        if (!hasPostNotificationsPermission() || !notificationManager.areNotificationsEnabled()) {
            return
        }
        ensureChannel()
        val messages = OpenFinanceActivityFormatter.format(events, loadStrings())
        messages.forEach { message ->
            postNotification(message)
        }
    }

    private fun postNotification(message: OpenFinanceNotificationMessage) {
        val notificationId = stableNotificationId(message.stableKey)
        val launchIntent =
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (message.targetKind != null && !message.targetId.isNullOrBlank()) {
                    putExtra(OpenFinanceActivityDeepLink.EXTRA_TARGET_KIND, message.targetKind.name)
                    putExtra(OpenFinanceActivityDeepLink.EXTRA_TARGET_ID, message.targetId)
                    message.occurredAtIso?.let { putExtra(OpenFinanceActivityDeepLink.EXTRA_OCCURRED_AT, it) }
                }
            }
        val pendingIntent =
            PendingIntent.getActivity(
                appContext,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val accentColor = ContextCompat.getColor(appContext, R.color.notification_accent)
        val publicVersion =
            NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_transaction)
                .setColor(accentColor)
                .setContentTitle(appContext.getString(R.string.open_finance_activity_public_title))
                .setContentText(appContext.getString(R.string.open_finance_activity_public_body))
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
        val builder =
            NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_transaction)
                .setColor(accentColor)
                .setContentTitle(message.title)
                .setContentText(message.body)
                .setContentIntent(pendingIntent)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
        if (message.expandedLines.isNotEmpty()) {
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(message.title)
            message.expandedLines.forEach(inbox::addLine)
            builder.setStyle(inbox)
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
        }

        try {
            notificationManager.notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            AppLogger.w(TAG, "POST_NOTIFICATIONS permission denied while notifying Open Finance event")
        } catch (error: RuntimeException) {
            AppLogger.w(TAG, "Failed to post Open Finance notification (${error::class.simpleName})")
        }
    }

    private fun loadStrings(): OpenFinanceNotificationStrings =
        OpenFinanceNotificationStrings(
            expenseTitle = { bank -> appContext.getString(R.string.open_finance_notif_expense_title, bank) },
            expenseBody = { amt, merchant -> appContext.getString(R.string.open_finance_notif_expense_body, amt, merchant) },
            transferOutTitle = { bank -> appContext.getString(R.string.open_finance_notif_transfer_out_title, bank) },
            transferOutBody = { amt, target -> appContext.getString(R.string.open_finance_notif_transfer_out_body, amt, target) },
            incomeTitle = { bank -> appContext.getString(R.string.open_finance_notif_income_title, bank) },
            incomeBody = { amt, source -> appContext.getString(R.string.open_finance_notif_income_body, amt, source) },
            incomeBodyWithBalance = { amt, source, bal ->
                appContext.getString(R.string.open_finance_notif_income_body_with_balance, amt, source, bal)
            },
            refundTitle = { bank -> appContext.getString(R.string.open_finance_notif_refund_title, bank) },
            refundBody = { amt, source -> appContext.getString(R.string.open_finance_notif_refund_body, amt, source) },
            internalTitle = appContext.getString(R.string.open_finance_notif_internal_title),
            internalBody = { amt -> appContext.getString(R.string.open_finance_notif_internal_body, amt) },
            balanceUpTitle = { bank -> appContext.getString(R.string.open_finance_notif_balance_up_title, bank) },
            balanceUpBody = { delta, bal -> appContext.getString(R.string.open_finance_notif_balance_up_body, delta, bal) },
            batchTitle = { count -> appContext.getString(R.string.open_finance_notif_batch_title, count) },
            batchMore = { extra -> appContext.getString(R.string.open_finance_notif_batch_more, extra) },
        )

    private fun hasPostNotificationsPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "OpenFinanceNotifier"
        const val CHANNEL_ID = "open_finance_activity"

        fun stableNotificationId(key: String): Int {
            val digest = MessageDigest.getInstance("SHA-256").digest("of:$key".encodeToByteArray())
            val value =
                (digest[0].toInt() and 0xff shl 24) or
                    (digest[1].toInt() and 0xff shl 16) or
                    (digest[2].toInt() and 0xff shl 8) or
                    (digest[3].toInt() and 0xff)
            return value and Int.MAX_VALUE
        }
    }
}
