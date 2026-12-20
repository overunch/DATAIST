
package com.overunch.dataist

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.app.usage.NetworkStatsManager
import android.os.SystemClock
import android.text.format.Formatter
import android.widget.RemoteViews
import java.util.Calendar
import kotlin.concurrent.thread

class DataistWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH =
            "com.overunch.dataist.ACTION_REFRESH"

        const val ACTION_RESET =
            "com.overunch.dataist.ACTION_RESET"
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        val manager = AppWidgetManager.getInstance(context)

        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )

        val ids = if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            intArrayOf(widgetId)
        } else {
            manager.getAppWidgetIds(
                ComponentName(context, DataistWidgetProvider::class.java)
            )
        }

        when (intent.action) {

            ACTION_REFRESH -> {
                onUpdate(context, manager, ids)
            }

            ACTION_RESET -> {
                for (id in ids) {
                    val views = createWidgetViews(
                        context,
                        id,
                        "0 B",
                        "0 B"
                    )

                    manager.updateAppWidget(id, views)
                }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(
            context, appWidgetManager, appWidgetId, newOptions
        )

        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return

        val refreshStartedAt = SystemClock.elapsedRealtime()

        // Show loading indicator immediately.
        for (appWidgetId in appWidgetIds) {
            val loadingViews = RemoteViews(
                context.packageName,
                getWidgetLayout(context, appWidgetId)
            )

            applyWidgetTextScaling(context, appWidgetId, loadingViews)

            loadingViews.setViewVisibility(
                R.id.refreshButton,
                android.view.View.GONE
            )

            loadingViews.setViewVisibility(
                R.id.refreshProgress,
                android.view.View.VISIBLE
            )

            appWidgetManager.updateAppWidget(
                appWidgetId,
                loadingViews
            )
        }

        val pendingResult = goAsync()

        thread {
            try {
                val manager = context.getSystemService(
                    Context.NETWORK_STATS_SERVICE
                ) as NetworkStatsManager

                val calendar = Calendar.getInstance()

                calendar.set(
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH),
                    calendar.get(Calendar.DAY_OF_MONTH),
                    0, 0, 0
                )

                calendar.set(Calendar.MILLISECOND, 0)

                val startTime = calendar.timeInMillis
                val endTime = System.currentTimeMillis()

                fun getUsage(networkType: Int): Long {
                    val stats = manager.querySummaryForDevice(
                        networkType,
                        null,
                        startTime,
                        endTime
                    )

                    return stats.rxBytes + stats.txBytes
                }

                val mobileUsage =
                    getUsage(ConnectivityManager.TYPE_MOBILE)

                val wifiUsage =
                    getUsage(ConnectivityManager.TYPE_WIFI)

                // Keep spinner visible for at least 1 second.
                val elapsed =
                    SystemClock.elapsedRealtime() - refreshStartedAt

                val remaining = 1000L - elapsed

                if (remaining > 0) {
                    Thread.sleep(remaining)
                }

                for (appWidgetId in appWidgetIds) {
                    val views = createWidgetViews(
                        context,
                        appWidgetId,
                        Formatter.formatFileSize(context, mobileUsage),
                        Formatter.formatFileSize(context, wifiUsage)
                    )

                    appWidgetManager.updateAppWidget(
                        appWidgetId,
                        views
                    )
                }

            } catch (e: Exception) {
                android.util.Log.e(
                    "DATAIST",
                    "Widget update failed",
                    e
                )

                val elapsed =
                    SystemClock.elapsedRealtime() - refreshStartedAt

                val remaining = 1000L - elapsed

                if (remaining > 0) {
                    try {
                        Thread.sleep(remaining)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }

                for (appWidgetId in appWidgetIds) {
                    val views = createWidgetViews(
                        context,
                        appWidgetId,
                        "Error",
                        "Error"
                    )

                    appWidgetManager.updateAppWidget(
                        appWidgetId,
                        views
                    )
                }

            } finally {
                pendingResult.finish()
            }
        }
    }

    private data class WidgetSize(
        val width: Int,
        val height: Int
    )

    private fun getWidgetSize(
        context: Context,
        appWidgetId: Int
    ): WidgetSize {
        val options = AppWidgetManager.getInstance(context)
            .getAppWidgetOptions(appWidgetId)

        val minWidth = options.getInt(
            AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,
            180
        ).coerceAtLeast(1)

        val minHeight = options.getInt(
            AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
            150
        ).coerceAtLeast(1)

        val maxWidth = options.getInt(
            AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,
            minWidth
        ).coerceAtLeast(minWidth)

        val maxHeight = options.getInt(
            AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
            minHeight
        ).coerceAtLeast(minHeight)

        return if (
            context.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ) {
            WidgetSize(maxWidth, minHeight)
        } else {
            WidgetSize(minWidth, maxHeight)
        }
    }

    private fun getWidgetLayout(
        context: Context,
        appWidgetId: Int
    ): Int {
        val size = getWidgetSize(context, appWidgetId)

        return if (size.width > size.height) {
            R.layout.dataist_widget_wide
        } else {
            R.layout.dataist_widget
        }
    }

    private fun applyWidgetTextScaling(
        context: Context,
        appWidgetId: Int,
        views: RemoteViews
    ) {
        val size = getWidgetSize(context, appWidgetId)

        // Title responds to width with a readable minimum.
        val titleScale = (size.width.toFloat() / 180f)
            .coerceIn(0.95f, 1.15f)

        // Usage values respond to both dimensions.
        val usageScale = kotlin.math.sqrt(
            (size.width.toFloat() * size.height.toFloat()) /
                    (180f * 150f)
        ).coerceIn(0.9f, 1.5f)

        // Labels remain readable on smaller widgets.
        val labelScale = (size.width.toFloat() / 180f)
            .coerceIn(0.95f, 1.15f)

        android.util.Log.d(
            "DATAIST_WIDGET_SIZE",
            "Widget=$appWidgetId " +
                    "width=${size.width}dp " +
                    "height=${size.height}dp " +
                    "titleScale=$titleScale " +
                    "usageScale=$usageScale " +
                    "labelScale=$labelScale"
        )

        views.setTextViewTextSize(
            R.id.widgetTitle,
            android.util.TypedValue.COMPLEX_UNIT_SP,
            22f * titleScale
        )

        views.setTextViewTextSize(
            R.id.mobileLabel,
            android.util.TypedValue.COMPLEX_UNIT_SP,
            12f * labelScale
        )

        views.setTextViewTextSize(
            R.id.wifiLabel,
            android.util.TypedValue.COMPLEX_UNIT_SP,
            12f * labelScale
        )

        views.setTextViewTextSize(
            R.id.mobileUsage,
            android.util.TypedValue.COMPLEX_UNIT_SP,
            20f * usageScale
        )

        views.setTextViewTextSize(
            R.id.wifiUsage,
            android.util.TypedValue.COMPLEX_UNIT_SP,
            20f * usageScale
        )
    }

    private fun createWidgetViews(
        context: Context,
        appWidgetId: Int,
        mobileUsage: String,
        wifiUsage: String
    ): RemoteViews {

        val views = RemoteViews(
            context.packageName,
            getWidgetLayout(context, appWidgetId)
        )

        applyWidgetTextScaling(context, appWidgetId, views)

        views.setTextViewText(
            R.id.mobileUsage,
            mobileUsage
        )

        views.setTextViewText(
            R.id.wifiUsage,
            wifiUsage
        )

        views.setViewVisibility(
            R.id.refreshButton,
            android.view.View.VISIBLE
        )

        views.setViewVisibility(
            R.id.refreshProgress,
            android.view.View.GONE
        )

        val appIntent = Intent(
            context,
            MainActivity::class.java
        )

        val appPendingIntent = PendingIntent.getActivity(
            context,
            appWidgetId,
            appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        views.setOnClickPendingIntent(
            R.id.widgetRoot,
            appPendingIntent
        )

        val refreshIntent = Intent(
            context,
            DataistWidgetProvider::class.java
        ).apply {
            action = ACTION_REFRESH
            putExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                appWidgetId
            )
        }

        val refreshPendingIntent = PendingIntent.getBroadcast(
            context,
            appWidgetId + 1000,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        views.setOnClickPendingIntent(
            R.id.refreshButton,
            refreshPendingIntent
        )

        return views
    }
}
