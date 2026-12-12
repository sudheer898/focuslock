package com.sudheer.focuslock

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything is saved on the phone in SharedPreferences. */
object Store {
    const val LOCK_MS = 24L * 60 * 60 * 1000 // 24 hours

    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("focuslock", Context.MODE_PRIVATE)

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // ---------- Timers ----------

    fun limitMin(c: Context, pkg: String): Int = prefs(c).getInt("limit_$pkg", 0)

    fun setLimit(c: Context, pkg: String, minutes: Int) {
        val e = prefs(c).edit()
        if (minutes <= 0) e.remove("limit_$pkg") else e.putInt("limit_$pkg", minutes)
        e.apply()
    }

    fun lockedUntil(c: Context, pkg: String): Long = prefs(c).getLong("locked_$pkg", 0L)

    fun isLocked(c: Context, pkg: String): Boolean = lockedUntil(c, pkg) > System.currentTimeMillis()

    /** Time used today (resets every day, and after a lock). */
    fun usedMs(c: Context, pkg: String): Long {
        val p = prefs(c)
        return if (p.getString("day_$pkg", null) == today()) p.getLong("used_$pkg", 0L) else 0L
    }

    fun addUsed(c: Context, pkg: String, deltaMs: Long) {
        val p = prefs(c)
        val t = today()
        val current = if (p.getString("day_$pkg", null) == t) p.getLong("used_$pkg", 0L) else 0L
        p.edit().putString("day_$pkg", t).putLong("used_$pkg", current + deltaMs).apply()
    }

    /** Close the app for 24 hours and start a fresh allowance after that. */
    fun lock(c: Context, pkg: String) {
        prefs(c).edit()
            .putLong("locked_$pkg", System.currentTimeMillis() + LOCK_MS)
            .putLong("used_$pkg", 0L)
            .putString("day_$pkg", today())
            .apply()
    }

    /** Parent unlock: remove the 24-hour lock now. */
    fun unlockApp(c: Context, pkg: String) {
        prefs(c).edit().remove("locked_$pkg").apply()
    }

    /** If someone moves the phone clock forward, push every lock forward by the same amount. */
    fun shiftLocks(c: Context, deltaMs: Long) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val e = p.edit()
        p.all.forEach { (key, value) ->
            if (key.startsWith("locked_") && value is Long && value + deltaMs > now) {
                e.putLong(key, value + deltaMs)
            }
        }
        e.apply()
    }

    // ---------- Parent mode ----------

    fun isParentMode(c: Context): Boolean = prefs(c).getString("parent_pin", null) != null

    fun setParentPin(c: Context, pin: String) {
        prefs(c).edit().putString("parent_pin", sha256("focuslock-pin:$pin")).putInt("pin_fails", 0).apply()
    }

    fun disableParentMode(c: Context) {
        prefs(c).edit().remove("parent_pin").remove("guard_until").apply()
    }

    fun pinBlockedUntil(c: Context): Long = prefs(c).getLong("pin_block", 0L)

    /** Checks the PIN. 5 wrong tries = 5 minutes wait. */
    fun verifyPin(c: Context, pin: String): Boolean {
        val p = prefs(c)
        if (pinBlockedUntil(c) > System.currentTimeMillis()) return false
        val ok = p.getString("parent_pin", null) == sha256("focuslock-pin:$pin")
        if (ok) {
            p.edit().putInt("pin_fails", 0).apply()
        } else {
            val fails = p.getInt("pin_fails", 0) + 1
            val e = p.edit()
            if (fails >= 5) {
                e.putInt("pin_fails", 0).putLong("pin_block", System.currentTimeMillis() + 5 * 60_000L)
            } else {
                e.putInt("pin_fails", fails)
            }
            e.apply()
        }
        return ok
    }

    /** After the parent enters the PIN on the guard screen, Settings stay open for 5 minutes. */
    fun isGuardUnlocked(c: Context): Boolean = prefs(c).getLong("guard_until", 0L) > System.currentTimeMillis()

    fun unlockGuard(c: Context) {
        prefs(c).edit().putLong("guard_until", System.currentTimeMillis() + 5 * 60_000L).apply()
    }

    fun formatTime(ms: Long): String = SimpleDateFormat("HH:mm, d MMM", Locale.getDefault()).format(Date(ms))

    // ---------- User ----------

    fun isLoggedIn(c: Context): Boolean = prefs(c).getString("user_email", null) != null

    fun email(c: Context): String = prefs(c).getString("user_email", "") ?: ""

    fun phone(c: Context): String = prefs(c).getString("user_phone", "") ?: ""

    fun saveUser(c: Context, email: String, phone: String, token: String?) {
        prefs(c).edit()
            .putString("user_email", email)
            .putString("user_phone", phone)
            .putString("user_token", token ?: "")
            .apply()
    }

    fun logout(c: Context) {
        prefs(c).edit().remove("user_email").remove("user_phone").remove("user_token").apply()
    }

    // Offline accounts (used only when no Firebase key is set)
    fun localPasswordHash(c: Context, email: String): String? =
        prefs(c).getString("local_pw_${email.lowercase()}", null)

    fun setLocalPasswordHash(c: Context, email: String, hash: String) {
        prefs(c).edit().putString("local_pw_${email.lowercase()}", hash).apply()
    }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
