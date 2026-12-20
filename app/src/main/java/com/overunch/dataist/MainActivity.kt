package com.overunch.dataist

import android.app.AppOpsManager
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.app.ActivityManager
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.graphics.Color
import android.text.format.Formatter
import android.view.View
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var usageDisplay: TextView
    private lateinit var historyContainer: LinearLayout
    private lateinit var refreshButton: Button
    private lateinit var progressBar: ProgressBar

    private var midnightThread: Thread? = null

    private var monitoringUiShown = false
    private var permissionScreenShown = false

    @Volatile
    private var activityActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setTaskDescription(
            ActivityManager.TaskDescription(
                getString(R.string.app_name),
                R.mipmap.ic_launcher,
                Color.BLACK
            )
        )

        if (hasUsageAccess()) {
            showMonitoringUi()
        } else {
            showPermissionScreen()
        }
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = getSystemService(
            Context.APP_OPS_SERVICE
        ) as AppOpsManager

        val permission = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        )

        return permission == AppOpsManager.MODE_ALLOWED
    }

    private fun showPermissionScreen() {

        monitoringUiShown = false
        permissionScreenShown = true

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.rgb(16, 24, 32))
        }

        val title = TextView(this).apply {
            text = "DATAIST"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val message = TextView(this).apply {
            text = "\nUsage Access required\n\n" +
                    "DATAIST needs Usage Access " +
                    "to monitor your mobile and Wi-Fi data usage.\n\n" +
                    "Grant the permission to continue."
            textSize = 16f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }

        val grantButton = Button(this).apply {
            text = "Grant Usage Access"

            setOnClickListener {

                try {
                    val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    startActivity(intent)

                } catch (e: Exception) {

                    try {
                        startActivity(
                            Intent(Settings.ACTION_SETTINGS)
                        )
                    } catch (ex: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "Unable to open Settings",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        root.addView(
            title,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            message,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            grantButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 32
            }
        )

        setContentView(root)
    }

    private fun showMonitoringUi() {

        monitoringUiShown = true
        permissionScreenShown = false

        setContentView(R.layout.activity_main)

        usageDisplay = findViewById(R.id.usageDisplay)
        historyContainer = findViewById(R.id.historyContainer)
        refreshButton = findViewById(R.id.refreshButton)
        progressBar = findViewById(R.id.progressBar)

        MidnightResetReceiver.scheduleNext(this)

        refreshButton.setOnClickListener {
            refreshUsage()
        }

        loadHistory()
        refreshUsage()
    }

    private fun loadHistory() {
        executor.execute {
            try {
                UsageHistoryStore.saveCompletedDays(this)

                val history = UsageHistoryStore.getHistory(this)

                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        displayHistory(history)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e(
                    "DATAIST",
                    "History loading failed",
                    e
                )
            }
        }
    }

    private fun refreshUsage() {
        refreshButton.isEnabled = false
        progressBar.visibility = View.VISIBLE

        executor.execute {

            val refreshStart =
                android.os.SystemClock.elapsedRealtime()

            var mobileUsage = 0L
            var wifiUsage = 0L
            var errorMessage: String? = null

            try {
                val manager = getSystemService(
                    Context.NETWORK_STATS_SERVICE
                ) as NetworkStatsManager

                val calendar = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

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

                mobileUsage = getUsage(
                    ConnectivityManager.TYPE_MOBILE
                )

                wifiUsage = getUsage(
                    ConnectivityManager.TYPE_WIFI
                )

            } catch (e: Exception) {
                errorMessage =
                    e.message ?: e.javaClass.simpleName
            }

            val elapsed =
                android.os.SystemClock.elapsedRealtime() - refreshStart

            val remaining = 1000L - elapsed

            if (remaining > 0) {
                try {
                    Thread.sleep(remaining)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@execute
                }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    return@runOnUiThread
                }

                if (errorMessage == null) {

                    showUsage(mobileUsage, wifiUsage)

                    Toast.makeText(
                        this,
                        "Updated",
                        Toast.LENGTH_SHORT
                    ).show()

                } else {

                    usageDisplay.text =
                        "Network statistics error:\n$errorMessage"

                    Toast.makeText(
                        this,
                        "Update failed",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                progressBar.visibility = View.GONE
                refreshButton.isEnabled = true
            }
        }
    }

    private fun showUsage(
        mobile: Long,
        wifi: Long
    ) {
        usageDisplay.text = """
            MOBILE DATA

            ${Formatter.formatFileSize(this, mobile)}

            WI-FI DATA

            ${Formatter.formatFileSize(this, wifi)}
        """.trimIndent()
    }

    private fun displayHistory(
        records: List<UsageHistoryStore.DailyRecord>
    ) {
        historyContainer.removeAllViews()

        if (records.isEmpty()) {

            val empty = TextView(this).apply {
                text = "No previous usage records yet."
                setTextColor(0xFF8FA3B8.toInt())
                textSize = 15f
                setPadding(8, 12, 8, 12)
            }

            historyContainer.addView(empty)
            return
        }

        val dateFormat = SimpleDateFormat(
            "dd MMM yyyy",
            Locale.getDefault()
        )

        for (record in records) {

            val date = try {
                val parsed = SimpleDateFormat(
                    "yyyy-MM-dd",
                    Locale.US
                ).parse(record.date)

                if (parsed != null) {
                    dateFormat.format(parsed)
                } else {
                    record.date
                }

            } catch (e: Exception) {
                record.date
            }

            val item = TextView(this).apply {

                text = """
                    $date

                    Mobile: ${
                    Formatter.formatFileSize(
                        this@MainActivity,
                        record.mobileUsage
                    )
                }

                    Wi-Fi: ${
                    Formatter.formatFileSize(
                        this@MainActivity,
                        record.wifiUsage
                    )
                }
                """.trimIndent()

                setTextColor(0xFFFFFFFF.toInt())
                textSize = 16f
                setPadding(12, 16, 12, 16)
                setBackgroundColor(0xFF1B2A36.toInt())
            }

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            params.bottomMargin = 12

            historyContainer.addView(item, params)
        }
    }

    private fun resetCurrentUsage() {

        usageDisplay.text = """
            MOBILE DATA

            0 B

            WI-FI DATA

            0 B
        """.trimIndent()

        val resetIntent = Intent(
            this,
            DataistWidgetProvider::class.java
        ).apply {
            action = DataistWidgetProvider.ACTION_RESET
        }

        sendBroadcast(resetIntent)

        loadHistory()
    }

    private fun scheduleMidnightReset() {

        midnightThread?.interrupt()

        midnightThread = Thread {

            while (activityActive) {

                val nextMidnight = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                val delay =
                    nextMidnight.timeInMillis -
                            System.currentTimeMillis()

                try {
                    Thread.sleep(delay.coerceAtLeast(1L))
                } catch (e: InterruptedException) {
                    return@Thread
                }

                if (!activityActive) return@Thread

                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        resetCurrentUsage()
                    }
                }
            }

        }.apply {
            name = "DATAIST-MidnightReset"
            start()
        }
    }

    override fun onStart() {
        super.onStart()

        stopService(
            Intent(this, DataistMonitorService::class.java)
        )
    }

    override fun onResume() {
        super.onResume()

        if (hasUsageAccess()) {

            if (!monitoringUiShown) {
                showMonitoringUi()
            }

            activityActive = true
            scheduleMidnightReset()

        } else {

            activityActive = false
            midnightThread?.interrupt()

            if (!permissionScreenShown) {
                showPermissionScreen()
            }
        }
    }

    override fun onPause() {
        activityActive = false
        midnightThread?.interrupt()

        super.onPause()
    }

    override fun onStop() {
        super.onStop()

        if (
            !isChangingConfigurations &&
            monitoringUiShown &&
            hasUsageAccess()
        ) {

            val serviceIntent = Intent(
                this,
                DataistMonitorService::class.java
            ).apply {
                action = DataistMonitorService.ACTION_START
            }

            if (android.os.Build.VERSION.SDK_INT >= 26) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        }
    }

    override fun onDestroy() {
        activityActive = false
        midnightThread?.interrupt()
        executor.shutdownNow()

        super.onDestroy()
    }
}
