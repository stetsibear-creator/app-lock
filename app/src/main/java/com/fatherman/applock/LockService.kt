package com.fatherman.applock

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Watches which app comes to the front. A locked one is covered at once, then the lock screen opens
 * on top of it.
 */
class LockService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var cover: View? = null
    private var coveredApp = ""
    private var coveredAt = 0L
    private var launchedAt = 0L
    private var launchedFor = ""
    private val activities = HashMap<String, Boolean>()

    /** Covered on the tap of its icon, before the app itself has appeared. */
    private var expecting = false
    private var lockUpAt = 0L
    private val patches = HashMap<Int, View>()
    private var names = emptyMap<String, String>()
    private var namesFor = emptySet<String>()
    private val launcher by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                Session.gate.screenOff(Session.now())
                Session.settingsOpenUntil = 0
                unlocked()
            } else check()
        }
    }

    override fun onServiceConnected() {
        live = this
        Session.load(this)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        check()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        live = null
        main.removeCallbacksAndMessages(null)
        unlocked()
        try {
            unregisterReceiver(screen)
        } catch (_: IllegalArgumentException) {
        }
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (Session.gate.locked.isEmpty()) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            closedAll(e)
            return iconTapped(e)
        }
        // The event names the app before its window is listed, which saves a moment.
        val opened = if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = e.packageName?.toString()
            if (pkg != null && pkg in Session.gate.locked && isActivity(pkg, e.className?.toString())) pkg else null
        } else null
        check(opened)
    }

    /** The "Close all" button on the recent apps screen. */
    private fun closedAll(e: AccessibilityEvent) {
        if (e.packageName?.toString() !in recentsOwners()) return
        val said = e.text.map { it?.toString() } + e.contentDescription?.toString()
        if (said.none { it.equals("Close all", true) }) return
        val now = Session.now()
        Session.gate.open(now).filter { Session.gate.swipeLocks(it) }.forEach { Session.gate.swiped(it, now) }
        cards.clear()
    }

    private fun recentsOwners() = setOfNotNull(launcher, "com.android.systemui")

    /** Where each unlocked app's card was on the recent apps screen, 0 is the left edge and 1 the right. */
    private val cards = HashMap<String, Float>()
    private var onRecents = false

    /**
     * Android never says "he swiped this app away", so it is worked out from the recent apps screen:
     * a card that was in the middle and is now gone was swiped.
     */
    private fun readRecents(now: Long) {
        onRecents = false
        val gate = Session.gate
        val watch = gate.open(now).filter { gate.swipeLocks(it) }
        if (watch.isEmpty()) return cards.clear()
        val labels = watch.associateWith { pkg ->
            try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                pkg
            }
        }
        var empty = false
        val here = HashMap<String, Float>()
        val wide = resources.displayMetrics.widthPixels.toFloat()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() in recentsOwners() }
            .forEach { queue.add(it) }
        var left = 600
        val box = Rect()
        while (queue.isNotEmpty() && left-- > 0) {
            val node = queue.removeFirst()
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            if (!node.isVisibleToUser) continue
            val said = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            if (said.any { it.equals("Close all", true) }) onRecents = true
            if (said.any { it.startsWith("No recent", true) }) empty = true
            for ((pkg, name) in labels) {
                if (said.any { it.equals(name, true) || it.startsWith("$name,", true) }) {
                    node.getBoundsInScreen(box)
                    here[pkg] = box.exactCenterX() / wide
                }
            }
        }
        if (empty) {
            cards.keys.forEach { gate.swiped(it, now) }
            cards.clear()
        } else if (onRecents) {
            for ((pkg, x) in cards) if (pkg !in here && x in 0.2f..0.8f) {
                gate.swiped(pkg, now)
                Log.i(TAG, "swiped away $pkg")
            }
            cards.clear()
            cards.putAll(here)
        } else cards.clear()
    }

    /** Opening from an icon: cover first, so not even the opening animation shows the app. */
    private fun iconTapped(e: AccessibilityEvent) {
        if (e.packageName?.toString() != launcher || cover != null) return
        val locked = Session.gate.locked
        if (namesFor != locked) {
            namesFor = locked
            names = locked.mapNotNull { pkg ->
                try {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() to pkg
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }.toMap()
        }
        val said = (e.text.map { it?.toString() } + e.contentDescription?.toString()).filterNotNull()
        // Launchers add to the name when there are notifications: "Name, 3 new" or "Name has 3 notifications".
        val app = names.entries.firstOrNull { (name, _) ->
            said.any { it.equals(name, true) || it.startsWith("$name,", true) || it.startsWith("$name has ", true) }
        }?.value ?: return
        val now = Session.now()
        if (!Session.gate.blocked(app, now)) return
        expecting = true
        cover(app, now)
        main.removeCallbacks(again)
        main.postDelayed(again, 250)
    }

    private fun isActivity(pkg: String, cls: String?): Boolean {
        cls ?: return false
        return activities.getOrPut("$pkg/$cls") {
            try {
                packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    private fun appWindows(): List<Pair<String, AccessibilityWindowInfo>> = windows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        .mapNotNull { w -> w.root?.packageName?.let { it.toString() to w } }

    fun check(opened: String? = null) {
        val gate = Session.gate
        // Alarms and calls that show over the phone's own lock screen are left alone.
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            patch(emptyList())
            return uncover()
        }

        val now = Session.now()
        val open = appWindows()
        val seen = open.mapTo(HashSet()) { it.first }
        if (opened != null) seen.add(opened)
        if (cover != null && expecting) {
            if (coveredApp in seen) expecting = false
            else if (now - coveredAt < 3000) return lookAgain()
        }
        // While screens are changing, an app that was just covered may not be listed.
        if (cover != null && !expecting && (now - coveredAt < 1000 || seen.isEmpty() || seen == setOf(packageName))) {
            seen.add(coveredApp)
        }
        gate.seen(seen, now)
        readRecents(now)

        val app = seen.firstOrNull { gate.blocked(it, now) }
        val lockUp = LockActivity.shownFor
        // Beside the lock screen (split screen, pop-up window) the app's own part gets covered.
        patch(if (lockUp == null || now - lockUpAt < 700) emptyList() else open.filter { gate.blocked(it.first, now) }.map { it.second })
        if (app == null || lockUp == app) {
            uncover()
            if (lockUp != null) lookAgain()
            else if (onRecents) lookAgain(300)
            else if (gate.watching(now)) lookAgain(500)
            else if (gate.open(now).isNotEmpty()) lookAgain(2000)
            return
        }

        cover(app, now)
        if (now - coveredAt > 5000) {
            // The lock screen did not come up. Leave the app instead of trapping him behind the cover.
            Log.w(TAG, "lock screen did not open for $app")
            performGlobalAction(GLOBAL_ACTION_HOME)
            return uncover()
        }
        if (launchedFor != app || now - launchedAt > 1200) {
            launchedFor = app
            launchedAt = now
            startActivity(LockActivity.intent(this, app))
        }
        lookAgain()
    }

    private val again = Runnable {
        if (cover != null || patches.isNotEmpty() || LockActivity.shownFor != null || Session.gate.open(Session.now()).isNotEmpty()) check()
    }

    private fun lookAgain(after: Long = 250) {
        main.removeCallbacks(again)
        main.postDelayed(again, after)
    }

    /** The lock screen is up, so the cover can go. */
    fun lockShown() {
        uncover()
        launchedAt = 0
        lockUpAt = Session.now()
        lookAgain()
    }

    fun unlocked() {
        patch(emptyList())
        uncover()
        watchClock()
        // Watch the app he just opened, so leaving it is never missed.
        if (live != null) lookAgain()
    }

    private val timeUp = Runnable {
        check()
        watchClock()
    }

    /** Wakes up when a picked number of minutes runs out. */
    private fun watchClock() {
        main.removeCallbacks(timeUp)
        val now = Session.now()
        val end = Session.gate.nextEnd(now) ?: return
        main.postDelayed(timeUp, end - now + 100)
    }

    private fun patch(over: List<AccessibilityWindowInfo>) {
        val wm = getSystemService(WindowManager::class.java)
        val ids = over.map { it.id }
        for (id in patches.keys.filter { it !in ids }) wm.removeViewImmediate(patches.remove(id))
        for (w in over) {
            val r = Rect()
            w.getBoundsInScreen(r)
            val old = patches[w.id]
            val lp = (old?.layoutParams as? WindowManager.LayoutParams) ?: overlay()
            if (old != null && lp.x == r.left && lp.y == r.top && lp.width == r.width() && lp.height == r.height()) continue
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = r.left
            lp.y = r.top
            lp.width = r.width()
            lp.height = r.height()
            if (old != null) {
                wm.updateViewLayout(old, lp)
                continue
            }
            val t = TextView(this)
            t.text = "Locked\n\nUnlock it on the other screen, or close this app and open it full screen."
            t.setTextColor(Look.TEXT)
            t.textSize = 16f
            t.gravity = Gravity.CENTER
            t.setPadding(24, 24, 24, 24)
            t.setBackgroundColor(Look.SURFACE)
            t.setOnClickListener { LockActivity.live?.askAgain() }
            wm.addView(t, lp)
            patches[w.id] = t
            Log.i(TAG, "covered part of the screen $r")
        }
    }

    private fun overlay() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE
    ).also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }

    private fun cover(app: String, now: Long) {
        if (cover != null) {
            if (coveredApp != app) {
                coveredApp = app
                coveredAt = now
            }
            return
        }
        coveredApp = app
        coveredAt = now
        val v = FrameLayout(this)
        v.setBackgroundColor(Look.BG)
        try {
            getSystemService(WindowManager::class.java).addView(v, overlay())
            cover = v
            // Drawing it can take a while on a busy phone; count from here.
            coveredAt = Session.now()
            Log.i(TAG, "covered $app" + if (expecting) " on tap" else "")
        } catch (t: Throwable) {
            Log.w(TAG, "no cover", t)
        }
    }

    private fun uncover() {
        expecting = false
        val v = cover ?: return
        cover = null
        try {
            getSystemService(WindowManager::class.java).removeViewImmediate(v)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val TAG = "AppLock"
        var live: LockService? = null
            private set
    }
}
