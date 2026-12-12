package com.sudheer.focuslock

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/** The "Time is up" screen shown when an app is closed. */
class BlockedActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_JUST_LOCKED = "just_locked"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked)
        findViewById<Button>(R.id.btnHome).setOnClickListener { goHome() }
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

    private fun bind() {
        val pkg = intent.getStringExtra(EXTRA_PKG) ?: ""
        val justLocked = intent.getBooleanExtra(EXTRA_JUST_LOCKED, false)
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (ex: PackageManager.NameNotFoundException) {
            pkg
        }
        findViewById<TextView>(R.id.txtTitle).text = if (justLocked) "Time is up!" else "Still locked 🔒"
        findViewById<TextView>(R.id.txtMessage).text = "$label is locked for 24 hours."
        findViewById<TextView>(R.id.txtUntil).text =
            "Opens again: " + Store.formatTime(Store.lockedUntil(this, pkg))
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
