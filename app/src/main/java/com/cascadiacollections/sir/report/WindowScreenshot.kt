package com.cascadiacollections.sir.report

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.core.graphics.createBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Captures the current activity window. [PixelCopy] is used on API 26+; older devices, and
 * a failed copy, fall back to drawing the decor view into a bitmap.
 */
object WindowScreenshot {

    suspend fun capture(activity: Activity): Bitmap? {
        val view = activity.window?.decorView
        val width = view?.width ?: 0
        val height = view?.height ?: 0
        val captured = if (view == null || width <= 0 || height <= 0) {
            null
        } else {
            pixelCopyOrNull(activity, width, height) ?: drawDecorView(activity)
        }
        return captured
    }

    private suspend fun pixelCopyOrNull(activity: Activity, width: Int, height: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val bitmap = createBitmap(width, height)
        return if (copyPixels(activity, bitmap)) {
            bitmap
        } else {
            bitmap.recycle()
            null
        }
    }

    private suspend fun copyPixels(activity: Activity, bitmap: Bitmap): Boolean {
        val window = activity.window
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(
                    window,
                    bitmap,
                    { result ->
                        if (continuation.isActive) {
                            continuation.resume(result == PixelCopy.SUCCESS)
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(false)
            }
        }
    }

    private fun drawDecorView(activity: Activity): Bitmap? {
        val view = activity.window?.decorView
        val width = view?.width ?: 0
        val height = view?.height ?: 0
        return if (view == null || width <= 0 || height <= 0) {
            null
        } else {
            try {
                val bitmap = createBitmap(width, height)
                view.draw(Canvas(bitmap))
                bitmap
            } catch (_: RuntimeException) {
                null
            }
        }
    }
}
