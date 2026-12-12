package com.sudheer.focuslock

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/**
 * Full-screen block page.
 * MODE_APP: an app's time is up / it is still locked.
 * MODE_GUARD: Parent mode stopped Settings from switching off or uninstalling FocusLock.
 */
class BlockedActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_JUST_LOCKED = "just_locked"
        const val EXTRA_MODE = "mode"
        const val MODE_APP = "app"
        const val MODE_GUARD = "guard"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked)
        findViewById<Button>(R.id.btnHome).setOnClickListener { goHome() }
        findViewById<Button>(R.id.btnParent).setOnClickListener { parentUnlock() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goHome()
            }
        })
        bind()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bind()
    }

    private fun mode(): String = intent.getStringExtra(EXTRA_MODE) ?: MODE_APP

    private fun bind() {
        val title = findViewById<TextView>(R.id.txtTitle)
        val message = findViewById<TextView>(R.id.txtMessage)
        val until = findViewById<TextView>(R.id.txtUntil)
        val quote = findViewById<TextView>(R.id.txtQuote)

        if (mode() == MODE_GUARD) {
            title.text = "Ask a parent 🔐"
            message.text = "These settings are protected by Parent mode."
            until.text = "FocusLock can only be changed with the parent PIN."
            quote.text = "Go study, play outside or read a book 📚"
        } else {
            val pkg = intent.getStringExtra(EXTRA_PKG) ?: ""
            val justLocked = intent.getBooleanExtra(EXTRA_JUST_LOCKED, false)
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (ex: PackageManager.NameNotFoundException) {
                pkg
            }
            title.text = if (justLocked) "Time is up!" else "Still locked 🔒"
            message.text = "$label is locked for 24 hours."
            until.text = "Opens again: " + Store.formatTime(Store.lockedUntil(this, pkg))
            quote.text = "Use this time to study and learn new skills 💪"
        }

        findViewById<View>(R.id.boxParent).visibility =
            if (Store.isParentMode(this)) View.VISIBLE else View.GONE
        findViewById<EditText>(R.id.edtPin).setText("")
    }

    private fun parentUnlock() {
        val pin = findViewById<EditText>(R.id.edtPin).text.toString()
        val blockedUntil = Store.pinBlockedUntil(this)
        if (blockedUntil > System.currentTimeMillis()) {
            toast("Too many wrong tries. Wait until " + Store.formatTime(blockedUntil))
            return
        }
        if (!Store.verifyPin(this, pin)) {
            toast("Wrong PIN")
            findViewById<EditText>(R.id.edtPin).setText("")
            return
        }
        if (mode() == MODE_GUARD) {
            Store.unlockGuard(this)
            toast("Settings unlocked for 5 minutes")
            finish()
        } else {
            val pkg = intent.getStringExtra(EXTRA_PKG) ?: ""
            Store.unlockApp(this, pkg)
            toast("Unlocked by parent ✅")
            finish()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(home)
        finish()
    }
}
