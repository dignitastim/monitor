package com.classmonitor.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.d("BootReceiver", "Device booted, checking if monitoring should resume")

            val prefs = context.getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
            val isMonitoring = prefs.getBoolean("is_monitoring", false)

            if (isMonitoring) {
                Log.d("BootReceiver", "Resuming monitoring service")
                val serviceIntent = Intent(context, MonitoringService::class.java)
                context.startForegroundService(serviceIntent)
            }
        }
    }
}
