package com.fatherman.applock

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

/** Reads a barcode or QR code out of the brightness values of a picture. */
object Codes {
    fun read(light: ByteArray, w: Int, h: Int): String? = try {
        val source = PlanarYUVLuminanceSource(light, w, h, 0, 0, w, h, false)
        val found = MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)
        )
        "${found.barcodeFormat}:${found.text}"
    } catch (_: ReaderException) {
        null
    }

    fun turn(light: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[x * h + (h - 1 - y)] = light[y * w + x]
        return out
    }
}
