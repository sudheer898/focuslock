package com.sudheer.focuslock

import android.content.Intent
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import android.os.Build

/**
 * Login with email + password (phone number is saved with the profile).
 * With a Firebase API key: real online accounts (Firebase Authentication REST API).
 * Without a key: an offline account saved only on this phone.
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var edtEmail: EditText
    private lateinit var edtPassword: EditText
    private lateinit var edtPhone: EditText
    private lateinit var edtDevice: EditText
    private lateinit var txtError: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btnLogin: Button
    private lateinit var btnCreate: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Store.isLoggedIn(this)) {
            openMain()
            return
        }
        setContentView(R.layout.activity_login)

        edtEmail = findViewById(R.id.edtEmail)
        edtPassword = findViewById(R.id.edtPassword)
        edtPhone = findViewById(R.id.edtPhone)
        edtDevice = findViewById(R.id.edtDevice)
        edtDevice.setText(Store.deviceName(this).ifBlank { Build.MODEL ?: "" })
        txtError = findViewById(R.id.txtError)
        progress = findViewById(R.id.progress)
        btnLogin = findViewById(R.id.btnLogin)
        btnCreate = findViewById(R.id.btnCreate)

        findViewById<TextView>(R.id.txtMode).text =
            if (!Cloud.enabled()) "Offline mode: your account is saved only on this phone."
            else "Family account: use the SAME email and password on every phone in your family " +
                "(yours and the kids'). Give each phone its own name. Usage time is shared with the family dashboard."

        btnLogin.setOnClickListener { submit(create = false) }
        btnCreate.setOnClickListener { submit(create = true) }
    }

    private fun submit(create: Boolean) {
        val email = edtEmail.text.toString().trim()
        val password = edtPassword.text.toString()
        val phone = edtPhone.text.toString().trim()
        val device = edtDevice.text.toString().trim()

        when {
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> return showError("Enter a valid email.")
            password.length < 6 -> return showError("Password must be at least 6 characters.")
            phone.isNotEmpty() && !Regex("^\\+?[0-9 ]{8,16}$").matches(phone) ->
                return showError("Phone number looks wrong. Example: +33 7 12 34 56 78")
        }

        setBusy(true)
        Thread {
            var error: String? = null
            if (!Cloud.enabled()) {
                error = localAuth(email, password, create).second
            } else {
                try {
                    val a = Cloud.auth(email, password, create)
                    Store.saveCloud(this, a.uid, a.idToken, a.refreshToken, a.expiresAt)
                } catch (ex: Cloud.CloudError) {
                    error = ex.message
                } catch (ex: Exception) {
                    error = "Login failed. Try again."
                }
            }
            val err = error
            runOnUiThread {
                setBusy(false)
                if (err == null) {
                    Store.saveUser(this, email, phone, null)
                    Store.setDeviceName(this, device.ifBlank { Build.MODEL ?: "Phone" })
                    openMain()
                } else {
                    showError(err)
                }
            }
        }.start()
    }

    /** Returns (token, error). */
    private fun localAuth(email: String, password: String, create: Boolean): Pair<String?, String?> {
        val hash = Store.sha256(email.lowercase() + ":" + password)
        val saved = Store.localPasswordHash(this, email)
        return if (create) {
            if (saved != null) {
                null to "This email already has an account on this phone. Tap Login."
            } else {
                Store.setLocalPasswordHash(this, email, hash)
                null to null
            }
        } else {
            when {
                saved == null -> null to "No account with this email. Tap Create account."
                saved != hash -> null to "Wrong email or password."
                else -> null to null
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        btnLogin.isEnabled = !busy
        btnCreate.isEnabled = !busy
        if (busy) txtError.visibility = View.GONE
    }

    private fun showError(message: String) {
        txtError.text = message
        txtError.visibility = View.VISIBLE
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
