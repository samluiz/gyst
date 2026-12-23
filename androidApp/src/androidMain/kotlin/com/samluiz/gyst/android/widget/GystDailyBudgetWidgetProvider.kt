package com.samluiz.gyst.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.samluiz.gyst.android.MainActivity
import com.samluiz.gyst.android.R

class GystDailyBudgetWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val snapshot = GystWidgetSnapshotStore.load(context)
        appWidgetIds.forEach { appWidgetId ->
            val views = buildRemoteViews(context, snapshot)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    companion object {
        private const val REQUEST_CODE_OPEN_APP = 51_001
        private const val REQUEST_CODE_QUICK_ADD = 51_002

        fun updateAll(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, GystDailyBudgetWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val snapshot = GystWidgetSnapshotStore.load(appContext)
            ids.forEach { appWidgetId ->
                manager.updateAppWidget(appWidgetId, buildRemoteViews(appContext, snapshot))
            }
        }

        private fun buildRemoteViews(
            context: Context,
            snapshot: GystWidgetSnapshot,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_daily_budget)
            val openAppIntent =
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            val openAppPendingIntent =
                PendingIntent.getActivity(
                    context,
                    REQUEST_CODE_OPEN_APP,
                    openAppIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

            val quickAddIntent =
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_OPEN_QUICK_ADD, true)
                }
            val quickAddPendingIntent =
                PendingIntent.getActivity(
                    context,
                    REQUEST_CODE_QUICK_ADD,
                    quickAddIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

            views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_quick_add_button, quickAddPendingIntent)

            if (snapshot.hasData) {
                views.setTextViewText(R.id.widget_cycle_label, snapshot.cycleLabel)
                views.setTextViewText(
                    R.id.widget_daily_value,
                    GystWidgetSnapshotStore.formatBrl(snapshot.dailySafeSpendCents),
                )
                views.setProgressBar(
                    R.id.widget_cycle_progress,
                    100,
                    snapshot.cycleProgressPercent.coerceIn(0, 100),
                    false,
                )
                val nextDueText =
                    if (snapshot.nextDueTitle != null &&
                        snapshot.nextDueAmountCents != null &&
                        snapshot.nextDueDateLabel != null
                    ) {
                        context.getString(
                            R.string.widget_next_due_format,
                            snapshot.nextDueTitle,
                            GystWidgetSnapshotStore.formatBrl(snapshot.nextDueAmountCents),
                            snapshot.nextDueDateLabel,
                        )
                    } else {
                        context.getString(R.string.widget_no_pending_bills)
                    }
                views.setTextViewText(R.id.widget_next_due, nextDueText)
            } else {
                views.setTextViewText(R.id.widget_cycle_label, "")
                views.setTextViewText(
                    R.id.widget_daily_value,
                    context.getString(R.string.widget_empty_value),
                )
                views.setProgressBar(R.id.widget_cycle_progress, 100, 0, false)
                views.setTextViewText(
                    R.id.widget_next_due,
                    context.getString(R.string.widget_open_to_sync),
                )
            }
            return views
        }
    }
}
