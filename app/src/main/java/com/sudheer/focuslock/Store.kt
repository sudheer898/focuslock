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

    private fun today(): String = dayKey(0)

    /** "yyyy-MM-dd" for today (0), yesterday (-1), ... */
    fun dayKey(offsetDays: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, offsetDays)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    // ---------- Usage stats for every app (for the family dashboard) ----------

    fun addStat(c: Context, pkg: String, deltaMs: Long) {
        val p = prefs(c)
        val k = "st|${today()}|$pkg"
        p.edit().putLong(k, p.getLong(k, 0L) + deltaMs).apply()
    }

    fun addOpen(c: Context, pkg: String) {
        val p = prefs(c)
        val k = "so|${today()}|$pkg"
        p.edit().putInt(k, p.getInt(k, 0) + 1).apply()
    }

    /** One time an app was used: [start, end] (only sessions of 30 seconds or more are saved). */
    fun addSession(c: Context, pkg: String, start: Long, end: Long) {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(start))
        val p = prefs(c)
        val k = "ss|$day"
        val arr = try {
            org.json.JSONArray(p.getString(k, "[]"))
        } catch (ex: Exception) {
            org.json.JSONArray()
        }
        if (arr.length() >= 400) return
        arr.put(org.json.JSONObject().put("p", pkg).put("s", start).put("e", end))
        p.edit().putString(k, arr.toString()).apply()
    }

    fun sessionsForDay(c: Context, day: String): org.json.JSONArray = try {
        org.json.JSONArray(prefs(c).getString("ss|$day", "[]"))
    } catch (ex: Exception) {
        org.json.JSONArray()
    }

    /** The app being used right now (shown as "live" on the dashboard). */
    fun setLiveSession(c: Context, pkg: String?, start: Long, lastSeen: Long) {
        val e = prefs(c).edit()
        if (pkg == null) e.remove("live_pkg") else e.putString("live_pkg", pkg)
        e.putLong("live_start", start).putLong("live_seen", lastSeen).apply()
    }

    fun livePkg(c: Context): String? = prefs(c).getString("live_pkg", null)
    fun liveStart(c: Context): Long = prefs(c).getLong("live_start", 0L)
    fun liveSeen(c: Context): Long = prefs(c).getLong("live_seen", 0L)

    /** pkg -> [milliseconds, opens] */
    fun statsForDay(c: Context, day: String): Map<String, LongArray> {
        val out = HashMap<String, LongArray>()
        prefs(c).all.forEach { (k, v) ->
            if (k.startsWith("st|$day|") && v is Long) {
                out.getOrPut(k.removePrefix("st|$day|")) { longArrayOf(0L, 0L) }[0] = v
            } else if (k.startsWith("so|$day|") && v is Int) {
                out.getOrPut(k.removePrefix("so|$day|")) { longArrayOf(0L, 0L) }[1] = v.toLong()
            }
        }
        return out
    }

    /** Keep only the last few days of stats on the phone. */
    fun cleanupStats(c: Context, keepDays: Int) {
        val keep = (0 until keepDays).map { dayKey(-it) }.toSet()
        val p = prefs(c)
        val e = p.edit()
        p.all.keys.forEach { k ->
            if (k.startsWith("st|") || k.startsWith("so|") || k.startsWith("ss|")) {
                val day = k.split('|').getOrNull(1)
                if (day == null || day !in keep) e.remove(k)
            }
        }
        e.apply()
    }

    // ---------- Cloud account (Firebase) ----------

    fun saveCloud(c: Context, uid: String, idToken: String, refreshToken: String, expiresAt: Long) {
        prefs(c).edit()
            .putString("cloud_uid", uid)
            .putString("cloud_id", idToken)
            .putString("cloud_refresh", refreshToken)
            .putLong("cloud_exp", expiresAt)
            .apply()
    }

    fun hasCloud(c: Context): Boolean = !prefs(c).getString("cloud_refresh", null).isNullOrBlank()
    fun cloudUid(c: Context): String = prefs(c).getString("cloud_uid", "") ?: ""
    fun cloudIdToken(c: Context): String = prefs(c).getString("cloud_id", "") ?: ""
    fun cloudRefresh(c: Context): String = prefs(c).getString("cloud_refresh", "") ?: ""
    fun cloudExpiry(c: Context): Long = prefs(c).getLong("cloud_exp", 0L)

    fun deviceId(c: Context): String {
        val p = prefs(c)
        p.getString("device_id", null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        p.edit().putString("device_id", id).apply()
        return id
    }

    fun deviceName(c: Context): String = prefs(c).getString("device_name", "") ?: ""

    fun setDeviceName(c: Context, name: String) {
        prefs(c).edit().putString("device_name", name).apply()
    }

    // ---------- Timers ----------

    fun limitMin(c: Context, pkg: String): Int = prefs(c).getInt("limit_$pkg", 0)

    fun setLimit(c: Context, pkg: String, minutes: Int) {
        val e = prefs(c).edit()
        if (minutes <= 0) e.remove("limit_$pkg") else e.putInt("limit_$pkg", minutes)
        e.apply()
    }

    /** Every app that has a timer. */
    fun limitedPackages(c: Context): List<String> =
        prefs(c).all.keys.filter { it.startsWith("limit_") }.map { it.removePrefix("limit_") }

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
        prefs(c).edit().remove("user_email").remove("user_phone").remove("user_token")
            .remove("cloud_uid").remove("cloud_id").remove("cloud_refresh").remove("cloud_exp").apply()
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
