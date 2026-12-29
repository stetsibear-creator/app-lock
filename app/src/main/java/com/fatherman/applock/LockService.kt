package com.fatherman.applock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Choreographer
import android.view.Gravity
import android.view.SurfaceControl
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.abs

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
    private val store by lazy { Store(this) }
    private var names = emptyMap<String, String>()
    private var namesFor = emptySet<String>()
    private val launcher by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                Session.gate.screenOff(Session.now())
                stopCounting()
                lockNotes()
                Session.settingsOpenUntil = 0
                unlocked()
            } else check()
        }
    }

    override fun onServiceConnected() {
        live = this
        Session.load(this)
        if (Build.VERSION.SDK_INT >= 34) seals = Seals(this).also { 
            val full = screenArea().let { r -> Size(r.width(), r.height()) }
            it.prepare(full, true)
            it.prepare(full, false)
            sprites = Sprites(this, main, worker)
            riders = Sprites(this, main, worker)
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        check()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        live = null
        main.removeCallbacksAndMessages(null)
        stopCounting()
        shade(emptyList())
        unlocked()
        seals?.takeAll()
        seals = null
        pictures.clear()
        glideUntil = 0
        sprites?.keepOnly(emptySet())
        sprites = null
        riders?.keepOnly(emptySet())
        riders = null
        try {
            unregisterReceiver(screen)
        } catch (_: IllegalArgumentException) {
        }
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        Session.newDay(this)
        if (Session.gate.locked.isEmpty() && Session.limits.isEmpty()) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // Cards or home screen pages are moving: a box can't keep up, so take it away until they stop.
            if (e.packageName?.toString() in recentsOwners()) {
                scrolledAt = Session.now()
                moving()
                // Reading the screen at every step of a slide piles up and makes the box late.
                main.removeCallbacks(stopped)
                main.postDelayed(stopped, 60)
            }
            return
        }
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            stopGliding()
            leaving(e)
            if (onRecents && e.packageName?.toString() == launcher) tappedAt = Session.now()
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

    private var seals: Seals? = null

    /** When the page was really in place inside an app. */
    private val pageAt = HashMap<String, Long>()

    private class Front(val app: String, val window: Int, val size: Size)

    /** Windows of the apps on his list that were on screen at the last look. */
    private var fronts = emptyList<Front>()
    private var alone = emptySet<String>()
    private var leavingUntil = 0L
    private val goneAt = HashMap<String, Long>()

    /**
     * The window's own size. Its place on the screen won't do: while it opens or closes, that is
     * the shrunken size of the animation.
     */
    private fun realSize(w: AccessibilityWindowInfo, screen: Rect): Size {
        val own = Rect()
        w.root?.getBoundsInWindow(own)
        val wide = own.right
        val tall = own.bottom
        return when {
            wide <= 1 || tall <= 1 -> Size(screen.width(), screen.height())
            // Full screen, whether or not it counts the bars at the top and bottom.
            wide > screen.width() * 0.95f && tall > screen.height() * 0.8f ->
                Size(maxOf(wide, screen.width()), maxOf(tall, screen.height()))
            else -> Size(wide, tall)
        }
    }

    /**
     * The last screen of apps that are not locked, by app. Kept in memory only, and thrown away the
     * moment the app locks. The recent apps screen shows it over the dark page saved by Android.
     */
    private val pictures = HashMap<String, Bitmap>()
    private val worker by lazy { Executors.newSingleThreadExecutor() }

    private fun seal(f: Front, word: Boolean) {
        pageAt.remove(f.app)
        seals?.put(f.app, f.window, f.size, word) {
            pageAt[f.app] = Session.now()
            if (cover != null) lookAgain(PAGE_MS)
        }
    }

    /** He is leaving these while they are still unlocked: keep a picture, then put the dark page in. */
    private fun sealLeaving(left: List<Front>) {
        for (f in left) {
            val word = Session.gate.leaveLocks(f.app)
            val biggest = left.filter { it.app == f.app }.maxByOrNull { it.size.width * it.size.height }
            // The app handles these in order, so the picture is taken without the page.
            if (!word && f === biggest) shoot(f, true)
            seal(f, word)
        }
    }

    /**
     * Keeps a picture of the app's screen. [leaving]: the dark page is about to go in, so make sure
     * the picture is not one of that page. The one from a moment before is kept then.
     */
    private fun shoot(f: Front, leaving: Boolean) {
        takeScreenshotOfWindow(f.window, worker, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val image = try {
                    shot.hardwareBuffer.use { Bitmap.wrapHardwareBuffer(it, shot.colorSpace) }?.takeIf { !leaving || !isPage(it) }
                } catch (t: Throwable) {
                    Log.w(TAG, "no picture of ${f.app}", t)
                    null
                } ?: return
                main.post {
                    if (image.height > image.width && f.app in Session.gate.open(Session.now())) {
                        pictures[f.app] = image
                        if (leaving) lookAgain(50)
                    }
                }
            }

            // Apps that forbid pictures, like banks, stay a dark page.
            override fun onFailure(code: Int) {
                Log.i(TAG, "no picture of ${f.app}: $code")
            }
        })
    }

    /** Nearly all of it is the dark page's color. */
    private fun isPage(image: Bitmap): Boolean {
        val b = image.copy(Bitmap.Config.ARGB_8888, false) ?: return true
        val page = Look.SURFACE
        var same = 0
        for (x in 1..12) for (y in 1..24) {
            val c = b.getPixel(b.width * x / 13, b.height * y / 25)
            if (abs(Color.red(c) - Color.red(page)) < 3 && abs(Color.green(c) - Color.green(page)) < 3 && abs(Color.blue(c) - Color.blue(page)) < 3) same++
        }
        return same > 12 * 24 * 97 / 100
    }

    private val shotAt = HashMap<String, Long>()

    /** Since when each app has been in front, with nothing else going on. */
    private val frontSince = HashMap<String, Long>()

    /** How much of the top of an app its card leaves out: the status bar. */
    private fun cardSkip(): Float {
        val m = getSystemService(WindowManager::class.java).maximumWindowMetrics
        return m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top / m.bounds.height().toFloat()
    }

    /** Home or recent apps was pressed: seal the app before Android takes its picture. */
    private fun leaving(e: AccessibilityEvent) {
        val s = seals ?: return
        if (fronts.isEmpty() || e.packageName?.toString() != "com.android.systemui") return
        val said = (e.text.map { it?.toString() } + e.contentDescription?.toString()).filterNotNull().map { it.trim().lowercase() }
        if (said.none { it in LEAVE || it.startsWith("recent") } && !panelDown()) return
        val now = Session.now()
        val (shut, left) = fronts.filter { !s.has(it.window, it.size) }.partition { Session.gate.blocked(it.app, now) }
        shut.forEach { seal(it, true) }
        sealLeaving(left)
        leavingUntil = now + 600
        lookAgain(100)
    }

    private val overtook = HashSet<String>()

    /** Apps with an icon, so not the system's share, permission or file pop-ups. */
    private val withIcon by lazy {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .mapTo(HashSet()) { it.activityInfo.packageName }
    }

    /** Another app fills the screen above this one. */
    private fun overtaken(app: String, open: List<Pair<String, AccessibilityWindowInfo>>, screen: Rect): Boolean {
        val mine = open.filter { it.first == app }.maxOfOrNull { it.second.layer } ?: return false
        return open.any { (pkg, w) ->
            val r = Rect().also { w.getBoundsInScreen(it) }
            pkg != app && pkg != launcher && pkg in withIcon && w.layer > mine &&
                r.width() > screen.width() * 0.9f && r.height() > screen.height() * 0.8f
        }
    }

    /**
     * Keeps "Locked" inside apps that are locked or being left, and takes it out as soon as
     * an app he may use is in front.
     */
    private fun sealing(open: List<Pair<String, AccessibilityWindowInfo>>, now: Long) {
        val s = seals ?: return
        val gate = Session.gate
        // Nothing listed: something lies over everything for a moment.
        if (open.isEmpty()) return
        val screen = screenArea()
        // Apps whose preview may be seen are left alone.
        fronts = open.filter { it.first in gate.locked && store.hidesPreview(it.first) }.map { (app, w) -> Front(app, w.id, realSize(w, screen)) }
        // A permission pop-up over a locked app is its own window, and lands in the app's preview too.
        val asking = fronts.firstOrNull { gate.blocked(it.app, now) }?.app
            ?: coveredApp.takeIf { now - coveredAt < 5000 && it in gate.locked && gate.blocked(it, now) && store.hidesPreview(it) }
        if (asking != null) fronts = fronts + open.filter { it.first.endsWith("permissioncontroller") }
            .map { (_, w) -> Front(asking, w.id, realSize(w, screen)) }
        val here = fronts.mapTo(HashSet()) { it.app }
        val away = onRecents || open.any { it.first == launcher }
        // A window that can't be read yet may be the home screen, so don't take it for being back in the app.
        val unclear = !away && s.any() && windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root == null }
        frontSince.keys.retainAll(if (away) emptySet() else here)
        overtook.retainAll { it in here && overtaken(it, open, screen) }
        for (app in here) {
            val shut = gate.blocked(app, now)
            if (shut) {
                // Back on screen, maybe with a new window surface.
                // The new page replaces the old one with no gap between them.
                val returned = goneAt.remove(app) != null
                fronts.filter { it.app == app && (returned || !s.has(it.window, it.size)) }.forEach { seal(it, true) }
            } else if (overtaken(app, open, screen) && overtook.add(app)) {
                // Another app is opening on top, by a link for example. Its first moment is the last chance.
                if (app in alone) {
                    sealLeaving(fronts.filter { it.app == app && !s.has(it.window, it.size) })
                    leavingUntil = now + 700
                }
            } else if (away) {
                // Only when leaving. An app that is just opening must not flash "Locked".
                if (app in alone) sealLeaving(fronts.filter { it.app == app && !s.has(it.window, it.size) })
            } else {
                val since = frontSince.getOrPut(app) { now }
                // Never leave him looking at the dark page for long, whatever is unclear.
                val back = now - since >= if (unclear) 700 else 150
                if (now >= leavingUntil && (back || app !in s.apps())) {
                    if (app in s.apps()) shotAt[app] = now
                    s.take(app)
                    // Always have a fresh picture ready for when he leaves.
                    if (now - since > 400 && now - (shotAt[app] ?: 0) > 1500 && !gate.leaveLocks(app)) {
                        shotAt[app] = now
                        fronts.filter { it.app == app }.maxByOrNull { it.size.width * it.size.height }?.let { shoot(it, false) }
                    }
                }
            }
            goneAt.remove(app)
        }
        alone = if (away) alone.intersect(here) else here
        for (app in s.apps()) if (app !in here) {
            val since = goneAt.getOrPut(app) { now }
            // The recent apps screen can show a window live, so a locked app keeps its page until unlocked.
            if (gate.blocked(app, now) && store.hidesPreview(app)) continue
            // The picture has been taken by now. On the recent apps screen the window itself may still be shown.
            if (!onRecents && now - since > 1000) {
                s.take(app)
                goneAt.remove(app)
            }
        }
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

    /** An unlocked app's card on the recent apps screen, followed to tell when he swipes it away. */
    private class Card(var bottom: Int, var width: Int) {
        /** Where its bottom edge is when the card stands still. */
        var rest: Int? = null
        var up = false
        var goneAt = 0L
    }

    private val cards = HashMap<String, Card>()
    private var scrolledAt = 0L
    private var tappedAt = 0L

    /**
     * Works out swipes, since Android never says "he swiped this app away". A card also vanishes when
     * he taps it, slides past it or goes home, so only one that was pushed up first counts.
     */
    private fun followCards(here: Map<String, Rect>, others: Boolean, nothing: Boolean, now: Long) {
        val gate = Session.gate
        val open = gate.open(now).filter { gate.swipeLocks(it) }
        val each = cards.entries.iterator()
        while (each.hasNext()) {
            val (pkg, c) = each.next()
            if (pkg in here) continue
            if (c.goneAt == 0L) c.goneAt = now
            // Too quick to be seen going up: still gone a moment later, with nothing else to explain it.
            val untouched = scrolledAt < c.goneAt - 300 && tappedAt < c.goneAt - 1000
            val swiped = c.up || (nothing && untouched) || (onRecents && others && untouched && now - c.goneAt > 800)
            if (swiped) {
                gate.swiped(pkg, now)
                Log.i(TAG, "swiped away $pkg")
            }
            if (swiped || !onRecents || !untouched) each.remove()
        }
        if (!onRecents) return cards.clear()
        val tall = screenArea().height()
        for ((pkg, at) in here) if (pkg in open) {
            val c = cards.getOrPut(pkg) { Card(at.bottom, at.width()) }
            c.goneAt = 0
            val still = abs(at.bottom - c.bottom) < 3 && abs(at.width() - c.width) < 3
            val rest = c.rest
            if (still && (rest == null || at.bottom > rest)) c.rest = at.bottom
            c.up = rest != null && rest - at.bottom > tall / 20
            c.bottom = at.bottom
            c.width = at.width()
        }
    }

    private var onRecents = false
    private val shades = ArrayList<CoverView>()

    private val appNames by lazy {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .flatMapTo(HashSet()) {
                // The name on the home screen can differ from the app's overall name.
                listOf(it.activityInfo.applicationInfo.loadLabel(packageManager), it.loadLabel(packageManager)).map { n -> n.toString().lowercase() }
            }
    }

    private fun screenArea() = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds

    /**
     * Reads the recent apps screen. Returns the parts to draw over: "Locked" for each app that is
     * locked right now, and the real picture for each one that is not.
     */
    private fun readRecents(now: Long): List<Cover> {
        onRecents = false
        val before = tracks
        tracks = emptyList()
        val rode = riding
        riding = emptyList()
        val gate = Session.gate
        if (gate.locked.isEmpty()) {
            cards.clear()
            return emptyList()
        }
        val roots = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() in recentsOwners() }
        val labels = gate.locked.associateWith { pkg ->
            try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                pkg
            }
        }
        var empty = false
        // Each card's box, with the smallest thing on it that carries the app's name: its icon.
        val every = HashMap<Rect, Rect>()
        val here = HashMap<String, Rect>()
        val hide = LinkedHashMap<Rect, Pair<AccessibilityNodeInfo, String>>()
        val nodes = HashMap<Rect, AccessibilityNodeInfo>()
        // The node that carries the app's name, the smallest one on its card.
        val named = HashMap<String, Pair<AccessibilityNodeInfo, Rect>>()
        // Cards of locked apps that go by a made-up name, whose real icon gets the fake picture.
        val masks = LinkedHashMap<Rect, Triple<AccessibilityNodeInfo, Disguise.Look, String>>()
        val screen = screenArea()
        val wide = screen.width()
        val tall = screen.height()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        // Android keeps old positions of things that were sliding. Throw those away first.
        if (roots.isNotEmpty() && Build.VERSION.SDK_INT >= 33) clearCache()
        roots.forEach { queue.add(it) }
        var left = 1500
        while (queue.isNotEmpty() && left-- > 0) {
            val node = queue.removeFirst()
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            if (!node.isVisibleToUser) continue
            val said = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            if (said.any { it.equals("Close all", true) }) onRecents = true
            if (said.any { it.startsWith("No recent", true) }) empty = true
            if (said.any { it.lowercase().substringBefore(',') in appNames }) {
                val at = Rect()
                node.getBoundsInScreen(at)
                cardAround(node, wide, tall)?.let { (n, card) ->
                    val known = every[card]
                    if (known == null || at.width() < known.width()) every[card] = at
                    nodes[card] = n
                }
            }
            for ((pkg, name) in labels) {
                if (said.any { it.equals(name, true) || it.startsWith("$name,", true) }) {
                    val (n, card) = cardAround(node, wide, tall) ?: continue
                    here[pkg] = card
                    val at = Rect().also { node.getBoundsInScreen(it) }
                    if (named[pkg].let { it == null || at.width() < it.second.width() }) named[pkg] = node to at
                    if ((gate.blocked(pkg, now) || pkg in pictures) && store.hidesPreview(pkg)) hide.putIfAbsent(card, n to pkg)
                    if (gate.blocked(pkg, now)) Disguise.of(this, pkg)?.let { masks.putIfAbsent(card, Triple(n, it, pkg)) }
                }
            }
        }
        // The home screen app can go on listing the cards after he is back in an app. Whoever has the
        // focus settles it, so nothing drawn for the cards is ever left lying over an app.
        val front = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?.root?.packageName?.toString()
        if (front != null && front !in recentsOwners()) onRecents = false
        followCards(here, every.isNotEmpty(), empty && every.isEmpty(), now)
        if (!onRecents || empty) return emptyList()
        track(before, here, nodes, named, labels, wide)
        val shapes = every.mapValues { (card, name) -> picture(card, name, wide) }
        // Cards are stacked: each one lies on top of the one to its left. Only cover what shows.
        val icons = masks.mapNotNull { (card, what) ->
            val (node, look, pkg) = what
            val icon = (shapes[card] ?: picture(card, card, wide)).icon.at
            // Slightly bigger than the real icon, so none of its edge shows.
            val at = Rect(icon).apply { inset(-dp(2f).toInt(), -dp(2f).toInt()) }
            val area = Rect(at)
            // The next card lies on top of this one.
            shapes.keys.filter { it != card && it.left > card.left + wide / 20 }.minByOrNull { it.left }
                ?.let { area.right = minOf(area.right, it.left) }
            if (!area.intersect(0, 0, wide, tall) || area.width() < 3) return@mapNotNull null
            anchors.add(node to card)
            val badge = badges.getOrPut("${look.picture}/${look.style}/${at.width()}") {
                Disguise.draw(this, look.picture, look.style, at.width())
            }
            // The same picture, ready to ride along while the cards move.
            riders?.let { r ->
                r.prepare(pkg, badge)
                val name = named[pkg]?.first?.let { it.text ?: it.contentDescription }?.toString() ?: return@let
                val next = nodes.keys.filter { it.left > card.left + wide / 20 }.minByOrNull { it.left }
                riding = riding + Rider(
                    pkg, name, named.getValue(pkg).first, node, nodes[next], card.width(), card.height(),
                    at.top - card.top, at.width(), rode.firstOrNull { it.app == pkg }?.x
                )
            }
            Cover(area, at, 0f, badge = badge)
        }
        return icons + hide.mapNotNull { (card, what) ->
            val (node, pkg) = what
            val mine = shapes[card] ?: picture(card, card, wide)
            val over = shapes.filterKeys { it != card && it.left > card.left + wide / 20 && it.left < card.right }.values
            val holes = listOf(mine.icon) + over.flatMap { listOf(Hole(it.at, it.round), it.icon) }
            val area = Rect(mine.at)
            // The next card's corners are round, and this one shows behind them.
            over.minByOrNull { it.at.left }?.let { area.right = minOf(area.right, (it.at.left + it.round).toInt()) }
            if (!area.intersect(0, 0, wide, tall) || area.width() < 3) return@mapNotNull null
            anchors.add(node to card)
            // A little smaller than the picture, so it never touches anything beside it.
            val spare = dp(2f).toInt()
            Cover(
                area, Rect(mine.at).apply { inset(spare, spare) }, mine.round,
                holes.map { Hole(Rect(it.at).apply { inset(-spare, -spare) }, it.round + spare) }, mine.slant,
                pictures[pkg]?.takeIf { !gate.blocked(pkg, now) }?.let { Picture(it, mine.at, cardSkip()) }
            )
        }
    }

    /** Drawn once each, so an unchanged screen gives equal boxes. */
    private val badges = HashMap<String, Bitmap>()

    /** An unlocked app's card, and what is needed to follow it. */
    private class Track(
        val app: String, val name: String, val label: AccessibilityNodeInfo, val card: AccessibilityNodeInfo,
        val next: AccessibilityNodeInfo?, var x: Float?
    )

    private var tracks = emptyList<Track>()

    /** A fake icon, and the card it sits on. */
    private class Rider(
        val app: String, val name: String, val label: AccessibilityNodeInfo, val card: AccessibilityNodeInfo,
        val next: AccessibilityNodeInfo?, val wide: Int, val tall: Int, val down: Int, val size: Int, var x: Float?
    )

    private var riding = emptyList<Rider>()
    private var riders: Sprites? = null
    private var sprites: Sprites? = null
    private var glideUntil = 0L
    private var gliding = false
    private var covered = 0

    private fun track(
        before: List<Track>, here: Map<String, Rect>, nodes: Map<Rect, AccessibilityNodeInfo>,
        named: Map<String, Pair<AccessibilityNodeInfo, Rect>>, labels: Map<String, String>, wide: Int
    ) {
        val s = sprites ?: return
        val now = Session.now()
        tracks = here.mapNotNull { (pkg, card) ->
            val image = pictures[pkg] ?: return@mapNotNull null
            if (Session.gate.blocked(pkg, now)) return@mapNotNull null
            val (label, at) = named[pkg] ?: return@mapNotNull null
            val shape = picture(card, at, wide)
            // Drawn from the card in front, which stands straight and fully on the screen.
            if (shape.slant == 0f && card.left > 0 && card.right < wide) s.prepare(pkg, Picture(image, shape.at, cardSkip()), shape.round, shape.icon)
            val next = nodes.keys.filter { it.left > card.left + wide / 20 }.minByOrNull { it.left }
            Track(pkg, labels[pkg] ?: pkg, label, nodes[card] ?: return@mapNotNull null, nodes[next], before.firstOrNull { it.app == pkg }?.x)
        }
    }

    /** Cards are moving: move the pictures of unlocked apps with them. */
    private fun glide() {
        if (sprites == null || !onRecents || (tracks.isEmpty() && riding.isEmpty())) return stopGliding()
        glideUntil = SystemClock.uptimeMillis() + 2000
        covered = 0
        step()
        if (!gliding) {
            gliding = true
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    private fun stopGliding() {
        glideUntil = 0
        sprites?.hideAll()
        riders?.hideAll()
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            // The still picture has taken over, or there is nothing left to follow.
            if (shades.isNotEmpty()) covered++
            if (covered > 3 || !onRecents || (tracks.isEmpty() && riding.isEmpty()) || SystemClock.uptimeMillis() > glideUntil) {
                gliding = false
                return stopGliding()
            }
            step()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun step() {
        val s = sprites ?: return
        val wide = screenArea().width()
        val now = Session.now()
        SurfaceControl.Transaction().use { t ->
            for (tr in tracks) if (!follow(tr, s, t, wide, now)) {
                tr.x = null
                s.hide(t, tr.app)
            }
            riders?.let { r -> for (icon in riding) if (!ride(icon, r, t, wide, now)) {
                icon.x = null
                r.hide(t, icon.app)
            } }
            t.apply()
        }
    }

    /** Puts one fake icon on top of its card's real one. False if it should not be shown. */
    private fun ride(i: Rider, r: Sprites, t: SurfaceControl.Transaction, screen: Int, now: Long): Boolean {
        if (!Session.gate.blocked(i.app, now) || !i.label.refresh() || !i.card.refresh() || !i.card.isVisibleToUser) return false
        // Cards get reused for other apps while sliding.
        val said = i.label.text?.toString() ?: i.label.contentDescription?.toString()
        if (said != i.name) return false
        val card = Rect().also { i.card.getBoundsInScreen(it) }
        val scale = card.height() / i.tall.toFloat()
        if (scale !in 0.6f..1.2f) return false
        // A card that is partly off the screen is reported cut off, so measure from the side that shows.
        val left = if (card.left <= 0) card.right - i.wide * scale else card.left.toFloat()
        // Lean ahead a little: the card has moved on by the time this is drawn.
        val x = left + (left - (i.x ?: left)).coerceIn(-90f, 90f) * 0.7f
        i.x = left
        val from = x + (i.wide - i.size) * scale / 2
        val next = i.next?.takeIf { it.refresh() }?.let { n -> Rect().also { n.getBoundsInScreen(it) }.left }
            ?.takeIf { it > left + screen / 20 && it > from }
        r.place(t, i.app, from, card.top + i.down * scale, scale, next, 1f)
        return true
    }

    /** Puts one picture where its card is now. False if it should not be shown. */
    private fun follow(tr: Track, s: Sprites, t: SurfaceControl.Transaction, wide: Int, now: Long): Boolean {
        val (w, h) = s.size(tr.app) ?: return false
        if (Session.gate.blocked(tr.app, now) || !tr.label.refresh() || !tr.card.refresh() || !tr.card.isVisibleToUser) return false
        // Cards get reused for other apps while sliding.
        val said = listOfNotNull(tr.label.text?.toString(), tr.label.contentDescription?.toString())
        if (said.none { it.equals(tr.name, true) || it.startsWith("${tr.name},", true) }) return false
        val card = Rect().also { tr.card.getBoundsInScreen(it) }
        if (card.top <= 0) return false
        val shape = picture(card, Rect().also { tr.label.getBoundsInScreen(it) }, wide)
        val scale = shape.at.height() / h.toFloat()
        // Opening or closing, not sliding.
        if (scale !in 0.8f..1.15f) return false
        // A card that is partly off the screen is reported cut off, so measure from the side that shows.
        val left = if (card.left <= 0) card.right - w * scale else card.left.toFloat()
        val moved = left - (tr.x ?: left)
        tr.x = left
        if (abs(moved) > 110) return false
        val middle = (left + w * scale / 2) / wide
        val next = tr.next?.takeIf { it.refresh() }?.let { n -> Rect().also { n.getBoundsInScreen(it) }.left }?.takeIf { it > left + wide / 20 }
        // Cards at the left are tilted, which a flat picture can't follow, so it fades out there.
        s.place(t, tr.app, left + moved * 0.7f, shape.at.top.toFloat(), scale, next, ((middle - 0.30f) / 0.10f).coerceIn(0f, 1f))
        return true
    }

    private class Preview(val at: Rect, val round: Float, val icon: Hole, val slant: Float)

    /**
     * The picture inside a card. The card's box also holds the app's icon, which sits half over the
     * top edge of the picture. Sizes are measured from recordings of his phone's recent apps screen.
     */
    private fun picture(card: Rect, name: Rect, wide: Int): Preview {
        // Cards behind the front one, on the left, are turned away a little.
        val slant = if (card.exactCenterX() < wide * 0.4f) 0.06f else 0f
        val at = Rect(card)
        val icon = if (name.width() < card.width() / 3 && name.centerY() < card.top + card.height() / 5) Rect(name)
        else {
            val half = card.height() * 56 / 1000
            val y = card.top + if (card.height() > card.width() * 2.02f) card.height() * 59 / 1000 else 0
            Rect(card.centerX() - half, y - half, card.centerX() + half, y + half)
        }
        at.top = maxOf(card.top, icon.centerY() - (card.width() * slant / 2).toInt())
        return Preview(at, card.width() * 0.08f, Hole(icon, icon.width() * 0.42f), slant)
    }

    /** The whole preview card that a name or icon belongs to. */
    private fun cardAround(node: AccessibilityNodeInfo, wide: Int, tall: Int): Pair<AccessibilityNodeInfo, Rect>? {
        var n: AccessibilityNodeInfo? = node
        var steps = 0
        while (n != null && steps++ < 6) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() >= wide * 45 / 100 && r.width() <= wide * 95 / 100 && r.height() >= tall * 35 / 100) return n to r
            n = n.parent
        }
        // Not part of a card, so there is nothing to cover.
        return null
    }

    /**
     * Home screen widgets of locked apps, only where he ticked "Home screen widgets". Android marks
     * what a widget draws with its own app's name; icons and labels belong to the home screen, so they are never covered.
     */
    private fun widgets(now: Long): List<Cover> {
        val ticked = Session.gate.locked.filter { store.hidesWidgets(it) }
        wholeTree(ticked.isNotEmpty())
        if (onRecents) return emptyList()
        val shut = ticked.filter { it != launcher && Session.gate.blocked(it, now) }.toSet()
        if (shut.isEmpty()) return emptyList()
        val screen = screenArea()
        // No boxes on top of the pulled-down notification panel.
        if (panelDown()) return emptyList()
        val found = ArrayList<Cover>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() == launcher }
            .forEach { queue.add(it) }
        var left = 1500
        while (queue.isNotEmpty() && left-- > 0) {
            val node = queue.removeFirst()
            val drawn = Rect()
            val parts = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                if (child.packageName?.toString() !in shut) queue.add(child)
                else if (child.isVisibleToUser) {
                    val at = Rect().also { child.getBoundsInScreen(it) }
                    drawn.union(at)
                    parts.add(child to at)
                }
            }
            val area = Rect(drawn)
            if (!drawn.isEmpty && area.intersect(screen)) {
                anchors.addAll(parts)
                found.add(Cover(area, drawn, minOf(drawn.height() / 2f, widgetRound)))
            }
        }
        return found
    }

    /** The notification panel lies over the screen. */
    private fun panelDown(): Boolean {
        val tall = screenArea().height()
        return windows.any { w ->
            w.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                Rect().also { w.getBoundsInScreen(it) }.height() > tall / 2 &&
                w.root?.packageName?.toString() == "com.android.systemui"
        }
    }

    /** How round this phone makes the corners of widgets. */
    private val widgetRound by lazy {
        if (Build.VERSION.SDK_INT >= 31) resources.getDimension(android.R.dimen.system_app_widget_background_radius) else 0f
    }

    private var whole = false

    /** Also list plain backgrounds, which is what a widget's full size is read from. */
    private fun wholeTree(on: Boolean) {
        if (on == whole) return
        whole = on
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        val want = if (on) info.flags or flag else info.flags and flag.inv()
        if (want == info.flags) return
        info.flags = want
        serviceInfo = info
    }

    /** Floating mini windows of apps that are locked right now. */
    private fun floating(): List<Cover> = windows
        .filter { w ->
            val pkg = w.root?.packageName?.toString()
            w.isInPictureInPictureMode && pkg != null && Session.gate.blocked(pkg, Session.now()) && store.hidesFloating(pkg)
        }
        .map { w ->
            val r = Rect().also { w.getBoundsInScreen(it) }
            w.root?.let { root -> anchors.add(root to Rect().also { root.getBoundsInScreen(it) }) }
            Cover(r, r, dp(16f))
        }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    /** What the boxes on screen are stuck to, and where those things were. */
    private val anchors = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
    private var wanted = emptyList<Cover>()
    private var wantedAt = 0L

    /**
     * Shows the boxes only once everything has stood still, so none is ever beside what it hides.
     */
    private fun preview(over: List<Cover>) {
        val now = SystemClock.uptimeMillis()
        if (over != wanted) {
            glide()
            shade(emptyList())
            wanted = over
            wantedAt = now
            main.removeCallbacks(settle)
            if (over.isNotEmpty()) main.postDelayed(settle, 40)
        } else if (over.isNotEmpty() && shades.isEmpty() && now - wantedAt >= 100) show(over)
    }

    private fun show(over: List<Cover>) {
        shade(over)
        main.removeCallbacks(follow)
        main.postDelayed(follow, 16)
    }

    private val stopped = Runnable { check() }

    /** Nothing moved since the look that found these: show the boxes without another full look. */
    private val settle = Runnable {
        if (wanted.isNotEmpty() && shades.isEmpty() && !slid(true)) show(wanted)
    }

    /** Whether something under a box moved. [strict]: not being able to tell counts as moved. */
    private fun slid(strict: Boolean) = anchors.any { (node, was) ->
        // Can't be read just now. The next full look decides.
        if (!node.refresh()) return@any strict
        val at = Rect().also { node.getBoundsInScreen(it) }
        abs(at.left - was.left) > 1 || abs(at.top - was.top) > 1 || abs(at.right - was.right) > 1 || abs(at.bottom - was.bottom) > 1
    }

    /** Something slid: the boxes go away at once and come back when it stops. */
    private fun moving() {
        glide()
        shade(emptyList())
        wanted = emptyList()
    }

    /** Looks at every frame whether something under a box began to move. */
    private val follow = object : Runnable {
        override fun run() {
            if (shades.isEmpty()) return
            if (slid(false)) {
                moving()
                lookAgain(50)
            } else main.postDelayed(this, if (onRecents) 16 else 60)
        }
    }

    /** "Locked" boxes that hide previews, exactly as big as what they hide. Touches go straight through. */
    private fun shade(over: List<Cover>) {
        val wm = getSystemService(WindowManager::class.java)
        shades.forEach { wm.removeViewImmediate(it) }
        shades.clear()
        for (c in over) {
            val lp = overlay()
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            lp.format = PixelFormat.TRANSLUCENT
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = c.area.left
            lp.y = c.area.top
            lp.width = c.area.width()
            lp.height = c.area.height()
            val v = CoverView(this, c)
            wm.addView(v, lp)
            shades.add(v)
        }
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

    /** A disguised icon was tapped: cover before the real app is even started. */
    fun opening(app: String) {
        val now = Session.now()
        if (!Session.gate.blocked(app, now)) return
        expecting = true
        cover(app, now)
        lookAgain()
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

    /** Apps unlocked at the last look. */
    private var notLocked = emptySet<String>()

    /** When one of them locks, its notifications that are already showing get swapped. */
    private fun lockNotes() {
        val open = Session.gate.open(Session.now()).toSet()
        pictures.keys.retainAll(open)
        sprites?.keepOnly(pictures.keys)
        if (!open.containsAll(notLocked)) NoteService.live?.sweep()
        notLocked = open
    }

    /** Apps whose time is being counted, and when each was last on screen. */
    private val lastSeen = HashMap<String, Long>()
    private val warned = HashSet<String>()
    private var warning: View? = null

    /**
     * Adds up how long apps with a limit are used: on screen, unlocked, phone awake.
     * True if one of them just passed a limit.
     */
    private fun count(onScreen: Set<String>, now: Long): Boolean {
        Session.newDay(this)
        var passed = false
        // A blink of the screen may hide an app for an instant; that still counts.
        lastSeen.values.removeAll { now - it > 3000 }
        for (app in Session.limits.keys) {
            if (app !in onScreen || Session.gate.blocked(app, now) || LockActivity.shownFor != null) continue
            val before = lastSeen.put(app, now) ?: continue
            if (Session.spend(this, app, now - before)) {
                lastSeen.remove(app)
                passed = true
            } else warn(app)
        }
        if (lastSeen.isEmpty()) Session.saveUsed(Store(this))
        return passed
    }

    private fun stopCounting() {
        lastSeen.clear()
        Session.saveUsed(Store(this))
        hideWarning()
    }

    /** One minute before an app locks in the middle of use. */
    private fun warn(app: String) {
        val used = Session.usedMs(store, app)
        val left = (Session.limits[app].orEmpty().filter { it > used }.minOrNull() ?: return) - used
        if (left > 60_000) {
            warned.remove(app)
            return
        }
        if (left < 5_000 || !warned.add(app)) return
        val name = Disguise.name(this, app) ?: return
        hideWarning()
        val t = TextView(this)
        t.text = "$name locks in " + if (left > 55_000) "1 minute" else "${left / 1000} seconds"
        t.setTextColor(Look.TEXT)
        t.textSize = 16f
        t.gravity = Gravity.CENTER
        t.setPadding(dp(20f).toInt(), dp(12f).toInt(), dp(20f).toInt(), dp(12f).toInt())
        t.background = GradientDrawable().apply {
            setColor(Look.SURFACE)
            cornerRadius = dp(24f)
            setStroke(dp(1f).toInt(), Look.EDGE)
        }
        val lp = overlay()
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lp.format = PixelFormat.TRANSLUCENT
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(64f).toInt()
        try {
            getSystemService(WindowManager::class.java).addView(t, lp)
            warning = t
            main.postDelayed({ if (warning === t) hideWarning() }, 5000)
        } catch (e: Throwable) {
            Log.w(TAG, "no warning", e)
        }
    }

    private fun hideWarning() {
        val v = warning ?: return
        warning = null
        try {
            getSystemService(WindowManager::class.java).removeViewImmediate(v)
        } catch (_: Throwable) {
        }
    }

    fun check(opened: String? = null) {
        lockNotes()
        val gate = Session.gate
        // Alarms and calls that show over the phone's own lock screen are left alone.
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            stopCounting()
            patch(emptyList())
            onRecents = false
            moving()
            return uncover()
        }

        val now = Session.now()
        val open = appWindows()
        if (count(open.mapTo(HashSet()) { it.first }, now)) {
            // A limit was passed: whatever showed of the app until now has to go.
            lockNotes()
            NoteService.live?.sweep()
        }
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
        anchors.clear()
        preview(readRecents(now) + widgets(now) + floating())
        // Gone home or to recent apps from the file page: that is leaving App Lock.
        if (Session.pickingFile && (onRecents || open.any { it.first == launcher })) Session.settingsOpenUntil = 0
        sealing(open, now)

        val app = seen.firstOrNull { gate.blocked(it, now) }
        val lockUp = LockActivity.shownFor
        // Beside the lock screen (split screen, pop-up window) the app's own part gets covered.
        patch(if (lockUp == null || now - lockUpAt < 700) emptyList() else open.filter { gate.blocked(it.first, now) }.map { it.second })
        if (app == null || lockUp == app) {
            uncover()
            // The app opened another page of its own on top of the lock screen: bring the lock screen back.
            if (app != null && packageName !in seen && now - lockUpAt >= 700 && now - launchedAt > 1200) {
                launchedAt = now
                startActivity(LockActivity.intent(this, app))
            }
            if (lockUp != null) lookAgain()
            else if (wanted.isNotEmpty() && shades.isEmpty()) lookAgain(50)
            else if (onRecents) lookAgain(if (cards.isEmpty()) 100 else 50)
            else if (seals?.apps()?.any { !Session.gate.blocked(it, now) } == true) lookAgain(100)
            else if (shades.isNotEmpty()) lookAgain(250)
            else if (gate.watching(now)) lookAgain(500)
            else if (lastSeen.isNotEmpty()) lookAgain(1000)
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
        // Android takes the app's picture when the lock screen goes over it, so wait behind the
        // cover until the page is really in the app and drawn.
        val ready = seals == null || !store.hidesPreview(app) || (open.any { it.first == app } && pageAt[app].let { it != null && now - it >= PAGE_MS })
        if (!ready && now - coveredAt < 1000) return lookAgain(40)
        if (launchedFor != app || now - launchedAt > 1200) {
            launchedFor = app
            launchedAt = now
            startActivity(LockActivity.intent(this, app))
        }
        lookAgain()
    }

    private val again = Runnable {
        if (cover != null || patches.isNotEmpty() || seals?.any() == true || shades.isNotEmpty() || wanted.isNotEmpty() || onRecents || LockActivity.shownFor != null || notLocked.isNotEmpty() || lastSeen.isNotEmpty() || Session.gate.open(Session.now()).isNotEmpty()) check()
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
        val now = Session.now()
        seals?.let { s -> s.apps().filter { !Session.gate.blocked(it, now) }.forEach { s.take(it) } }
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
        private const val PAGE_MS = 60L
        private val LEAVE = setOf("home", "recents", "recent apps", "overview")
        var live: LockService? = null
            private set
    }
}
