package com.fatherman.applock

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout

/** A camera picture that reports every barcode or QR code it can read. Needs the camera permission. */
class CodeScanner(ctx: Context, private val onCode: (String) -> Unit) : FrameLayout(ctx), TextureView.SurfaceTextureListener {
    private val view = TextureView(ctx)
    private var thread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var reader: ImageReader? = null
    private var frames = 0
    private var stopped = false

    init {
        view.surfaceTextureListener = this
        addView(view)
        TestHooks.scan = { found(it) }
    }

    /** Keeps the 3 by 4 shape of the camera picture. */
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(width * 4 / 3, MeasureSpec.EXACTLY)
        )
    }

    private fun found(code: String) = post { if (!stopped) onCode(code) }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = start(t)
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        release()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun start(texture: SurfaceTexture) {
        if (stopped || camera != null) return
        try {
            val manager = context.getSystemService(CameraManager::class.java)
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull() ?: return
            val t = HandlerThread("scan").also { it.start() }
            thread = t
            val handler = Handler(t.looper)
            texture.setDefaultBufferSize(640, 480)
            val preview = Surface(texture)
            val r = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2)
            reader = r
            r.setOnImageAvailableListener({ read(it) }, handler)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) {
                    if (stopped) return c.close()
                    camera = c
                    try {
                        val request = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        request.addTarget(preview)
                        request.addTarget(r.surface)
                        request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        @Suppress("DEPRECATION")
                        c.createCaptureSession(listOf(preview, r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                try {
                                    s.setRepeatingRequest(request.build(), null, handler)
                                } catch (e: Exception) {
                                    Log.w(LockService.TAG, "camera stopped", e)
                                }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) {}
                        }, handler)
                    } catch (e: Exception) {
                        Log.w(LockService.TAG, "camera stopped", e)
                    }
                }
                override fun onDisconnected(c: CameraDevice) = c.close()
                override fun onError(c: CameraDevice, error: Int) = c.close()
            }, handler)
        } catch (e: Exception) {
            Log.w(LockService.TAG, "no camera", e)
        }
    }

    private fun read(r: ImageReader) {
        val image = try {
            r.acquireLatestImage()
        } catch (_: IllegalStateException) {
            null
        } ?: return
        image.use {
            if (frames++ == 0) Log.i(LockService.TAG, "camera picture ${it.width}x${it.height}")
            val plane = it.planes[0]
            val w = it.width
            val h = it.height
            val light = ByteArray(w * h)
            for (y in 0 until h) {
                plane.buffer.position(y * plane.rowStride)
                plane.buffer.get(light, y * w, w)
            }
            // Barcodes only read along one direction, so every other picture is turned a quarter.
            val code = if (frames % 2 == 0) Codes.read(light, w, h) else Codes.read(Codes.turn(light, w, h), h, w)
            if (code != null) found(code)
        }
    }

    private fun release() {
        camera?.close()
        camera = null
        reader?.close()
        reader = null
        thread?.quitSafely()
        thread = null
    }

    fun stop() {
        stopped = true
        TestHooks.scan = null
        release()
    }
}
