package tr.vestel.glasslauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable

/**
 * Extracts a vivid accent color from an app banner or icon for soft glass focus halos.
 */
object ColorExtractor {
    fun extractAccent(drawable: Drawable?, fallback: Int = GlassTheme.ACCENT_AZURE): Int {
        if (drawable == null) return fallback
        return try {
            val size = 16
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val oldBounds = drawable.copyBounds()
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            drawable.bounds = oldBounds

            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var weightSum = 0.0
            val hsv = FloatArray(3)

            for (y in 0 until size) {
                for (x in 0 until size) {
                    val px = bmp.getPixel(x, y)
                    val a = Color.alpha(px)
                    if (a < 180) continue
                    Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val valB = hsv[2]
                    // Prefer colorful, non-black, non-pure-white pixels
                    if (valB < 0.15f) continue
                    val w = 0.15 + (sat * sat * 2.5) + (if (valB in 0.25f..0.92f) 0.4 else 0.0)
                    rSum += (Color.red(px) * w).toLong()
                    gSum += (Color.green(px) * w).toLong()
                    bSum += (Color.blue(px) * w).toLong()
                    weightSum += w
                }
            }
            bmp.recycle()
            if (weightSum <= 0.1) return fallback
            val r = (rSum / weightSum).toInt().coerceIn(0, 255)
            val g = (gSum / weightSum).toInt().coerceIn(0, 255)
            val b = (bSum / weightSum).toInt().coerceIn(0, 255)
            Color.rgb(r, g, b)
        } catch (_: Throwable) {
            fallback
        }
    }
}
