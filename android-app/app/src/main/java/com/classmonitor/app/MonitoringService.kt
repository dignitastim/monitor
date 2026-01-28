package com.classmonitor.app

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

class MonitoringService : Service() {

    private val TAG = "MonitoringService"
    private val NOTIFICATION_ID = 1001
    private val CHANNEL_ID = "class_monitor_channel"

    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var handler: Handler
    private lateinit var prefs: android.content.SharedPreferences

    private val client = OkHttpClient()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    // Track current foreground app
    private var currentApp: String? = null
    private var currentAppStartTime: Long = 0
    private var lastCheckTime: Long = 0
    private var lastHeartbeatTime: Long = 0

    // Pending logs to send
    private val pendingLogs = mutableListOf<AppLog>()

    private val monitoringRunnable = object : Runnable {
        override fun run() {
            checkAppUsage()
            handler.postDelayed(this, 5000) // Check every 5 seconds
        }
    }

    private val uploadRunnable = object : Runnable {
        override fun run() {
            uploadPendingLogs()
            handler.postDelayed(this, 10000) // Upload every 10 seconds
        }
    }

    // Check session status on server (for force-end by tutor)
    private val sessionCheckRunnable = object : Runnable {
        override fun run() {
            checkSessionStatus()
            handler.postDelayed(this, 30000) // Check every 30 seconds
        }
    }

    // Heartbeat runnable - logs current app every 15 seconds even if no switch
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            logCurrentAppHeartbeat()
            handler.postDelayed(this, 15000) // Every 15 seconds
        }
    }

    // Auto-stop runnable
    private val autoStopRunnable = Runnable {
        Log.d(TAG, "Auto-stop timer triggered")
        autoEndSession()
    }

    data class AppLog(
        val appPackage: String,
        val appName: String,
        val openedAt: String,
        val closedAt: String,
        val durationSeconds: Int
    )

    override fun onCreate() {
        super.onCreate()
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        handler = Handler(Looper.getMainLooper())
        prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "Monitoring service started")

        startForeground(NOTIFICATION_ID, createNotification())

        lastCheckTime = System.currentTimeMillis()

        // Start monitoring
        handler.post(monitoringRunnable)
        handler.post(uploadRunnable)
        handler.postDelayed(heartbeatRunnable, 15000) // Start heartbeat after 15 sec
        handler.postDelayed(sessionCheckRunnable, 30000) // Check session status after 30 sec

        // Schedule auto-stop
        val autoStopMinutes = prefs.getInt("auto_stop_minutes", 120)
        val sessionStartTime = prefs.getLong("session_start_time", System.currentTimeMillis())
        val elapsedTime = System.currentTimeMillis() - sessionStartTime
        val remainingTime = (autoStopMinutes * 60 * 1000L) - elapsedTime

        if (remainingTime > 0) {
            Log.d(TAG, "Auto-stop scheduled in ${remainingTime / 60000} minutes")
            handler.postDelayed(autoStopRunnable, remainingTime)
        } else {
            // Time already expired, stop immediately
            Log.d(TAG, "Auto-stop time already passed, stopping now")
            handler.post(autoStopRunnable)
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Monitoring service stopped")

        handler.removeCallbacks(monitoringRunnable)
        handler.removeCallbacks(uploadRunnable)
        handler.removeCallbacks(heartbeatRunnable)
        handler.removeCallbacks(autoStopRunnable)
        handler.removeCallbacks(sessionCheckRunnable)

        // Log the last app if any (only time since last heartbeat)
        if (currentApp != null && currentAppStartTime > 0) {
            val logStart = if (lastHeartbeatTime > currentAppStartTime) lastHeartbeatTime else currentAppStartTime
            logAppUsage(currentApp!!, logStart, System.currentTimeMillis())
        }

        // Upload remaining logs
        uploadPendingLogs()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Class Monitor",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Monitoring app usage during class"
            setShowBadge(false)
        }

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Class Monitoring Active")
            .setContentText("Tracking app usage during class")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun checkAppUsage() {
        val endTime = System.currentTimeMillis()
        val startTime = lastCheckTime

        try {
            val usageEvents = usageStatsManager.queryEvents(startTime, endTime)
            val event = UsageEvents.Event()

            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)

                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        // New app came to foreground
                        val newApp = event.packageName

                        // Log previous app if exists (only the time since last heartbeat)
                        if (currentApp != null && currentApp != newApp && currentAppStartTime > 0) {
                            val logStart = if (lastHeartbeatTime > currentAppStartTime) lastHeartbeatTime else currentAppStartTime
                            logAppUsage(currentApp!!, logStart, event.timeStamp)
                        }

                        // Track new app and reset heartbeat
                        currentApp = newApp
                        currentAppStartTime = event.timeStamp
                        lastHeartbeatTime = 0  // Reset heartbeat for new app
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED -> {
                        // App went to background
                        if (event.packageName == currentApp && currentAppStartTime > 0) {
                            val logStart = if (lastHeartbeatTime > currentAppStartTime) lastHeartbeatTime else currentAppStartTime
                            logAppUsage(currentApp!!, logStart, event.timeStamp)
                            currentApp = null
                            currentAppStartTime = 0
                            lastHeartbeatTime = 0
                        }
                    }
                }
            }

            lastCheckTime = endTime

        } catch (e: Exception) {
            Log.e(TAG, "Error checking usage: ${e.message}")
        }
    }

    // Heartbeat: log the current app periodically even if user hasn't switched
    // This logs INCREMENTAL time since last heartbeat, not cumulative time
    private fun logCurrentAppHeartbeat() {
        if (currentApp != null && currentAppStartTime > 0) {
            val now = System.currentTimeMillis()

            // Use last heartbeat time if available, otherwise use app start time
            val periodStart = if (lastHeartbeatTime > currentAppStartTime) lastHeartbeatTime else currentAppStartTime
            val duration = ((now - periodStart) / 1000).toInt()

            // Only log if they've been in the app for at least 10 seconds since last heartbeat
            if (duration >= 10) {
                // Skip our own app and system apps
                if (currentApp == this.packageName) return
                if (currentApp!!.contains("launcher") || currentApp!!.contains("systemui")) return

                val appName = getAppName(currentApp!!)

                val log = AppLog(
                    appPackage = currentApp!!,
                    appName = appName,
                    openedAt = dateFormat.format(Date(periodStart)),
                    closedAt = dateFormat.format(Date(now)),
                    durationSeconds = duration
                )

                synchronized(pendingLogs) {
                    pendingLogs.add(log)
                }

                // Update heartbeat time so next heartbeat starts from here
                lastHeartbeatTime = now

                Log.d(TAG, "Heartbeat: $appName for ${duration}s (incremental)")
            }
        }
    }

    private fun logAppUsage(packageName: String, startTime: Long, endTime: Long) {
        // Skip our own app
        if (packageName == this.packageName) return

        // Skip system UI and launchers
        if (packageName.contains("launcher") ||
            packageName.contains("systemui") ||
            packageName == "com.android.settings") return

        val duration = ((endTime - startTime) / 1000).toInt()

        // Skip very short usages (less than 2 seconds)
        if (duration < 2) return

        val appName = getAppName(packageName)

        val log = AppLog(
            appPackage = packageName,
            appName = appName,
            openedAt = dateFormat.format(Date(startTime)),
            closedAt = dateFormat.format(Date(endTime)),
            durationSeconds = duration
        )

        synchronized(pendingLogs) {
            pendingLogs.add(log)
        }

        Log.d(TAG, "Logged: $appName for ${duration}s")
    }

    private fun getAppName(packageName: String): String {
        // Map known package names to friendly names
        val knownApps = mapOf(
            // Video calling apps
            "com.google.android.apps.tachyon" to "Google Meet",
            "com.google.android.apps.meetings" to "Google Meet",
            "com.google.android.apps.meet" to "Google Meet",
            "com.samsung.android.vtcall" to "Google Meet",
            "us.zoom.videomeetings" to "Zoom",
            "com.microsoft.teams" to "Microsoft Teams",
            "com.discord" to "Discord",
            "com.skype.raider" to "Skype",
            "com.viber.voip" to "Viber",

            // AI apps
            "com.openai.chatgpt" to "ChatGPT",
            "com.google.android.apps.bard" to "Google Gemini",
            "com.anthropic.claude" to "Claude AI",
            "com.microsoft.copilot" to "Microsoft Copilot",
            "com.quora.poe" to "Poe AI",

            // Browsers
            "com.android.chrome" to "Chrome",
            "com.chrome.beta" to "Chrome Beta",
            "com.chrome.dev" to "Chrome Dev",
            "com.sec.android.app.sbrowser" to "Samsung Internet",
            "org.mozilla.firefox" to "Firefox",
            "org.mozilla.firefox_beta" to "Firefox Beta",
            "org.mozilla.fenix" to "Firefox",
            "org.mozilla.focus" to "Firefox Focus",
            "com.opera.browser" to "Opera",
            "com.opera.mini.native" to "Opera Mini",
            "com.brave.browser" to "Brave",
            "com.microsoft.emmx" to "Edge",
            "com.vivaldi.browser" to "Vivaldi",
            "com.duckduckgo.mobile.android" to "DuckDuckGo",
            "com.kiwibrowser.browser" to "Kiwi Browser",

            // Social media
            "com.google.android.youtube" to "YouTube",
            "com.instagram.android" to "Instagram",
            "com.facebook.katana" to "Facebook",
            "com.whatsapp" to "WhatsApp",
            "com.snapchat.android" to "Snapchat",
            "com.zhiliaoapp.musically" to "TikTok",
            "com.twitter.android" to "Twitter/X",
            "com.spotify.music" to "Spotify",
            "com.netflix.mediaclient" to "Netflix",
            "org.telegram.messenger" to "Telegram",

            // Google apps
            "com.google.android.gm" to "Google Meet / Gmail",
            "com.google.android.apps.docs" to "Google Docs",
            "com.google.android.apps.docs.editors.sheets" to "Google Sheets",
            "com.google.android.apps.docs.editors.slides" to "Google Slides",
            "com.google.android.calendar" to "Google Calendar",
            "com.google.android.apps.photos" to "Google Photos",
            "com.google.android.googlequicksearchbox" to "Google",

            // Games
            "com.supercell.clashofclans" to "Clash of Clans",
            "com.supercell.clashroyale" to "Clash Royale",
            "com.kiloo.subwaysurf" to "Subway Surfers",
            "com.king.candycrushsaga" to "Candy Crush"
        )

        // Check if it's a known app
        knownApps[packageName]?.let { return it }

        // Check for partial matches (for variations)
        val lowerPackage = packageName.lowercase()
        when {
            lowerPackage.contains("meet") || lowerPackage.contains("tachyon") -> return "Google Meet"
            lowerPackage.contains("zoom") -> return "Zoom"
            lowerPackage.contains("teams") -> return "Microsoft Teams"
            lowerPackage.contains("chatgpt") -> return "ChatGPT"
            lowerPackage.contains("gemini") || lowerPackage.contains("bard") -> return "Google Gemini"
            lowerPackage.contains("copilot") -> return "Microsoft Copilot"
            // Browser partial matches
            lowerPackage.contains("mozilla") || lowerPackage.contains("firefox") || lowerPackage.contains("fenix") -> return "Firefox"
            lowerPackage.contains("opera") -> return "Opera"
            lowerPackage.contains("brave") -> return "Brave"
            lowerPackage.contains("vivaldi") -> return "Vivaldi"
            lowerPackage.contains("duckduckgo") -> return "DuckDuckGo"
            lowerPackage.contains("samsung") && lowerPackage.contains("browser") -> return "Samsung Internet"
        }

        // Try to get label from package manager
        return try {
            val pm = packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            // Log the unknown package for debugging
            Log.d(TAG, "Unknown package: $packageName")
            packageName.split(".").last().capitalize()
        }
    }

    private fun uploadPendingLogs() {
        val logsToUpload: List<AppLog>
        synchronized(pendingLogs) {
            if (pendingLogs.isEmpty()) return
            logsToUpload = pendingLogs.toList()
            pendingLogs.clear()
        }

        val sessionId = prefs.getInt("session_id", -1)
        val serverUrl = prefs.getString("server_url", "") ?: ""

        if (sessionId == -1 || serverUrl.isEmpty()) {
            Log.e(TAG, "No active session or server URL")
            return
        }

        val logsArray = JSONArray()
        logsToUpload.forEach { log ->
            logsArray.put(JSONObject().apply {
                put("app_package", log.appPackage)
                put("app_name", log.appName)
                put("opened_at", log.openedAt)
                put("closed_at", log.closedAt)
                put("duration_seconds", log.durationSeconds)
            })
        }

        val json = JSONObject().apply {
            put("session_id", sessionId)
            put("logs", logsArray)
        }

        val request = Request.Builder()
            .url("$serverUrl/api/log/batch")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Failed to upload logs: ${e.message}")
                // Put logs back for retry
                synchronized(pendingLogs) {
                    pendingLogs.addAll(0, logsToUpload)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (response.isSuccessful) {
                    Log.d(TAG, "Uploaded ${logsToUpload.size} logs")
                } else {
                    Log.e(TAG, "Upload failed: ${response.code}")
                    // If session ended, stop monitoring
                    if (response.code == 400) {
                        prefs.edit().putBoolean("is_monitoring", false).apply()
                        stopSelf()
                    }
                }
            }
        })
    }

    private fun String.capitalize(): String {
        return this.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun checkSessionStatus() {
        val sessionId = prefs.getInt("session_id", -1)
        val serverUrl = prefs.getString("server_url", "") ?: ""

        if (sessionId == -1 || serverUrl.isEmpty()) return

        val request = Request.Builder()
            .url("$serverUrl/api/session/status/$sessionId")
            .get()
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Failed to check session status: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                if (response.isSuccessful) {
                    try {
                        val json = JSONObject(response.body?.string() ?: "{}")
                        val isActive = json.optBoolean("is_active", true)

                        if (!isActive) {
                            Log.d(TAG, "Session ended by server/tutor, stopping monitoring")
                            handler.post { stopMonitoringLocally() }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing session status: ${e.message}")
                    }
                }
            }
        })
    }

    private fun autoEndSession() {
        Log.d(TAG, "Auto-ending session")

        // Upload any remaining logs first
        uploadPendingLogs()

        val sessionId = prefs.getInt("session_id", -1)
        val deviceId = prefs.getString("device_id", "") ?: ""
        val serverUrl = prefs.getString("server_url", "") ?: ""

        if (sessionId == -1 || serverUrl.isEmpty()) {
            stopMonitoringLocally()
            return
        }

        val json = JSONObject().apply {
            put("session_id", sessionId)
            put("device_id", deviceId)
        }

        val request = Request.Builder()
            .url("$serverUrl/api/session/auto-end")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Failed to auto-end session: ${e.message}")
                stopMonitoringLocally()
            }

            override fun onResponse(call: Call, response: Response) {
                Log.d(TAG, "Session auto-ended on server")
                stopMonitoringLocally()
            }
        })
    }

    private fun stopMonitoringLocally() {
        prefs.edit().apply {
            putBoolean("is_monitoring", false)
            remove("session_id")
            remove("session_start_time")
            remove("auto_stop_minutes")
            apply()
        }
        stopSelf()
    }
}
