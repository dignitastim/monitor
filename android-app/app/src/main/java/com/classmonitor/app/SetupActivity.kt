package com.classmonitor.app

import android.content.Context
import android.os.Bundle
import android.widget.*
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.*

class SetupActivity : AppCompatActivity() {

    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var connectButton: Button
    private lateinit var statusText: TextView
    private lateinit var backButton: ImageButton

    private val client = OkHttpClient()

    companion object {
        const val SERVER_URL = "https://monitor.gledajlekcije.com"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        emailInput = findViewById(R.id.emailInput)
        passwordInput = findViewById(R.id.passwordInput)
        connectButton = findViewById(R.id.connectButton)
        statusText = findViewById(R.id.statusText)
        backButton = findViewById(R.id.backButton)

        connectButton.setOnClickListener { login() }
        backButton.setOnClickListener { finish() }
    }

    private fun login() {
        val email = emailInput.text.toString().trim()
        val password = passwordInput.text.toString()

        if (email.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Unesite email i lozinku", Toast.LENGTH_SHORT).show()
            return
        }

        connectButton.isEnabled = false
        statusText.text = "Prijavljivanje..."

        // Generate unique device ID
        val deviceId = getOrCreateDeviceId()

        val json = JSONObject().apply {
            put("email", email)
            put("password", password)
            put("device_id", deviceId)
            put("device_name", android.os.Build.MODEL)
            put("platform", "android")
        }

        val request = Request.Builder()
            .url("$SERVER_URL/api/student/login")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    connectButton.isEnabled = true
                    statusText.text = "Greška: ${e.message}"
                    Toast.makeText(this@SetupActivity, "Ne mogu da se povežem sa serverom", Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string()
                runOnUiThread {
                    connectButton.isEnabled = true

                    if (response.isSuccessful && body != null) {
                        val result = JSONObject(body)
                        if (result.optBoolean("success", false)) {
                            val studentName = result.optString("student_name", "Student")
                            val studentId = result.optInt("student_id", 0)

                            // Save setup
                            val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
                            prefs.edit().apply {
                                putBoolean("is_setup", true)
                                putString("server_url", SERVER_URL)
                                putString("device_id", deviceId)
                                putString("student_name", studentName)
                                putInt("student_id_saved", studentId)
                                putString("student_email", email)
                                apply()
                            }

                            statusText.text = "Uspešno!"
                            Toast.makeText(this@SetupActivity, "Prijavljeni kao: $studentName", Toast.LENGTH_LONG).show()
                            finish()
                        } else {
                            val error = result.optString("error", "Nepoznata greška")
                            statusText.text = "Greška: $error"
                        }
                    } else {
                        val error = try {
                            JSONObject(body ?: "{}").optString("error", "Pogrešan email ili lozinka")
                        } catch (e: Exception) {
                            "Pogrešan email ili lozinka"
                        }
                        statusText.text = error
                    }
                }
            }
        })
    }

    private fun getOrCreateDeviceId(): String {
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        var deviceId = prefs.getString("device_id", null)

        if (deviceId == null) {
            deviceId = "android_${UUID.randomUUID().toString().substring(0, 8)}"
            prefs.edit().putString("device_id", deviceId).apply()
        }

        return deviceId
    }
}
