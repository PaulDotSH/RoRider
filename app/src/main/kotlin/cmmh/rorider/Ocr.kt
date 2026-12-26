// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** On-device text recognition. The model ships inside the app; nothing is sent anywhere. */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Text lines from top to bottom, left to right within a row. */
    suspend fun lines(bitmap: Bitmap): List<String> = suspendCancellableCoroutine { cont ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { r -> cont.resume(order(r.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { it to l.text } })) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    private fun order(found: List<Pair<Rect, String>>): List<String> {
        val rows = mutableListOf<MutableList<Pair<Rect, String>>>()
        for (l in found.sortedBy { it.first.centerY() }) {
            val row = rows.lastOrNull()
            if (row != null && abs(row.first().first.centerY() - l.first.centerY()) < minOf(row.first().first.height(), l.first.height()) * 0.4) row += l
            else rows += mutableListOf(l)
        }
        return rows.flatMap { r -> r.sortedBy { it.first.left }.map { it.second } }
    }

    /** Cheap fingerprint, to skip recognising a screen that has not changed. */
    fun fingerprint(b: Bitmap): Int {
        // Fine enough that one changed digit shows.
        val w = (b.width / 4).coerceAtLeast(1); val h = (b.height / 4).coerceAtLeast(1)
        val t = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h).also { t.getPixels(it, 0, w, 0, 0, w, h) }
        if (t !== b) t.recycle()
        return px.fold(17) { h, p -> h * 31 + (p and 0xF0F0F0) }
    }

    /** Apps can forbid screenshots; Android then hands out a black picture. */
    fun isBlack(b: Bitmap): Boolean {
        for (y in 1..24) for (x in 1..12) if (b.getPixel(b.width * x / 13, b.height * y / 25) and 0xFFFFFF != 0) return false
        return true
    }
}
