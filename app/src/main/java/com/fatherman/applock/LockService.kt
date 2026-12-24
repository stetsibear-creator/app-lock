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
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast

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

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                Session.lockAll()
                uncover()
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
        uncover()
        try {
            unregisterReceiver(screen)
        } catch (_: IllegalArgumentException) {
        }
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (Session.gate.locked.isEmpty()) return
        // The event names the app before its window is listed, which saves a moment.
        val opened = if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = e.packageName?.toString()
            if (pkg != null && pkg in Session.gate.locked && isActivity(pkg, e.className?.toString())) pkg else null
        } else null
        check(opened)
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

    private fun onScreen(): MutableSet<String> {
        val out = HashSet<String>()
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION || w.isInPictureInPictureMode) continue
            w.root?.packageName?.let { out.add(it.toString()) }
        }
        return out
    }

    fun check(opened: String? = null) {
        val gate = Session.gate
        // Alarms and calls that show over the phone's own lock screen are left alone.
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) return uncover()

        val now = Session.now()
        val seen = onScreen()
        if (opened != null) seen.add(opened)
        // A window that was just covered may not be listed yet.
        else if (cover != null && now - coveredAt < 1000) seen.add(coveredApp)
        gate.seen(seen, now)

        val app = seen.firstOrNull { gate.blocked(it) } ?: return uncover()
        if (LockActivity.shownFor == app) return uncover()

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
        main.removeCallbacks(again)
        main.postDelayed(again, 250)
    }

    private val again = Runnable { if (cover != null) check() }

    /** The lock screen is up. If the app is still visible beside it (split screen), leave both. */
    fun lockShown(app: String) {
        uncover()
        launchedAt = 0
        main.postDelayed({
            if (LockActivity.shownFor == app && Session.gate.blocked(app) && app in onScreen()) {
                Toast.makeText(this, "Unlock this app full screen first", Toast.LENGTH_LONG).show()
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        }, 2000)
    }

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
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_lock)
        val size = (120 * resources.displayMetrics.density).toInt()
        v.addView(icon, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        try {
            getSystemService(WindowManager::class.java).addView(v, lp)
            cover = v
            Log.i(TAG, "covered $app")
        } catch (t: Throwable) {
            Log.w(TAG, "no cover", t)
        }
    }

    private fun uncover() {
        main.removeCallbacks(again)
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
