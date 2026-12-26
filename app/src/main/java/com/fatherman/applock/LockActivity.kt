package com.fatherman.applock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PowerManager
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.panel
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words

/** The screen in front of a locked app. */
class LockActivity : Activity() {
    private var app = ""
    private var asked = false
    private var cancel: CancellationSignal? = null
    private var pad: PinPad? = null
    private var message: TextView? = null
    private var rule = Rule.DEFAULT
    private val finished = HashSet<Need>()
    private var doing: Need? = null
    private var minutes: Int? = null
    private var current: Step? = null
    private var challenge: Challenge? = null
    private var touches = 0
    private var pauseDone = false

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
        val store = Store(this)
        rule = store.rule(app).let { if (app == packageName) it else it.active(Session.usedMs(store, app)) }
            .usable { step, group -> canDo(step, wayKey(app, group)) }
        start()
    }

    private fun start() {
        asked = false
        stopAsking()
        finished.clear()
        minutes = null
        touches = 0
        pauseDone = false
        val only = rule.needs.singleOrNull()
        when {
            // A thumbprint, if it is one of the ways, always comes first and listens by itself.
            Step.THUMB in rule.steps -> showThumb()
            quick() && Step.PIN in rule.steps -> showPin()
            only != null && only.step != Step.PHONE -> go(only)
            else -> showList()
        }
    }

    private fun did(step: Step) = Need(step, 0) in finished

    /** Where the settings of a way are saved. */
    private fun key(need: Need) = wayKey(app, rule.home(need))

    /** Any one of PIN, thumbprint or phone lock: no list needed. */
    private fun quick() = rule.groups.size == 1 &&
        rule.steps.all { it == Step.PIN || it == Step.THUMB || it == Step.PHONE }

    /** The top of every screen here: the app and what is being asked. */
    private fun page(build: LinearLayout.() -> Unit) {
        closeChallenge()
        stopAsking()
        pad = null
        message = null
        val own = app == packageName
        val info = try {
            packageManager.getApplicationInfo(app, 0)
        } catch (_: Exception) {
            null
        }
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        col.setPadding(dp(24), dp(24), dp(24), dp(24))
        val icon = ImageView(this)
        if (own) icon.setImageResource(R.mipmap.ic_launcher)
        else if (info != null) icon.setImageDrawable(packageManager.getApplicationIcon(info))
        col.addView(icon, LinearLayout.LayoutParams(dp(72), dp(72)))
        col.add(words(if (own) "App Lock settings" else "${appName()} is locked", 22f, bold = true).also { it.gravity = Gravity.CENTER }, 14)
        // Which step this is, when there is more than one.
        val at = rule.groups.indexOfFirst { !it.met(finished) }
        if (rule.groups.size > 1 && at >= 0 && current != null) {
            col.add(words("Step ${(rule.groups.indexOfFirst { g -> !g.met(finished) && current in g.steps }.takeIf { it >= 0 } ?: at) + 1} of ${rule.groups.size}", 15f, Look.DIM).also { it.gravity = Gravity.CENTER }, 4)
        }
        col.build()

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.defaultFocusHighlightEnabled = false
        scroll.addView(col)
        val all = LinearLayout(this)
        all.orientation = LinearLayout.VERTICAL
        all.setBackgroundColor(Look.BG)
        // Outside the scrolling part, so it stays in view with the keyboard open too.
        if (!own) all.add(usedToday())
        all.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(all)
    }

    /** White, orange once a "needed after some use" time is passed, red at twice that time. */
    private fun usedToday(): TextView {
        val store = Store(this)
        val used = Session.usedMs(store, app)
        val limit = store.rule(app).groups.filter { it.after > 0 }.minOfOrNull { it.after * 60_000L }
        val color = when {
            limit == null || used < limit -> Look.TEXT
            used < limit * 2 -> Look.WARN
            else -> Look.OFF
        }
        val t = words("Used today: ${spent((used / 60_000L).toInt())}", 26f, color, bold = true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(16), dp(20), dp(16), dp(8))
        return t
    }

    private fun LinearLayout.button(label: String, main: Boolean, top: Int, on: () -> Unit) {
        val b = pill(label, main, on)
        TestHooks.mark(b, label)
        add(b, top, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun label(step: Step) = when (step) {
        Step.THUMB -> "Use thumbprint"
        Step.PHONE -> "Use phone lock"
        else -> step.title
    }

    private fun showPin() {
        current = Step.PIN
        page {
            val m = words(if (quick() && Step.THUMB in rule.steps) "Type your PIN and press OK, or use your thumb" else "Type your PIN and press OK", 15f, Look.DIM)
            m.gravity = Gravity.CENTER
            message = m
            add(m, 6)
            val p = PinPad(context) { tryPin(it) }
            pad = p
            add(p, 22)
            var top = 26
            if (quick()) for (s in rule.steps.filter { it != Step.PIN && it != Step.THUMB }) {
                button(label(s), true, top) { ask(s) }
                top = 12
            } else if (rule.needs.size > 1) {
                button("See all steps", false, top) { showList() }
                top = 12
            }
            button("Don't open it", false, top) { leave() }
        }
        showWait()
        if (quick() && Step.THUMB in rule.steps) ask(Step.THUMB)
    }

    private fun showThumb() {
        current = Step.THUMB
        page {
            val m = words("Touch the fingerprint sensor", 16f, Look.DIM)
            m.gravity = Gravity.CENTER
            message = m
            add(m, 8)
            button("Try thumbprint again", false, 26) { ask(Step.THUMB) }
            if (quick()) for (s in rule.steps.filter { it != Step.THUMB }) {
                button(label(s), false, 12) { ask(s) }
            } else if (rule.needs.size > 1) {
                button("Other options", false, 12) { showList() }
            }
            button("Don't open it", false, 12) { leave() }
        }
    }

    private fun showList() {
        current = null
        page {
            val groups = rule.groups
            groups.forEachIndexed { i, g ->
                add(panel {
                    val any = if (g.steps.size > 1) "Any one of these" else null
                    val which = if (groups.size > 1) "Step ${i + 1}" else null
                    val head = listOfNotNull(which, any).joinToString(": ")
                    if (head.isNotEmpty()) add(words(head, 15f, Look.DIM))
                    val over = g.met(finished)
                    for (n in g.needs) {
                        val did = n in finished
                        val b = pill(if (did) "\u2713 ${n.step.title}" else label(n.step), !over) { go(n) }
                        b.isEnabled = !over
                        b.alpha = if (over) 0.55f else 1f
                        TestHooks.mark(b, label(n.step))
                        add(b, 8)
                    }
                }, 14)
            }
            button("Don't open it", false, 22) { leave() }
        }
    }

    private fun go(need: Need) {
        val step = need.step
        when (step) {
            Step.PIN -> showPin()
            Step.THUMB -> {
                showThumb()
                ask(step)
            }
            Step.PHONE -> ask(step)
            else -> {
                current = step
                doing = need
                // Posted, so a screen is never taken down from inside its own text or touch handling.
                val c = challenge(this, step, key(need)) { m -> window.decorView.post { if (current == step && doing == need) complete(need, m) } }
                page {
                    add(c.view, 16)
                    if (rule.needs.size > 1) button("See all steps", false, 22) { showList() }
                    button("Don't open it", false, if (rule.needs.size > 1) 12 else 22) { leave() }
                }
                challenge = c
            }
        }
    }

    private fun complete(step: Step) = complete(Need(step, 0))

    private fun complete(need: Need, picked: Int? = null) {
        if (isFinishing || isDestroyed) return
        finished.add(need)
        if (picked != null) minutes = minOf(picked, minutes ?: picked)
        closeChallenge()
        if (rule.met(finished)) return unlock()
        val next = rule.next(finished)
        // The phone's own lock box opens over the list, so there is something behind it.
        if (next == null || next.step == Step.PHONE) showList()
        if (next != null) go(next)
    }

    private fun closeChallenge() {
        val c = challenge ?: return
        challenge = null
        c.close()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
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
        autoAsk()
    }

    /** Starts listening for a thumb by itself. The phone lock box only comes when asked for. */
    private fun autoAsk() {
        if (!asked && current == Step.THUMB && !did(Step.THUMB)) ask(Step.THUMB)
    }

    override fun onStop() {
        super.onStop()
        shownFor = null
        stopAsking()
        // Kept only while the phone sleeps, so it is still in front on waking.
        if (getSystemService(PowerManager::class.java).isInteractive) finishAndRemoveTask() else start()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (live === this) live = null
        stopAsking()
        closeChallenge()
        message?.removeCallbacks(tick)
    }

    /** The pause he chose before the phone lock box comes. */
    private fun showPause(seconds: Int) {
        current = Step.PHONE
        var left = seconds
        page {
            val m = words("Wait $left seconds", 20f)
            m.gravity = Gravity.CENTER
            add(m, 12)
            val tick = object : Runnable {
                override fun run() {
                    if (current != Step.PHONE || !m.isAttachedToWindow) return
                    if (m.hasWindowFocus()) left--
                    m.text = "Wait $left seconds"
                    if (left > 0) m.postDelayed(this, 1000) else {
                        pauseDone = true
                        ask(Step.PHONE)
                    }
                }
            }
            m.postDelayed(tick, 1000)
            if (rule.needs.size > 1) button("Back", false, 22) { if (quick()) start() else showList() }
            button("Don't open it", false, 12) { leave() }
        }
    }

    private fun ask(step: Step) {
        asked = true
        if (step == Step.PHONE && !pauseDone) {
            val pause = Store(this).num(key(Need(Step.PHONE, 0)), Num.PHONE_PAUSE)
            if (pause > 0) return showPause(pause)
        }
        stopAsking()
        val c = CancellationSignal()
        cancel = c
        if (step == Step.THUMB) return listen(c)
        // Android draws this box itself, with the plain name and icon from the manifest.
        BiometricPrompt.Builder(this)
            .setTitle("Unlock")
            .setSubtitle(if (app == packageName) "Settings" else appName())
            .setConfirmationRequired(false)
            .setAllowedAuthenticators(DEVICE_CREDENTIAL)
            .build()
            .authenticate(c, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                    if (cancel === c) {
                        cancel = null
                        complete(step)
                    }
                }
            })
    }

    /** Thumbprint with no pop-up box, so nothing on screen says which app is doing the locking. */
    @Suppress("DEPRECATION")
    private fun listen(c: CancellationSignal) {
        val reader = getSystemService(FingerprintManager::class.java) ?: return
        reader.authenticate(null, c, 0, object : FingerprintManager.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: FingerprintManager.AuthenticationResult) {
                if (cancel !== c) return
                val need = Store(this@LockActivity).num(key(Need(Step.THUMB, 0)), Num.THUMB_TOUCHES)
                if (++touches >= need) {
                    cancel = null
                    complete(Step.THUMB)
                } else {
                    say("Touched $touches of $need. Lift your thumb and touch again.", Look.TEXT)
                    val next = CancellationSignal()
                    cancel = next
                    window.decorView.postDelayed({ if (cancel === next) listen(next) }, 900)
                }
            }

            override fun onAuthenticationFailed() {
                if (cancel !== c) return
                touches = 0
                say("Not recognized. Try again.", Look.BAD)
            }

            override fun onAuthenticationError(code: Int, text: CharSequence) {
                if (cancel !== c) return
                cancel = null
                if (code != FingerprintManager.FINGERPRINT_ERROR_CANCELED) say(text.toString(), Look.BAD)
            }
        }, null)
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
            complete(Step.PIN)
            return
        }
        Session.wrong++
        if (Session.wrong % Store(this).num(key(Need(Step.PIN, 0)), Num.PIN_TRIES) == 0) {
            Session.waitUntil = Session.now() + Store(this).num(key(Need(Step.PIN, 0)), Num.PIN_WAIT) * 1000L
            showWait()
        } else say("Wrong PIN. Try again.", Look.BAD)
    }

    private fun say(s: String, color: Int) {
        message?.text = s
        message?.setTextColor(color)
    }

    private val tick = Runnable { showWait() }

    /** Five wrong PINs in a row means a 30 second wait. */
    private fun showWait() {
        val left = Session.waitUntil - Session.now()
        val pad = pad ?: return
        val wasWaiting = !pad.isEnabled
        pad.isEnabled = left <= 0
        pad.alpha = if (left <= 0) 1f else 0.35f
        if (left > 0) {
            say("Too many wrong PINs. Wait ${(left + 999) / 1000} seconds.", Look.BAD)
            message?.removeCallbacks(tick)
            message?.postDelayed(tick, 500)
        } else if (wasWaiting) say("Type your PIN and press OK", Look.DIM)
    }

    private fun unlock() {
        cancel = null
        shownFor = null
        val now = Session.now()
        Session.drawAgain(app)
        if (app == packageName) Session.settingsOpenUntil = Long.MAX_VALUE
        else Session.gate.unlock(app, now, minutes?.let { now + it * 60_000L } ?: Long.MAX_VALUE)
        NoteService.clear(this, app)
        LockService.live?.unlocked()
        finishAndRemoveTask()
    }

    private fun leave() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current != null && rule.needs.size > 1 && !quick()) showList() else leave()
    }

    override fun onKeyDown(code: Int, e: KeyEvent) =
        (current == Step.PIN && pad?.key(code) == true) || super.onKeyDown(code, e)

    /** Asks for the thumbprint or phone lock again. */
    fun askAgain() {
        rule.steps.firstOrNull { (it == Step.THUMB || it == Step.PHONE) && !did(it) }?.let { ask(it) }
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
