package com.samluiz.gyst.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.samluiz.gyst.domain.service.AdvisorBackgroundKeepAlive
import java.util.concurrent.atomic.AtomicInteger

private const val ADVISOR_CHANNEL_ID = "gyst_advisor_streaming"
private const val ADVISOR_NOTIFICATION_ID = 42071

/**
 * Lightweight Android short Foreground Service that keeps the process and network socket alive
 * while an AI Advisor response is streaming, even if the user switches apps or locks the screen.
 */
class AdvisorKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        ensureNotificationChannel()
        val openAppIntent =
            Intent(this, MainActivity::class.java).apply {
                this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val isPortuguese = resources.configuration.locales[0]?.language.equals("pt", ignoreCase = true)
        val title = if (isPortuguese) "Consultor Gyst" else "Gyst Advisor"
        val body = if (isPortuguese) "Gerando resposta em segundo plano…" else "Generating reply in background…"

        val notification =
            NotificationCompat.Builder(this, ADVISOR_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_transaction)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setProgress(0, 0, true)
                .setContentIntent(pendingIntent)
                .build()

        val serviceType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else {
                0
            }
        runCatching {
            ServiceCompat.startForeground(this, ADVISOR_NOTIFICATION_ID, notification, serviceType)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        stopSelf(startId)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(ADVISOR_CHANNEL_ID) != null) return
        val isPortuguese = resources.configuration.locales[0]?.language.equals("pt", ignoreCase = true)
        val name = if (isPortuguese) "Consultor IA" else "AI Advisor"
        val channel =
            NotificationChannel(ADVISOR_CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
        manager.createNotificationChannel(channel)
    }
}

class AndroidAdvisorBackgroundKeepAlive(
    private val appContext: Context,
) : AdvisorBackgroundKeepAlive {
    private val activeCount = AtomicInteger(0)

    override fun acquire() {
        if (activeCount.incrementAndGet() == 1) {
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, AdvisorKeepAliveService::class.java),
                )
            }
        }
    }

    override fun release() {
        val remaining = activeCount.updateAndGet { current -> if (current > 0) current - 1 else 0 }
        if (remaining == 0) {
            runCatching {
                appContext.stopService(Intent(appContext, AdvisorKeepAliveService::class.java))
            }
        }
    }
}
