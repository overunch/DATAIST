
package com.overunch.dataist

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.Calendar

class MidnightResetReceiver : BroadcastReceiver() {

    companion object {

        const val ACTION_MIDNIGHT =
            "com.overunch.dataist.ACTION_MIDNIGHT"

        fun scheduleNext(context: Context) {

            val nextMidnight = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            val intent = Intent(
                context,
                MidnightResetReceiver::class.java
            ).apply {
                action = ACTION_MIDNIGHT
            }

            val pendingIntent = PendingIntent.getBroadcast(
                context,
                2001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
            )

            val alarmManager = context.getSystemService(
                Context.ALARM_SERVICE
            ) as AlarmManager

            try {

                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    !alarmManager.canScheduleExactAlarms()
                ) {

                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        nextMidnight.timeInMillis,
                        pendingIntent
                    )

                    Log.w(
                        "DATAIST",
                        "Exact alarm access unavailable; using inexact alarm"
                    )

                } else {

                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        nextMidnight.timeInMillis,
                        pendingIntent
                    )
                }

            } catch (e: Exception) {

                Log.e(
                    "DATAIST",
                    "Midnight alarm scheduling failed",
                    e
                )
            }
        }
    }

    override fun onReceive(
        context: Context,
        intent: Intent
    ) {

        when (intent.action) {

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {

                scheduleNext(context)
            }

            ACTION_MIDNIGHT -> {

                // Schedule tomorrow's midnight.
                scheduleNext(context)

                // Reset the home-screen widget.
                val resetIntent = Intent(
                    context,
                    DataistWidgetProvider::class.java
                ).apply {
                    action = DataistWidgetProvider.ACTION_RESET
                }

                context.sendBroadcast(resetIntent)

                // Save completed daily usage.
                val pendingResult = goAsync()

                Thread {
                    try {

                        UsageHistoryStore.saveCompletedDays(context)

                    } catch (e: Exception) {

                        Log.e(
                            "DATAIST",
                            "Midnight history saving failed",
                            e
                        )

                    } finally {

                        pendingResult.finish()
                    }

                }.start()
            }
        }
    }
}
