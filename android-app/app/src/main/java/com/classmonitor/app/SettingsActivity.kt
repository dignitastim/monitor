package com.classmonitor.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {

    private lateinit var currentStudentText: TextView
    private lateinit var studentEmailText: TextView
    private lateinit var deviceIdText: TextView
    private lateinit var logoutButton: Button
    private lateinit var backButton: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        initViews()
        loadCurrentConfig()
        setupListeners()
    }

    private fun initViews() {
        currentStudentText = findViewById(R.id.currentStudentText)
        studentEmailText = findViewById(R.id.studentEmailText)
        deviceIdText = findViewById(R.id.deviceIdText)
        logoutButton = findViewById(R.id.logoutButton)
        backButton = findViewById(R.id.backButton)
    }

    private fun loadCurrentConfig() {
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)

        val studentName = prefs.getString("student_name", null)
        val studentEmail = prefs.getString("student_email", null)
        val deviceId = prefs.getString("device_id", null)

        currentStudentText.text = studentName ?: "Nije prijavljen"
        studentEmailText.text = studentEmail ?: "-"
        deviceIdText.text = deviceId ?: "-"
    }

    private fun setupListeners() {
        backButton.setOnClickListener {
            finish()
        }

        logoutButton.setOnClickListener {
            showLogoutConfirmation()
        }
    }

    private fun showLogoutConfirmation() {
        AlertDialog.Builder(this)
            .setTitle("Odjava")
            .setMessage("Da li ste sigurni da želite da se odjavite? Moraćete ponovo da se prijavite sa email-om i lozinkom.")
            .setPositiveButton("Da, odjavi se") { _, _ ->
                logout()
            }
            .setNegativeButton("Otkaži", null)
            .show()
    }

    private fun logout() {
        val prefs = getSharedPreferences("class_monitor", Context.MODE_PRIVATE)
        prefs.edit().clear().apply()

        Toast.makeText(this, "Odjavljeni ste", Toast.LENGTH_SHORT).show()

        // Go back to main activity
        val intent = Intent(this, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
