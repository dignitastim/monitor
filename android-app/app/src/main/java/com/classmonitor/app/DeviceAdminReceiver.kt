package com.classmonitor.app

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

class DeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        Toast.makeText(context, "Zaštita od brisanja aktivirana", Toast.LENGTH_SHORT).show()
    }

    override fun onDisabled(context: Context, intent: Intent) {
        // Check if monitoring was active
        val prefs = context.getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        val wasMonitoring = prefs.getBoolean("is_monitoring", false)

        if (wasMonitoring) {
            // Launch lock screen - they can't continue without PIN
            val lockIntent = Intent(context, LockActivity::class.java)
            lockIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(lockIntent)
        } else {
            Toast.makeText(context, "Zaštita od brisanja isključena", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        // Check if monitoring is active
        val prefs = context.getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        val isMonitoring = prefs.getBoolean("is_monitoring", false)

        return if (isMonitoring) {
            "⚠️ PRAĆENJE JE AKTIVNO!\n\n" +
            "Isključivanje zaštite će prikazati zaključan ekran koji zahteva STOP PIN.\n\n" +
            "Ne možete nastaviti bez PIN-a!"
        } else {
            "Isključivanje zaštite će omogućiti brisanje aplikacije.\n\nPotrebna je dozvola roditelja."
        }
    }
}
