package com.fatherman.applock

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Handler
import android.util.Log
import android.view.Display
import android.view.SurfaceControl
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * The real pictures of unlocked apps, moved along with their cards while those slide. The phone's
 * screen drawer moves them directly, so they keep up far better than a window would.
 */
@TargetApi(34)
class Sprites(private val service: AccessibilityService, private val main: Handler, private val worker: Executor) {
    private class One(val image: Bitmap, val width: Int, val height: Int) {
        var sc: SurfaceControl? = null
        var shown = false
    }

    private val all = HashMap<String, One>()

    /** Draws the card once, at the size it has when it stands in front. */
    fun prepare(app: String, picture: Picture, round: Float, icon: Hole) {
        val at = picture.at
        val old = all[app]
        if (old != null && old.image === picture.image && abs(old.width - at.width()) < 4) return
        drop(app)
        if (at.width() < 2 || at.height() < 2) return
        val one = One(picture.image, at.width(), at.height())
        all[app] = one
        val view = CoverView(service, Cover(Rect(at), Rect(at), round, listOf(icon), 0f, picture))
        worker.execute {
            val buffer = try {
                val b = Bitmap.createBitmap(one.width, one.height, Bitmap.Config.ARGB_8888)
                view.paint(Canvas(b))
                b.copy(Bitmap.Config.HARDWARE, false).hardwareBuffer
            } catch (t: Throwable) {
                Log.w(LockService.TAG, "no moving picture of $app", t)
                null
            } ?: return@execute
            main.post { if (all[app] === one) attach(one, buffer) }
        }
    }

    /** A small picture that is already drawn, such as a fake icon. */
    fun prepare(app: String, image: Bitmap) {
        val old = all[app]
        if (old != null && old.image === image) return
        drop(app)
        val one = One(image, image.width, image.height)
        all[app] = one
        try {
            image.copy(Bitmap.Config.HARDWARE, false)?.let { attach(one, it.hardwareBuffer) }
        } catch (t: Throwable) {
            Log.w(LockService.TAG, "no moving icon for $app", t)
        }
    }

    private fun attach(one: One, buffer: HardwareBuffer) {
        try {
            val sc = SurfaceControl.Builder().setName("Card").setFormat(PixelFormat.RGBA_8888)
                .setBufferSize(one.width, one.height).build()
            SurfaceControl.Transaction().use { it.setBuffer(sc, buffer).setOpaque(sc, false).setVisibility(sc, false).apply() }
            service.attachAccessibilityOverlayToDisplay(Display.DEFAULT_DISPLAY, sc)
            one.sc = sc
        } catch (t: Throwable) {
            Log.w(LockService.TAG, "no moving picture", t)
        }
    }

    fun size(app: String) = all[app]?.takeIf { it.sc != null }?.let { it.width to it.height }

    /** [end]: where the next card begins, which lies on top. */
    fun place(t: SurfaceControl.Transaction, app: String, left: Float, top: Float, scale: Float, end: Int?, alpha: Float) {
        val one = all[app] ?: return
        val sc = one.sc ?: return
        val wide = if (end == null) one.width else ((end - left) / scale).toInt().coerceAtMost(one.width)
        if (alpha <= 0f || wide < 2 || scale <= 0f) return hide(t, app)
        t.setCrop(sc, Rect(0, 0, wide, one.height)).setScale(sc, scale, scale).setPosition(sc, left, top).setAlpha(sc, alpha)
        if (!one.shown) t.setVisibility(sc, true)
        one.shown = true
    }

    fun hide(t: SurfaceControl.Transaction, app: String) {
        val one = all[app] ?: return
        if (!one.shown) return
        one.shown = false
        one.sc?.let { t.setVisibility(it, false) }
    }

    fun hideAll() {
        if (all.values.none { it.shown }) return
        SurfaceControl.Transaction().use { t ->
            all.keys.forEach { hide(t, it) }
            t.apply()
        }
    }

    fun keepOnly(apps: Set<String>) = all.keys.filter { it !in apps }.forEach { drop(it) }

    private fun drop(app: String) {
        val sc = all.remove(app)?.sc ?: return
        SurfaceControl.Transaction().use { it.setVisibility(sc, false).reparent(sc, null).apply() }
        sc.release()
    }
}
