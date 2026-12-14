package com.sudheer.focuslock

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    companion object {
        private val OPTIONS = intArrayOf(15, 30, 45, 60, 90, 120)
        private const val STRICT_PHRASE = "I will focus on my goals"
    }

    private lateinit var adapter: AppAdapter
    private lateinit var edtSearch: EditText
    private var allApps: List<AppItem> = emptyList()
    private val handler = Handler(Looper.getMainLooper())

    private val refresher = object : Runnable {
        override fun run() {
            updateAccessCard()
            updateParentCard()
            adapter.notifyDataSetChanged()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // When the family cloud is set up, an old offline login must sign in again online.
        if (!Store.isLoggedIn(this) || (Cloud.enabled() && !Store.hasCloud(this))) {
            Store.logout(this)
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)

        val deviceName = Store.deviceName(this)
        findViewById<TextView>(R.id.txtUser).text =
            Store.email(this) + (if (deviceName.isNotBlank()) "  •  $deviceName" else "") + " ✏️"

        findViewById<Button>(R.id.btnLogout).setOnClickListener { confirmLogout() }
        findViewById<TextView>(R.id.txtUser).setOnClickListener {
            if (Store.isParentMode(this)) askPin("Parent PIN needed to rename") { renamePhone() } else renamePhone()
        }
        findViewById<Button>(R.id.btnAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnRestricted).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }

        findViewById<Button>(R.id.btnParentMode).setOnClickListener { onParentModeClicked() }
        val btnFamily = findViewById<Button>(R.id.btnFamily)
        btnFamily.visibility = if (Cloud.enabled() && Store.hasCloud(this)) View.VISIBLE else View.GONE
        btnFamily.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.DASHBOARD_URL)))
        }

        adapter = AppAdapter { onAppClicked(it) }
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        edtSearch = findViewById(R.id.edtSearch)
        edtSearch.doAfterTextChanged { applyFilter() }

        loadApps()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) {
            handler.removeCallbacks(refresher)
            handler.post(refresher)
        }
        if (Cloud.enabled() && Store.hasCloud(this)) {
            val app = applicationContext
            Thread {
                try {
                    Thread.sleep(4000) // let the blocker close the last app session first
                    Cloud.upload(app)
                } catch (ex: Exception) {
                }
            }.start()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresher)
    }

    // ---------- Apps list ----------

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(launcher, 0)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != packageName }
                .map { ri ->
                    AppItem(ri.activityInfo.packageName, ri.loadLabel(pm).toString(), ri.loadIcon(pm))
                }
            runOnUiThread {
                allApps = list
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        val q = edtSearch.text.toString().trim().lowercase()
        val filtered = allApps
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.contains(q) }
            .sortedWith(
                compareByDescending<AppItem> { Store.limitMin(this, it.pkg) > 0 || Store.isLocked(this, it.pkg) }
                    .thenBy { it.label.lowercase() }
            )
        adapter.submit(filtered)
        val withTimer = allApps.count { Store.limitMin(this, it.pkg) > 0 }
        findViewById<TextView>(R.id.txtCount).text =
            "${allApps.size} apps on this phone  •  $withTimer with a timer"
    }

    // ---------- Timer dialogs ----------

    private fun onAppClicked(item: AppItem) {
        if (Store.isLocked(this, item.pkg)) {
            val b = AlertDialog.Builder(this)
                .setTitle("${item.label} is locked 🔒")
                .setPositiveButton("OK", null)
            if (Store.isParentMode(this)) {
                b.setMessage("Opens again at ${Store.formatTime(Store.lockedUntil(this, item.pkg))}.")
                b.setNeutralButton("Parent unlock") { _, _ ->
                    askPin("Unlock ${item.label} now?") {
                        Store.unlockApp(this, item.pkg)
                        toast("${item.label} unlocked ✅")
                        applyFilter()
                    }
                }
            } else {
                b.setMessage(
                    "Opens again at ${Store.formatTime(Store.lockedUntil(this, item.pkg))}.\n\n" +
                        "Strict mode: you can't change this timer until the lock ends."
                )
            }
            b.show()
            return
        }

        val current = Store.limitMin(this, item.pkg)
        val labels = OPTIONS.map { minutesLabel(it) }.toMutableList()
        if (current > 0) labels.add("Remove timer")

        AlertDialog.Builder(this)
            .setTitle(
                if (current > 0) "${item.label}: now ${minutesLabel(current)} a day"
                else "Daily time for ${item.label}"
            )
            .setItems(labels.toTypedArray()) { _, which ->
                val newMin = if (which < OPTIONS.size) OPTIONS[which] else 0
                changeLimit(item, current, newMin)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun changeLimit(item: AppItem, current: Int, newMin: Int) {
        val loosening = current > 0 && (newMin == 0 || newMin > current)
        if (Store.isParentMode(this)) {
            askPin("Parent PIN needed to change timers") { saveLimit(item, newMin) }
        } else if (loosening) {
            askStrictPhrase { saveLimit(item, newMin) }
        } else {
            saveLimit(item, newMin)
        }
    }

    /** Making a timer weaker needs you to type a sentence. Small friction = less cheating. */
    private fun askStrictPhrase(onOk: () -> Unit) {
        val input = EditText(this).apply { hint = STRICT_PHRASE }
        val box = LinearLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Strict mode")
            .setMessage("To make a timer weaker, type exactly:\n\n\"$STRICT_PHRASE\"")
            .setView(box)
            .setPositiveButton("Confirm") { _, _ ->
                if (input.text.toString().trim().equals(STRICT_PHRASE, ignoreCase = true)) {
                    onOk()
                } else {
                    toast("Text doesn't match. Stay focused 💪")
                }
            }
            .setNegativeButton("Keep my timer", null)
            .show()
    }

    private fun saveLimit(item: AppItem, minutes: Int) {
        Store.setLimit(this, item.pkg, minutes)
        toast(
            if (minutes > 0) "Timer set: ${minutesLabel(minutes)} a day for ${item.label}"
            else "Timer removed for ${item.label}"
        )
        applyFilter()
        if (minutes > 0 && !BlockerService.isEnabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("Turn on the blocker")
                .setMessage("The timer is saved, but it only works when \"FocusLock blocker\" is ON in Accessibility settings.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun minutesLabel(min: Int): String = when {
        min < 60 -> "$min min"
        min % 60 == 0 -> "${min / 60} hour" + if (min / 60 > 1) "s" else ""
        else -> "${min / 60}h ${min % 60}min"
    }

    // ---------- Blocker status ----------

    private fun updateAccessCard() {
        val on = BlockerService.isEnabled(this)
        val status = findViewById<TextView>(R.id.txtAccessStatus)
        if (on) {
            status.text = "✅ Blocker is ON"
            status.setTextColor(ContextCompat.getColor(this, R.color.ok))
        } else {
            status.text = "⚠️ Blocker is OFF — timers won't work"
            status.setTextColor(ContextCompat.getColor(this, R.color.danger))
        }
        val vis = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.txtAccessHelp).visibility = vis
        findViewById<View>(R.id.rowAccessButtons).visibility = vis
    }

    // ---------- Account ----------

    private fun confirmLogout() {
        if (Store.isParentMode(this)) {
            askPin("Parent PIN needed to logout") { doLogout() }
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Logout?")
            .setMessage("Your timers and locks stay active after logout.")
            .setPositiveButton("Logout") { _, _ -> doLogout() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun doLogout() {
        Store.logout(this)
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun renamePhone() {
        val input = EditText(this).apply {
            setText(Store.deviceName(this@MainActivity))
            hint = "e.g. Sudheer phone, Kittu phone"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(30))
        }
        val box = LinearLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Phone name")
            .setMessage("This name is shown on the family dashboard.")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    Store.setDeviceName(this, name)
                    findViewById<TextView>(R.id.txtUser).text = Store.email(this) + "  •  " + name + " ✏️"
                    val app = applicationContext
                    Thread {
                        try {
                            Cloud.upload(app)
                        } catch (ex: Exception) {
                        }
                    }.start()
                    toast("Saved. Dashboard updates in a moment.")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Parent mode ----------

    private fun updateParentCard() {
        val on = Store.isParentMode(this)
        val status = findViewById<TextView>(R.id.txtParentStatus)
        status.text = if (on) "🔐 Parent mode is ON" else "👨‍👩‍👧 Parent mode is OFF"
        status.setTextColor(ContextCompat.getColor(this, if (on) R.color.ok else R.color.muted))
        findViewById<TextView>(R.id.txtParentHelp).text =
            if (on) "Timers, logout, blocker and uninstall need the PIN."
            else "For kids' phones: lock all changes with a PIN."
        findViewById<Button>(R.id.btnParentMode).text = if (on) "Turn off" else "Turn on"
    }

    private fun onParentModeClicked() {
        if (Store.isParentMode(this)) {
            askPin("Turn off Parent mode?") {
                Store.disableParentMode(this)
                toast("Parent mode is OFF")
                updateParentCard()
            }
        } else {
            setupParentPin()
        }
    }

    private fun pinInput(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(8))
    }

    private fun setupParentPin() {
        val pin1 = pinInput("New PIN (4–8 digits)")
        val pin2 = pinInput("Type PIN again")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(pin1)
            addView(pin2)
        }
        AlertDialog.Builder(this)
            .setTitle("Turn on Parent mode")
            .setMessage(
                "Kids won't be able to change timers, logout, switch off the blocker or uninstall FocusLock.\n\n" +
                    "⚠️ Don't forget this PIN."
            )
            .setView(box)
            .setPositiveButton("Turn on") { _, _ ->
                val a = pin1.text.toString()
                val b = pin2.text.toString()
                when {
                    !Regex("^[0-9]{4,8}$").matches(a) -> toast("PIN must be 4 to 8 digits")
                    a != b -> toast("PINs don't match. Try again.")
                    else -> {
                        Store.setParentPin(this, a)
                        toast("Parent mode is ON 🔐")
                        updateParentCard()
                        if (!BlockerService.isEnabled(this)) {
                            toast("Now turn on the blocker, or Parent mode can't protect anything")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askPin(title: String, onOk: () -> Unit) {
        val blockedUntil = Store.pinBlockedUntil(this)
        if (blockedUntil > System.currentTimeMillis()) {
            toast("Too many wrong tries. Wait until " + Store.formatTime(blockedUntil))
            return
        }
        val input = pinInput("Parent PIN")
        val box = LinearLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                if (Store.verifyPin(this, input.text.toString())) onOk() else toast("Wrong PIN")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
