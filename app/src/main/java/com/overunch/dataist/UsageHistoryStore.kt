package com.overunch.dataist

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object UsageHistoryStore {

    private const val PREFS_NAME = "dataist_daily_history"

    private val dateFormat =
        SimpleDateFormat("yyyy-MM-dd", Locale.US)

    data class DailyRecord(
        val date: String,
        val mobileUsage: Long,
        val wifiUsage: Long
    )

    private fun getDateKey(time: Long): String {
        return synchronized(dateFormat) {
            dateFormat.format(Date(time))
        }
    }

    private fun getMidnight(calendar: Calendar): Long {
        val copy = calendar.clone() as Calendar

        copy.set(Calendar.HOUR_OF_DAY, 0)
        copy.set(Calendar.MINUTE, 0)
        copy.set(Calendar.SECOND, 0)
        copy.set(Calendar.MILLISECOND, 0)

        return copy.timeInMillis
    }

    private fun queryUsage(
        manager: NetworkStatsManager,
        type: Int,
        start: Long,
        end: Long
    ): Long {

        val stats = manager.querySummaryForDevice(
            type,
            null,
            start,
            end
        )

        return stats.rxBytes + stats.txBytes
    }

    fun saveCompletedDays(context: Context) {

        val prefs = context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )

        val manager = context.getSystemService(
            Context.NETWORK_STATS_SERVICE
        ) as NetworkStatsManager

        val installTime = context.packageManager
            .getPackageInfo(context.packageName, 0)
            .firstInstallTime

        val installCalendar = Calendar.getInstance().apply {
            timeInMillis = installTime
        }

        val today = Calendar.getInstance()
        val todayStart = getMidnight(today)

        val day = installCalendar.clone() as Calendar

        while (getMidnight(day) < todayStart) {

            val date = getDateKey(getMidnight(day))

            val savedKey = "saved_$date"

            if (!prefs.getBoolean(savedKey, false)) {

                val start = maxOf(
                    getMidnight(day),
                    installTime
                )

                val endCalendar =
                    day.clone() as Calendar

                endCalendar.add(Calendar.DAY_OF_MONTH, 1)

                val end = getMidnight(endCalendar)

                val mobile = queryUsage(
                    manager,
                    ConnectivityManager.TYPE_MOBILE,
                    start,
                    end
                )

                val wifi = queryUsage(
                    manager,
                    ConnectivityManager.TYPE_WIFI,
                    start,
                    end
                )

                prefs.edit()
                    .putLong("${date}_mobile", mobile)
                    .putLong("${date}_wifi", wifi)
                    .putBoolean(savedKey, true)
                    .apply()
            }

            day.add(Calendar.DAY_OF_MONTH, 1)
        }
    }

    fun getHistory(context: Context): List<DailyRecord> {

        val prefs = context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )

        val records = mutableListOf<DailyRecord>()

        val installTime = context.packageManager
            .getPackageInfo(context.packageName, 0)
            .firstInstallTime

        val day = Calendar.getInstance().apply {
            timeInMillis = installTime
        }

        val todayStart = getMidnight(Calendar.getInstance())

        while (getMidnight(day) < todayStart) {

            val date = getDateKey(getMidnight(day))

            if (prefs.getBoolean("saved_$date", false)) {

                records.add(
                    DailyRecord(
                        date = date,
                        mobileUsage = prefs.getLong(
                            "${date}_mobile",
                            0L
                        ),
                        wifiUsage = prefs.getLong(
                            "${date}_wifi",
                            0L
                        )
                    )
                )
            }

            day.add(Calendar.DAY_OF_MONTH, 1)
        }

        return records.reversed()
    }
}