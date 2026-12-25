package com.fatherman.applock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.box
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.panel
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words
import kotlin.concurrent.thread

/** Pick the apps, set the PIN, turn the lock on. */
class MainActivity : Activity() {
    private class Entry(val pkg: String, val name: String, val icon: Drawable)

    private lateinit var store: Store
    private lateinit var top: LinearLayout
    private lateinit var list: ListView
    private var all = listOf<Entry>()
    private var shown = listOf<Entry>()
    private var filter = ""
    private var dialog: AlertDialog? = null
    private var editor: Editor? = null
    /** This screen is showing unlocked right now. */
    private var open = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        Session.load(this)

        top = LinearLayout(this)
        top.orientation = LinearLayout.VERTICAL
        val head = LinearLayout(this)
        head.orientation = LinearLayout.VERTICAL
        head.setPadding(0, dp(18), 0, dp(6))
        head.add(top)
        head.add(words("Apps to lock", 20f, bold = true), 24)
        head.add(words("Tap an app to choose how it opens. Tap \u2606 to keep it at the top.", 14f, Look.DIM), 4)
        val search = EditText(this)
        search.hint = "Search"
        search.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        search.setTextColor(Look.TEXT)
        search.setHintTextColor(Look.DIM)
        search.background = box(Look.SURFACE, 14, Look.EDGE)
        search.setPadding(dp(16), dp(12), dp(16), dp(12))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                filter = s.toString().trim()
                refilter()
            }
        })
        head.add(search, 10)

        list = ListView(this)
        list.setBackgroundColor(Look.BG)
        list.divider = null
        list.clipToPadding = false
        list.setPadding(dp(18), 0, dp(18), dp(32))
        list.isVerticalScrollBarEnabled = false
        list.addHeaderView(head, null, false)
        list.adapter = rows
        list.visibility = View.INVISIBLE
        setContentView(list)
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        // Otherwise the lock could be switched off without passing it.
        if (store.hasPin && store.apps.isNotEmpty() && Session.now() > Session.settingsOpenUntil) {
            closeEditor()
            list.visibility = View.INVISIBLE
            startActivity(LockActivity.intent(this, packageName))
            return
        }
        Session.settingsOpenUntil = Long.MAX_VALUE
        open = true
        list.visibility = View.VISIBLE
        draw()
        editor?.render()
    }

    private fun edit(app: String, name: String) {
        if (!store.hasPin) return choosePin()
        dialog?.dismiss()
        val e = Editor(this, app, name) { closeEditor() }
        editor = e
        setContentView(e.view)
    }

    private fun closeEditor() {
        val e = editor ?: return
        editor = null
        e.close()
        setContentView(list)
        Session.load(this)
        draw()
        rows.notifyDataSetChanged()
        NoteService.live?.sweep()
        // The red banner is at the top.
        if (missing().isNotEmpty()) list.setSelection(0)
    }

    private fun canPost() = getSystemService(NotificationManager::class.java).let {
        it.areNotificationsEnabled() && it.getNotificationChannel("locked")?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun canRead() = getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(this, NoteService::class.java))

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        // Refused for good: Android no longer shows the question, so open the settings page instead.
        val refused = results.any { it != PackageManager.PERMISSION_GRANTED } &&
            permissions.none { shouldShowRequestPermissionRationale(it) }
        if (refused && code == 3) notificationSettings()
        if (refused && (code == 4 || code == 5)) appInfo()
        if (code >= 3) draw()
        editor?.render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val e = editor
        if (e == null) @Suppress("DEPRECATION") super.onBackPressed() else if (!e.back()) closeEditor()
    }

    override fun onStop() {
        super.onStop()
        // Leaving or closing locks it at once. Turning the phone sideways is not leaving.
        if (open && !isChangingConfigurations) Session.settingsOpenUntil = 0
        open = false
    }

    override fun onDestroy() {
        super.onDestroy()
        dialog?.dismiss()
        editor?.close()
    }

    private fun serviceOn(): Boolean {
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return on.split(":").any { it.startsWith("$packageName/") }
    }

    private fun draw() {
        top.removeAllViews()
        val missing = missing()
        if (missing.isNotEmpty()) top.add(banner(missing))
        top.add(words("App Lock", 28f, bold = true), if (missing.isEmpty()) 0 else 16)
        top.add(words("v " + packageManager.getPackageInfo(packageName, 0).versionName, 14f, Look.DIM))
        val ready = store.hasPin && serviceOn()
        val count = store.apps.size
        top.add(words(
            when {
                !ready -> "Not locking yet"
                count == 0 -> "Ready. Pick an app below."
                else -> "On. $count ${if (count == 1) "app" else "apps"} locked."
            }, 16f, if (ready && count > 0) Look.GOOD else Look.DIM
        ), 4)

        if (store.hasPin) top.add(panel {
            add(words("App Lock itself", 18f, bold = true))
            val own = pill("How to open App Lock itself") { edit(packageName, "App Lock") }
            TestHooks.mark(own, "own")
            add(own, 12)
            add(pill("Change PIN") { choosePin() }, 10)
        }, 16)
    }

    /** Something that is not switched on yet, with one action per step. */
    private class Fix(val title: String, val steps: List<String>, val button: String, val go: () -> Unit) {
        var extra: Fix? = null
    }

    private fun missing(): List<Fix> {
        val list = ArrayList<Fix>()
        // Android greys out these two switches for apps installed from a file, until this is done.
        fun grey() = Fix(
            "Is the switch gray?",
            listOf("Tap the switch once.", "Come back to App Lock.", "Tap \"Open App info\".",
                "Tap the three dots at the top right.", "Tap \"Allow restricted settings\".", "Start again at step 1 above."),
            "Open App info"
        ) { appInfo() }

        if (!store.hasPin) list.add(Fix(
            "No PIN yet",
            listOf("Tap \"Choose PIN\".", "Type 4 numbers.", "Tap OK.", "Type the same 4 numbers.", "Tap OK."),
            "Choose PIN"
        ) { choosePin() })

        if (!serviceOn()) list.add(Fix(
            "Accessibility is off, so nothing locks",
            listOf("Tap \"Open Accessibility\".", "Tap \"Installed apps\".", "Tap \"App Lock\".",
                "Turn the switch on.", "Tap \"Allow\".", "Come back to App Lock."),
            "Open Accessibility"
        ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.also { it.extra = grey() })

        if (store.apps.any { store.hidesNotes(it) }) {
            if (!canPost()) list.add(Fix(
                "App Lock can't send notifications",
                listOf("Tap \"Allow sending\".", "Tap \"Allow\"."),
                "Allow sending"
            ) {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
                else notificationSettings()
            })
            if (!canRead()) list.add(Fix(
                "App Lock can't see notifications, so they are not locked",
                listOf("Tap \"Allow seeing\".", "Turn the switch on.", "Tap \"Allow\".", "Tap Back."),
                "Allow seeing"
            ) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, NoteService::class.java).flattenToString()
                ))
            }.also { it.extra = grey() })
        }

        // Ways he picked that the phone can't do right now.
        val used = (store.apps + packageName).flatMap { app -> store.rule(app).groups.flatMap { g -> g.steps.map { it to wayKey(app, g.id) } } }
        fun uses(step: Step) = used.any { it.first == step && !canDo(step, it.second) }
        if (used.any { it.first == Step.CODE } && !has(Manifest.permission.CAMERA)) list.add(Fix(
            "The camera is off, so your code can't be scanned",
            listOf("Tap \"Allow camera\".", "Tap \"While using the app\"."),
            "Allow camera"
        ) { requestPermissions(arrayOf(Manifest.permission.CAMERA), 4) })
        if (used.any { it.first == Step.STEPS } && !has(Manifest.permission.ACTIVITY_RECOGNITION)) list.add(Fix(
            "Step counting is off",
            listOf("Tap \"Allow step counting\".", "Tap \"Allow\"."),
            "Allow step counting"
        ) { requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 5) })
        if (uses(Step.THUMB)) list.add(Fix(
            "No fingerprint is saved on this phone",
            listOf("Tap \"Open security\".", "Tap \"Fingerprints\".", "Add a fingerprint.", "Come back to App Lock."),
            "Open security"
        ) { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) })
        if (uses(Step.PHONE)) list.add(Fix(
            "This phone has no screen lock",
            listOf("Tap \"Open security\".", "Set a screen lock.", "Come back to App Lock."),
            "Open security"
        ) { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) })
        return list
    }

    private fun banner(missing: List<Fix>) = panel {
        background = box(Look.OFF, 22)
        add(words("\u26A0 Not fully set up", 22f, bold = true))
        fun show(f: Fix, top: Int) {
            add(words(f.title, 17f, bold = true), top)
            f.steps.forEachIndexed { i, step -> add(words("${i + 1}. $step", 16f), 4) }
            add(pill(f.button, true) { f.go() }, 10)
            f.extra?.let { show(it, 14) }
        }
        for (f in missing) show(f, 18)
    }

    private fun appInfo() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun notificationSettings() =
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    private fun choosePin(first: String? = null, note: String? = null) {
        dialog?.dismiss()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(16), dp(24), dp(16), dp(24))
        col.background = box(Look.SURFACE, 24)
        col.add(words(if (first == null) "Choose a 4-digit PIN, then press OK" else "Type it again, then press OK", 20f, bold = true).also { it.gravity = Gravity.CENTER })
        if (note != null) col.add(words(note, 15f, Look.BAD).also { it.gravity = Gravity.CENTER }, 6)
        val pad = PinPad(this) {
            when (first) {
                null -> choosePin(it)
                it -> {
                    store.setPin(it)
                    Session.load(this)
                    dialog?.dismiss()
                    draw()
                }
                else -> choosePin(null, "Those didn't match. Start over.")
            }
        }
        col.add(pad, 20)
        val d = AlertDialog.Builder(this).setView(col).create()
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.setOnKeyListener { _, code, e -> e.action == android.view.KeyEvent.ACTION_DOWN && pad.key(code) }
        d.show()
        dialog = d
    }

    private fun loadApps() = thread {
        val pm = packageManager
        // Locking these could hide a phone call or trap the phone behind its own lock.
        val never = setOfNotNull(
            packageName,
            getSystemService(TelecomManager::class.java)?.defaultDialerPackage,
            pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        )
        val locked = store.apps
        val found = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo }
            .filter { it.packageName !in never }
            .distinctBy { it.packageName }
            .map { Entry(it.packageName, it.applicationInfo.loadLabel(pm).toString(), it.applicationInfo.loadIcon(pm)) }
        runOnUiThread {
            all = ordered(found, locked)
            refilter()
        }
    }

    /** Pinned apps first, then locked ones, then by name. */
    private fun ordered(apps: List<Entry>, locked: Set<String> = store.apps): List<Entry> {
        val pinned = store.pinned
        return apps.sortedWith(compareBy({ it.pkg !in pinned }, { it.pkg !in locked }, { it.name.lowercase() }))
    }

    private fun pin(e: Entry) {
        val now = store.pinned
        store.pinned = if (e.pkg in now) now - e.pkg else now + e.pkg
        all = ordered(all)
        refilter()
    }

    private fun refilter() {
        shown = all.filter { it.name.contains(filter, ignoreCase = true) }
        rows.notifyDataSetChanged()
    }

    /** The switch: off unlocks for good, on asks how it should open. */
    private fun toggle(e: Entry) {
        val now = store.apps
        if (e.pkg !in now) return edit(e.pkg, e.name)
        store.apps = now - e.pkg
        NoteService.clear(this, e.pkg)
        Session.load(this)
        draw()
        rows.notifyDataSetChanged()
    }

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()

        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                // The pin star stays at the far left, well away from the switch.
                addView(words("", 24f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(40), dp(48)))
                addView(ImageView(context), LinearLayout.LayoutParams(dp(40), dp(40)).also { it.marginStart = dp(6) })
                val text = LinearLayout(context)
                text.orientation = LinearLayout.VERTICAL
                text.addView(words("", 17f))
                text.addView(words("", 13f, Look.DIM))
                addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also {
                    it.marginStart = dp(14)
                })
                addView(Toggle(context))
            }
            val e = shown[i]
            (row.getChildAt(1) as ImageView).setImageDrawable(e.icon)
            val locked = e.pkg in store.apps
            val text = row.getChildAt(2) as LinearLayout
            (text.getChildAt(0) as TextView).text = e.name
            val how = text.getChildAt(1) as TextView
            how.text = if (locked) store.rule(e.pkg).words() else ""
            how.visibility = if (locked) View.VISIBLE else View.GONE
            val star = row.getChildAt(0) as TextView
            val up = e.pkg in store.pinned
            star.text = if (up) "\u2605" else "\u2606"
            star.setTextColor(if (up) Look.TEXT else Look.DIM)
            star.contentDescription = if (up) "Unpin ${e.name}" else "Pin ${e.name} to the top"
            star.setOnClickListener { pin(e) }
            val switch = row.getChildAt(3) as Toggle
            switch.isOn = locked
            switch.contentDescription = "Lock ${e.name}"
            switch.setOnClickListener { toggle(e) }
            row.setOnClickListener { edit(e.pkg, e.name) }
            return row
        }
    }
}
