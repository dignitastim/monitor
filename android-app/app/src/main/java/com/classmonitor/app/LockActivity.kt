package com.classmonitor.app

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class LockActivity : Activity() {

    private lateinit var pinInput: EditText
    private lateinit var errorText: TextView
    private lateinit var unlockButton: Button
    private val client = OkHttpClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Make this activity cover everything
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        setContentView(R.layout.activity_lock)

        pinInput = findViewById(R.id.lockPinInput)
        errorText = findViewById(R.id.lockErrorText)
        unlockButton = findViewById(R.id.lockUnlockButton)

        unlockButton.setOnClickListener { verifyPin() }
    }

    private fun verifyPin() {
        val pin = pinInput.text.toString().trim()
        if (pin.isEmpty()) {
            errorText.text = "Unesite PIN"
            return
        }

        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        val serverUrl = prefs.getString("server_url", "") ?: ""

        if (serverUrl.isEmpty()) {
            errorText.text = "Server nije podešen"
            return
        }

        unlockButton.isEnabled = false
        unlockButton.text = "Provera..."

        val request = Request.Builder()
            .url("$serverUrl/api/pin/verify-stop")
            .post(JSONObject().apply { put("pin", pin) }.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    unlockButton.isEnabled = true
                    unlockButton.text = "Otključaj"
                    errorText.text = "Greška konekcije"
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string()
                runOnUiThread {
                    unlockButton.isEnabled = true
                    unlockButton.text = "Otključaj"

                    try {
                        val data = JSONObject(body ?: "{}")
                        if (data.optBoolean("valid", false)) {
                            // PIN correct - stop monitoring and close
                            stopMonitoringAndClose(pin)
                        } else {
                            errorText.text = "Pogrešan PIN"
                            pinInput.text.clear()
                        }
                    } catch (e: Exception) {
                        errorText.text = "Greška"
                    }
                }
            }
        })
    }

    private fun stopMonitoringAndClose(pin: String) {
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        val serverUrl = prefs.getString("server_url", "") ?: ""
        val deviceId = prefs.getString("device_id", "") ?: ""
        val sessionId = prefs.getInt("session_id", -1)

        // End session on server
        if (sessionId != -1 && serverUrl.isNotEmpty()) {
            val json = JSONObject().apply {
                put("device_id", deviceId)
                put("parent_pin", pin)
                put("session_id", sessionId)
            }

            val request = Request.Builder()
                .url("$serverUrl/api/session/end")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    finishAndCleanup()
                }
                override fun onResponse(call: Call, response: Response) {
                    finishAndCleanup()
                }
            })
        } else {
            finishAndCleanup()
        }
    }

    private fun finishAndCleanup() {
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putBoolean("is_monitoring", false)
            remove("session_id")
            remove("session_start_time")
            apply()
        }

        // Stop service
        stopService(Intent(this, MonitoringService::class.java))

        runOnUiThread {
            Toast.makeText(this, "Praćenje zaustavljeno", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    // Block back button
    override fun onBackPressed() {
        // Do nothing - can't go back
    }

    // Block home and recent apps buttons
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_APP_SWITCH -> true
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onPause() {
        super.onPause()
        // If still monitoring, bring back to front
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        if (prefs.getBoolean("is_monitoring", false)) {
            val intent = Intent(this, LockActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
        }
    }
}
