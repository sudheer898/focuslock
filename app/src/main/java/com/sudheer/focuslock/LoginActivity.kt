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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Login with email + password (phone number is saved with the profile).
 * With a Firebase API key: real online accounts (Firebase Authentication REST API).
 * Without a key: an offline account saved only on this phone.
 */
class LoginActivity : AppCompatActivity() {

    private val apiKey = BuildConfig.FIREBASE_API_KEY

    private lateinit var edtEmail: EditText
    private lateinit var edtPassword: EditText
    private lateinit var edtPhone: EditText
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
        txtError = findViewById(R.id.txtError)
        progress = findViewById(R.id.progress)
        btnLogin = findViewById(R.id.btnLogin)
        btnCreate = findViewById(R.id.btnCreate)

        findViewById<TextView>(R.id.txtMode).text =
            if (apiKey.isBlank()) "Offline mode: your account is saved only on this phone."
            else "Online account (Firebase)."

        btnLogin.setOnClickListener { submit(create = false) }
        btnCreate.setOnClickListener { submit(create = true) }
    }

    private fun submit(create: Boolean) {
        val email = edtEmail.text.toString().trim()
        val password = edtPassword.text.toString()
        val phone = edtPhone.text.toString().trim()

        when {
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> return showError("Enter a valid email.")
            password.length < 6 -> return showError("Password must be at least 6 characters.")
            phone.isNotEmpty() && !Regex("^\\+?[0-9 ]{8,16}$").matches(phone) ->
                return showError("Phone number looks wrong. Example: +33 7 12 34 56 78")
        }

        setBusy(true)
        Thread {
            val (token, error) = if (apiKey.isBlank()) {
                localAuth(email, password, create)
            } else {
                firebaseAuth(email, password, create)
            }
            runOnUiThread {
                setBusy(false)
                if (error == null) {
                    Store.saveUser(this, email, phone, token)
                    openMain()
                } else {
                    showError(error)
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

    /** Returns (token, error). */
    private fun firebaseAuth(email: String, password: String, create: Boolean): Pair<String?, String?> {
        val endpoint = if (create) "accounts:signUp" else "accounts:signInWithPassword"
        return try {
            val url = URL("https://identitytoolkit.googleapis.com/v1/$endpoint?key=$apiKey")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject()
                .put("email", email)
                .put("password", password)
                .put("returnSecureToken", true)
                .toString()
            conn.outputStream.use { it.write(body.toByteArray()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()

            if (code in 200..299) {
                JSONObject(text).optString("idToken") to null
            } else {
                val msg = try {
                    JSONObject(text).optJSONObject("error")?.optString("message") ?: ""
                } catch (ex: Exception) {
                    ""
                }
                null to friendly(msg)
            }
        } catch (e: Exception) {
            null to "No internet connection. Try again."
        }
    }

    private fun friendly(code: String): String = when {
        code == "EMAIL_EXISTS" -> "This email already has an account. Tap Login."
        code == "INVALID_LOGIN_CREDENTIALS" || code == "INVALID_PASSWORD" || code == "EMAIL_NOT_FOUND" ->
            "Wrong email or password."
        code.startsWith("WEAK_PASSWORD") -> "Password must be at least 6 characters."
        code.startsWith("TOO_MANY_ATTEMPTS") -> "Too many tries. Wait a few minutes."
        code.isBlank() -> "Login failed. Try again."
        else -> "Login failed: $code"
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
