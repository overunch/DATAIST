
package com.overunch.dataist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.NetworkStatsManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class DataistMonitorService : Service() {

    companion object {
        const val ACTION_START = "com.overunch.dataist.START_MONITOR"
        const val ACTION_STOP = "com.overunch.dataist.STOP_MONITOR"

        private const val CHANNEL_ID = "dataist_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val UPDATE_INTERVAL = 20_000L
    }

    @Volatile
    private var monitoring = false

    @Volatile
    private var monitorThread: Thread? = null

    @Volatile
    private var lastHistoryCheckDate: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_STOP -> {
                monitoring = false
                monitorThread?.interrupt()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification("Reading usage...")
                )

                if (!monitoring) {
                    monitoring = true
                    startMonitoring()
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startMonitoring() {

        monitorThread = thread(name = "DATAIST-Monitor") {

            while (monitoring) {
                try {
                    val manager = getSystemService(
                        Context.NETWORK_STATS_SERVICE
                    ) as NetworkStatsManager

                    val calendar = Calendar.getInstance()

                    val todayKey = SimpleDateFormat(
                        "yyyy-MM-dd",
                        Locale.US
                    ).format(calendar.time)

                    if (lastHistoryCheckDate != todayKey) {
                        try {
                            UsageHistoryStore.saveCompletedDays(
                                this@DataistMonitorService
                            )

                            lastHistoryCheckDate = todayKey

                        } catch (e: Exception) {
                            Log.e(
                                "DATAIST",
                                "Daily history saving failed",
                                e
                            )
                        }
                    }

                    calendar.set(
                        calendar.get(Calendar.YEAR),
                        calendar.get(Calendar.MONTH),
                        calendar.get(Calendar.DAY_OF_MONTH),
                        0, 0, 0
                    )

                    calendar.set(Calendar.MILLISECOND, 0)

                    val startTime = calendar.timeInMillis
                    val endTime = System.currentTimeMillis()

                    fun getUsage(type: Int): Long {
                        val stats = manager.querySummaryForDevice(
                            type,
                            null,
                            startTime,
                            endTime
                        )

                        return stats.rxBytes + stats.txBytes
                    }

                    val mobile = getUsage(
                        ConnectivityManager.TYPE_MOBILE
                    )

                    val wifi = getUsage(
                        ConnectivityManager.TYPE_WIFI
                    )

                    val mobileText = Formatter.formatFileSize(
                        this@DataistMonitorService,
                        mobile
                    )

                    val wifiText = Formatter.formatFileSize(
                        this@DataistMonitorService,
                        wifi
                    )

                    updateNotification(mobileText, wifiText)
                    updateWidgets(mobileText, wifiText)

                } catch (e: InterruptedException) {
                    break

                } catch (e: Exception) {
                    Log.e(
                        "DATAIST",
                        "Monitoring update failed",
                        e
                    )

                    updateNotification(
                        "Unavailable",
                        "Unavailable"
                    )
                }

                try {
                    Thread.sleep(UPDATE_INTERVAL)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun updateNotification(
        mobile: String,
        wifi: String
    ) {
        val content = "Mobile: $mobile\nWi-Fi: $wifi"

        val notification = buildNotification(content)

        getSystemService(
            NotificationManager::class.java
        ).notify(
            NOTIFICATION_ID,
            notification
        )
    }

    private fun buildNotification(
        content: String
    ): Notification {

        return NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("DATAIST — Data usage")
            .setContentText(content)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(content)
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateWidgets(
        mobile: String,
        wifi: String
    ) {
        val manager = AppWidgetManager.getInstance(this)

        val ids = manager.getAppWidgetIds(
            ComponentName(
                this,
                DataistWidgetProvider::class.java
            )
        )

        for (id in ids) {

            val views = RemoteViews(
                packageName,
                R.layout.dataist_widget
            )

            views.setTextViewText(
                R.id.mobileUsage,
                mobile
            )

            views.setTextViewText(
                R.id.wifiUsage,
                wifi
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
                this,
                MainActivity::class.java
            )

            val appPendingIntent =
                android.app.PendingIntent.getActivity(
                    this,
                    id,
                    appIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                            android.app.PendingIntent.FLAG_IMMUTABLE
                )

            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                appPendingIntent
            )

            val refreshIntent = Intent(
                this,
                DataistWidgetProvider::class.java
            ).apply {
                action = DataistWidgetProvider.ACTION_REFRESH
                putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    id
                )
            }

            val refreshPendingIntent =
                android.app.PendingIntent.getBroadcast(
                    this,
                    id + 1000,
                    refreshIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                            android.app.PendingIntent.FLAG_IMMUTABLE
                )

            views.setOnClickPendingIntent(
                R.id.refreshButton,
                refreshPendingIntent
            )

            manager.updateAppWidget(id, views)
        }
    }

    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "DATAIST monitoring",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(
                NotificationManager::class.java
            ).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        monitoring = false
        monitorThread?.interrupt()
        monitorThread = null
        super.onDestroy()
    }
}
