package com.fatherman.applock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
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
        // The panel asking for notification access is at the top.
        if (notesNeeded()) list.setSelection(0)
    }

    private fun canPost() = getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    private fun canRead() = getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(this, NoteService::class.java))

    private fun notesNeeded() = store.apps.any { store.hidesNotes(it) } && !(canPost() && canRead())

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        // Refused before, so Android no longer shows the question: open the settings page instead.
        if (code == 3 && !canPost()) startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        if (code == 3) draw()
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
        top.add(words("App Lock", 28f, bold = true))
        top.add(words("Version " + packageManager.getPackageInfo(packageName, 0).longVersionCode, 14f, Look.DIM))
        val on = serviceOn()
        val ready = store.hasPin && on
        val count = store.apps.size
        top.add(words(
            when {
                !ready -> "Not locking yet"
                count == 0 -> "Ready. Pick an app below."
                else -> "On. $count ${if (count == 1) "app" else "apps"} locked."
            }, 16f, if (ready && count > 0) Look.GOOD else Look.DIM
        ), 4)

        if (!store.hasPin) top.add(panel {
            add(words("1. Choose a 4-digit PIN", 18f, bold = true))
            add(words("It is asked instead whenever a way you picked can't be used on this phone.", 15f, Look.DIM), 4)
            add(pill("Choose PIN", true) { choosePin() }, 12)
        }, 16)
        if (!on) top.add(panel {
            add(words("2. Let App Lock see which app opens", 18f, bold = true))
            add(words("Open the settings, find App Lock and turn it on. On Samsung phones it is usually under Installed apps.", 15f, Look.DIM), 4)
            add(pill("Open Accessibility settings", true) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, 12)
            add(words("Is the switch gray or blocked? Try it once, then open App info, tap the three dots at the top right and choose \"Allow restricted settings\".", 15f, Look.DIM), 12)
            add(pill("Open App info") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }, 10)
        }, 16)

        if (notesNeeded()) top.add(panel {
            add(words("Notifications are not locked yet", 18f, bold = true))
            add(words("App Lock needs both of these to show only the app's name.", 15f, Look.DIM), 4)
            if (!canPost()) add(pill("Let App Lock send notifications", true) {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }, 12)
            if (!canRead()) add(pill("Let App Lock see notifications", true) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this@MainActivity, NoteService::class.java).flattenToString()
                ))
            }, 10)
        }, 16)

        if (store.hasPin) top.add(panel {
            add(words("App Lock itself", 18f, bold = true))
            val own = pill("How to open App Lock itself") { edit(packageName, "App Lock") }
            TestHooks.mark(own, "own")
            add(own, 12)
            add(pill("Change PIN") { choosePin() }, 10)
        }, 16)
    }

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
