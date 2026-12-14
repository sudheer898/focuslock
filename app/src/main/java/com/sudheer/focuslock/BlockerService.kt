package com.sudheer.focuslock

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean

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
    private val launchers = HashSet<String>()
    private val syncing = AtomicBoolean(false)
    private var tickCount = 0L
    private var pendingOpen: String? = null
    private var sessionPkg: String? = null
    private var sessionStart = 0L
    private var sessionSeen = 0L
    private var sessionMs = 0L
    private var lastGuardCheck = 0L
    private var lastWall = 0L
    private var lastElapsed = 0L

    /** Screens where the blocker could be switched off or the app uninstalled. */
    private val guarded = setOf(
        "com.android.settings",
        "com.samsung.accessibility",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter"
    )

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
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            packageManager.queryIntentActivities(home, 0).forEach { launchers.add(it.activityInfo.packageName) }
        } catch (ex: Exception) {
        }
        lastTick = System.currentTimeMillis()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        if (pkg in guarded) guardCheck()
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (pkg in ignored) return

        // Overlays (Samsung Wallet bar, edge panels, bubbles) also send window events.
        // Only accept the event if that app really owns the active window.
        if (activePackage() != pkg) return
        switchTo(pkg)
    }

    /** Package of the window the user is actually using right now. */
    private fun activePackage(): String? = try {
        rootInActiveWindow?.packageName?.toString()
    } catch (ex: Exception) {
        null
    }

    private fun switchTo(pkg: String) {
        if (pkg != currentPkg) {
            addElapsed()
            // Counted as an "open" only once the app really stays on screen (see addElapsed).
            pendingOpen = if (pkg != packageName && pkg !in launchers) pkg else null
            currentPkg = pkg
            warned5 = false
            warned1 = false
        }
        if (pkg != packageName && Store.isLocked(this, pkg)) {
            block(pkg, justLocked = false)
        }
    }

    /** Parent mode: if a Settings/uninstall screen mentions FocusLock, close it (unless the parent unlocked it). */
    private fun guardCheck() {
        if (!Store.isParentMode(this) || Store.isGuardUnlocked(this)) return
        val now = System.currentTimeMillis()
        if (now - lastGuardCheck < 400) return
        lastGuardCheck = now
        val root = rootInActiveWindow ?: return
        val rootPkg = root.packageName?.toString() ?: return
        if (rootPkg !in guarded) return
        val hits = try {
            root.findAccessibilityNodeInfosByText("FocusLock")
        } catch (ex: Exception) {
            emptyList()
        }
        if (hits.isNotEmpty()) {
            showBlockScreen(BlockedActivity.MODE_GUARD, "", false)
        }
    }

    /** Catches the phone clock being moved forward to skip a lock. */
    private fun checkClockJump() {
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        if (lastWall > 0) {
            val jump = (wall - lastWall) - (elapsed - lastElapsed)
            if (jump > 60_000L) Store.shiftLocks(this, jump)
        }
        lastWall = wall
        lastElapsed = elapsed
    }

    private fun screenActive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return pm.isInteractive && !km.isKeyguardLocked
    }

    private fun addElapsed() {
        val now = System.currentTimeMillis()
        val pkg = currentPkg
        val delta0 = (now - lastTick).coerceIn(0L, 5000L)
        var counted = false
        if (pkg != null && pkg != packageName && pkg !in launchers && delta0 > 0 && screenActive()) {
            counted = true
            if (sessionPkg != pkg) {
                closeSession()
                sessionPkg = pkg
                sessionStart = now - delta0
                sessionMs = 0L
            }
            sessionSeen = now
            sessionMs += delta0
            Store.addStat(this, pkg, delta0)
            if (pendingOpen == pkg) {
                Store.addOpen(this, pkg)
                pendingOpen = null
            }
        }
        // Screen off, home screen or another app for a few seconds = the session is over.
        if (!counted && sessionPkg != null && now - sessionSeen > 3000) closeSession()
        if (pkg != null && pkg != packageName &&
            Store.limitMin(this, pkg) > 0 && !Store.isLocked(this, pkg) && screenActive()
        ) {
            val delta = (now - lastTick).coerceIn(0L, 5000L)
            if (delta > 0) Store.addUsed(this, pkg, delta)
        }
        lastTick = now
    }

    private fun onTick() {
        tickCount++
        if (tickCount % 300L == 10L) syncNow() // about every 5 minutes
        checkClockJump()
        // Double-check the real foreground app every second (catches missed or early events).
        if (screenActive()) {
            val active = activePackage()
            if (active != null && active !in ignored && active != currentPkg) switchTo(active)
        }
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
        showBlockScreen(BlockedActivity.MODE_APP, pkg, justLocked)
    }

    private fun showBlockScreen(mode: String, pkg: String, justLocked: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastBlockAt < 1500) return
        lastBlockAt = now

        performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        val intent = Intent(this, BlockedActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(BlockedActivity.EXTRA_MODE, mode)
            putExtra(BlockedActivity.EXTRA_PKG, pkg)
            putExtra(BlockedActivity.EXTRA_JUST_LOCKED, justLocked)
        }
        try {
            startActivity(intent)
        } catch (ex: Exception) {
        }
        currentPkg = null
    }

    private fun closeSession() {
        val p = sessionPkg ?: return
        if (sessionMs >= 30_000L) Store.addSession(this, p, sessionStart, sessionSeen)
        sessionPkg = null
        sessionMs = 0L
    }

    private fun syncNow() {
        // Let the dashboard show what is open right now.
        Store.setLiveSession(this, if (sessionMs >= 30_000L) sessionPkg else null, sessionStart, sessionSeen)
        if (!Cloud.enabled() || !Store.hasCloud(this)) return
        if (!syncing.compareAndSet(false, true)) return
        val app = applicationContext
        Thread {
            try {
                Cloud.upload(app)
            } catch (ex: Exception) {
            } finally {
                syncing.set(false)
            }
        }.start()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        closeSession()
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
