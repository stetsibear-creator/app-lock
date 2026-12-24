package com.fatherman.applock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PowerManager
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words

/** The screen in front of a locked app. */
class LockActivity : Activity() {
    private var app = ""
    private var asked = false
    private var cancel: CancellationSignal? = null
    private lateinit var pad: PinPad
    private lateinit var message: TextView

    private val allowed = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        live = this
        Session.load(this)
        open(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val before = app
        if (i.getStringExtra(APP) != before) {
            shownFor = null
            open(i)
        }
        if (hasWindowFocus()) shown()
    }

    private fun open(i: Intent) {
        app = i.getStringExtra(APP) ?: ""
        asked = false
        stopAsking()
        val own = app == packageName
        val info = try {
            packageManager.getApplicationInfo(app, 0)
        } catch (_: Exception) {
            null
        }
        val name = info?.let { packageManager.getApplicationLabel(it).toString() } ?: "This app"

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        col.setPadding(dp(24), dp(24), dp(24), dp(24))
        val icon = ImageView(this)
        if (info != null) icon.setImageDrawable(packageManager.getApplicationIcon(info))
        col.addView(icon, LinearLayout.LayoutParams(dp(72), dp(72)))
        col.add(words(if (own) "App Lock settings" else "$name is locked", 22f, bold = true).also { it.gravity = Gravity.CENTER }, 14)
        message = words("Enter your PIN", 15f, Look.DIM)
        message.gravity = Gravity.CENTER
        col.add(message, 6)
        pad = PinPad(this) { tryPin(it) }
        col.add(pad, 22)
        if (canAsk()) col.add(pill("Use thumbprint or phone lock", true) { ask() }, 26, LinearLayout.LayoutParams.WRAP_CONTENT)
        col.add(pill("Don't open it") { leave() }, if (canAsk()) 12 else 26, LinearLayout.LayoutParams.WRAP_CONTENT)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.defaultFocusHighlightEnabled = false
        scroll.addView(col)
        scroll.setBackgroundColor(Look.BG)
        setContentView(scroll)
        showWait()
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) shown()
    }

    private fun shown() {
        // Reached again after the app was already unlocked another way.
        if (app != packageName && !Session.gate.blocked(app, Session.now())) {
            finishAndRemoveTask()
            return
        }
        if (shownFor != app) {
            shownFor = app
            android.util.Log.i(LockService.TAG, "lock screen up for $app")
            LockService.live?.lockShown()
        }
        if (!asked && canAsk()) ask()
    }

    override fun onStop() {
        super.onStop()
        shownFor = null
        stopAsking()
        // Kept only while the phone sleeps, so it is still in front on waking.
        if (getSystemService(PowerManager::class.java).isInteractive) finishAndRemoveTask() else asked = false
    }

    override fun onDestroy() {
        super.onDestroy()
        if (live === this) live = null
        stopAsking()
        message.removeCallbacks(tick)
    }

    private fun canAsk() =
        getSystemService(BiometricManager::class.java).canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS

    private fun ask() {
        asked = true
        stopAsking()
        val c = CancellationSignal()
        cancel = c
        BiometricPrompt.Builder(this)
            .setTitle("Unlock")
            .setSubtitle(if (app == packageName) "App Lock settings" else appName())
            .setAllowedAuthenticators(allowed)
            .setConfirmationRequired(false)
            .build()
            .authenticate(c, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                    if (cancel === c) unlock()
                }
            })
    }

    private fun appName() = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: Exception) {
        "Locked app"
    }

    private fun stopAsking() {
        val c = cancel ?: return
        cancel = null
        c.cancel()
    }

    private fun tryPin(pin: String) {
        if (Store(this).pinIs(pin)) {
            Session.wrong = 0
            unlock()
            return
        }
        Session.wrong++
        if (Session.wrong % 5 == 0) {
            Session.waitUntil = Session.now() + 30_000
            showWait()
        } else say("Wrong PIN. Try again.", Look.BAD)
    }

    private fun say(s: String, color: Int) {
        message.text = s
        message.setTextColor(color)
    }

    private val tick = Runnable { showWait() }

    /** Five wrong PINs in a row means a 30 second wait. */
    private fun showWait() {
        val left = Session.waitUntil - Session.now()
        val wasWaiting = !pad.isEnabled
        pad.isEnabled = left <= 0
        pad.alpha = if (left <= 0) 1f else 0.35f
        if (left > 0) {
            say("5 wrong PINs. Wait ${(left + 999) / 1000} seconds.", Look.BAD)
            message.removeCallbacks(tick)
            message.postDelayed(tick, 500)
        } else if (wasWaiting) say("Enter your PIN", Look.DIM)
    }

    private fun unlock() {
        cancel = null
        shownFor = null
        if (app == packageName) Session.settingsOpenUntil = Long.MAX_VALUE
        else Session.gate.unlock(app, Session.now())
        LockService.live?.unlocked()
        finishAndRemoveTask()
    }

    private fun leave() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()

    override fun onKeyDown(code: Int, e: KeyEvent) = pad.key(code) || super.onKeyDown(code, e)

    /** Asks for the thumbprint or phone lock again. */
    fun askAgain() {
        if (canAsk()) ask()
    }

    companion object {
        private const val APP = "app"

        var live: LockActivity? = null
            private set

        /** The app this screen is covering right now, or null when it is not in front. */
        var shownFor: String? = null
            private set

        fun intent(ctx: Context, app: String): Intent = Intent(ctx, LockActivity::class.java)
            .putExtra(APP, app)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
