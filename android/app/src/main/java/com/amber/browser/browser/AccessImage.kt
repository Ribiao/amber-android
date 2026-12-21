package com.amber.browser.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.FilterInputStream

// Decode only the selected image. Keep the QR and the image out of files, logs and clipboard.
internal fun decodeAccessImage(input: InputStream): AccessCode? {
    val maxBytes = 16 * 1024 * 1024
    val limited = object : FilterInputStream(input) {
        var remaining = maxBytes
        override fun read(): Int {
            if (remaining <= 0) return -1
            remaining--
            return super.read()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            val count = super.read(buffer, offset, minOf(length, remaining))
            if (count > 0) remaining -= count
            return count
        }
    }
    val stream = BufferedInputStream(limited)
    stream.mark(1024 * 1024)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(stream, null, options)
    val w = options.outWidth
    val h = options.outHeight
    if (w !in 32..32768 || h !in 32..32768) return null
    stream.reset()
    var sample = 1
    while (maxOf(w, h) / sample > 3072 || w.toLong() * h / sample / sample > 3_200_000) {
        sample *= 2
    }
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    val image = BitmapFactory.decodeStream(stream, null, options) ?: return null
    return try { decodeAccessBitmap(image) } finally { image.recycle() }
}

internal fun decodeAccessBitmap(image: Bitmap): AccessCode? {
    val source = run {
        if (image.width.toLong() * image.height > 3_300_000) return null
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        RGBLuminanceSource(image.width, image.height, pixels)
    }
    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    var plane: LuminanceSource = source
    repeat(2) { orientation ->
        if (orientation != 0) plane = source.quarterTurn()
        for (luminance in listOf(plane, plane.invert())) {
            try {
                val qr = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(luminance)), hints)
                AccessCode.parse(qr.text)?.let { return it }
            } catch (_: ReaderException) {
                // Gallery apps may invert a code or include unrelated background details.
            }
        }
    }
    return null
}

// Finder candidates can look different in horizontal and vertical scan lines.
// Only rotate the bounded grayscale plane, never allocate a second bitmap.
internal fun LuminanceSource.quarterTurn(): LuminanceSource {
    val pixels = matrix
    val rotated = ByteArray(width * height)
    for (y in 0 until height) for (x in 0 until width) {
        rotated[(width - x - 1) * height + y] = pixels[y * width + x]
    }
    return PlanarYUVLuminanceSource(rotated, height, width, 0, 0, height, width, false)
}
