package com.classmonitor.app

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var devicePolicyManager: DevicePolicyManager
    private lateinit var adminComponent: ComponentName
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    // UI Elements
    private lateinit var setupSection: LinearLayout
    private lateinit var mainSection: LinearLayout
    private lateinit var statusSection: LinearLayout

    private lateinit var pinInput: EditText
    private lateinit var studentNameText: TextView
    private lateinit var statusText: TextView
    private lateinit var timerText: TextView
    private lateinit var statusIndicator: View
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var settingsButton: ImageButton

    private val client = OkHttpClient()

    // Periodic UI update to detect when service stops
    private val uiUpdateRunnable = object : Runnable {
        override fun run() {
            updateUI()
            handler.postDelayed(this, 5000) // Check every 5 seconds
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        devicePolicyManager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        adminComponent = ComponentName(this, DeviceAdminReceiver::class.java)

        initViews()
        checkSetup()
    }

    private fun initViews() {
        setupSection = findViewById(R.id.setupSection)
        mainSection = findViewById(R.id.mainSection)
        statusSection = findViewById(R.id.statusSection)

        pinInput = findViewById(R.id.pinInput)
        studentNameText = findViewById(R.id.studentNameText)
        statusText = findViewById(R.id.statusText)
        timerText = findViewById(R.id.timerText)
        statusIndicator = findViewById(R.id.statusIndicator)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        settingsButton = findViewById(R.id.settingsButton)

        startButton.setOnClickListener { startMonitoring() }
        stopButton.setOnClickListener { stopMonitoring() }

        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        findViewById<Button>(R.id.setupButton).setOnClickListener {
            startActivity(Intent(this, SetupActivity::class.java))
        }

        findViewById<Button>(R.id.permissionsButton).setOnClickListener {
            requestPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        checkSetup()
        updateUI()
        // Start periodic UI updates
        handler.postDelayed(uiUpdateRunnable, 5000)
    }

    override fun onPause() {
        super.onPause()
        // Stop periodic UI updates
        handler.removeCallbacks(uiUpdateRunnable)
    }

    private fun checkSetup() {
        val isSetup = prefs.getBoolean("is_setup", false)
        val studentName = prefs.getString("student_name", "")

        if (!isSetup || studentName.isNullOrEmpty()) {
            setupSection.visibility = View.VISIBLE
            mainSection.visibility = View.GONE
        } else {
            setupSection.visibility = View.GONE
            mainSection.visibility = View.VISIBLE
            studentNameText.text = studentName
        }
    }

    private fun updateUI() {
        val isMonitoring = prefs.getBoolean("is_monitoring", false)

        if (isMonitoring) {
            statusSection.visibility = View.VISIBLE
            statusText.text = "AKTIVNO"
            statusText.setTextColor(0xFF22c55e.toInt()) // Green
            statusIndicator.setBackgroundResource(R.drawable.status_dot_active)
            startButton.visibility = View.GONE
            stopButton.visibility = View.VISIBLE
            pinInput.visibility = View.VISIBLE

            // Show remaining time
            val sessionStart = prefs.getLong("session_start_time", System.currentTimeMillis())
            val autoStopMinutes = prefs.getInt("auto_stop_minutes", 120)
            val elapsed = (System.currentTimeMillis() - sessionStart) / 60000
            val remaining = autoStopMinutes - elapsed
            timerText.text = "Preostalo: $remaining min"
        } else {
            statusSection.visibility = View.VISIBLE
            statusText.text = "NIJE AKTIVNO"
            statusText.setTextColor(0xFF666666.toInt()) // Gray
            statusIndicator.setBackgroundResource(R.drawable.status_dot_inactive)
            startButton.visibility = View.VISIBLE
            stopButton.visibility = View.GONE
            pinInput.visibility = View.VISIBLE
            timerText.text = ""
        }
    }

    private fun requestPermissions() {
        // Check Usage Stats permission
        if (!hasUsageStatsPermission()) {
            AlertDialog.Builder(this)
                .setTitle("Potrebna dozvola")
                .setMessage("Ova aplikacija zahteva pristup korišćenju aplikacija. Molimo omogućite na sledećem ekranu.")
                .setPositiveButton("Omogući") { _, _ ->
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
                .setNegativeButton("Otkaži", null)
                .show()
            return
        }

        // Request Device Admin
        if (!devicePolicyManager.isAdminActive(adminComponent)) {
            AlertDialog.Builder(this)
                .setTitle("Zaštita od brisanja")
                .setMessage("Omogućite administratora uređaja da biste sprečili brisanje aplikacije.")
                .setPositiveButton("Omogući") { _, _ ->
                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "Ovo sprečava učenika da obriše aplikaciju za praćenje tokom časa.")
                    }
                    startActivity(intent)
                }
                .setNegativeButton("Preskoči", null)
                .show()
            return
        }

        Toast.makeText(this, "Sve dozvole su odobrene!", Toast.LENGTH_SHORT).show()
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val mode = appOps.checkOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        )
        return mode == android.app.AppOpsManager.MODE_ALLOWED
    }

    private fun startMonitoring() {
        val pin = pinInput.text.toString()
        if (pin.isEmpty()) {
            Toast.makeText(this, "Unesite roditeljski PIN", Toast.LENGTH_SHORT).show()
            return
        }

        if (!hasUsageStatsPermission()) {
            Toast.makeText(this, "Molimo odobrite pristup korišćenju aplikacija", Toast.LENGTH_LONG).show()
            requestPermissions()
            return
        }

        // REQUIRE Device Admin to prevent uninstall during monitoring
        if (!devicePolicyManager.isAdminActive(adminComponent)) {
            AlertDialog.Builder(this)
                .setTitle("Zaštita potrebna")
                .setMessage("Morate omogućiti zaštitu od brisanja da biste pokrenuli praćenje. Ovo sprečava deinstalaciju aplikacije tokom časa.")
                .setPositiveButton("Omogući") { _, _ ->
                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "OBAVEZNO: Ovo sprečava učenika da obriše aplikaciju tokom časa.")
                    }
                    startActivity(intent)
                }
                .setNegativeButton("Otkaži", null)
                .setCancelable(false)
                .show()
            return
        }

        val deviceId = prefs.getString("device_id", "") ?: ""
        val serverUrl = prefs.getString("server_url", "") ?: ""

        if (deviceId.isEmpty() || serverUrl.isEmpty()) {
            Toast.makeText(this, "Molimo prvo završite podešavanje", Toast.LENGTH_SHORT).show()
            return
        }

        // Start session on server
        startButton.isEnabled = false
        startButton.text = "Pokretanje..."

        val json = JSONObject().apply {
            put("device_id", deviceId)
            put("parent_pin", pin)
        }

        val request = Request.Builder()
            .url("$serverUrl/api/session/start")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    startButton.isEnabled = true
                    startButton.text = "Pokreni praćenje"
                    Toast.makeText(this@MainActivity, "Greška: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string()
                runOnUiThread {
                    startButton.isEnabled = true
                    startButton.text = "Pokreni praćenje"

                    if (response.isSuccessful && body != null) {
                        val result = JSONObject(body)
                        if (result.optBoolean("success", false)) {
                            val sessionId = result.getInt("session_id")
                            val studentId = result.getInt("student_id")
                            val autoStopMinutes = result.optInt("auto_stop_minutes", 120)

                            prefs.edit().apply {
                                putBoolean("is_monitoring", true)
                                putInt("session_id", sessionId)
                                putInt("student_id", studentId)
                                putLong("session_start_time", System.currentTimeMillis())
                                putInt("auto_stop_minutes", autoStopMinutes)
                                apply()
                            }

                            // Start monitoring service
                            val serviceIntent = Intent(this@MainActivity, MonitoringService::class.java)
                            startForegroundService(serviceIntent)

                            pinInput.text.clear()
                            updateUI()
                            Toast.makeText(this@MainActivity, "Praćenje pokrenuto! Automatski se zaustavlja za $autoStopMinutes min.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@MainActivity, "Pogrešan PIN", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val error = try {
                            JSONObject(body ?: "{}").optString("error", "Nepoznata greška")
                        } catch (e: Exception) {
                            "Greška servera"
                        }
                        Toast.makeText(this@MainActivity, error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun stopMonitoring() {
        val pin = pinInput.text.toString()
        if (pin.isEmpty()) {
            Toast.makeText(this, "Unesite roditeljski PIN za zaustavljanje", Toast.LENGTH_SHORT).show()
            return
        }

        val deviceId = prefs.getString("device_id", "") ?: ""
        val serverUrl = prefs.getString("server_url", "") ?: ""
        val sessionId = prefs.getInt("session_id", -1)

        if (sessionId == -1) {
            // No active session, just stop locally
            stopMonitoringLocally()
            return
        }

        stopButton.isEnabled = false
        stopButton.text = "Zaustavljanje..."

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
                runOnUiThread {
                    stopButton.isEnabled = true
                    stopButton.text = "Zaustavi praćenje"
                    // Still stop locally even if server fails
                    stopMonitoringLocally()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                runOnUiThread {
                    stopButton.isEnabled = true
                    stopButton.text = "Zaustavi praćenje"

                    if (response.isSuccessful) {
                        stopMonitoringLocally()
                        // Disable Device Admin so app can be uninstalled
                        disableDeviceAdmin()
                        Toast.makeText(this@MainActivity, "Praćenje zaustavljeno! Aplikacija se sada može obrisati.", Toast.LENGTH_LONG).show()
                    } else {
                        val body = response.body?.string()
                        val error = try {
                            JSONObject(body ?: "{}").optString("error", "Nepoznata greška")
                        } catch (e: Exception) {
                            "Greška servera"
                        }
                        Toast.makeText(this@MainActivity, error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun stopMonitoringLocally() {
        prefs.edit().apply {
            putBoolean("is_monitoring", false)
            remove("session_id")
            remove("session_start_time")
            apply()
        }

        // Stop service
        stopService(Intent(this, MonitoringService::class.java))

        pinInput.text.clear()
        updateUI()
    }

    private fun disableDeviceAdmin() {
        if (devicePolicyManager.isAdminActive(adminComponent)) {
            devicePolicyManager.removeActiveAdmin(adminComponent)
        }
    }
}
