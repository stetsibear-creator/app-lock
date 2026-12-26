package com.fatherman.applock

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.text.format.DateFormat
import android.widget.ScrollView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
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
    private lateinit var scroll: ScrollView
    private lateinit var appsCard: LinearLayout
    private lateinit var appsTitle: LinearLayout
    private lateinit var appsArrow: TextView
    private lateinit var appsInside: LinearLayout
    private lateinit var appsRows: LinearLayout
    private lateinit var closeTab: View
    private lateinit var bottom: LinearLayout
    private val rowViews = HashMap<String, LinearLayout>()
    /** The "Apps to lock" drop-down. Closed at first. */
    private var appsOpen = false
    private var all = listOf<Entry>()
    private var shown = listOf<Entry>()
    private var filter = ""
    private var dialog: AlertDialog? = null
    private var editor: Editor? = null
    /** This screen is showing unlocked right now. */
    private var open = false
    /** A file he picked, waiting until this screen is unlocked. */
    private var picked: Pair<Int, Uri>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        Session.load(this)

        top = LinearLayout(this)
        top.orientation = LinearLayout.VERTICAL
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

        appsArrow = words("\u25BE", 22f, Look.DIM)
        appsTitle = LinearLayout(this)
        appsTitle.gravity = Gravity.CENTER_VERTICAL
        appsTitle.minimumHeight = dp(48)
        appsTitle.setPadding(dp(8), 0, dp(8), 0)
        appsTitle.addView(words("Apps to lock", 18f, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        appsTitle.addView(appsArrow)
        appsTitle.setOnClickListener { if (appsOpen) closeApps() else openApps() }

        appsRows = LinearLayout(this)
        appsRows.orientation = LinearLayout.VERTICAL
        appsInside = LinearLayout(this)
        appsInside.orientation = LinearLayout.VERTICAL
        appsInside.background = box(Look.BG, 14, Look.EDGE)
        appsInside.setPadding(dp(8), dp(10), dp(8), dp(8))
        appsInside.add(words("Tap an app to choose how it opens. Tap \u2606 to keep it at the top.", 14f, Look.DIM))
        appsInside.add(search, 10)
        appsInside.add(appsRows, 6)

        closeTab = pill("\u25B4 Close") { closeApps() }

        appsCard = panel {
            setPadding(dp(10), dp(8), dp(10), dp(10))
            add(appsTitle)
            add(appsInside, 8)
            add(closeTab, 10, dp(140))
        }
        bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setPadding(dp(18), dp(18), dp(18), dp(32))
        // Takes the focus, so the keyboard does not come up by itself.
        page.isFocusableInTouchMode = true
        page.add(top)
        page.add(appsCard, 16)
        page.add(bottom, 16)
        scroll = ScrollView(this)
        scroll.setBackgroundColor(Look.BG)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(page)
        scroll.visibility = View.INVISIBLE
        showApps()
        setContentView(scroll)
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        // Otherwise the lock could be switched off without passing it.
        if (store.hasPin && store.apps.isNotEmpty() && Session.now() > Session.settingsOpenUntil) {
            closeEditor()
            dialog?.dismiss()
            scroll.visibility = View.INVISIBLE
            Session.pickingFile = false
            startActivity(LockActivity.intent(this, packageName))
            return
        }
        Session.settingsOpenUntil = Long.MAX_VALUE
        Session.pickingFile = false
        open = true
        scroll.visibility = View.VISIBLE
        draw()
        editor?.render()
        Version.check(this) { runOnUiThread { if (open && !isDestroyed) draw() } }
        usePicked()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Opened again from its icon while the file page was up: lock as usual.
        if (Session.pickingFile) {
            Session.pickingFile = false
            Session.settingsOpenUntil = 0
        }
        picked = null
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
        setContentView(scroll)
        Session.load(this)
        draw()
        showRows()
        NoteService.live?.sweep()
        // The red banner is at the top.
        if (missing().isNotEmpty()) scroll.scrollTo(0, 0)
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
        // The phone's file page is part of saving and restoring, so it is not leaving.
        if (open && !isChangingConfigurations && !Session.pickingFile) {
            Session.settingsOpenUntil = 0
            // Next time it starts closed again.
            appsOpen = false
            showApps()
        }
        open = false
    }

    override fun onDestroy() {
        super.onDestroy()
        dialog?.dismiss()
        editor?.close()
        appsTitle.removeCallbacks(lightOff)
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
        val line = LinearLayout(this)
        line.gravity = Gravity.CENTER_VERTICAL
        line.addView(words(Version.label(Version.mine(this), Version.newest(this)), 14f, Look.DIM))
        if (Version.old(Version.mine(this), Version.newest(this))) {
            val update = words("Update", 14f)
            update.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), box(Look.RAISED, 10, Look.EDGE), null)
            update.setPadding(dp(10), dp(3), dp(10), dp(3))
            update.setOnClickListener { download() }
            line.addView(update, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.marginStart = dp(8) })
            val security = words("Security", 14f)
            security.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), box(Look.RAISED, 10, Look.EDGE), null)
            security.setPadding(dp(10), dp(3), dp(10), dp(3))
            security.setOnClickListener {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    tell("Open Settings, then Security and privacy")
                }
            }
            line.addView(security, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.marginStart = dp(8) })
        }
        top.add(line)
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

        bottom.removeAllViews()
        bottom.add(panel {
            add(words("Backup", 18f, bold = true))
            add(pill("Save to a file") { pickFile(SAVE_FILE) }, 12)
            add(pill("Restore from a file") { pickFile(OPEN_FILE) }, 10)
            if (undoFile().exists()) add(pill("Undo restore") { undoRestore() }, 10)
        })
    }

    private fun download() = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Version.download(Version.newest(this)))))
    } catch (_: ActivityNotFoundException) {
        tell("No browser found to download with")
    }

    // ---- Backup ----

    private fun pickFile(code: Int) {
        val pick = if (code == SAVE_FILE) Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "AppLock backup " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date()) + ".json")
        else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        pick.addCategory(Intent.CATEGORY_OPENABLE)
        picked = null
        // Stays unlocked for a short while, to come back from the file page.
        Session.pickingFile = true
        Session.settingsOpenUntil = Session.now() + PICK_MS
        try {
            @Suppress("DEPRECATION") startActivityForResult(pick, code)
        } catch (_: ActivityNotFoundException) {
            Session.pickingFile = false
            Session.settingsOpenUntil = Long.MAX_VALUE
            tell("Couldn't open your files")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (result == RESULT_OK && (code == SAVE_FILE || code == OPEN_FILE)) picked = code to uri
    }

    /** Only ever runs while unlocked. */
    private fun usePicked() {
        val (code, uri) = picked ?: return
        picked = null
        if (code == SAVE_FILE) return saveTo(uri)
        val saved = readFrom(uri)?.let { Backup.read(it) } ?: return tell("Not an App Lock backup. Nothing changed.")
        val at = Date(saved.at)
        val date = DateFormat.getMediumDateFormat(this).format(at) + ", " + DateFormat.getTimeFormat(this).format(at)
        confirm("Restore this backup?", "Saved $date", saved.settings, "Restore") { restore(saved.settings) }
    }

    private fun saveTo(uri: Uri) {
        val text = Backup.write(store.everything(), System.currentTimeMillis())
        val done = try {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            readFrom(uri) == text
        } catch (_: Exception) {
            false
        }
        tell(if (done) "Saved" else "Couldn't save the file")
    }

    /** The text of a file, or null if it can't be read or is far too big to be a backup. */
    private fun readFrom(uri: Uri): String? = try {
        contentResolver.openInputStream(uri)!!.use { input ->
            val out = ByteArrayOutputStream()
            val some = ByteArray(8192)
            while (out.size() <= MOST_BYTES) {
                val n = input.read(some)
                if (n < 0) break
                out.write(some, 0, n)
            }
            if (out.size() > MOST_BYTES) null else out.toString("UTF-8")
        }
    } catch (_: Exception) {
        null
    }

    /** The settings from before the last restore. */
    private fun undoFile() = File(filesDir, "before-restore.json")

    private fun restore(file: Map<String, Any>) {
        // Keep what is there now first, so it can be put back.
        val keep = Backup.write(store.everything(), System.currentTimeMillis())
        try {
            val part = File(filesDir, "before-restore.part")
            part.writeText(keep)
            if (!part.renameTo(undoFile())) throw IOException()
        } catch (_: IOException) {
            return tell("Couldn't restore. Nothing changed.")
        }
        apply(file, "Restored")
    }

    private fun undoRestore() {
        val saved = try {
            Backup.read(undoFile().readText())
        } catch (_: IOException) {
            null
        } ?: return tell("Couldn't undo. Nothing changed.")
        confirm("Undo restore?", "Goes back to how it was before", saved.settings, "Undo restore") {
            if (apply(saved.settings, "Undone")) undoFile().delete()
            draw()
        }
    }

    private fun apply(file: Map<String, Any>, said: String): Boolean {
        val had = store.apps
        val done = store.restore(file, neverLock())
        Session.load(this)
        val now = store.apps
        for (app in had + now) if (app !in now || !store.hidesNotes(app)) NoteService.clear(this, app)
        NoteService.live?.sweep()
        all = ordered(all)
        refilter()
        draw()
        // The red banner is at the top.
        if (missing().isNotEmpty()) scroll.scrollTo(0, 0)
        tell(if (done) said else "Couldn't save the change")
        return done
    }

    /** Asks before settings are replaced, and says in red which locks that changes. */
    private fun confirm(title: String, about: String, file: Map<String, Any>, yes: String, go: () -> Unit) {
        dialog?.dismiss()
        val now = store.everything()
        val next = store.afterRestoring(file, neverLock())
        val locked = store.apps
        val kept = (next["apps"] as Set<*>)
        val off = locked.filter { it !in kept }
        val changed = (locked.filter { it in kept } + packageName).filter { Backup.differs(it, now, next) }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.background = box(Look.SURFACE, 24)
        col.setPadding(dp(20), dp(20), dp(20), dp(16))
        col.add(words(title, 18f, bold = true))
        col.add(words(about, 16f), 8)
        col.add(words("This replaces your App Lock settings.", 16f, Look.OFF, bold = true), 12)
        if (off.isNotEmpty()) col.add(words("No longer locked: " + off.joinToString(", ") { nameOf(it) }, 16f, Look.OFF), 8)
        if (changed.isNotEmpty()) col.add(words("Lock changes: " + changed.joinToString(", ") { nameOf(it) }, 16f, Look.OFF), 8)
        val buttons = LinearLayout(this)
        val d = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(col) }).create()
        val ok = pill(yes, true) {
            d.dismiss()
            if (open) go()
        }
        ok.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), box(Look.SAVE, 26), null)
        buttons.addView(pill("Cancel") { d.dismiss() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(ok, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = dp(8) })
        col.add(buttons, 16)
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        dialog = d
    }

    private fun nameOf(pkg: String) = if (pkg == packageName) "App Lock" else try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        "a removed app"
    }

    private fun tell(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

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

    /** Locking these could hide a phone call or trap the phone behind its own lock. */
    private fun neverLock() = setOfNotNull(
        packageName,
        getSystemService(TelecomManager::class.java)?.defaultDialerPackage,
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    )

    private fun loadApps() = thread {
        val pm = packageManager
        val never = neverLock()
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
        showRows()
    }

    // ---- The "Apps to lock" drop-down ----

    private fun openApps() {
        appsOpen = true
        showApps()
    }

    /** Glides up to the title first and only then folds the list away, so nothing jumps. */
    private fun closeApps() {
        val page = scroll.getChildAt(0)
        val folded = appsInside.height + dp(8) + if (closeTab.visibility == View.VISIBLE) closeTab.height + dp(10) else 0
        val lowest = maxOf(0, page.height - folded - scroll.height)
        val to = minOf(scroll.scrollY, maxOf(0, appsCard.top - dp(8)), lowest)
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        val glide = ObjectAnimator.ofInt(scroll, "scrollY", scroll.scrollY, to).setDuration(if (to == scroll.scrollY) 0L else 300L)
        glide.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                appsOpen = false
                showApps()
                flashTitle()
            }
        })
        glide.start()
    }

    private fun showApps() {
        appsArrow.text = if (appsOpen) "\u25B4" else "\u25BE"
        appsTitle.contentDescription = "Apps to lock, " + if (appsOpen) "open" else "closed"
        appsInside.visibility = if (appsOpen) View.VISIBLE else View.GONE
        closeTab.visibility = View.GONE
        showRows()
    }

    private val lightOff = Runnable { appsTitle.background = null }

    private fun flashTitle() {
        appsTitle.removeCallbacks(lightOff)
        appsTitle.background = box(Look.RAISED, 14, Look.EDGE)
        appsTitle.postDelayed(lightOff, 2500)
    }

    private fun showRows() {
        if (!appsOpen) return
        appsRows.removeAllViews()
        for (e in shown) appsRows.add(row(e))
        // A close tab at the bottom only when the card is taller than 3/4 of the screen.
        appsCard.post {
            val tall = appsOpen && appsInside.height + appsTitle.height > resources.displayMetrics.heightPixels * 3 / 4
            closeTab.visibility = if (tall) View.VISIBLE else View.GONE
        }
    }

    /** The switch: off unlocks for good, on asks how it should open. */
    private fun toggle(e: Entry) {
        val now = store.apps
        if (e.pkg !in now) return edit(e.pkg, e.name)
        store.apps = now - e.pkg
        NoteService.clear(this, e.pkg)
        Session.load(this)
        draw()
        showRows()
    }

    private companion object {
        const val SAVE_FILE = 10
        const val OPEN_FILE = 11
        /** How long the file page may take before App Lock asks to be unlocked again. */
        const val PICK_MS = 2 * 60_000L
        const val MOST_BYTES = 5_000_000
    }

    private fun row(e: Entry): View {
        val row = rowViews.getOrPut(e.pkg) { LinearLayout(this@MainActivity).apply {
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
        } }
        (row.getChildAt(1) as ImageView).setImageDrawable(e.icon)
        val locked = e.pkg in store.apps
        val text = row.getChildAt(2) as LinearLayout
        (text.getChildAt(0) as TextView).text = e.name
        val how = text.getChildAt(1) as TextView
        how.text = if (locked) store.words(e.pkg) else ""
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
