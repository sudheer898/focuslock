package com.sudheer.focuslock

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

/**
 * Watches which app is in front.
 * - Counts time on apps that have a timer (only while the screen is on and unlocked).
 * - When time is up: sends you home, shows the "Time is up" screen, locks the app for 24 hours.
 * - If you open a locked app: closes it again straight away.
 */
class BlockerService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var currentPkg: String? = null
    private var lastTick = 0L
    private var lastBlockAt = 0L
    private var warned5 = false
    private var warned1 = false
    private val ignored = HashSet<String>()

    private val tick = object : Runnable {
        override fun run() {
            onTick()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // The notification shade and the keyboard should not stop the timer.
        ignored.add("com.android.systemui")
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.enabledInputMethodList.forEach { ignored.add(it.packageName) }
        } catch (ex: Exception) {
        }
        lastTick = System.currentTimeMillis()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignored) return

        if (pkg != currentPkg) {
            addElapsed()
            currentPkg = pkg
            warned5 = false
            warned1 = false
        }
        if (pkg != packageName && Store.isLocked(this, pkg)) {
            block(pkg, justLocked = false)
        }
    }

    private fun screenActive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return pm.isInteractive && !km.isKeyguardLocked
    }

    private fun addElapsed() {
        val now = System.currentTimeMillis()
        val pkg = currentPkg
        if (pkg != null && pkg != packageName &&
            Store.limitMin(this, pkg) > 0 && !Store.isLocked(this, pkg) && screenActive()
        ) {
            val delta = (now - lastTick).coerceIn(0L, 5000L)
            if (delta > 0) Store.addUsed(this, pkg, delta)
        }
        lastTick = now
    }

    private fun onTick() {
        addElapsed()
        val pkg = currentPkg ?: return
        if (pkg == packageName) return

        if (Store.isLocked(this, pkg)) {
            if (screenActive()) block(pkg, justLocked = false)
            return
        }

        val limit = Store.limitMin(this, pkg)
        if (limit <= 0) return

        val left = limit * 60_000L - Store.usedMs(this, pkg)
        if (left <= 0) {
            Store.lock(this, pkg)
            block(pkg, justLocked = true)
        } else if (left <= 60_000L && !warned1) {
            warned1 = true
            warned5 = true
            toast("FocusLock: 1 minute left ⏳")
        } else if (left <= 5 * 60_000L && !warned5) {
            warned5 = true
            toast("FocusLock: 5 minutes left ⏳")
        }
    }

    private fun block(pkg: String, justLocked: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastBlockAt < 2000) return
        lastBlockAt = now

        performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        val intent = Intent(this, BlockedActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(BlockedActivity.EXTRA_PKG, pkg)
            putExtra(BlockedActivity.EXTRA_JUST_LOCKED, justLocked)
        }
        try {
            startActivity(intent)
        } catch (ex: Exception) {
        }
        currentPkg = null
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    companion object {
        fun isEnabled(c: Context): Boolean {
            val enabled = Settings.Secure.getString(
                c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(c, BlockerService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
