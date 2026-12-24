package com.fatherman.applock

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.util.Log
import android.util.Size
import android.view.SurfaceControl
import java.util.concurrent.Executor
import java.util.function.IntConsumer

/**
 * Puts a dark page, with or without the word "Locked", inside an app's own window. Android photographs the window with it when the app is
 * left, so the picture on the recent apps screen is that page: it slides, tilts and shrinks
 * with its card and can't lie over anything else.
 */
@TargetApi(34)
class Seals(private val service: AccessibilityService) {
    private class One(val app: String, val size: Size, val sc: SurfaceControl, var before: One?)

    private val up = HashMap<Int, One>()
    private val pages = HashMap<Pair<Size, Boolean>, HardwareBuffer>()

    /** Newer Android tells whether it worked. */
    private val withAnswer = try {
        AccessibilityService::class.java.getMethod(
            "attachAccessibilityOverlayToWindow",
            Int::class.javaPrimitiveType, SurfaceControl::class.java, Executor::class.java, IntConsumer::class.java
        )
    } catch (_: NoSuchMethodException) {
        null
    }

    fun has(window: Int, size: Size) = up[window]?.size == size
    fun any() = up.isNotEmpty()
    fun apps() = up.values.mapTo(HashSet()) { it.app }

    /** Made ahead of time, so sealing is instant. */
    fun prepare(size: Size, word: Boolean) = pages.getOrPut(size to word) {
        val b = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Look.SURFACE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Look.TEXT
        p.textAlign = Paint.Align.CENTER
        // The picture is shown at a bit over half size.
        p.textSize = 32f * service.resources.displayMetrics.scaledDensity
        if (word) c.drawText("Locked", size.width / 2f, size.height / 2f - (p.ascent() + p.descent()) / 2, p)
        b.copy(Bitmap.Config.HARDWARE, false).hardwareBuffer
    }

    fun put(app: String, window: Int, size: Size, word: Boolean, worked: () -> Unit) {
        // One of the wrong size stays until the new one is in place.
        val old = up.remove(window)
        try {
            val sc = SurfaceControl.Builder().setName("Locked").setFormat(PixelFormat.RGBA_8888)
                .setBufferSize(size.width, size.height).build()
            val one = One(app, size, sc, old)
            up[window] = one
            SurfaceControl.Transaction().use { t ->
                t.setBuffer(sc, prepare(size, word))
                t.setOpaque(sc, true)
                t.setPosition(sc, 0f, 0f)
                t.setLayer(sc, 1_000_000)
                t.setVisibility(sc, true)
                t.apply()
            }
            if (withAnswer == null) {
                service.attachAccessibilityOverlayToWindow(window, sc)
                old?.let { drop(it) }
                one.before = null
                worked()
            } else withAnswer.invoke(service, window, sc, service.mainExecutor, IntConsumer { result ->
                old?.let { drop(it) }
                one.before = null
                if (up[window] !== one) return@IntConsumer
                if (result == 0) worked()
                else {
                    // Its window was not ready. The next look tries again.
                    Log.w(LockService.TAG, "no seal on $app: $result")
                    up.remove(window)
                    drop(one)
                }
            })
        } catch (t: Throwable) {
            Log.w(LockService.TAG, "no seal on $app", t)
            up.remove(window)?.let { drop(it) }
            old?.let { drop(it) }
        }
    }

    fun take(app: String) {
        val ids = up.filterValues { it.app == app }.keys.toList()
        for (id in ids) up.remove(id)?.let { drop(it) }
    }

    fun takeAll() {
        up.values.forEach { drop(it) }
        up.clear()
    }

    private fun drop(one: One) {
        one.before?.let { drop(it) }
        one.before = null
        if (!one.sc.isValid) return
        SurfaceControl.Transaction().use { t ->
            // Hidden first: if attaching is still on its way, it must not show up afterwards.
            t.setVisibility(one.sc, false)
            t.setAlpha(one.sc, 0f)
            t.reparent(one.sc, null)
            t.apply()
        }
        one.sc.release()
    }
}
