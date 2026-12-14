package com.sudheer.focuslock

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Firebase over plain REST (no Firebase SDK needed).
 * - Authentication: identitytoolkit / securetoken
 * - Firestore: users/{uid}/devices/{deviceId} and .../days/{yyyy-MM-dd}
 * Only app names, minutes and open counts are sent — never messages or screen content.
 */
object Cloud {

    private val apiKey get() = BuildConfig.FIREBASE_API_KEY
    private val projectId get() = BuildConfig.FIREBASE_PROJECT_ID

    fun enabled(): Boolean = apiKey.isNotBlank() && projectId.isNotBlank()

    class CloudError(message: String) : Exception(message)

    data class Auth(val idToken: String, val refreshToken: String, val uid: String, val expiresAt: Long)

    // ---------- HTTP ----------

    private fun http(method: String, url: String, body: String?, contentType: String, bearer: String?): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            if (method == "PATCH") {
                conn.requestMethod = "POST"
                conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else {
                conn.requestMethod = method
            }
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            if (bearer != null) conn.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    // ---------- Login ----------

    /** Throws CloudError with a friendly message. */
    fun auth(email: String, password: String, create: Boolean): Auth {
        val endpoint = if (create) "accounts:signUp" else "accounts:signInWithPassword"
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .put("returnSecureToken", true)
            .toString()
        val (code, text) = try {
            http("POST", "https://identitytoolkit.googleapis.com/v1/$endpoint?key=$apiKey", body, "application/json", null)
        } catch (ex: Exception) {
            throw CloudError("No internet connection. Try again.")
        }
        if (code !in 200..299) throw CloudError(friendly(errorCode(text)))
        val j = JSONObject(text)
        return Auth(
            j.getString("idToken"),
            j.getString("refreshToken"),
            j.getString("localId"),
            System.currentTimeMillis() + j.optString("expiresIn", "3600").toLong() * 1000
        )
    }

    /** A valid ID token (refreshed when it is old), or null if offline / not logged in. */
    private fun token(c: Context): String? {
        if (!Store.hasCloud(c)) return null
        if (Store.cloudExpiry(c) > System.currentTimeMillis() + 60_000L) return Store.cloudIdToken(c)
        val form = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(Store.cloudRefresh(c), "UTF-8")
        val (code, text) = http(
            "POST", "https://securetoken.googleapis.com/v1/token?key=$apiKey",
            form, "application/x-www-form-urlencoded", null
        )
        if (code !in 200..299) return null
        val j = JSONObject(text)
        val id = j.getString("id_token")
        Store.saveCloud(
            c, j.getString("user_id"), id, j.getString("refresh_token"),
            System.currentTimeMillis() + j.optString("expires_in", "3600").toLong() * 1000
        )
        return id
    }

    private fun errorCode(text: String): String = try {
        JSONObject(text).optJSONObject("error")?.optString("message") ?: ""
    } catch (ex: Exception) {
        ""
    }

    private fun friendly(code: String): String = when {
        code == "EMAIL_EXISTS" -> "This email already has an account. Tap Login."
        code == "INVALID_LOGIN_CREDENTIALS" || code == "INVALID_PASSWORD" || code == "EMAIL_NOT_FOUND" ->
            "Wrong email or password."
        code.startsWith("WEAK_PASSWORD") -> "Password must be at least 6 characters."
        code.startsWith("TOO_MANY_ATTEMPTS") -> "Too many tries. Wait a few minutes."
        code == "OPERATION_NOT_ALLOWED" -> "Email login is not enabled in Firebase yet."
        code.isBlank() -> "Login failed. Try again."
        else -> "Login failed: $code"
    }

    // ---------- Firestore values ----------

    private fun str(v: String) = JSONObject().put("stringValue", v)
    private fun int(v: Long) = JSONObject().put("integerValue", v.toString())
    private fun bool(v: Boolean) = JSONObject().put("booleanValue", v)
    private fun map(fields: JSONObject) = JSONObject().put("mapValue", JSONObject().put("fields", fields))
    private fun safeKey(pkg: String) = pkg.replace('.', '_')

    private fun label(c: Context, pkg: String): String = try {
        val pm = c.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (ex: Exception) {
        pkg
    }

    // ---------- Upload ----------

    /** Sends this phone's status and the last 2 days of usage. Runs on a background thread. */
    fun upload(c: Context) {
        if (!enabled()) return
        val t = token(c) ?: return
        val uid = Store.cloudUid(c)
        val base = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents" +
            "/users/$uid/devices/${Store.deviceId(c)}"

        // Timers and locks on this phone
        val limits = JSONObject()
        Store.limitedPackages(c).forEach { pkg ->
            limits.put(
                safeKey(pkg), map(
                    JSONObject()
                        .put("pkg", str(pkg))
                        .put("label", str(label(c, pkg)))
                        .put("limitMin", int(Store.limitMin(c, pkg).toLong()))
                        .put("usedMs", int(Store.usedMs(c, pkg)))
                        .put("lockedUntil", int(Store.lockedUntil(c, pkg)))
                )
            )
        }
        val name = Store.deviceName(c).ifBlank { Build.MODEL ?: "Phone" }
        val livePkg = Store.livePkg(c)
        val live = if (livePkg != null && System.currentTimeMillis() - Store.liveSeen(c) < 10 * 60_000L) {
            map(
                JSONObject()
                    .put("pkg", str(livePkg))
                    .put("label", str(label(c, livePkg)))
                    .put("start", int(Store.liveStart(c)))
                    .put("seen", int(Store.liveSeen(c)))
            )
        } else {
            map(JSONObject())
        }
        val device = JSONObject().put(
            "fields", JSONObject()
                .put("live", live)
                .put("name", str(name))
                .put("model", str("${Build.MANUFACTURER} ${Build.MODEL}"))
                .put("lastSeen", int(System.currentTimeMillis()))
                .put("blockerOn", bool(BlockerService.isEnabled(c)))
                .put("parentMode", bool(Store.isParentMode(c)))
                .put("limits", map(limits))
        )
        http("PATCH", base, device.toString(), "application/json", t)

        // Usage per day
        for (offset in listOf(-1, 0)) {
            val day = Store.dayKey(offset)
            val stats = Store.statsForDay(c, day)
            if (stats.isEmpty()) continue
            val apps = JSONObject()
            var total = 0L
            stats.forEach { (pkg, v) ->
                total += v[0]
                apps.put(
                    safeKey(pkg), map(
                        JSONObject()
                            .put("pkg", str(pkg))
                            .put("label", str(label(c, pkg)))
                            .put("ms", int(v[0]))
                            .put("opens", int(v[1]))
                    )
                )
            }
            val sessionValues = org.json.JSONArray()
            val raw = Store.sessionsForDay(c, day)
            val labels = HashMap<String, String>()
            for (i in 0 until raw.length()) {
                val o = raw.optJSONObject(i) ?: continue
                val pkg = o.optString("p")
                val lbl = labels.getOrPut(pkg) { label(c, pkg) }
                sessionValues.put(
                    map(
                        JSONObject()
                            .put("pkg", str(pkg))
                            .put("label", str(lbl))
                            .put("start", int(o.optLong("s")))
                            .put("end", int(o.optLong("e")))
                    )
                )
            }
            val doc = JSONObject().put(
                "fields", JSONObject()
                    .put(
                        "sessions", JSONObject().put(
                            "arrayValue",
                            if (sessionValues.length() > 0) JSONObject().put("values", sessionValues) else JSONObject()
                        )
                    )
                    .put("date", str(day))
                    .put("totalMs", int(total))
                    .put("updated", int(System.currentTimeMillis()))
                    .put("apps", map(apps))
            )
            http("PATCH", "$base/days/$day", doc.toString(), "application/json", t)
        }
        Store.cleanupStats(c, 8)
    }
}
